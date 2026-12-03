package anissia.android.notifications

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import io.flutter.plugin.common.MethodChannel
import java.util.UUID

class NativeNotifications(private val activity: Activity) {
    private var pendingPermission: MethodChannel.Result? = null
    private var permissionClient: String? = null
    private var disposed = false

    fun handle(arguments: Map<*, *>, result: MethodChannel.Result) {
        if (disposed) {
            result.error("activity_closed", "알림 설정 화면이 닫혔습니다.", null)
            return
        }
        when (arguments["action"]) {
            "status" -> status(result)
            "requestPermission" -> requestPermission(result)
            "bind" -> synchronized(lock) {
                val prefs = preferences(activity)
                val client = arguments["clientId"] as? String
                val binding = arguments["bindingId"] as? String
                val owner = arguments["owner"] as? String
                val token = arguments["token"] as? String
                val secret = TokenRefreshPolicy.bindingSecret(
                    arguments["refreshSecret"] as? String,
                    arguments["refreshSecretVersion"] as? String,
                    prefs.getString("refreshSecret", null),
                    binding == prefs.getString("bindingId", null) && owner == prefs.getString("owner", null),
                )
                if (!configured(activity) || !allowed(activity) || !prefs.getBoolean("enabled", false) ||
                    client != prefs.getString("clientId", null) || !NotificationPayload.validId(binding) ||
                    owner.isNullOrBlank() || owner.length > 128 || !TokenRefreshPolicy.validToken(token) ||
                    token != prefs.getString("token", null) || secret == null ||
                    (prefs.getString("owner", null) != null && owner != prefs.getString("owner", null))
                ) {
                    result.error("stale_binding", "알림 등록 상태가 변경되었습니다. 다시 시도해 주세요.", null)
                } else {
                    val stored = prefs.edit().putString("bindingId", binding).putString("owner", owner)
                        .putString("refreshSecret", secret).putString("syncedToken", token).commit()
                    if (stored) result.success(snapshot(activity))
                    else result.error("storage_unavailable", "알림 설정을 저장하지 못했습니다. 다시 시도해 주세요.", null)
                }
            }
            "revoke" -> synchronized(lock) {
                val previous = snapshot(activity)
                preferences(activity).edit().putBoolean("enabled", false)
                    .putString("clientId", UUID.randomUUID().toString())
                    .remove("bindingId").remove("owner").remove("seenEvents")
                    .remove("refreshSecret").remove("syncedToken").commit()
                TokenRefreshWorker.cancel(activity)
                activity.getSystemService(NotificationManager::class.java).cancelAll()
                if (configured(activity)) FirebaseMessaging.getInstance().isAutoInitEnabled = false
                result.success(previous)
            }
            else -> result.error("invalid_action", "지원하지 않는 알림 요청입니다.", null)
        }
    }

