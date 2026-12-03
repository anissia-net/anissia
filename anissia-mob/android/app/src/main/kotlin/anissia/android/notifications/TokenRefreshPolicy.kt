package anissia.android.notifications

import java.security.MessageDigest

internal class TokenRefreshBinding(
    val clientId: String,
    val bindingId: String,
    val owner: String,
    val refreshSecret: String,
    val token: String,
) {
    fun matches(other: TokenRefreshBinding): Boolean = clientId == other.clientId && bindingId == other.bindingId &&
        owner == other.owner && refreshSecret == other.refreshSecret && token == other.token
}

internal enum class TokenRefreshResponse { ACCEPTED, RETRY, REJECTED }
internal enum class TokenRefreshResult { DONE, RETRY }

internal object TokenRefreshPolicy {
    fun validSecret(value: String?): Boolean = value != null && Regex("^[A-Za-z0-9_-]{43}$").matches(value)

    fun validToken(value: String?): Boolean = value != null && value.length in 20..2048 &&
        value.all { it.isLetterOrDigit() && it.code < 128 || it in "_-:." }

    fun version(secret: String): String = MessageDigest.getInstance("SHA-256")
        .digest(secret.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun bindingSecret(supplied: String?, expectedVersion: String?, stored: String?, sameBinding: Boolean): String? {
        val secret = supplied ?: stored?.takeIf { sameBinding }
        return secret?.takeIf { validSecret(it) && version(it) == expectedVersion }
    }

    fun response(status: Int, code: String?, subscribed: Boolean?, binding: String?, expectedBinding: String): TokenRefreshResponse = when {
        status == 429 || status in 500..599 -> TokenRefreshResponse.RETRY
        status == 200 && code == "ok" && subscribed == true && binding == expectedBinding -> TokenRefreshResponse.ACCEPTED
        else -> TokenRefreshResponse.REJECTED
    }
}

internal class TokenRefreshAttempt(
    private val lock: Any,
    private val current: () -> TokenRefreshBinding?,
    private val accepted: (TokenRefreshBinding) -> Boolean,
    private val rejected: (TokenRefreshBinding) -> Boolean,
) {
    fun run(stopped: () -> Boolean = { false }, send: (TokenRefreshBinding) -> TokenRefreshResponse): TokenRefreshResult {
        val captured = synchronized(lock) {
            if (stopped()) return TokenRefreshResult.DONE
            current()
        } ?: return TokenRefreshResult.DONE
        val response = send(captured)
        return synchronized(lock) {
            if (stopped()) return TokenRefreshResult.DONE
            val latest = current() ?: return TokenRefreshResult.DONE
            if (!captured.matches(latest)) return TokenRefreshResult.RETRY
            when (response) {
                TokenRefreshResponse.RETRY -> TokenRefreshResult.RETRY
                TokenRefreshResponse.ACCEPTED -> if (accepted(captured)) TokenRefreshResult.DONE else TokenRefreshResult.RETRY
                TokenRefreshResponse.REJECTED -> if (rejected(captured)) TokenRefreshResult.DONE else TokenRefreshResult.RETRY
            }
        }
    }
}
