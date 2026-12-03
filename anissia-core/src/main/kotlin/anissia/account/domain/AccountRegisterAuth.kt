package anissia.account.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.OffsetDateTime

@Entity
@Table(
    uniqueConstraints = [
        UniqueConstraint(name = "account_register_auth_uk__token", columnNames = ["token"]),
    ],
    indexes = [Index(name = "account_register_auth_idx__email_expDt", columnList = "email,expDt")],
)
class AccountRegisterAuth(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false)
    var no: Long = 0,

    @Column(nullable = false, length = 512)
    var token: String = "",

    @Column(nullable = false, length = 64)
    var email: String = "",

    @Column(nullable = false, length = 40)
    var ip: String = "",

    @Column(nullable = false)
    var data: String = "",

    @Column(nullable = false)
    var expDt: OffsetDateTime = OffsetDateTime.now(),

    @Column(nullable = true)
    var usedDt: OffsetDateTime? = null,
)

