package anissia.account.domain

import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.UpdateTimestamp
import java.time.OffsetDateTime

@Entity
@Table(
    uniqueConstraints = [
        UniqueConstraint(name = "account_uk__email", columnNames = ["email"]),
        UniqueConstraint(name = "account_uk__name", columnNames = ["name"]),
    ],
)
class Account(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false)
    var an: Long = 0,

    @Column(nullable = false, length = 64)
    var email: String = "",

    @Column(nullable = false, length = 512)
    var password: String = "",

    @Column(nullable = false, length = 16)
    var name: String = "",

    @Column(nullable = false)
    var regDt: OffsetDateTime = OffsetDateTime.now(),

    @UpdateTimestamp
    @Column(nullable = false)
    var lastLoginDt: OffsetDateTime = OffsetDateTime.now(),

    @Column(nullable = true)
    var banExpireDt: OffsetDateTime? = null,

    @ElementCollection
    @CollectionTable(name = "AccountRole", joinColumns = [JoinColumn(name = "an")])
    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 10)
    val roles: MutableSet<AccountRole> = mutableSetOf(),
) {
    val isBan: Boolean get() = banExpireDt?.isAfter(OffsetDateTime.now()) == true
    val isAdmin: Boolean get() = roles.any { it == AccountRole.TRANSLATOR || it == AccountRole.ROOT }
    val isTranslator: Boolean get() = roles.any { it == AccountRole.TRANSLATOR }
}

