package net.anissia.mobile_platform

import android.content.Intent
import io.flutter.plugin.common.MethodChannel

interface NativeNotificationHost {
    fun handleNotificationRequest(arguments: Map<*, *>, result: MethodChannel.Result)
    fun notificationLink(intent: Intent): String?
}
