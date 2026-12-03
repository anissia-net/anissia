package anissia.search.semantic

import anissia.anime.service.AnimeDocumentChangedEvent
import anissia.search.SearchChangedEvent
import anissia.search.SearchKind
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.Locale

internal data class SemanticWikiTask(val animeNo: Long, val revision: Long, val activeChunks: Int, val forceEmbedding: Boolean)
internal data class SemanticWikiProgress(val pending: Int, val works: Int, val chunks: Long)

internal data class SemanticWikiSource(
    val title: String,
    val originalTitle: String,
    val status: String,
    val genres: List<String>,
    val translators: List<String>,
    val wikiRevision: Long,
    val body: String,
)

@Repository
@ConditionalOnProperty(name = ["anissia.search.semantic.enabled"], havingValue = "true")
internal class SemanticWikiQueue(private val jdbc: JdbcTemplate) {
    @Transactional
    @EventListener
    fun onChange(event: SearchChangedEvent) {
        if (event.kind == SearchKind.ANIME) mark(event.ids.map(String::toLong))
    }

    @Transactional
    @EventListener
    fun onChange(event: AnimeDocumentChangedEvent) = mark(event.animeNos)

    private fun mark(ids: Collection<Long>) {
        ids.distinct().sorted().forEach { id ->
            jdbc.update("""INSERT INTO wiki_semantic_sync (anime_no) VALUES (?)
                ON DUPLICATE KEY UPDATE revision = revision + 1, pending = TRUE,
                    attempts = 0, next_at = CURRENT_TIMESTAMP(6)""", id)
        }
    }

    fun isEnqueued(index: String): Boolean = jdbc.queryForObject(
        "SELECT COUNT(*) FROM wiki_semantic_state WHERE index_name = ?", Long::class.java, index,
    ) == 1L

    fun rebuilding(index: String): Long? = jdbc.query(
        "SELECT rebuild_revision FROM wiki_semantic_state WHERE index_name = ? AND rebuild_revision > finished_revision",
        { row, _ -> row.getLong(1) }, index,
    ).firstOrNull()

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun requestRebuild(index: String, forceEmbedding: Boolean): Int {
        jdbc.update("""INSERT INTO wiki_semantic_state (index_name, rebuild_revision) VALUES (?, 1)
            ON DUPLICATE KEY UPDATE rebuild_revision = rebuild_revision + 1""", index)
        jdbc.update("""UPDATE wiki_semantic_sync SET revision = revision + 1, pending = TRUE,
            force_embedding = force_embedding OR ?, attempts = 0, next_at = CURRENT_TIMESTAMP(6)""", forceEmbedding)
        insertMissingWikis()
        return jdbc.queryForObject("""SELECT COUNT(*) FROM anime_wiki w JOIN anime a ON a.anime_no = w.anime_no
            WHERE a.deleted_at IS NULL""", Int::class.java) ?: 0
    }

    fun progress(): SemanticWikiProgress = jdbc.queryForObject(
        "SELECT SUM(pending), SUM(active_chunk_count > 0), SUM(active_chunk_count) FROM wiki_semantic_sync",
        { row, _ -> SemanticWikiProgress(row.getInt(1), row.getInt(2), row.getLong(3)) },
    ) ?: SemanticWikiProgress(0, 0, 0)

    fun finishRebuild(index: String, revision: Long): Boolean = jdbc.update(
        """UPDATE wiki_semantic_state SET finished_revision = ? WHERE index_name = ? AND rebuild_revision = ?
            AND finished_revision < ? AND NOT EXISTS (SELECT 1 FROM wiki_semantic_sync WHERE pending = TRUE)""",
        revision, index, revision, revision,
    ) == 1

    @Transactional
    fun enqueueBackfill(index: String): Int? {
        val inserted = jdbc.update("INSERT IGNORE INTO wiki_semantic_state (index_name) VALUES (?)", index)
        if (inserted == 0) return null
        return insertMissingWikis()
    }

