package anissia.push

import anissia.notification.service.AnimeNotificationsDisabledEvent
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class NativePushOutbox(private val jdbc: JdbcTemplate, private val sender: NativePushSender) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun enqueue(eventKey: String, animeNo: Long) {
        if (!sender.enabled) return
        jdbc.update(
            """INSERT IGNORE INTO native_push_delivery
                (event_key, subscription_id, binding_id, state, attempts, next_attempt_at, created_at)
                SELECT ?, s.id, s.binding_id, 'pending', 0, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
                FROM native_push_subscription s JOIN anime_favorite n ON n.an = s.an
                WHERE n.anime_no = ? AND n.notify = true""", eventKey, animeNo,
        )
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    fun notificationsDisabled(event: AnimeNotificationsDisabledEvent) {
        if (!sender.enabled) return
        jdbc.update(
            """DELETE d FROM native_push_delivery d
                JOIN native_push_subscription s ON s.id = d.subscription_id
                JOIN caption_push_event e ON e.event_key = d.event_key
                WHERE s.an = ? AND e.anime_no = ? AND d.state = 'pending'""", event.an, event.animeNo,
        )
    }

    fun dueIds(): List<Long> = jdbc.query(
        """SELECT id FROM native_push_delivery WHERE state = 'pending' AND attempts < 6
            AND next_attempt_at <= CURRENT_TIMESTAMP(6) ORDER BY next_attempt_at, id LIMIT 20""",
        { rs, _ -> rs.getLong(1) },
    )

    fun claim(id: Long): ClaimedNativePushDelivery? {
        val claimToken = UUID.randomUUID().toString()
        if (jdbc.update(
                """UPDATE native_push_delivery SET claim_token = ?, attempts = attempts + 1,
                    next_attempt_at = DATE_ADD(CURRENT_TIMESTAMP(6), INTERVAL 2 MINUTE)
                    WHERE id = ? AND state = 'pending' AND attempts < 6 AND next_attempt_at <= CURRENT_TIMESTAMP(6)""",
                claimToken, id,
            ) == 0) return null
        return loadEligible(id, claimToken) ?: run {
            finish(id, claimToken, "cancelled")
            null
        }
    }

    fun loadEligible(id: Long, claimToken: String): ClaimedNativePushDelivery? = jdbc.query(
        """SELECT d.id, d.claim_token, d.attempts, d.binding_id, e.event_key, e.anime_no,
            e.episode, e.subject, e.translator_name, s.id AS subscription_id, s.token, s.token_hash, s.client_id
            FROM native_push_delivery d
            JOIN native_push_subscription s ON s.id = d.subscription_id AND s.binding_id = d.binding_id
            JOIN caption_push_event e ON e.event_key = d.event_key
            JOIN notification_inbox i ON i.event_key = e.event_key AND i.an = s.an AND i.read_at IS NULL
            JOIN anime_favorite n ON n.an = s.an AND n.anime_no = e.anime_no AND n.notify = true
            JOIN account a ON a.an = s.an
            JOIN anime_caption c ON c.anime_no = e.anime_no AND c.an = e.translator_an AND c.website <> ''
            JOIN anime work ON work.anime_no = e.anime_no AND work.deleted_at IS NULL
            WHERE d.id = ? AND d.claim_token = ? AND d.state = 'pending'
            AND e.created_at > DATE_SUB(CURRENT_TIMESTAMP(6), INTERVAL 1 DAY)
            AND CAST(c.episode AS DECIMAL(7, 2)) >= CAST(e.episode AS DECIMAL(7, 2))
            AND (a.ban_expire_dt IS NULL OR a.ban_expire_dt <= CURRENT_TIMESTAMP(6))""",
        { rs, _ -> ClaimedNativePushDelivery(
            rs.getLong("id"), rs.getString("claim_token"), rs.getInt("attempts"), rs.getString("event_key"),
            rs.getLong("anime_no"), rs.getString("episode"), rs.getString("subject"), rs.getString("translator_name"),
            rs.getLong("subscription_id"), rs.getString("token"), rs.getString("token_hash"),
            rs.getString("client_id"), rs.getString("binding_id"),
        ) }, id, claimToken,
    ).singleOrNull()

    fun finish(id: Long, claimToken: String, state: String) {
        jdbc.update(
            """UPDATE native_push_delivery SET state = ?, claim_token = NULL, finished_at = CURRENT_TIMESTAMP(6)
                WHERE id = ? AND claim_token = ? AND state = 'pending'""", state, id, claimToken,
        )
    }

    @Transactional
    fun removeExpiredSubscription(delivery: ClaimedNativePushDelivery) {
        val ids = jdbc.query(
            "SELECT id FROM native_push_subscription WHERE id = ? AND binding_id = ? AND token_hash = ? FOR UPDATE",
            { rs, _ -> rs.getLong(1) }, delivery.subscriptionId, delivery.bindingId, delivery.tokenHash,
        )
        for (id in ids) {
            jdbc.update("DELETE FROM native_push_delivery WHERE subscription_id = ?", id)
            jdbc.update("DELETE FROM native_push_subscription WHERE id = ?", id)
        }
        if (ids.isEmpty()) retry(delivery)
    }

    fun retry(delivery: ClaimedNativePushDelivery) {
        if (delivery.attempts >= 6) {
            finish(delivery.id, delivery.claimToken, "failed")
            return
        }
        jdbc.update(
            """UPDATE native_push_delivery SET claim_token = NULL,
                next_attempt_at = TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(6))
                WHERE id = ? AND claim_token = ? AND state = 'pending'""",
            retrySeconds(delivery.attempts), delivery.id, delivery.claimToken,
        )
    }

    fun cleanup() {
        jdbc.update(
            """UPDATE native_push_delivery SET state = 'failed', claim_token = NULL, finished_at = CURRENT_TIMESTAMP(6)
                WHERE state = 'pending' AND next_attempt_at <= CURRENT_TIMESTAMP(6)
                AND (attempts >= 6 OR created_at <= DATE_SUB(CURRENT_TIMESTAMP(6), INTERVAL 1 DAY))""",
        )
        jdbc.update(
            """DELETE FROM native_push_delivery WHERE state <> 'pending'
                AND finished_at < DATE_SUB(CURRENT_TIMESTAMP(6), INTERVAL 30 DAY) LIMIT 100""",
        )
    }

    companion object {
        internal fun retrySeconds(attempt: Int): Int = listOf(60, 120, 600, 3600, 21600)[attempt - 1]
    }
}

class ClaimedNativePushDelivery(
    val id: Long,
    val claimToken: String,
    val attempts: Int,
    val eventKey: String,
    val animeNo: Long,
    val episode: String,
    val subject: String,
    val translatorName: String,
    val subscriptionId: Long,
    val registrationToken: String,
    val tokenHash: String,
    val clientId: String,
    val bindingId: String,
)
