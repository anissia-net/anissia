package anissia.search.semantic

import anissia.external.search.SearchClient
import anissia.external.search.SearchResponse
import anissia.support.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class SemanticWikiIndexTest {
    @Test
    fun `nested kNN reads the text of the selected passage`() {
        val client = object : SearchClient {
            override fun request(method: String, endpoint: String, body: String?): SearchResponse {
                assertEquals("/anissia_wiki_semantic/_search", endpoint)
                val knn = Json.readTree(requireNotNull(body)).path("knn")
                val source = knn.path("inner_hits").path("_source")
                assertEquals("chunks.text", source.path(0).asString())
                assertEquals(0.84, knn.path("similarity").asDouble())
                return SearchResponse(200, """{"hits":{"hits":[{"_id":"42","_score":0.91,"_source":{"generation":7},"inner_hits":{"passage":{"hits":{"hits":[{"_source":{"text":"일치한 위키 문장"}}]}}}}]}}""")
            }
        }
        val queue = mock(SemanticWikiQueue::class.java)
        `when`(queue.activeGenerations(listOf(42L), emptyList(), emptyList(), false)).thenReturn(mapOf(42L to 7L))
        val index = SemanticWikiIndex(client, queue, mock(WikiEmbedding::class.java), 0.84)
        assertEquals(listOf(SemanticWikiHit(42, "일치한 위키 문장", 0.91)), index.search(FloatArray(384) { 0.1f }, emptyList(), emptyList(), false))
    }
}
