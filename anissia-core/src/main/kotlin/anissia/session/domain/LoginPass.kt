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
        Index(name = "login_pass_idx__passDt", columnList = "passDt"),
        Index(name = "login_pass_idx__an", columnList = "an"),
    ],
)
class LoginPass(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false)
    var loginPassNo: Long = 0,

    @Column(nullable = false)
    var an: Long = 0,

    @Column(nullable = false, length = 10)
    var connType: String = "",

    @Column(nullable = false, length = 40)
    var ip: String = "",

    @Column(nullable = false)
    var passDt: OffsetDateTime = OffsetDateTime.now(),
) {
    companion object {
        fun create(an: Long, connType: String, ip: String): LoginPass =
            LoginPass(an = an, connType = connType, ip = ip)
    }
}

