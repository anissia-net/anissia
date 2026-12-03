package anissia.android.notifications

import org.junit.Assert.*
import org.junit.Test

class TokenRefreshPolicyTest {
    private val client = "c8db9121-6b7e-45b0-806b-b636f018886c"
    private val binding = "dbeb2c6a-2ecb-4a3f-aac2-f16b89c35779"
    private val secret = "a".repeat(43)
    private val token = "fcm-token:" + "a".repeat(160)

    private fun binding(secret: String = this.secret, token: String = this.token, client: String = this.client, owner: String = "member@example.test") =
        TokenRefreshBinding(client, binding, owner, secret, token)

    private class Store(var current: TokenRefreshBinding?) {
        val accepted = mutableListOf<TokenRefreshBinding>()
        val rejected = mutableListOf<TokenRefreshBinding>()
        val attempt = TokenRefreshAttempt(Any(), { current },
            { accepted += it; current = null; true },
            { rejected += it; current = null; true })
    }

    @Test fun usesLatestTokenWhenQueuedWorkActuallyExecutes() {
        val store = Store(binding())
        val newest = binding(token = token + "-rotated")
        store.current = newest
        assertEquals(TokenRefreshResult.DONE, store.attempt.run {
            assertSame(newest, it)
            TokenRefreshResponse.ACCEPTED
        })
        assertEquals(listOf(newest), store.accepted)
        assertEquals(TokenRefreshResult.DONE, store.attempt.run { fail("Already synced work must not send again"); TokenRefreshResponse.REJECTED })
    }

    @Test fun retriesNewestTokenAfterOlderRequestCompletes() {
        val store = Store(binding())
        val newest = binding(token = token + "-rotated")
        assertEquals(TokenRefreshResult.RETRY, store.attempt.run {
            store.current = newest
            TokenRefreshResponse.ACCEPTED
        })
        assertTrue(store.accepted.isEmpty())
        assertTrue(store.rejected.isEmpty())
        assertEquals(TokenRefreshResult.DONE, store.attempt.run {
            assertSame(newest, it)
            TokenRefreshResponse.ACCEPTED
        })
        assertEquals(listOf(newest), store.accepted)
    }

    @Test fun oldRejectionCannotClearRotatedSecretWithSameBinding() {
        val store = Store(binding())
        val renewed = binding(secret = "b".repeat(43))
        assertEquals(TokenRefreshResult.RETRY, store.attempt.run {
            store.current = renewed
            TokenRefreshResponse.REJECTED
        })
        assertSame(renewed, store.current)
        assertTrue(store.rejected.isEmpty())
    }

    @Test fun revokeDuringRequestCannotRestoreBindingOrSecret() {
        for (response in TokenRefreshResponse.entries) {
            val store = Store(binding())
            assertEquals(TokenRefreshResult.DONE, store.attempt.run {
                store.current = null
                response
            })
            assertTrue(store.accepted.isEmpty())
            assertTrue(store.rejected.isEmpty())
            assertNull(store.current)
        }
    }

    @Test fun accountOrClientChangeNeverAppliesOldResponse() {
        for (changed in listOf(binding(owner = "other@example.test"), binding(client = "f1059101-a4fc-4127-acee-572d1762e127"))) {
            val store = Store(binding())
            assertEquals(TokenRefreshResult.RETRY, store.attempt.run {
                store.current = changed
                TokenRefreshResponse.REJECTED
            })
            assertSame(changed, store.current)
            assertTrue(store.rejected.isEmpty())
        }
    }

    @Test fun transientFailurePreservesCredentialButTerminalFailureRequiresRebind() {
        val store = Store(binding())
        assertEquals(TokenRefreshResult.RETRY, store.attempt.run { TokenRefreshResponse.RETRY })
        assertNotNull(store.current)
        assertTrue(store.rejected.isEmpty())
        assertEquals(TokenRefreshResult.DONE, store.attempt.run { TokenRefreshResponse.REJECTED })
        assertNull(store.current)
        assertEquals(1, store.rejected.size)
    }

