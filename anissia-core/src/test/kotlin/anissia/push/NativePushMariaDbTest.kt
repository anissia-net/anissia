package anissia.push

import anissia.notification.service.AnimeNotificationsDisabledEvent
import anissia.notification.service.NotificationInboxService
import anissia.security.Actor
import anissia.support.FailException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.DefaultTransactionDefinition
import java.util.UUID

@EnabledIfEnvironmentVariable(named = "ANISSIA_TEST_DB_URL", matches = "jdbc:mariadb://127\\.0\\.0\\.1:[0-9]+/anissia_native_push_test_[a-zA-Z0-9_]+")
class NativePushMariaDbTest {
    private lateinit var jdbc: JdbcTemplate
    private lateinit var transactions: DataSourceTransactionManager
    private lateinit var transaction: TransactionStatus
    private lateinit var subscriptions: NativePushSubscriptionService
    private lateinit var outbox: NativePushOutbox
    private lateinit var captions: CaptionPushOutbox
    private var account = 0L
    private var otherAccount = 0L
    private var anime = 0L
    private val client = UUID.randomUUID().toString()
    private val token = "native-test-token-${UUID.randomUUID()}"
    private val request get() = NativePushSubscribeRequest(token, client)

    @BeforeEach
    fun begin() {
        val source = DriverManagerDataSource(System.getenv("ANISSIA_TEST_DB_URL"),
            requireNotNull(System.getenv("ANISSIA_TEST_DB_USER")), requireNotNull(System.getenv("ANISSIA_TEST_DB_PASSWORD")))
        jdbc = JdbcTemplate(source)
        transactions = DataSourceTransactionManager(source)
        transaction = transactions.getTransaction(DefaultTransactionDefinition())
        val sender = mock(NativePushSender::class.java)
        `when`(sender.enabled).thenReturn(true)
        subscriptions = NativePushSubscriptionService(jdbc, sender)
        outbox = NativePushOutbox(jdbc, sender)
        captions = CaptionPushOutbox(jdbc, mock(PushSender::class.java), outbox)
        account = createAccount()
        otherAccount = createAccount()
        jdbc.update("""INSERT INTO anime (status, week, time, subject, original_subject, autocorrect, genres,
            start_date, end_date, website, x, note, caption_count, upd_dt)
            VALUES ('ON', '8', '', 'native push test', '', '', '', '', '', '', '', '', 1, CURRENT_TIMESTAMP)""")
        anime = scalar("SELECT LAST_INSERT_ID()")
        jdbc.update("INSERT INTO anime_caption (anime_no, an, episode, upd_dt, website) VALUES (?, ?, '0', CURRENT_TIMESTAMP, '')", anime, account)
        jdbc.update("INSERT INTO anime_favorite (an, anime_no, notify) VALUES (?, ?, true), (?, ?, true)", account, anime, otherAccount, anime)
    }

    @AfterEach
    fun rollback() { if (::transaction.isInitialized) transactions.rollback(transaction) }

    private fun createAccount(): Long {
        val unique = UUID.randomUUID().toString()
        jdbc.update("""INSERT INTO account (email, password, name, reg_dt, last_login_dt)
            VALUES (?, 'not-a-password', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)""", "$unique@native.invalid", "native-${unique.take(8)}")
        return scalar("SELECT LAST_INSERT_ID()")
    }

    private fun scalar(sql: String, vararg args: Any): Long = requireNotNull(jdbc.queryForObject(sql, Long::class.java, *args))
    private fun state(id: Long): String? = jdbc.queryForObject("SELECT state FROM native_push_delivery WHERE id = ?", String::class.java, id)
    private fun publish(episode: Int): Long {
        jdbc.update("UPDATE anime_caption SET episode = ?, website = 'https://caption.invalid/test' WHERE anime_no = ? AND an = ?", "$episode", anime, account)
        captions.captionUpdated(anime, account, "작품", "제작자", "${episode - 1}", "https://caption.invalid/old", "$episode", "https://caption.invalid/test")
        return scalar("SELECT id FROM native_push_delivery WHERE event_key = ?", PushValidation.hash("$anime:$account:$episode"))
    }

