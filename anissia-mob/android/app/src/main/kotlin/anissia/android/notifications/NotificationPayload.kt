package anissia.android.notifications

import java.net.URI

data class NotificationPayload(
    val clientId: String,
    val bindingId: String,
    val eventKey: String,
    val title: String,
    val body: String,
    val url: String,
) {
    fun belongsTo(client: String?, binding: String?, enabled: Boolean): Boolean =
        enabled && clientId == client && bindingId == binding

    companion object {
        private val uuid = Regex("^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$")
        fun validId(value: String?): Boolean = value != null && uuid.matches(value)

        fun destination(raw: String?): String? {
            if (raw == null || raw.length > 1024 || raw.any { it <= ' ' || it == '\\' }) return null
            val uri = runCatching { URI(raw) }.getOrNull() ?: return null
            if (uri.rawQuery != null || uri.rawFragment != null || uri.rawUserInfo != null) return null
            if (uri.isAbsolute && (uri.scheme != "https" || uri.host != "anissia.net" || uri.port !in listOf(-1, 443))) return null
            if (!uri.isAbsolute && uri.rawAuthority != null) return null
            val path = uri.rawPath ?: return null
            if (path != "/notifications" && !Regex("^/anime/[1-9][0-9]*$").matches(path)) return null
            return "https://anissia.net$path"
        }

        fun parse(data: Map<String, String>): NotificationPayload? {
            val client = data["clientId"]?.takeIf(::validId) ?: return null
            val binding = data["bindingId"]?.takeIf(::validId) ?: return null
            val event = data["eventKey"]?.takeIf { Regex("^[a-f0-9]{64}$").matches(it) } ?: return null
            val title = data["title"]?.takeIf { it.isNotBlank() && it.length <= 300 } ?: return null
            val body = data["body"]?.takeIf { it.isNotBlank() && it.length <= 1000 } ?: return null
            val url = destination(data["url"]) ?: return null
            return NotificationPayload(client, binding, event, title, body, url)
        }
    }
}
