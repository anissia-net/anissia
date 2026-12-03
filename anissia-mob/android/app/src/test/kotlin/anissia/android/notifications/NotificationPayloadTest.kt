package anissia.android.notifications

import org.junit.Assert.*
import org.junit.Test

class NotificationPayloadTest {
    private val client = "c8db9121-6b7e-45b0-806b-b636f018886c"
    private val binding = "dbeb2c6a-2ecb-4a3f-aac2-f16b89c35779"
    private fun data() = mapOf(
        "clientId" to client, "bindingId" to binding, "eventKey" to "a".repeat(64),
        "title" to "작품 자막 업데이트", "body" to "번역자 · 1화 자막이 등록되었습니다.", "url" to "/anime/123",
    )

    @Test fun acceptsCurrentBindingAndCanonicalizesDestination() {
        val payload = NotificationPayload.parse(data())!!
        assertTrue(payload.belongsTo(client, binding, true))
        assertEquals("https://anissia.net/anime/123", payload.url)
    }

    @Test fun rejectsLoggedOutAndStaleAccountNotifications() {
        val payload = NotificationPayload.parse(data())!!
        assertFalse(payload.belongsTo(client, binding, false))
        assertFalse(payload.belongsTo("ac322814-ea76-4cb4-a62f-5b146cc11676", binding, true))
        assertFalse(payload.belongsTo(client, "b3a91d8b-6776-45e0-8dd2-a70167964859", true))
        assertFalse(payload.belongsTo(null, null, true))
    }

    @Test fun rejectsExternalOrAmbiguousClickTargets() {
        for (url in listOf("https://evil.example/anime/123", "//evil.example/anime/123", "http://anissia.net/anime/123", "https://user@anissia.net/anime/123", "/anime/../admin", "/anime/%31", "/anime/123?redirect=https://evil.example", "/anime/123#x", "javascript:alert(1)", "https://anissia.net:444/anime/123", "/admin")) {
            assertNull(url, NotificationPayload.parse(data() + ("url" to url)))
        }
    }

    @Test fun rejectsMissingAndOversizedPayloads() {
        for (key in data().keys) assertNull(key, NotificationPayload.parse(data() - key))
        assertNull(NotificationPayload.parse(data() + ("title" to "x".repeat(301))))
        assertNull(NotificationPayload.parse(data() + ("eventKey" to "invalid")))
    }
}