    private fun insertMissingWikis(): Int = jdbc.update("""INSERT IGNORE INTO wiki_semantic_sync (anime_no)
        SELECT w.anime_no FROM anime_wiki w JOIN anime a ON a.anime_no = w.anime_no
        WHERE a.deleted_at IS NULL ORDER BY w.anime_no""")

    fun pending(batchSize: Int): List<SemanticWikiTask> = jdbc.query(
        """SELECT anime_no, revision, active_chunk_count, force_embedding FROM wiki_semantic_sync
            WHERE pending = TRUE AND next_at <= CURRENT_TIMESTAMP(6)
            ORDER BY next_at, anime_no LIMIT ?""", { row, _ ->
            SemanticWikiTask(row.getLong(1), row.getLong(2), row.getInt(3), row.getBoolean(4))
        }, batchSize,
    )

    @Transactional(readOnly = true)
    fun source(task: SemanticWikiTask): SemanticWikiSource? {
        val source = jdbc.query(
            """SELECT a.subject, a.original_subject, a.status, a.genres, w.revision, w.body
                FROM anime_wiki w JOIN anime a ON a.anime_no = w.anime_no
                WHERE a.anime_no = ? AND a.deleted_at IS NULL""", { row, _ ->
                SemanticWikiSource(
                    row.getString(1).orEmpty(), row.getString(2).orEmpty(), row.getString(3).orEmpty(),
                    row.getString(4).orEmpty().split(',').map(String::trim).filter(String::isNotEmpty),
                    emptyList(), row.getLong(5), row.getString(6).orEmpty(),
                )
            }, task.animeNo,
        ).firstOrNull() ?: return null
        val names = jdbc.query(
            """SELECT a.name FROM anime_caption c JOIN account a ON a.an = c.an WHERE c.anime_no = ?""",
            { row, _ -> row.getString(1).orEmpty() }, task.animeNo,
        )
        return source.copy(translators = names.distinct().sorted())
    }

    fun complete(task: SemanticWikiTask, chunks: Int) {
        jdbc.update("""UPDATE wiki_semantic_sync SET active_generation = ?, active_chunk_count = ?,
                pending = FALSE, force_embedding = FALSE, attempts = 0
            WHERE anime_no = ? AND revision = ?""", task.revision, chunks, task.animeNo, task.revision)
    }

    fun retry(task: SemanticWikiTask) {
        jdbc.update("""UPDATE wiki_semantic_sync SET attempts = attempts + 1,
                next_at = TIMESTAMPADD(SECOND, LEAST(300, POW(2, LEAST(attempts, 8))), CURRENT_TIMESTAMP(6))
            WHERE anime_no = ? AND revision = ? AND pending = TRUE""", task.animeNo, task.revision)
    }

    fun activeGenerations(ids: List<Long>, genres: List<String>, translators: List<String>, ended: Boolean): Map<Long, Long> {
        if (ids.isEmpty()) return emptyMap()
        val placeholders = List(ids.size) { "?" }.joinToString(",")
        val translatorFilter = if (translators.isEmpty()) "" else """AND EXISTS (
            SELECT 1 FROM anime_caption c JOIN account p ON p.an = c.an
            WHERE c.anime_no = s.anime_no AND BINARY p.name IN (${List(translators.size) { "?" }.joinToString(",")}))"""
        val args = buildList<Any> { addAll(ids); addAll(translators) }
        return jdbc.query(
            """SELECT s.anime_no, s.active_generation, a.status, a.genres FROM wiki_semantic_sync s
                JOIN anime a ON a.anime_no = s.anime_no
                JOIN anime_wiki w ON w.anime_no = s.anime_no
                WHERE a.deleted_at IS NULL AND s.active_chunk_count > 0 AND s.anime_no IN ($placeholders) $translatorFilter""",
            { row, _ ->
                val currentGenres = row.getString(4).orEmpty().split(',').map { it.trim().lowercase(Locale.ROOT) }
                if ((!ended || row.getString(3) == "END") && currentGenres.containsAll(genres)) row.getLong(1) to row.getLong(2) else null
            }, *args.toTypedArray(),
        ).filterNotNull().toMap()
    }
}
