package anissia.push

import anissia.support.logger
import jakarta.annotation.PostConstruct
import jakarta.annotation.PreDestroy
import org.springframework.stereotype.Component
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

@Component
class NativePushDispatcher(private val outbox: NativePushOutbox, private val sender: NativePushSender) {
    private val log = logger<NativePushDispatcher>()
    private var executor: ScheduledExecutorService? = null

    @PostConstruct
    fun start() {
        if (!sender.enabled) return
        executor = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "native-caption-push-dispatcher").apply { isDaemon = true }
        }.also { it.scheduleWithFixedDelay(::dispatch, 10, 15, TimeUnit.SECONDS) }
    }

    @PreDestroy
    fun stop() { executor?.shutdownNow() }

    internal fun dispatch() {
        try {
            outbox.cleanup()
            for (id in outbox.dueIds()) {
                if (Thread.currentThread().isInterrupted) return
                val claimed = outbox.claim(id) ?: continue
                val delivery = outbox.loadEligible(id, claimed.claimToken)
                if (delivery == null) {
                    outbox.finish(id, claimed.claimToken, "cancelled")
                    continue
                }
                try {
                    when (sender.send(delivery)) {
                        NativePushResult.SENT -> outbox.finish(id, delivery.claimToken, "sent")
                        NativePushResult.UNREGISTERED -> outbox.removeExpiredSubscription(delivery)
                        NativePushResult.RETRY -> outbox.retry(delivery)
                        NativePushResult.FAILED -> {
                            outbox.finish(id, delivery.claimToken, "failed")
                            log.warn("앱 푸시 발송 거절: delivery={}", id)
                        }
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                } catch (_: Exception) {
                    outbox.retry(delivery)
                    log.warn("앱 푸시 발송 실패: delivery={} (재시도 대상)", id)
                }
            }
        } catch (_: Exception) {
            log.warn("앱 푸시 대기열 처리에 실패했습니다. 다음 실행에서 재시도합니다.")
        }
    }
}
