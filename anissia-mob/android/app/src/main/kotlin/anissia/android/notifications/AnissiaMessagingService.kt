package anissia.android.notifications

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import anissia.android.MainActivity
import anissia.android.R
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class AnissiaMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        NativeNotifications.recordToken(this, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val payload = NotificationPayload.parse(message.data) ?: return
        synchronized(NativeNotifications.lock) {
            val prefs = NativeNotifications.preferences(this)
            if (!payload.belongsTo(prefs.getString("clientId", null), prefs.getString("bindingId", null), prefs.getBoolean("enabled", false)) ||
                !NativeNotifications.allowed(this)
            ) return
            val seen = prefs.getString("seenEvents", "").orEmpty().split(',').filter(String::isNotEmpty)
            if (payload.eventKey in seen) return
            NativeNotifications.createChannel(this)
            val intent = Intent(this, MainActivity::class.java).apply {
                action = NativeNotifications.OPEN_ACTION
                data = Uri.parse(payload.url)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("clientId", payload.clientId)
                putExtra("bindingId", payload.bindingId)
            }
            val content = PendingIntent.getActivity(this, payload.eventKey.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, NativeNotifications.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(payload.title)
                .setContentText(payload.body)
                .setStyle(Notification.BigTextStyle().bigText(payload.body))
                .setCategory(Notification.CATEGORY_SOCIAL)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(content)
                .build()
            try {
                getSystemService(NotificationManager::class.java).notify(payload.eventKey, 0, notification)
                prefs.edit().putString("seenEvents", (seen.takeLast(255) + payload.eventKey).joinToString(",")).commit()
            } catch (_: SecurityException) {
            }
        }
    }
}
