package anissia.search

import anissia.external.search.SearchClient
import anissia.support.Json
import anissia.support.logger
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Repository
import org.springframework.web.server.ResponseStatusException
import java.util.Locale

enum class SearchKind(val key: String, val table: String, val idColumn: String) {
    ANIME("anime", "anime", "anime_no"), BOARD("board", "board_topic", "topic_no"),
    TEMPLATE("template", "wiki_template", "template_no"), IMAGE("image", "wiki_image", "id");
    val alias: String get() = "anissia_search_$key"
}

data class ContentSearchResult(val ids: List<String>, val total: Long, val firstHitMatchesTitle: Boolean = false)

internal data class SearchTerms(val words: List<String>, val genres: List<String>, val translators: List<String>, val ended: Boolean)

internal fun searchTerms(kind: SearchKind, query: String): SearchTerms {
    val terms = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
    val genres = if (kind == SearchKind.ANIME) terms.filter { it.startsWith('#') && it.length > 1 }.map { it.drop(1) } else emptyList()
    val translators = if (kind == SearchKind.ANIME) terms.filter { it.startsWith('@') && it.length > 1 }.map { it.drop(1) } else emptyList()
    val ended = kind == SearchKind.ANIME && "/완결" in terms
    val words = if (kind == SearchKind.ANIME) terms.filterNot { it == "/완결" || it.length > 1 && (it.startsWith('#') || it.startsWith('@')) } else terms
    return SearchTerms(words, genres, translators, ended)
}

@Repository
class ContentSearchRepository(private val client: SearchClient) {
    private val log = logger<ContentSearchRepository>()

    internal val analyzer = SearchAnalyzer(client)

    fun search(kind: SearchKind, query: String, page: Int, size: Int, filters: Map<String, Any> = emptyMap()): ContentSearchResult {
        val result = execute(kind, kind.alias, query, page, size, filters, withDetails = false)
        return ContentSearchResult(result.hits.map { it.id }, result.total, result.firstHitMatchesTitle)
    }

    internal fun inspect(kind: SearchKind, target: String, query: String): SearchInspection {
        val filters = if (kind == SearchKind.TEMPLATE || kind == SearchKind.IMAGE) mapOf("status" to "READY") else emptyMap()
        val result = execute(kind, target, query, 0, 10, filters, withDetails = true)
        return SearchInspection(requireNotNull(result.analysis), result.hits, result.total)
    }

    private data class Result(
        val hits: List<DictionaryHit>, val total: Long, val analysis: DictionaryTokens?, val firstHitMatchesTitle: Boolean,
    )

