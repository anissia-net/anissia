package anissia.counter

import anissia.anime.repository.jooq.AnimeQueryRepository
import anissia.board.repository.jooq.BoardQueryRepository
import anissia.support.logger
import org.springframework.stereotype.Component

@Component
class DerivedCounterReconciler(
    private val boardQueryRepository: BoardQueryRepository,
    private val animeQueryRepository: AnimeQueryRepository,
) {
    private val log = logger<DerivedCounterReconciler>()

    fun reconcileAll() {
        reconcile(
            target = "board_topic.post_count",
            countMismatch = boardQueryRepository::countPostCountMismatch,
            updateAll = boardQueryRepository::updatePostCountAll,
        )
        reconcile(
            target = "anime.caption_count",
            countMismatch = animeQueryRepository::countCaptionCountMismatch,
            updateAll = animeQueryRepository::updateCaptionCountAll,
        )
    }

    private fun reconcile(target: String, countMismatch: () -> Int, updateAll: () -> Int) {
        val mismatched = countMismatch()
        if (mismatched == 0) {
            log.info("{} 재조정: 불일치 없음", target)
            return
        }

        updateAll()
        log.warn(
            "{} 재조정: {}건이 실제 행 수와 달라 다시 집계했습니다. 갱신을 누락한 쓰기 경로가 있는지 확인이 필요합니다.",
            target,
            mismatched,
        )
    }
}