    @Test fun cancelledWorkDoesNotSendOrApplyInFlightResponse() {
        val store = Store(binding())
        assertEquals(TokenRefreshResult.DONE, store.attempt.run({ true }) { fail("Stopped work must not send"); TokenRefreshResponse.ACCEPTED })
        var stopped = false
        assertEquals(TokenRefreshResult.DONE, store.attempt.run({ stopped }) { stopped = true; TokenRefreshResponse.REJECTED })
        assertNotNull(store.current)
        assertTrue(store.accepted.isEmpty())
        assertTrue(store.rejected.isEmpty())
    }

    @Test fun retriesFailedDurableAcknowledgement() {
        val pending = binding()
        val attempt = TokenRefreshAttempt(Any(), { pending }, { false }, { false })
        assertEquals(TokenRefreshResult.RETRY, attempt.run { TokenRefreshResponse.ACCEPTED })
        assertEquals(TokenRefreshResult.RETRY, attempt.run { TokenRefreshResponse.REJECTED })
    }

    @Test fun acceptsOnlyConfirmedExactBindingAndRetriesOnlyTemporaryHttpFailures() {
        assertEquals(TokenRefreshResponse.ACCEPTED, TokenRefreshPolicy.response(200, "ok", true, binding, binding))
        for (status in listOf(429, 500, 502, 503, 599)) {
            assertEquals(TokenRefreshResponse.RETRY, TokenRefreshPolicy.response(status, null, null, null, binding))
        }
        for (status in listOf(201, 204, 301, 302, 307, 308, 400, 401, 403, 404, 408, 422)) {
            assertEquals(TokenRefreshResponse.REJECTED, TokenRefreshPolicy.response(status, "ok", true, binding, binding))
        }
        assertEquals(TokenRefreshResponse.REJECTED, TokenRefreshPolicy.response(200, "fail", true, binding, binding))
        assertEquals(TokenRefreshResponse.REJECTED, TokenRefreshPolicy.response(200, "ok", false, binding, binding))
        assertEquals(TokenRefreshResponse.REJECTED, TokenRefreshPolicy.response(200, "ok", true, client, binding))
        assertEquals(TokenRefreshResponse.REJECTED, TokenRefreshPolicy.response(200, null, null, null, binding))
    }

    @Test fun credentialReuseRequiresSameBindingAndServerVersion() {
        val version = TokenRefreshPolicy.version(secret)
        assertEquals(64, version.length)
        assertEquals(secret, TokenRefreshPolicy.bindingSecret(null, version, secret, true))
        assertNull(TokenRefreshPolicy.bindingSecret(null, version, secret, false))
        assertNull(TokenRefreshPolicy.bindingSecret(null, "0".repeat(64), secret, true))
        assertNull(TokenRefreshPolicy.bindingSecret(null, null, secret, true))
        val renewed = "b".repeat(43)
        assertEquals(renewed, TokenRefreshPolicy.bindingSecret(renewed, TokenRefreshPolicy.version(renewed), secret, false))
        assertNull(TokenRefreshPolicy.bindingSecret(renewed, version, secret, true))
        assertNull(TokenRefreshPolicy.bindingSecret("bad", version, secret, true))
        assertFalse(binding().toString().contains(secret))
        assertFalse(binding().toString().contains(token))
    }

    @Test fun validatesFcmCredentialShapeBeforeScheduling() {
        assertTrue(TokenRefreshPolicy.validToken(token))
        assertTrue(TokenRefreshPolicy.validSecret(secret))
        for (invalid in listOf(null, "", "short", "x".repeat(2049), token + "\n", token + "/", token + "한")) {
            assertFalse(TokenRefreshPolicy.validToken(invalid))
        }
        for (invalid in listOf(null, "", "a".repeat(42), "a".repeat(44), "a".repeat(42) + "=")) {
            assertFalse(TokenRefreshPolicy.validSecret(invalid))
        }
    }
}