    private fun execute(kind: SearchKind, target: String, query: String, page: Int, size: Int, filters: Map<String, Any>, withDetails: Boolean): Result {
        require(query.length <= 300 && page >= 0 && size in 1..100 && (page.toLong() + 1) * size <= 10_000) {
            "검색어는 300자 이내이며 최대 10,000번째 결과까지 조회할 수 있습니다."
        }
        val index = analyzer.resolve(target)
        val (originalWords, genres, translators, ended) = searchTerms(kind, query)
        val corrected = index.correct(originalWords.joinToString(" "))
        val words = if (corrected.isEmpty()) emptyList() else corrected.split(' ')
        val analyzed = if (withDetails || index.stopwords.isNotEmpty() && words.isNotEmpty()) analyzer.analyze(index, query, corrected) else null
        val constraints = filters.map { (key, value) -> if (value is Collection<*>) mapOf("terms" to mapOf(key to value)) else mapOf("term" to mapOf(key to value)) }.toMutableList()
        genres.forEach { constraints.add(mapOf("term" to mapOf("genres" to it))) }
        if (translators.isNotEmpty()) constraints.add(mapOf("terms" to mapOf("translators" to translators)))
        if (ended) constraints.add(mapOf("term" to mapOf("status" to "END")))
        val bool = mutableMapOf<String, Any>("filter" to constraints)
        if (words.isNotEmpty()) bool["must"] = listOf(textQuery(words, kind, analyzed?.partialWords ?: words))
        val sort = buildList<Map<String, Any>> {
            if (!ended || words.isNotEmpty()) add(mapOf("_score" to "desc"))
            if (kind == SearchKind.ANIME && words.isNotEmpty()) {
                add(mapOf("startDateSort" to mapOf("order" to "desc", "missing" to "_last", "unmapped_type" to "long")))
            } else if (ended) {
                add(mapOf("endDate" to "desc"))
            }
            add(mapOf("id" to "asc"))
        }
        val response = try {
            client.request("POST", "/${index.name}/_search", Json.write(mapOf(
                "_source" to if (withDetails) listOf("title", "originalTitle") else false, "track_total_hits" to true, "query" to mapOf("bool" to bool),
                "sort" to sort, "from" to page * size, "size" to size,
            )))
        } catch (e: java.io.IOException) {
            log.error("search connection failed type={}", kind.key)
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "검색엔진에 연결하지 못했습니다. 잠시 후 다시 시도해 주세요.", e)
        }
        if (response.status !in 200..299) {
            log.error("search failed type={} status={}", kind.key, response.status)
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "검색엔진을 사용할 수 없습니다. 잠시 후 다시 시도해 주세요.")
        }
        val result = Json.readTree(response.body)
        if (result.path("timed_out").asBoolean(false) || result.path("_shards").path("failed").asInt(0) > 0) {
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "검색을 완료하지 못했습니다. 다시 시도해 주세요.")
        }
        val hits = result.path("hits")
        val hitNodes = hits.path("hits").toList()
        val firstHitMatchesTitle = hitNodes.firstOrNull()?.path("matched_queries")?.toList().orEmpty()
            .any { it.asString("").startsWith(ANIME_TITLE_MATCH_PREFIX) }
        val found = Result(hitNodes.map {
            val id = it.path("_id").asString()
            val source = it.path("_source")
            DictionaryHit(id, source.path("title").asString("").ifBlank { source.path("originalTitle").asString(id) })
        }, hits.path("total").path("value").asLong(), analyzed?.analysis, firstHitMatchesTitle)
        log.info("search type={} query={} results={}", kind.key, Json.write(query), found.total)
        return found
    }

    private fun textQuery(words: List<String>, kind: SearchKind, partialWords: List<String>): Map<String, Any> {
        val text = words.joinToString(" ")
        fun combined(fields: List<String>) = mapOf("combined_fields" to mapOf("query" to text, "fields" to fields, "operator" to "and"))
        fun either(queries: List<Map<String, Any>>) = mapOf("bool" to mapOf("minimum_should_match" to 1, "should" to queries))
        val titles = listOf("title", "originalTitle")
        fun titleContains(literal: String): Map<String, Any> {
            val escaped = literal.replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?")
            return either(titles.map { mapOf("wildcard" to mapOf("$it.partial" to mapOf("value" to "*$escaped*"))) })
        }
        val literalText = partialWords.joinToString(" ")
        val prioritizeLiteral = kind == SearchKind.ANIME && partialWords.isNotEmpty()
        val partial = if (partialWords.isNotEmpty() && !(prioritizeLiteral && partialWords.size == 1))
            mapOf("bool" to mapOf("must" to partialWords.map(::titleContains))) else null
        val titleMatch = combined(listOf("title^8", "originalTitle^6"))
        val phrase = either(titles.map { mapOf("match_phrase" to mapOf(it to mapOf("query" to text))) })
        val analyzedMatch = combined(listOf("title^8", "originalTitle^6", "info^3", "body", "comments"))
        val all = if (partial != null) either(listOf(analyzedMatch, partial)) else analyzedMatch
        fun titleTier(filter: Map<String, Any>, weight: Int, name: String): Map<String, Any> {
            val namedFilter = if (kind == SearchKind.ANIME) mapOf(
                "bool" to mapOf("filter" to filter, "_name" to ANIME_TITLE_MATCH_PREFIX + name),
            ) else filter
            return mapOf("filter" to namedFilter, "weight" to weight)
        }
        val tiers = mutableListOf<Map<String, Any>>(
            titleTier(phrase, 400, "phrase"),
            titleTier(titleMatch, 300, "words"),
        )
        if (partialWords.isNotEmpty() && !prioritizeLiteral)
            tiers.add(mapOf("filter" to either(titles.map { mapOf("term" to mapOf("$it.partial" to literalText)) }), "weight" to 500))
        if (partial != null) tiers.add(titleTier(partial, 250, "parts"))
        if (kind == SearchKind.ANIME) tiers.add(mapOf("filter" to combined(listOf("title", "originalTitle", "info")), "weight" to 200))
        tiers.add(mapOf("filter" to mapOf("match_all" to emptyMap<String, Any>()), "weight" to 100))
        val relevance = mapOf("function_score" to mapOf(
            "query" to mapOf("script_score" to mapOf("query" to all, "script" to mapOf("source" to "_score / (1.0 + _score)"))),
            "functions" to tiers, "score_mode" to "max", "boost_mode" to "sum",
        ))
        if (!prioritizeLiteral) return relevance
        val literal = mapOf("constant_score" to mapOf(
            "filter" to titleContains(literalText), "boost" to 1000, "_name" to ANIME_TITLE_MATCH_PREFIX + "literal",
        ))
        return mapOf("dis_max" to mapOf("queries" to listOf(literal, relevance), "tie_breaker" to 0))
    }

    fun write(kind: SearchKind, id: String, document: Map<String, Any>?, target: String = kind.alias) {
        val response = if (document == null) client.request("DELETE", "/$target/_doc/$id")
            else client.request("PUT", "/$target/_doc/$id", Json.write(document))
        check(response.status in 200..299 || document == null && response.status == 404) { "Search write failed: ${kind.key}/$id status=${response.status}" }
    }

    fun writeBatch(kind: SearchKind, documents: Map<String, Map<String, Any>>, target: String) {
        val body = StringBuilder()
        var bytes = 0
        var count = 0
        fun flush() {
            if (count == 0) return
            val response = client.request("POST", "/$target/_bulk", body.toString())
            check(response.status in 200..299) { "Search bulk failed: ${kind.key} status=${response.status}" }
            val result = Json.readTree(response.body)
            val items = result.path("items")
            check(items.size() == count && !result.path("errors").asBoolean(true) && items.all {
                it.path("index").path("status").asInt() in 200..299
            }) { "Search bulk contained failed or missing documents: ${kind.key}" }
            body.setLength(0)
            bytes = 0
            count = 0
        }
        documents.forEach { (id, document) ->
            val entry = Json.write(mapOf("index" to mapOf("_id" to id))) + "\n" + Json.write(document) + "\n"
            val length = entry.toByteArray().size
            if (bytes + length > 8 * 1024 * 1024) flush()
            body.append(entry)
            bytes += length
            count++
        }
        flush()
    }

    companion object {
        private const val ANIME_TITLE_MATCH_PREFIX = "anime_title_"
        val MAPPING: String = requireNotNull(ContentSearchRepository::class.java.getResource("/elasticsearch/search-index.json")).readText()
    }
}
