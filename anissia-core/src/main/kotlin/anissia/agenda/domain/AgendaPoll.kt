package anissia.agenda.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.ForeignKey
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.OffsetDateTime

@Entity
@Table(
    indexes = [
        Index(name = "agenda_poll_idx__agendaNo_pollNo", columnList = "agendaNo,pollNo"),
    ],
)
class AgendaPoll(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false)
    var pollNo: Long = 0,

    @Column(nullable = false)
    var voteUp: Int = 0,

    @Column(nullable = false)
    var voteDown: Int = 0,

    @Column(nullable = false)
    var name: String = "",

    @Column(nullable = false)
    var an: Long = 0,

    @Column(nullable = true, length = 255)
    var comment: String = "",

    @Column(nullable = false)
    var regDt: OffsetDateTime = OffsetDateTime.now(),

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "agendaNo", foreignKey = ForeignKey(name = "agenda_poll_fk_agenda"))
    var agenda: Agenda? = null,
) {
    val vote: Int get() = voteUp + voteDown
}

