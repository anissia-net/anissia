package anissia.search.semantic

import anissia.account.repository.AccountRepository
import anissia.activepanel.api.dto.ActivePanelCommandRequest
import anissia.activepanel.service.ActivePanelCommandService
import anissia.activepanel.service.ActivePanelLogService
import anissia.anime.service.AnimeCaptionService
import anissia.search.SearchIndexService
import anissia.security.Actor
import anissia.support.ApiResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify

class SemanticSearchResetTest {
    @ParameterizedTest
    @CsvSource("/검색엔진 전체갱신, false", "/검색엔진 초기화, true")
    fun `root search rebuild commands also request semantic rebuild`(command: String, forceEmbedding: Boolean) {
        val worker = mock(SemanticWikiWorker::class.java)
        val service = ActivePanelCommandService(
            mock(AccountRepository::class.java), mock(SearchIndexService::class.java),
            mock(AnimeCaptionService::class.java), mock(ActivePanelLogService::class.java), worker,
        )
        val actor = Actor(an = 1, roles = listOf("ROOT"))
        assertEquals(ApiResponse.OK, service.doCommand(ActivePanelCommandRequest(command), actor).code)
        verify(worker).requestRebuild(forceEmbedding)
    }
}
