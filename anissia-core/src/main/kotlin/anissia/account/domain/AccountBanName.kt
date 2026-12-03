package anissia.account.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table
class AccountBanName(
    @Id
    @Column(nullable = false, length = 16)
    var name: String = "",
)

