package anissia.push

import anissia.security.Actor
import anissia.support.ApiResponse
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

class NativePushSubscribeRequest(val token: String = "", val clientId: String = "")
class NativePushUnsubscribeRequest(val token: String = "", val clientId: String = "", val bindingId: String = "")
class NativePushTokenRequest(val token: String = "", val clientId: String = "", val bindingId: String = "", val refreshSecret: String = "")
data class NativePushConfigItem(val enabled: Boolean)
data class NativePushStatusItem(
    val subscribed: Boolean,
    val bindingId: String? = null,
    val refreshSecret: String? = null,
    val refreshSecretVersion: String? = null,
) {
    override fun toString(): String = "NativePushStatusItem(subscribed=$subscribed, bindingId=$bindingId)"
}

@RestController
@RequestMapping("/push/native")
class NativePushController(private val service: NativePushSubscriptionService, private val sender: NativePushSender) {
    @ModelAttribute
    fun noStore(response: HttpServletResponse) {
        response.setHeader("Cache-Control", "no-store")
    }

    @GetMapping("/config")
    fun config(): ApiResponse<NativePushConfigItem> = ApiResponse.ok(NativePushConfigItem(sender.enabled))

    @PostMapping("/subscription")
    fun subscribe(@RequestBody request: NativePushSubscribeRequest, actor: Actor): ApiResponse<NativePushStatusItem> =
        ApiResponse.ok(service.subscribe(request, actor))

    @PostMapping("/subscription/status")
    fun status(@RequestBody request: NativePushSubscribeRequest, actor: Actor): ApiResponse<NativePushStatusItem> =
        ApiResponse.ok(service.status(request, actor))

    @PostMapping("/token")
    fun refreshToken(@RequestBody request: NativePushTokenRequest): ApiResponse<NativePushStatusItem> =
        ApiResponse.ok(service.refreshToken(request))

    @DeleteMapping("/subscription")
    fun unsubscribe(@RequestBody request: NativePushUnsubscribeRequest, actor: Actor): ApiResponse<Unit> {
        service.unsubscribe(request, actor)
        return ApiResponse.ok()
    }
}
