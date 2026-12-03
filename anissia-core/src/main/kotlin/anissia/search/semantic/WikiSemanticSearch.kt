package anissia.search.semantic

import anissia.anime.api.dto.AnimeItem
import anissia.anime.repository.AnimeRepository
import anissia.external.search.SearchClient
import anissia.search.ContentSearchRepository
import anissia.search.SearchKind
import anissia.search.searchTerms
import anissia.support.logger
import com.github.benmanes.caffeine.cache.Caffeine
import jakarta.annotation.PreDestroy
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@Service
@ConditionalOnProperty("anissia.search.semantic.enabled", havingValue = "true")
class WikiSemanticSearch(
    private val embeddings: WikiEmbedding,
    private val index: SemanticWikiIndex,
    private val keywords: ContentSearchRepository,
    private val anime: AnimeRepository,
    private val client: SearchClient,
) {
    private val log = logger<WikiSemanticSearch>()
    private val availability = Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(5)).build<String, Boolean>()
    private val failures = Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(30)).maximumSize(20).build<String, Boolean>()
    private val results = Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(60)).maximumSize(256).build<String, List<RankedWiki>>()
    private val executor = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, ArrayBlockingQueue(4)) { task ->
        Thread.ofPlatform().daemon().name("wiki-semantic-query").unstarted(task)
    }

    fun search(query: String, page: Int, force: Boolean = false): Page<AnimeItem>? {
        if (query.length > 300 || page !in 0..332) return null
        val terms = searchTerms(SearchKind.ANIME, query)
        val phrase = terms.words.joinToString(" ")
        if (phrase.isBlank() || !force && !isNaturalLanguage(terms.words)) return null
        val key = "$phrase\n${terms.genres.sorted()}\n${terms.translators.sorted()}\n${terms.ended}"
        val candidates = results.getIfPresent(key) ?: boundedLookup {
            results.getIfPresent(key)?.let { return@boundedLookup it }
            if (availability.get("read-alias") { client.existsIndex(SemanticWikiIndex.readAlias) } != true) return@boundedLookup null
            val lexical = keywords.search(SearchKind.ANIME, query, 0, 50)
            if (lexical.firstHitMatchesTitle) return@boundedLookup null
            val vector = embeddings.query(phrase)
            val semantic = shortlistSemanticHits(index.search(vector, terms.genres, terms.translators, terms.ended))
            if (semantic.isEmpty()) return@boundedLookup null
            fuseWikiRanks(lexical.ids.mapNotNull(String::toLongOrNull), semantic).also { results.put(key, it) }
        } ?: return null
        val visible = anime.findVisibleAnimeNos(candidates.map(RankedWiki::animeNo)).toSet()
        val ranked = candidates.filter { it.animeNo in visible }
        val selected = ranked.drop(page * PAGE_SIZE).take(PAGE_SIZE)
        val items = if (selected.isEmpty()) emptyList() else {
            val byId = anime.findAllByAnimeNoIn(selected.map(RankedWiki::animeNo)).associateBy { it.animeNo }
            selected.mapNotNull { hit -> byId[hit.animeNo]?.let { AnimeItem(it, semanticExcerpt = hit.excerpt) } }
        }
        return WikiSemanticPage(items, PageRequest.of(page, PAGE_SIZE), ranked.size.toLong())
    }

    private fun boundedLookup(search: () -> List<RankedWiki>?): List<RankedWiki>? {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(900)
        val future = FutureTask<List<RankedWiki>?> { search() }
        try {
            executor.execute(future)
        } catch (_: RejectedExecutionException) {
            return null
        }
        return try {
            future.get((deadline - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS)
        } catch (_: TimeoutException) {
            if (executor.remove(future)) future.cancel(false)
            null
        } catch (_: InterruptedException) {
            if (executor.remove(future)) future.cancel(false)
            Thread.currentThread().interrupt()
            null
        } catch (e: ExecutionException) {
            val type = e.cause?.javaClass?.simpleName ?: "unknown"
            failures.get(type) {
                log.warn("Wiki semantic query failed type={}", type)
                true
            }
            null
        }
    }

    @PreDestroy
    fun close() {
        executor.shutdownNow()
    }

    private companion object {
        const val PAGE_SIZE = 30
    }
}

class WikiSemanticPage(content: List<AnimeItem>, pageable: PageRequest, total: Long) :
    PageImpl<AnimeItem>(content, pageable, total) {
    val searchMode: String = "semantic"
}

internal data class RankedWiki(val animeNo: Long, val excerpt: String?)

internal fun isNaturalLanguage(words: List<String>): Boolean =
    words.count { word -> word.any(Char::isLetter) } >= 2 && words.sumOf { word -> word.count(Char::isLetter) } >= 5

private const val MAX_SEMANTIC_HITS = 8
private const val MAX_SEMANTIC_SCORE_GAP = 0.006

internal fun shortlistSemanticHits(hits: List<SemanticWikiHit>): List<SemanticWikiHit> {
    val best = hits.maxOfOrNull(SemanticWikiHit::score) ?: return emptyList()
    return hits.filter { it.score >= best - MAX_SEMANTIC_SCORE_GAP }
        .sortedByDescending(SemanticWikiHit::score).distinctBy(SemanticWikiHit::animeNo).take(MAX_SEMANTIC_HITS)
}

internal fun fuseWikiRanks(lexical: List<Long>, vector: List<SemanticWikiHit>): List<RankedWiki> {
    val scores = linkedMapOf<Long, Double>()
    lexical.distinct().forEachIndexed { rank, animeNo -> scores[animeNo] = 1.0 / (61 + rank) }
    val hits = vector.distinctBy(SemanticWikiHit::animeNo)
    hits.forEachIndexed { rank, hit -> scores.merge(hit.animeNo, 1.0 / (61 + rank), Double::plus) }
    val excerpts = hits.associate { hit -> hit.animeNo to hit.text.trim().take(260).ifBlank { null } }
    return scores.keys.sortedByDescending { scores.getValue(it) }.map { RankedWiki(it, excerpts[it]) }
}
