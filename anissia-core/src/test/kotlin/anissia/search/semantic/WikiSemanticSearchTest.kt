package anissia.search.semantic

import anissia.anime.api.dto.AnimeItem
import anissia.anime.domain.Anime
import anissia.anime.repository.AnimeRepository
import anissia.external.search.SearchClient
import anissia.search.ContentSearchRepository
import anissia.search.ContentSearchResult
import anissia.search.SearchKind
import anissia.support.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.data.domain.PageRequest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport

class WikiSemanticSearchTest {
    @Test
    fun `natural phrases qualify while short titles and numbers keep keyword search`() {
        assertTrue(isNaturalLanguage(listOf("시간을", "되돌리는", "주인공")))
        assertFalse(isNaturalLanguage(listOf("나루토")))
        assertFalse(isNaturalLanguage(listOf("2026", "4")))
        assertFalse(isNaturalLanguage(listOf("원", "피스")))
    }

    @Test
    fun `a work shared by both rankings moves up when the query has no title match`() {
        val vector = listOf(SemanticWikiHit(3, "의미로 일치", .9), SemanticWikiHit(2, "양쪽에서 일치", .87))
        val ranked = fuseWikiRanks(listOf(2, 4, 1), vector)
        assertEquals(listOf(2L, 3L, 4L, 1L), ranked.map { it.animeNo })
        assertEquals("양쪽에서 일치", ranked[0].excerpt)
    }

    @Test
    fun `an isolated strong match excludes weak matches while flat results are capped`() {
        val parasite = SemanticWikiHit(1, "오른손에 기생", .9475)
        val weak = SemanticWikiHit(2, "다른 작품", .93365)
        assertEquals(listOf(parasite), shortlistSemanticHits(listOf(weak, parasite)))
        val tied = (1L..12L).map { SemanticWikiHit(it, "유사한 문단", .94 - it * .0001) }
        assertEquals((1L..8L).toList(), shortlistSemanticHits(tied.reversed()).map { it.animeNo })
    }

    @Test
    fun `title matches leave ordering and pagination to keyword search and skip inference`() {
        val query = "진격의 거인"
        val embeddings = mock(WikiEmbedding::class.java)
        val index = mock(SemanticWikiIndex::class.java)
        val keywords = mock(ContentSearchRepository::class.java)
        `when`(keywords.search(SearchKind.ANIME, query, 0, 50))
            .thenReturn(ContentSearchResult(listOf("42", "1"), 65, firstHitMatchesTitle = true))
        val client = mock(SearchClient::class.java)
        `when`(client.existsIndex(SemanticWikiIndex.readAlias)).thenReturn(true)
        val search = WikiSemanticSearch(embeddings, index, keywords, mock(AnimeRepository::class.java), client)
        try {
            assertNull(search.search(query, 0))
            assertNull(search.search(query, 1))
            verifyNoInteractions(embeddings, index)
        } finally {
            search.close()
        }
    }

    @Test
    fun `semantic page preserves content and pageable fields with mode metadata`() {
        val item = AnimeItem(animeNo = 1, semanticExcerpt = "위키 본문")
        val result = Json.readTree(Json.write(WikiSemanticPage(listOf(item), PageRequest.of(0, 30), 1)))
        assertEquals("semantic", result.path("searchMode").asString())
        assertEquals("위키 본문", result.path("content").path(0).path("semanticExcerpt").asString())
        assertEquals(0, result.path("number").asInt(-1))
        assertEquals(1, result.path("totalElements").asInt())
        assertFalse(Json.readTree(Json.write(AnimeItem())).has("semanticExcerpt"))
    }

    @Test
    fun `concurrent searches wait for the worker and reuse a completed matching lookup`() {
        val firstQuery = "늑대의 귀를 가진 여인과 여행하는 행상인"
        val secondQuery = "섬에서 아이들을 만나는 서예가"
        val enteredWorker = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val firstVector = floatArrayOf(1f)
        val secondVector = floatArrayOf(2f)
        val embeddings = mock(WikiEmbedding::class.java)
        `when`(embeddings.query(firstQuery)).thenAnswer {
            enteredWorker.countDown()
            check(releaseWorker.await(3, TimeUnit.SECONDS))
            firstVector
        }
        `when`(embeddings.query(secondQuery)).thenReturn(secondVector)
        val index = mock(SemanticWikiIndex::class.java)
        `when`(index.search(firstVector, emptyList(), emptyList(), false))
            .thenReturn(listOf(SemanticWikiHit(1L, "첫 번째 작품", .9)))
        `when`(index.search(secondVector, emptyList(), emptyList(), false))
            .thenReturn(listOf(SemanticWikiHit(2L, "두 번째 작품", .9)))
        val keywords = mock(ContentSearchRepository::class.java)
        for (query in listOf(firstQuery, secondQuery)) {
            `when`(keywords.search(SearchKind.ANIME, query, 0, 50)).thenReturn(ContentSearchResult(emptyList(), 0))
        }
        val anime = mock(AnimeRepository::class.java)
        for (id in listOf(1L, 2L)) {
            `when`(anime.findVisibleAnimeNos(listOf(id))).thenReturn(listOf(id))
            `when`(anime.findAllByAnimeNoIn(listOf(id))).thenReturn(listOf(Anime(animeNo = id)))
        }
        val client = mock(SearchClient::class.java)
        `when`(client.existsIndex(SemanticWikiIndex.readAlias)).thenReturn(true)
        val search = WikiSemanticSearch(embeddings, index, keywords, anime, client)
        try {
            val first = FutureTask { search.search(firstQuery, 0) }
            Thread.ofPlatform().daemon().start(first)
            assertTrue(enteredWorker.await(3, TimeUnit.SECONDS))

            val second = FutureTask { search.search(secondQuery, 0) }
            val matching = FutureTask { search.search(firstQuery, 0) }
            val callers = listOf(second, matching).map { Thread.ofPlatform().daemon().start(it) }
            val waitDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(700)
            while (callers.any { it.state == Thread.State.NEW || it.state == Thread.State.RUNNABLE } &&
                System.nanoTime() < waitDeadline) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1))
            }
            assertTrue(callers.all { it.state == Thread.State.TIMED_WAITING }, "Both requests should wait for the busy worker")

            releaseWorker.countDown()
            assertEquals(1L, first.get(3, TimeUnit.SECONDS)?.content?.single()?.animeNo)
            assertEquals(2L, second.get(3, TimeUnit.SECONDS)?.content?.single()?.animeNo)
            assertEquals(1L, matching.get(3, TimeUnit.SECONDS)?.content?.single()?.animeNo)
            verify(embeddings).query(firstQuery)
            verify(embeddings).query(secondQuery)
        } finally {
            releaseWorker.countDown()
            search.close()
        }
    }
}
