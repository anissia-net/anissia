package anissia.push

import anissia.security.Actor
import anissia.support.FailException
import anissia.support.badRequestUnless
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

@Service
class NativePushSubscriptionService(private val jdbc: JdbcTemplate, private val sender: NativePushSender) {
    @Transactional
    fun subscribe(request: NativePushSubscribeRequest, actor: Actor): NativePushStatusItem {
        actor.validateLogin()
        NativePushValidation.subscription(request)
        if (!sender.enabled) throw FailException("앱 알림을 준비 중입니다.")
        val accounts = jdbc.query(
            "SELECT an FROM account WHERE an = ? AND (ban_expire_dt IS NULL OR ban_expire_dt <= CURRENT_TIMESTAMP(6)) FOR UPDATE",
            { rs, _ -> rs.getLong(1) }, actor.an,
        )
        if (accounts.isEmpty()) throw FailException("알림을 등록할 수 없는 계정입니다.")
        val tokenHash = PushValidation.hash(request.token)
        val matches = jdbc.query(
            """SELECT id, an, client_id, binding_id, token_hash FROM native_push_subscription
                WHERE token_hash = ? OR client_id = ? ORDER BY id FOR UPDATE""",
            { rs, _ -> NativeSubscriptionBinding(rs.getLong("id"), rs.getLong("an"), rs.getString("client_id"),
                rs.getString("binding_id"), rs.getString("token_hash")) }, tokenHash, request.clientId,
        )
        val sameClient = matches.firstOrNull { it.clientId == request.clientId }
        val existing = sameClient ?: matches.firstOrNull { it.tokenHash == tokenHash }
        val count = jdbc.queryForObject("SELECT COUNT(*) FROM native_push_subscription WHERE an = ?", Long::class.java, actor.an) ?: 0
        badRequestUnless(count < 20 || matches.any { it.an == actor.an }) {
            "등록 가능한 알림 기기 수를 초과했습니다. 사용하지 않는 기기에서 알림을 해제해주세요."
        }
        for (duplicate in matches.filter { it.id != existing?.id }) {
            jdbc.update("DELETE FROM native_push_delivery WHERE subscription_id = ?", duplicate.id)
            jdbc.update("DELETE FROM native_push_subscription WHERE id = ?", duplicate.id)
        }
        val preserveBinding = existing != null && existing.an == actor.an && existing.clientId == request.clientId
        val bindingId = if (preserveBinding) existing.bindingId else UUID.randomUUID().toString()
        val refreshSecret = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))
        val refreshSecretHash = PushValidation.hash(refreshSecret)
        if (existing == null) {
            jdbc.update(
                """INSERT INTO native_push_subscription (an, token_hash, token, client_id, binding_id, refresh_secret_hash, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))""",
                actor.an, tokenHash, request.token, request.clientId, bindingId, refreshSecretHash,
            )
        } else {
            if (!preserveBinding) jdbc.update("DELETE FROM native_push_delivery WHERE subscription_id = ?", existing.id)
            jdbc.update(
                """UPDATE native_push_subscription SET an = ?, token_hash = ?, token = ?, client_id = ?, binding_id = ?, refresh_secret_hash = ?,
                    updated_at = CURRENT_TIMESTAMP(6) WHERE id = ?""",
                actor.an, tokenHash, request.token, request.clientId, bindingId, refreshSecretHash, existing.id,
            )
        }
        return NativePushStatusItem(true, bindingId, refreshSecret, refreshSecretHash)
    }

    @Transactional(readOnly = true)
    fun status(request: NativePushSubscribeRequest, actor: Actor): NativePushStatusItem {
        actor.validateLogin()
        NativePushValidation.subscription(request)
        if (!sender.enabled) return NativePushStatusItem(false)
        return jdbc.query(
            "SELECT binding_id, refresh_secret_hash FROM native_push_subscription WHERE token_hash = ? AND client_id = ? AND an = ?",
            { rs, _ -> NativePushStatusItem(true, rs.getString("binding_id"), refreshSecretVersion = rs.getString("refresh_secret_hash")) },
            PushValidation.hash(request.token), request.clientId, actor.an,
        ).singleOrNull() ?: NativePushStatusItem(false)
    }

    @Transactional
    fun refreshToken(request: NativePushTokenRequest): NativePushStatusItem {
        NativePushValidation.subscription(NativePushSubscribeRequest(request.token, request.clientId))
        PushValidation.clientId(request.bindingId)
        badRequestUnless(request.refreshSecret.matches(Regex("[A-Za-z0-9_-]{43}"))) { "앱 알림 갱신 정보가 올바르지 않습니다." }
        if (!sender.enabled) throw FailException("앱 알림을 준비 중입니다.")
        val ids = jdbc.query(
            """SELECT s.id FROM native_push_subscription s JOIN account a ON a.an = s.an
                WHERE s.client_id = ? AND s.binding_id = ? AND s.refresh_secret_hash = ?
                AND (a.ban_expire_dt IS NULL OR a.ban_expire_dt <= CURRENT_TIMESTAMP(6)) FOR UPDATE""",
            { rs, _ -> rs.getLong(1) }, request.clientId, request.bindingId, PushValidation.hash(request.refreshSecret),
        )
        val id = ids.singleOrNull() ?: throw FailException("만료된 앱 알림 연결입니다. 앱에서 다시 로그인해주세요.")
        val tokenHash = PushValidation.hash(request.token)
        val other = jdbc.query("SELECT id FROM native_push_subscription WHERE token_hash = ? AND id <> ? FOR UPDATE",
            { rs, _ -> rs.getLong(1) }, tokenHash, id)
        if (other.isNotEmpty()) throw FailException("다른 연결에서 사용 중인 앱 알림 토큰입니다.")
        jdbc.update("UPDATE native_push_subscription SET token_hash = ?, token = ?, updated_at = CURRENT_TIMESTAMP(6) WHERE id = ?",
            tokenHash, request.token, id)
        return NativePushStatusItem(true, request.bindingId, refreshSecretVersion = PushValidation.hash(request.refreshSecret))
    }

    @Transactional
    fun unsubscribe(request: NativePushUnsubscribeRequest, actor: Actor) {
        actor.validateLogin()
        NativePushValidation.subscription(NativePushSubscribeRequest(request.token, request.clientId))
        PushValidation.clientId(request.bindingId)
        if (!sender.enabled) return
        val ids = jdbc.query(
            """SELECT id FROM native_push_subscription
                WHERE client_id = ? AND binding_id = ? AND an = ? FOR UPDATE""",
            { rs, _ -> rs.getLong(1) }, request.clientId, request.bindingId, actor.an,
        )
        for (id in ids) {
            jdbc.update("DELETE FROM native_push_delivery WHERE subscription_id = ?", id)
            jdbc.update("DELETE FROM native_push_subscription WHERE id = ?", id)
        }
    }
}

internal class NativeSubscriptionBinding(val id: Long, val an: Long, val clientId: String, val bindingId: String, val tokenHash: String)

object NativePushValidation {
    fun subscription(request: NativePushSubscribeRequest) {
        badRequestUnless(request.token.length in 20..2048 && request.token.all { it.isLetterOrDigit() && it.code < 128 || it in "_-:." }) {
            "앱 알림 토큰이 올바르지 않습니다."
        }
        PushValidation.clientId(request.clientId)
    }
}
