package anissia.search.semantic

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import kotlin.math.sqrt

@EnabledIfEnvironmentVariable(named = "ANISSIA_EMBEDDING_TEST_DIR", matches = ".+")
class WikiEmbeddingTest {
    @Test
    fun `local Korean E5 vectors are normalized and reflect topic similarity`() {
        WikiEmbedding(System.getenv("ANISSIA_EMBEDDING_TEST_DIR"), 2).use { model ->
            val query = model.query("무중력 상태로 우주를 떠도는 승무원")
            val (related, unrelated) = model.passages(listOf(
                "우주선 사고로 궤도에 갇힌 비행사들이 지구로 돌아갈 방법을 찾는다.",
                "어린 조리사가 시골 식당에서 지역 재료로 요리하며 이웃과 친해진다.",
            ))

            for (vector in listOf(query, related, unrelated)) {
                assertEquals(384, vector.size)
                assertEquals(1.0, sqrt(vector.sumOf { it.toDouble() * it }), 1e-5)
            }
            assertTrue(dot(query, related) > dot(query, unrelated) + 0.03)

            val longText = "태양계의 위성에서 사람을 구조하는 이야기. ".repeat(100)
            assertTrue(model.tokenCount("passage: $longText") > 512)
            assertEquals(384, model.passages(listOf(longText)).single().size)
        }
    }

    private fun dot(left: FloatArray, right: FloatArray): Double =
        left.indices.sumOf { left[it].toDouble() * right[it] }
}
