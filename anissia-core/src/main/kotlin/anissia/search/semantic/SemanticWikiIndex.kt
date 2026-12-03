package anissia.search.semantic

import anissia.external.search.SearchClient
import anissia.support.Json
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Repository
import tools.jackson.databind.JsonNode

data class SemanticWikiHit(val animeNo: Long, val text: String, val score: Double)

internal data class SemanticWikiChunk(val text: String, val inputHash: String, val embedding: FloatArray)

internal data class SemanticWikiWrite(
    val task: SemanticWikiTask,
    val source: SemanticWikiSource?,
    val chunks: List<SemanticWikiChunk>,
)

@Repository
@ConditionalOnProperty(name = ["anissia.search.semantic.enabled"], havingValue = "true")
class SemanticWikiIndex internal constructor(
    private val client: SearchClient,
    private val queue: SemanticWikiQueue,
    embedding: WikiEmbedding,
    @Value("\${anissia.search.semantic.min-similarity:0.84}") private val minSimilarity: Double,
) {
    private val version = "${embedding.version}/wiki-v1"

    init {
        require(minSimilarity in -1.0..1.0) { "Semantic search minimum cosine similarity must be between -1 and 1" }
    }

    fun search(vector: FloatArray, genres: List<String>, translators: List<String>, ended: Boolean): List<SemanticWikiHit> {
        check(vector.size == dimensions && vector.all(Float::isFinite)) { "Invalid wiki query vector" }
        val filters = buildList {
            add(term("modelVersion", version))
            genres.forEach { add(term("genres", it)) }
            if (translators.isNotEmpty()) add(mapOf("terms" to mapOf("translators" to translators)))
            if (ended) add(term("status", "END"))
        }
        val body = mapOf(
            "size" to lookupSize, "track_total_hits" to false, "timeout" to "400ms",
            "_source" to listOf("generation"),
            "knn" to mapOf(
                "field" to "chunks.embedding", "query_vector" to vector, "k" to lookupSize, "num_candidates" to 200,
                "similarity" to minSimilarity, "filter" to filters,
                "inner_hits" to mapOf("name" to "passage", "size" to 1, "_source" to listOf("chunks.text")),
            ),
        )
        val found = checked("POST", "/$readAlias/_search", Json.write(body))
        check(!found.path("timed_out").asBoolean(false) && found.path("_shards").path("failed").asInt() == 0) {
            "Semantic wiki search timed out or partially failed"
        }
        val candidates = found.path("hits").path("hits").toList().map { hit ->
            val id = hit.path("_id").asString().toLong()
            val snippet = hit.path("inner_hits").path("passage").path("hits").path("hits").path(0)
                .path("_source").path("text").asString("")
            hit.path("_source").path("generation").asLong() to SemanticWikiHit(id, snippet, hit.path("_score").asDouble())
        }
        val activeGenerations = queue.activeGenerations(candidates.map { it.second.animeNo }, genres, translators, ended)
        return candidates.mapNotNull { (generation, hit) -> hit.takeIf { activeGenerations[it.animeNo] == generation } }
    }

    internal fun ensureWritableIndex(bootstrap: Boolean, rebuild: Boolean): Boolean {
        val indexStatus = client.request("HEAD", "/$writeIndex").status
        if (indexStatus == 404) {
            if (!bootstrap && !rebuild) return false
            check(rebuild || !queue.isEnqueued(writeIndex)) { "Previously initialized semantic wiki index is missing" }
            val definition = mapOf(
                "settings" to mapOf(
                    "number_of_shards" to 1, "number_of_replicas" to 0,
                    "index.mapping.exclude_source_vectors" to false,
                    "analysis" to mapOf("normalizer" to mapOf("folded" to mapOf("type" to "custom", "filter" to listOf("lowercase")))),
                ),
                "mappings" to mapOf(
                    "dynamic" to "strict", "_meta" to mapOf("wikiSemanticVersion" to version),
                    "properties" to mapOf(
                        "animeNo" to mapOf("type" to "long"), "generation" to mapOf("type" to "long"),
                        "wikiRevision" to mapOf("type" to "long"), "modelVersion" to keyword,
                        "title" to keyword, "originalTitle" to keyword, "status" to keyword,
                        "genres" to mapOf("type" to "keyword", "normalizer" to "folded"), "translators" to keyword,
                        "chunks" to mapOf("type" to "nested", "properties" to mapOf(
                            "inputHash" to keyword, "text" to mapOf("type" to "text", "index" to false),
                            "embedding" to mapOf(
                                "type" to "dense_vector", "dims" to dimensions, "element_type" to "float",
                                "similarity" to "cosine", "index_options" to mapOf("type" to "int8_hnsw"),
                            ),
                        )),
                    ),
                ),
            )
            check(checked("PUT", "/$writeIndex", Json.write(definition)).path("acknowledged").asBoolean()) {
                "Semantic wiki index creation was not acknowledged"
            }
        } else {
            check(indexStatus == 200) { "Cannot inspect semantic wiki index (HTTP $indexStatus)" }
        }
        val mapping = checked("GET", "/$writeIndex/_mapping").path(writeIndex).path("mappings")
        check(mapping.path("_meta").path("wikiSemanticVersion").asString("") == version) {
            "Semantic wiki index uses a different model or text version. Build a separate version of the index."
        }
        ensureAlias(writeAlias)
        return true
    }

    internal fun publishRebuiltIndex(works: Int) {
        checked("POST", "/$writeIndex/_refresh")
        val indexed = checked("GET", "/$writeIndex/_count").path("count").asInt(-1)
        check(indexed == works) { "Expected $works semantic works after rebuild, found $indexed" }
        ensureAlias(readAlias)
    }

    private fun ensureAlias(name: String) {
        val response = client.request("GET", "/_alias/$name")
        if (response.status == 200) {
            check(Json.readTree(response.body).propertyNames().toList() == listOf(writeIndex)) { "Unexpected semantic alias target for $name" }
            return
        }
        check(response.status == 404) { "Cannot inspect semantic alias $name (HTTP ${response.status})" }
        val result = checked("POST", "/_aliases", Json.write(mapOf("actions" to listOf(
            mapOf("add" to mapOf("index" to writeIndex, "alias" to name)),
        ))))
        check(result.path("acknowledged").asBoolean() && !result.path("errors").asBoolean(false)) {
            "Semantic alias $name was not acknowledged"
        }
    }

    internal fun previousEmbeddings(animeNo: Long): Map<String, FloatArray> {
        val response = client.request("GET", "/$writeIndex/_doc/$animeNo?_source_includes=modelVersion,chunks.inputHash,chunks.embedding")
        if (response.status == 404) return emptyMap()
        check(response.status == 200) { "Cannot load previous wiki embeddings (HTTP ${response.status})" }
        val source = Json.readTree(response.body).path("_source")
        if (source.path("modelVersion").asString("") != version) return emptyMap()
        return source.path("chunks").toList().mapNotNull { chunk ->
            val vector = chunk.path("embedding").toList().map { it.asDouble().toFloat() }.toFloatArray()
            if (vector.size != dimensions || vector.any { !it.isFinite() }) null
            else chunk.path("inputHash").asString() to vector
        }.toMap()
    }

    internal fun write(batch: List<SemanticWikiWrite>): List<Boolean> {
        if (batch.isEmpty()) return emptyList()
        val body = buildString {
            batch.forEach { work ->
                val source = work.source
                val op = if (source == null || work.chunks.isEmpty()) "delete" else "index"
                appendLine(Json.write(mapOf(op to mapOf("_id" to work.task.animeNo.toString()))))
                if (op == "index" && source != null) {
                    appendLine(Json.write(mapOf(
                        "animeNo" to work.task.animeNo, "generation" to work.task.revision, "wikiRevision" to source.wikiRevision,
                        "title" to source.title, "originalTitle" to source.originalTitle, "status" to source.status,
                        "genres" to source.genres, "translators" to source.translators,
                        "modelVersion" to version, "chunks" to work.chunks,
                    )))
                }
            }
        }
        val response = checked("POST", "/$writeAlias/_bulk?refresh=wait_for&require_alias=true", body)
        val items = response.path("items").toList()
        check(items.size == batch.size) { "Semantic wiki bulk response did not include each write" }
        check(items.none { item -> item.properties().any { (_, result) ->
            result.path("error").path("type").asString("") == "index_not_found_exception"
        } }) { "Semantic wiki write alias or concrete index is missing" }
        return items.map { item ->
            val deleted = item.path("delete")
            item.path("index").path("status").asInt() in 200..299 || deleted.path("status").asInt() in 200..299 ||
                (deleted.path("status").asInt() == 404 && deleted.path("result").asString("") == "not_found")
        }
    }

    private fun checked(method: String, path: String, body: String? = null): JsonNode {
        val response = client.request(method, path, body)
        check(response.status in 200..299) { "Semantic wiki $method $path failed (HTTP ${response.status})" }
        return Json.readTree(response.body)
    }

    private fun term(field: String, value: String) = mapOf("term" to mapOf(field to value))

    companion object {
        internal const val writeIndex = "anissia_wiki_semantic_v1"
        internal const val readAlias = "anissia_wiki_semantic"
        private const val writeAlias = "anissia_wiki_semantic_write"
        private const val dimensions = WikiEmbedding.DIMENSIONS
        private const val lookupSize = 16
        private val keyword = mapOf("type" to "keyword")
    }
}
