package anissia.board.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table
class BoardTicker(
    @Id
    @Column(nullable = false, length = 10)
    var ticker: String = "",

    @Column(nullable = false, length = 20)
    var name: String = "",

    @Column(nullable = false, length = 100)
    val writeTopicRoles: String = "",

    @Column(nullable = false, length = 100)
    val writePostRoles: String = "",

    @Column(nullable = false, length = 1024)
    val phTopic: String = "",
)