    @Test
    fun `publication is deduplicated and token refresh preserves binding and pending delivery`() {
        val first = subscriptions.subscribe(request, Actor(an = account))
        val id = publish(1)
        captions.captionUpdated(anime, account, "작품", "제작자", "0", "", "01.00", "https://caption.invalid/test")
        assertEquals(1, scalar("SELECT COUNT(*) FROM native_push_delivery"))
        assertEquals(2, scalar("SELECT COUNT(*) FROM notification_inbox"))
        val replacement = NativePushSubscribeRequest("refreshed-$token", client)
        assertEquals(first.bindingId, subscriptions.subscribe(replacement, Actor(an = account)).bindingId)
        val delivery = requireNotNull(outbox.claim(id))
        assertEquals(replacement.token, delivery.registrationToken)
        assertEquals(first.bindingId, delivery.bindingId)
        assertNull(outbox.claim(id))
    }

    @Test
    fun `account switch rotates binding cancels old deliveries and ignores delayed logout and token errors`() {
        val old = subscriptions.subscribe(request, Actor(an = account))
        val pending = requireNotNull(outbox.claim(publish(1)))
        val newClient = UUID.randomUUID().toString()
        val newRequest = NativePushSubscribeRequest(token, newClient)
        val current = subscriptions.subscribe(newRequest, Actor(an = otherAccount))
        assertNotEquals(old.bindingId, current.bindingId)
        assertThrows<FailException> {
            subscriptions.refreshToken(NativePushTokenRequest(token, client, old.bindingId!!, old.refreshSecret!!))
        }
        assertEquals(0, scalar("SELECT COUNT(*) FROM native_push_delivery"))
        assertFalse(subscriptions.status(request, Actor(an = account)).subscribed)
        assertFalse(subscriptions.status(newRequest, Actor(an = account)).subscribed)
        subscriptions.unsubscribe(NativePushUnsubscribeRequest(token, client, old.bindingId!!), Actor(an = account))
        outbox.removeExpiredSubscription(pending)
        assertEquals(NativePushStatusItem(true, current.bindingId, refreshSecretVersion = current.refreshSecretVersion), subscriptions.status(newRequest, Actor(an = otherAccount)))
        val next = requireNotNull(outbox.claim(publish(2)))
        assertEquals(newClient, next.clientId)
        assertEquals(current.bindingId, next.bindingId)
    }

    @Test
    fun `read and disabled notifications are not delivered and expired events are cancelled`() {
        subscriptions.subscribe(request, Actor(an = account))
        val readId = publish(1)
        NotificationInboxService(jdbc).markAllRead(Actor(an = account))
        assertNull(outbox.claim(readId))
        assertEquals("cancelled", state(readId))
        val disabledId = publish(2)
        val claimed = requireNotNull(outbox.claim(disabledId))
        jdbc.update("UPDATE anime_favorite SET notify = false WHERE an = ? AND anime_no = ?", account, anime)
        outbox.notificationsDisabled(AnimeNotificationsDisabledEvent(account, anime))
        assertNull(outbox.loadEligible(claimed.id, claimed.claimToken))
        jdbc.update("UPDATE anime_favorite SET notify = true WHERE an = ? AND anime_no = ?", account, anime)
        val expiredId = publish(3)
        jdbc.update("UPDATE caption_push_event SET created_at = DATE_SUB(CURRENT_TIMESTAMP(6), INTERVAL 2 DAY) WHERE event_key = ?", PushValidation.hash("$anime:$account:3"))
        assertNull(outbox.claim(expiredId))
        assertEquals("cancelled", state(expiredId))
    }

