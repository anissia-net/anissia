package anissia.android

import io.flutter.embedding.android.FlutterActivity
import android.content.Intent
import anissia.android.notifications.NativeNotifications
import io.flutter.plugin.common.MethodChannel
import net.anissia.mobile_platform.NativeNotificationHost

class MainActivity : FlutterActivity(), NativeNotificationHost {
    private val notifications by lazy { NativeNotifications(this) }

    override fun handleNotificationRequest(arguments: Map<*, *>, result: MethodChannel.Result) =
        notifications.handle(arguments, result)

    override fun notificationLink(intent: Intent): String? = notifications.notificationLink(intent)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        notifications.onPermissionResult(requestCode)
    }

    override fun onDestroy() {
        notifications.dispose()
        super.onDestroy()
    }
}
