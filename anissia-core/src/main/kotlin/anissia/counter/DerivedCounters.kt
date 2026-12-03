package anissia.counter

import anissia.anime.repository.jooq.AnimeQueryRepository
import anissia.board.repository.jooq.BoardQueryRepository
import jakarta.persistence.EntityManagerFactory
import org.springframework.orm.jpa.EntityManagerFactoryUtils
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

@Component
class DerivedCounters(
    private val entityManagerFactory: EntityManagerFactory,
    private val boardQueryRepository: BoardQueryRepository,
    private val animeQueryRepository: AnimeQueryRepository,
) {
    fun markTopic(topicNo: Long) {
        pending().topicNos += topicNo
    }

    fun markTopics(topicNos: Collection<Long>) {
        pending().topicNos += topicNos
    }

    fun markAnime(animeNo: Long) {
        pending().animeNos += animeNo
    }

    fun markAnimes(animeNos: Collection<Long>) {
        pending().animeNos += animeNos
    }

    private fun pending(): Pending {
        check(TransactionSynchronizationManager.isSynchronizationActive()) {
            "DerivedCounters 는 트랜잭션 안에서만 호출할 수 있습니다."
        }
        return TransactionSynchronizationManager.getSynchronizations()
            .filterIsInstance<Pending>()
            .firstOrNull()
            ?: Pending().also(TransactionSynchronizationManager::registerSynchronization)
    }

    private inner class Pending : TransactionSynchronization {
        val topicNos = mutableSetOf<Long>()
        val animeNos = mutableSetOf<Long>()

        override fun beforeCommit(readOnly: Boolean) {
            if (readOnly) {
                return
            }
            EntityManagerFactoryUtils.getTransactionalEntityManager(entityManagerFactory)?.flush()
            boardQueryRepository.updatePostCount(topicNos)
            animeQueryRepository.updateCaptionCount(animeNos)
        }
    }
}
