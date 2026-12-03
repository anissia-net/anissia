package anissia.session.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.OffsetDateTime

@Entity
@Table(
    indexes = [
        Index(name = "login_fail_idx__failDt", columnList = "failDt"),
        Index(name = "login_fail_idx__ip_email_failDt", columnList = "ip,email,failDt"),
    ],
)
class LoginFail(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false)
    var fn: Long = 0,

    @Column(nullable = false, length = 40)
    var ip: String = "",

    @Column(nullable = false, length = 64)
    var email: String = "",

    @Column(nullable = false)
    var failDt: OffsetDateTime = OffsetDateTime.now(),
) {
    companion object {
        fun create(ip: String, email: String): LoginFail = LoginFail(ip = ip, email = email)
    }
}