    @Test
    fun `retry respects delay and maximum attempts while old token failure preserves replacement`() {
        val binding = subscriptions.subscribe(request, Actor(an = account))
        assertEquals(PushValidation.hash(binding.refreshSecret!!), binding.refreshSecretVersion)
        val id = publish(1)
        val first = requireNotNull(outbox.claim(id))
        outbox.retry(first)
        assertNull(outbox.claim(id))
        assertTrue(scalar("SELECT TIMESTAMPDIFF(SECOND, CURRENT_TIMESTAMP(6), next_attempt_at) FROM native_push_delivery WHERE id = ?", id) in 58..60)
        val replacement = NativePushSubscribeRequest("new-$token", client)
        subscriptions.subscribe(replacement, Actor(an = account))
        outbox.removeExpiredSubscription(first)
        assertEquals(binding.bindingId, subscriptions.status(replacement, Actor(an = account)).bindingId)
        jdbc.update("UPDATE native_push_delivery SET attempts = 5, next_attempt_at = CURRENT_TIMESTAMP(6) WHERE id = ?", id)
        outbox.retry(requireNotNull(outbox.claim(id)))
        assertEquals("failed", state(id))
    }

    @Test
    fun `account and event deletion clean native subscriptions and deliveries`() {
        subscriptions.subscribe(request, Actor(an = otherAccount))
        publish(1)
        assertEquals(1, scalar("SELECT COUNT(*) FROM native_push_delivery"))
        jdbc.update("DELETE FROM caption_push_event WHERE anime_no = ?", anime)
        assertEquals(0, scalar("SELECT COUNT(*) FROM native_push_delivery"))
        publish(2)
        jdbc.update("DELETE FROM account WHERE an = ?", otherAccount)
        assertEquals(0, scalar("SELECT COUNT(*) FROM native_push_delivery"))
        assertEquals(0, scalar("SELECT COUNT(*) FROM native_push_subscription"))
    }

    @Test
    fun `background token rotation requires current secret and cannot transfer another binding`() {
        val binding = subscriptions.subscribe(request, Actor(an = account))
        val nextToken = "rotated-$token"
        val refresh = NativePushTokenRequest(nextToken, client, binding.bindingId!!, binding.refreshSecret!!)
        assertEquals(NativePushStatusItem(true, binding.bindingId, refreshSecretVersion = binding.refreshSecretVersion), subscriptions.refreshToken(refresh))
        assertFalse(subscriptions.status(request, Actor(an = account)).subscribed)
        val nextRequest = NativePushSubscribeRequest(nextToken, client)
        assertTrue(subscriptions.status(nextRequest, Actor(an = account)).subscribed)
        assertNull(subscriptions.status(nextRequest, Actor(an = account)).refreshSecret)
        assertThrows<FailException> {
            subscriptions.refreshToken(NativePushTokenRequest(token, client, binding.bindingId, "x".repeat(43)))
        }
        val renewed = subscriptions.subscribe(nextRequest, Actor(an = account))
        assertNotEquals(binding.refreshSecret, renewed.refreshSecret)
        assertNotEquals(binding.refreshSecretVersion, renewed.refreshSecretVersion)
        assertEquals(renewed.refreshSecretVersion, subscriptions.status(nextRequest, Actor(an = account)).refreshSecretVersion)
        assertThrows<FailException> { subscriptions.refreshToken(refresh) }
        val otherClient = UUID.randomUUID().toString()
        subscriptions.subscribe(NativePushSubscribeRequest(token, otherClient), Actor(an = otherAccount))
        assertThrows<FailException> {
            subscriptions.refreshToken(NativePushTokenRequest(token, client, renewed.bindingId!!, renewed.refreshSecret!!))
        }
        assertTrue(subscriptions.status(nextRequest, Actor(an = account)).subscribed)
        jdbc.update("UPDATE account SET ban_expire_dt = DATE_ADD(CURRENT_TIMESTAMP, INTERVAL 1 DAY) WHERE an = ?", account)
        assertThrows<FailException> {
            subscriptions.refreshToken(NativePushTokenRequest(nextToken, client, renewed.bindingId!!, renewed.refreshSecret!!))
        }
        jdbc.update("UPDATE account SET ban_expire_dt = NULL WHERE an = ?", account)
        subscriptions.unsubscribe(NativePushUnsubscribeRequest("pending-rotation-$nextToken", client, renewed.bindingId!!), Actor(an = account))
        assertFalse(subscriptions.status(nextRequest, Actor(an = account)).subscribed)
        assertThrows<FailException> {
            subscriptions.refreshToken(NativePushTokenRequest(nextToken, client, renewed.bindingId, renewed.refreshSecret!!))
        }
    }
}
