package anissia.push

import anissia.security.Actor
import anissia.support.BadRequestException
import anissia.support.FailException
import anissia.support.Json
import com.google.api.client.json.gson.GsonFactory
import com.google.firebase.messaging.MessagingErrorCode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.jdbc.core.JdbcTemplate

class NativePushTest {
    private val clientId = "00000000-0000-0000-0000-000000000001"
    private val bindingId = "00000000-0000-0000-0000-000000000002"
    private val registrationToken = "test-fcm-registration-token:1234567890"
    private val request = NativePushSubscribeRequest(registrationToken, clientId)

    private fun delivery() = ClaimedNativePushDelivery(
        5, "claim", 1, "event", 11, "12.5", "작품", "제작자", 3,
        registrationToken, PushValidation.hash(registrationToken), clientId, bindingId,
    )

    @Test
    fun `native routes reject anonymous actors without accessing subscriptions`() {
        val jdbc = mock(JdbcTemplate::class.java)
        val sender = mock(NativePushSender::class.java)
        val service = NativePushSubscriptionService(jdbc, sender)
        assertThrows<FailException> { service.subscribe(request, Actor()) }
        assertThrows<FailException> { service.status(request, Actor()) }
        assertThrows<FailException> {
            service.unsubscribe(NativePushUnsubscribeRequest(registrationToken, clientId, bindingId), Actor())
        }
        verifyNoInteractions(jdbc, sender)
    }

    @Test
    fun `unconfigured native push does not require new tables or affect web push`() {
        val jdbc = mock(JdbcTemplate::class.java)
        val sender = NativePushSender(PushProperties())
        val service = NativePushSubscriptionService(jdbc, sender)
        assertFalse(sender.enabled)
        assertEquals(NativePushStatusItem(false), service.status(request, Actor(an = 7)))
        assertThrows<FailException> { service.subscribe(request, Actor(an = 7)) }
        NativePushOutbox(jdbc, sender).enqueue("event", 11)
        verifyNoInteractions(jdbc)
        assertFalse(NativePushSender(PushProperties(native = NativePushProperties(
            enabled = true, projectId = "native-test-project", serviceAccountFile = "/nonexistent/service-account.json",
        ))).enabled)
    }

    @Test
    fun `token and binding validation reject URLs controls and oversized input`() {
        NativePushValidation.subscription(request)
        for (token in listOf("", "short", "https://example.test/token", "x".repeat(2049), "x".repeat(30) + "\n", "한".repeat(30))) {
            assertThrows<BadRequestException> { NativePushValidation.subscription(NativePushSubscribeRequest(token, clientId)) }
        }
        assertThrows<BadRequestException> { NativePushValidation.subscription(NativePushSubscribeRequest(registrationToken, "bad")) }
    }

    @Test
    fun `FCM is data only and tied to the active client and account binding`() {
        val payload = Json.readTree(GsonFactory.getDefaultInstance().toString(NativePushSender.message(delivery())))
        assertEquals(registrationToken, payload["token"].asText())
        assertFalse(payload.has("notification"))
        assertEquals(clientId, payload["data"]["clientId"].asText())
        assertEquals(bindingId, payload["data"]["bindingId"].asText())
        assertEquals("event", payload["data"]["eventKey"].asText())
        assertEquals("/anime/11", payload["data"]["url"].asText())
        assertTrue(payload["data"]["body"].asText().contains("12.5화"))
        assertEquals("anissia.android", payload["android"]["restricted_package_name"].asText())
        assertEquals("high", payload["android"]["priority"].asText())
        assertEquals("86400s", payload["android"]["ttl"].asText())
        assertFalse(payload["android"].has("notification"))
    }

    @Test
    fun `only actual unregistered tokens are deleted and temporary failures retry`() {
        assertEquals(NativePushResult.UNREGISTERED, NativePushSender.result(MessagingErrorCode.UNREGISTERED))
        for (error in listOf(MessagingErrorCode.INTERNAL, MessagingErrorCode.UNAVAILABLE, MessagingErrorCode.QUOTA_EXCEEDED)) {
            assertEquals(NativePushResult.RETRY, NativePushSender.result(error))
        }
        assertEquals(NativePushResult.FAILED, NativePushSender.result(MessagingErrorCode.INVALID_ARGUMENT))
        assertEquals(NativePushResult.FAILED, NativePushSender.result(MessagingErrorCode.SENDER_ID_MISMATCH))
        assertEquals(listOf(60, 120, 600, 3600, 21600), (1..5).map(NativePushOutbox::retrySeconds))
    }

    @Test
    fun `dispatcher rechecks eligibility after claim before sending`() {
        val outbox = mock(NativePushOutbox::class.java)
        val sender = mock(NativePushSender::class.java)
        val value = delivery()
        `when`(outbox.dueIds()).thenReturn(listOf(value.id))
        `when`(outbox.claim(value.id)).thenReturn(value)
        `when`(outbox.loadEligible(value.id, value.claimToken)).thenReturn(null)
        NativePushDispatcher(outbox, sender).dispatch()
        verifyNoInteractions(sender)
        verify(outbox).finish(value.id, value.claimToken, "cancelled")
    }

    @Test
    fun `dispatcher retries transient failures without dropping subscription`() {
        val outbox = mock(NativePushOutbox::class.java)
        val sender = mock(NativePushSender::class.java)
        val value = delivery()
        `when`(outbox.dueIds()).thenReturn(listOf(value.id))
        `when`(outbox.claim(value.id)).thenReturn(value)
        `when`(outbox.loadEligible(value.id, value.claimToken)).thenReturn(value)
        `when`(sender.send(value)).thenReturn(NativePushResult.RETRY)
        NativePushDispatcher(outbox, sender).dispatch()
        verify(outbox).retry(value)
        verify(outbox, never()).removeExpiredSubscription(value)
    }
}
