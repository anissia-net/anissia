package anissia.search.semantic

import anissia.activepanel.service.ActivePanelLogService
import anissia.support.logger
import jakarta.annotation.PreDestroy
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Service
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

@Service
@ConditionalOnProperty(name = ["anissia.search.semantic.enabled"], havingValue = "true")
class SemanticWikiWorker internal constructor(
    private val queue: SemanticWikiQueue,
    private val index: SemanticWikiIndex,
    private val embedding: WikiEmbedding,
    private val dataSource: DataSource,
    private val panel: ActivePanelLogService,
    @Value("\${anissia.search.semantic.backfill:false}") private val backfill: Boolean,
    @Value("\${anissia.search.semantic.worker-batch-size:12}") private val batchSize: Int,
    @Value("\${anissia.search.semantic.worker-delay-ms:150}") private val delayMs: Long,
) {
    private val log = logger<SemanticWikiWorker>()
    private val passages = SemanticWikiPassages(embedding::tokenCount)
    private val executor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "semantic-wiki-indexer").apply { isDaemon = true }
    }

    private var initialized = false
    private var enqueued = false
    private var lastProgress: Long? = null
    private var lastFailure: Long? = null
    private var idleStarted: Long? = null

    init {
        require(batchSize in 1..32 && delayMs >= 50) { "Invalid semantic wiki worker batch or delay" }
    }

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        executor.scheduleWithFixedDelay(::tick, 1000, delayMs, TimeUnit.MILLISECONDS)
    }

    @PreDestroy
    fun stop() {
        executor.shutdownNow()
    }

    fun requestRebuild(forceEmbedding: Boolean): Int = queue.requestRebuild(SemanticWikiIndex.writeIndex, forceEmbedding)

    private fun tick() {
        if (idleStarted?.let { System.nanoTime() - it < TimeUnit.SECONDS.toNanos(1) } == true) return
        try {
            dataSource.connection.use { connection ->
                val name = "anissia_wiki_semantic_${connection.catalog}"
                val locked = connection.prepareStatement("SELECT GET_LOCK(?, 0)").use { statement ->
                    statement.setString(1, name)
                    statement.executeQuery().use { it.next() && it.getInt(1) == 1 }
                }
                if (!locked) return
                try {
                    process()
                } finally {
                    connection.prepareStatement("SELECT RELEASE_LOCK(?)").use { statement ->
                        statement.setString(1, name)
                        statement.execute()
                    }
                }
            }
        } catch (e: Exception) {
            initialized = false
            if (canLog(lastFailure)) {
                lastFailure = System.nanoTime()
                log.warn("semantic wiki worker failed: {}", e.message)
            }
        }
    }

    private fun process() {
        val target = SemanticWikiIndex.writeIndex
        if (!initialized) {
            initialized = index.ensureWritableIndex(backfill, queue.rebuilding(target) != null)
            if (!initialized) return
        }
        if (backfill && !enqueued) {
            queue.enqueueBackfill(target)?.let { log.info("semantic wiki backfill queued: {} works", it) }
            enqueued = true
        }
        val revision = if (canLog(lastProgress)) queue.rebuilding(target) else null
        val tasks = queue.pending(batchSize)
        if (tasks.isEmpty()) {
            idleStarted = System.nanoTime()
            if (revision != null) recordProgress(target, revision)
            return
        }
        val batch = tasks.mapNotNull { task ->
            try {
                prepare(task)
            } catch (e: Exception) {
                queue.retry(task)
                log.warn("semantic wiki preparation failed animeNo={} error={}", task.animeNo, e.javaClass.simpleName)
                null
            }
        }
        val successes = try {
            index.write(batch)
        } catch (e: Exception) {
            batch.forEach { queue.retry(it.task) }
            throw e
        }
        batch.zip(successes).forEach { (work, success) ->
            if (success) queue.complete(work.task, work.chunks.size) else {
                queue.retry(work.task)
                log.warn("semantic wiki write was rejected animeNo={}", work.task.animeNo)
            }
        }
        if (revision != null) recordProgress(target, revision)
    }

    private fun prepare(task: SemanticWikiTask): SemanticWikiWrite {
        val source = queue.source(task) ?: return SemanticWikiWrite(task, null, emptyList())
        val chunks = passages.split(source)
        if (chunks.isEmpty()) return SemanticWikiWrite(task, source, emptyList())
        val cached = if (task.activeChunks > 0 && !task.forceEmbedding) index.previousEmbeddings(task.animeNo) else emptyMap()
        val digester = MessageDigest.getInstance("SHA-256")
        val inputs = chunks.associate { chunk -> HexFormat.of().formatHex(digester.digest(chunk.input.toByteArray(Charsets.UTF_8))) to chunk }
        val missing = inputs.filterKeys { it !in cached }
        val inferred = if (missing.isEmpty()) emptyMap() else {
            val vectors = embedding.passages(missing.values.map { it.input })
            check(vectors.size == missing.size && vectors.all { it.size == WikiEmbedding.DIMENSIONS && it.all(Float::isFinite) }) {
                "Invalid output from wiki embedding model"
            }
            missing.keys.zip(vectors).toMap()
        }
        return SemanticWikiWrite(task, source, inputs.map { (hash, chunk) ->
            SemanticWikiChunk(chunk.body, hash, cached[hash] ?: inferred.getValue(hash))
        })
    }

    private fun recordProgress(target: String, revision: Long) {
        lastProgress = System.nanoTime()
        val progress = queue.progress()
        if (progress.pending > 0) {
            panel.addText("위키 의미 검색 재색인 중. 대기 ${progress.pending}건, 검색 색인 ${progress.works}작품.")
        } else {
            index.publishRebuiltIndex(progress.works)
            if (queue.finishRebuild(target, revision)) {
                panel.addText("위키 의미 검색 재색인 완료. 위키 ${progress.works}작품, 본문 ${progress.chunks}조각.")
            }
        }
    }

    private fun canLog(last: Long?) = last == null || System.nanoTime() - last >= Duration.ofMinutes(1).toNanos()
}