    private fun status(result: MethodChannel.Result) {
        val state = snapshot(activity)
        if (state["configured"] != true || state["enabled"] != true || state["permission"] != "granted") {
            result.success(state)
            return
        }
        val client = state["clientId"]
        val previousToken = state["token"]
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            synchronized(lock) {
                val prefs = preferences(activity)
                if (disposed || client != prefs.getString("clientId", null) || !prefs.getBoolean("enabled", false) ||
                    !configured(activity) || !allowed(activity)) {
                    result.error("stale_binding", "알림 등록 상태가 변경되었습니다.", null)
                } else if (!task.isSuccessful) {
                    result.error("token_unavailable", "알림 서버에 연결하지 못했어요. 다시 시도해 주세요.", null)
                } else if (previousToken != prefs.getString("token", null) && task.result != prefs.getString("token", null)) {
                    result.error("stale_binding", "알림 등록 상태가 변경되었습니다. 다시 시도해 주세요.", null)
                } else {
                    recordToken(activity, task.result)
                    result.success(snapshot(activity))
                }
            }
        }
    }

    private fun requestPermission(result: MethodChannel.Result) {
        if (!configured(activity)) {
            result.success(snapshot(activity))
            return
        }
        if (pendingPermission != null) {
            result.error("permission_pending", "알림 권한 요청을 확인해 주세요.", null)
            return
        }
        createChannel(activity)
        permissionClient = preferences(activity).getString("clientId", null)
        preferences(activity).edit().putBoolean("asked", true).commit()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            enableAfterPermission(result, permissionClient)
            permissionClient = null
        } else {
            pendingPermission = result
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), PERMISSION_REQUEST)
        }
    }

    fun onPermissionResult(requestCode: Int) {
        if (requestCode != PERMISSION_REQUEST) return
        val pending = pendingPermission ?: return
        pendingPermission = null
        val client = permissionClient
        permissionClient = null
        enableAfterPermission(pending, client)
    }

    private fun enableAfterPermission(result: MethodChannel.Result, client: String?) {
        synchronized(lock) {
            val prefs = preferences(activity)
            if (disposed || !configured(activity) || client == null || client != prefs.getString("clientId", null)) {
                result.error("stale_binding", "알림 등록 상태가 변경되었습니다.", null)
                return
            }
            if (!allowed(activity)) {
                result.success(snapshot(activity))
                return
            }
            prefs.edit().putBoolean("enabled", true).commit()
            FirebaseMessaging.getInstance().isAutoInitEnabled = true
        }
        status(result)
    }

    fun dispose() {
        disposed = true
        pendingPermission?.error("activity_closed", "알림 설정 화면이 닫혔습니다.", null)
        pendingPermission = null
        permissionClient = null
    }

    fun notificationLink(intent: Intent): String? = synchronized(lock) {
        if (intent.action != OPEN_ACTION) return null
        val prefs = preferences(activity)
        if (!prefs.getBoolean("enabled", false) ||
            intent.getStringExtra("clientId") != prefs.getString("clientId", null) ||
            intent.getStringExtra("bindingId") == null ||
            intent.getStringExtra("bindingId") != prefs.getString("bindingId", null)
        ) return null
        NotificationPayload.destination(intent.dataString)
    }

    companion object {
        const val CHANNEL_ID = "anissia_caption_updates"
        const val OPEN_ACTION = "anissia.android.OPEN_NOTIFICATION"
        private const val PERMISSION_REQUEST = 8103
        val lock = Any()

        fun preferences(context: Context) = context.getSharedPreferences("anissia_native_notifications", Context.MODE_PRIVATE).also {
            synchronized(lock) {
                if (!it.contains("clientId")) it.edit().putString("clientId", UUID.randomUUID().toString()).commit()
            }
        }

        fun configured(context: Context): Boolean = FirebaseApp.getApps(context).isNotEmpty()

        fun recordToken(context: Context, token: String) {
            synchronized(lock) {
                if (!TokenRefreshPolicy.validToken(token)) return
                preferences(context).edit().putString("token", token).commit()
                TokenRefreshWorker.enqueue(context)
            }
        }

        fun createChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "자막 업데이트", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "알림을 설정한 작품의 새 자막 소식"
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                },
            )
        }

        fun allowed(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            val permissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            return permissionGranted &&
                manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        fun snapshot(context: Context): Map<String, Any?> = synchronized(lock) {
            val prefs = preferences(context)
            val secret = prefs.getString("refreshSecret", null)?.takeIf(TokenRefreshPolicy::validSecret)
            mapOf(
                "supported" to true,
                "configured" to configured(context),
                "permission" to if (allowed(context)) "granted" else if (prefs.getBoolean("asked", false)) "denied" else "default",
                "enabled" to prefs.getBoolean("enabled", false),
                "clientId" to prefs.getString("clientId", null),
                "token" to if (prefs.getBoolean("enabled", false)) prefs.getString("token", null) else null,
                "bindingId" to prefs.getString("bindingId", null),
                "owner" to prefs.getString("owner", null),
                "hasRefreshSecret" to (secret != null),
                "refreshSecretVersion" to secret?.let(TokenRefreshPolicy::version),
            )
        }
    }
}
