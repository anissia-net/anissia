package anissia.android.notifications

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

class TokenRefreshWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    @Volatile private var connection: HttpsURLConnection? = null

    override fun doWork(): Result {
        val attempt = TokenRefreshAttempt(
            NativeNotifications.lock,
            current = { pendingBinding(applicationContext) },
            accepted = { binding -> NativeNotifications.preferences(applicationContext).edit().putString("syncedToken", binding.token).commit() },
            rejected = { NativeNotifications.preferences(applicationContext).edit().remove("refreshSecret").remove("syncedToken").commit() },
        )
        return when (attempt.run(stopped = { isStopped }, send = ::send)) {
            TokenRefreshResult.DONE -> Result.success()
            TokenRefreshResult.RETRY -> Result.retry()
        }
    }

    override fun onStopped() {
        connection?.disconnect()
    }

    private fun send(binding: TokenRefreshBinding): TokenRefreshResponse {
        val request = URL("https://api.anissia.net/push/native/token").openConnection() as HttpsURLConnection
        connection = request
        try {
            if (isStopped) return TokenRefreshResponse.RETRY
            request.instanceFollowRedirects = false
            request.connectTimeout = 10_000
            request.readTimeout = 10_000
            request.useCaches = false
            request.requestMethod = "POST"
            request.doOutput = true
            request.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            request.setRequestProperty("Accept", "application/json")
            request.setRequestProperty("Cache-Control", "no-store")
            val body = JSONObject().put("clientId", binding.clientId).put("bindingId", binding.bindingId)
                .put("refreshSecret", binding.refreshSecret).put("token", binding.token).toString().toByteArray(Charsets.UTF_8)
            request.setFixedLengthStreamingMode(body.size)
            if (isStopped) return TokenRefreshResponse.RETRY
            request.outputStream.use { it.write(body) }
            val status = request.responseCode
            if (status != 200) return TokenRefreshPolicy.response(status, null, null, null, binding.bindingId)
            if (request.contentLength > MAX_RESPONSE_BYTES) return TokenRefreshResponse.REJECTED
            val bytes = request.inputStream.use { readTokenRefreshBody(it, MAX_RESPONSE_BYTES) }
                ?: return TokenRefreshResponse.REJECTED
            val response = JSONObject(bytes.toString(Charsets.UTF_8))
            val data = response.optJSONObject("data")
            return TokenRefreshPolicy.response(status, response.optString("code"), data?.optBoolean("subscribed"),
                data?.optString("bindingId"), binding.bindingId)
        } catch (_: SSLException) {
            return TokenRefreshResponse.REJECTED
        } catch (_: IOException) {
            return TokenRefreshResponse.RETRY
        } catch (_: JSONException) {
            return TokenRefreshResponse.REJECTED
        } finally {
            connection = null
            request.disconnect()
        }
    }

    companion object {
        private const val WORK_NAME = "anissia-native-token-refresh"
        private const val MAX_RESPONSE_BYTES = 16 * 1024

        internal fun pendingBinding(context: Context): TokenRefreshBinding? {
            val prefs = NativeNotifications.preferences(context)
            if (!prefs.getBoolean("enabled", false) || !NativeNotifications.configured(context) || !NativeNotifications.allowed(context)) return null
            val client = prefs.getString("clientId", null)?.takeIf(NotificationPayload::validId) ?: return null
            val binding = prefs.getString("bindingId", null)?.takeIf(NotificationPayload::validId) ?: return null
            val owner = prefs.getString("owner", null)?.takeIf { it.isNotBlank() && it.length <= 128 } ?: return null
            val secret = prefs.getString("refreshSecret", null)?.takeIf(TokenRefreshPolicy::validSecret) ?: return null
            val token = prefs.getString("token", null)?.takeIf(TokenRefreshPolicy::validToken) ?: return null
            if (token == prefs.getString("syncedToken", null)) return null
            return TokenRefreshBinding(client, binding, owner, secret, token)
        }

        fun enqueue(context: Context) {
            synchronized(NativeNotifications.lock) {
                if (pendingBinding(context) == null) return
                val request = OneTimeWorkRequest.Builder(TokenRefreshWorker::class.java)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
            }
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}

internal fun readTokenRefreshBody(input: InputStream, maxBytes: Int): ByteArray? {
    val buffer = ByteArray(maxBytes + 1)
    var size = 0
    while (size < buffer.size) {
        val count = input.read(buffer, size, buffer.size - size)
        if (count == -1) return buffer.copyOf(size)
        size += count
    }
    return null
}
