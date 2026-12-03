package anissia.push

import anissia.support.logger
import com.google.auth.oauth2.GoogleCredentials
import com.google.auth.oauth2.ServiceAccountCredentials
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.AndroidConfig
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingException
import com.google.firebase.messaging.Message
import com.google.firebase.messaging.MessagingErrorCode
import jakarta.annotation.PreDestroy
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

enum class NativePushResult { SENT, UNREGISTERED, RETRY, FAILED }

@Component
class NativePushSender(properties: PushProperties) {
    private val log = logger<NativePushSender>()
    private val app: FirebaseApp? = initialize(properties.native)
    val enabled: Boolean get() = app != null

    private fun initialize(properties: NativePushProperties): FirebaseApp? {
        if (!properties.enabled) return null
        return runCatching {
            require(properties.projectId.matches(Regex("[a-z][a-z0-9-]{4,61}[a-z0-9]")))
            val credentials = if (properties.serviceAccountFile.isBlank()) GoogleCredentials.getApplicationDefault()
            else Files.newInputStream(Path.of(properties.serviceAccountFile)).use(ServiceAccountCredentials::fromStream)
            val options = FirebaseOptions.builder()
                .setProjectId(properties.projectId)
                .setCredentials(credentials.createScoped("https://www.googleapis.com/auth/firebase.messaging"))
                .setConnectTimeout(5_000).setReadTimeout(10_000).setWriteTimeout(10_000)
                .build()
            FirebaseApp.initializeApp(options, "anissia-native-${UUID.randomUUID()}")
        }.getOrElse {
            log.warn("앱 푸시 설정이 올바르지 않아 네이티브 알림 발송을 비활성화했습니다.")
            null
        }
    }

    fun send(delivery: ClaimedNativePushDelivery): NativePushResult {
        val firebase = checkNotNull(app)
        return try {
            FirebaseMessaging.getInstance(firebase).send(message(delivery))
            NativePushResult.SENT
        } catch (error: FirebaseMessagingException) {
            result(error.messagingErrorCode)
        }
    }

    @PreDestroy
    fun close() { app?.delete() }

    companion object {
        internal fun result(code: MessagingErrorCode?): NativePushResult = when (code) {
            MessagingErrorCode.UNREGISTERED -> NativePushResult.UNREGISTERED
            MessagingErrorCode.UNAVAILABLE, MessagingErrorCode.INTERNAL, MessagingErrorCode.QUOTA_EXCEEDED -> NativePushResult.RETRY
            else -> NativePushResult.FAILED
        }

        internal fun message(delivery: ClaimedNativePushDelivery): Message {
            val episode = if (delivery.episode == "0") "단편" else "${delivery.episode}화"
            return Message.builder().setToken(delivery.registrationToken)
                .putAllData(mapOf(
                    "clientId" to delivery.clientId,
                    "bindingId" to delivery.bindingId,
                    "eventKey" to delivery.eventKey,
                    "title" to "${delivery.subject} 자막 업데이트",
                    "body" to "${delivery.translatorName} · $episode 자막이 등록되었습니다.",
                    "url" to "/anime/${delivery.animeNo}",
                ))
                .setAndroidConfig(AndroidConfig.builder().setPriority(AndroidConfig.Priority.HIGH)
                    .setRestrictedPackageName("anissia.android").setTtl(86_400_000).build())
                .build()
        }
    }
}
