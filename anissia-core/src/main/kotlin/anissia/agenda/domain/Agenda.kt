package anissia.agenda.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Lob
import jakarta.persistence.OneToMany
import jakarta.persistence.Table
import java.time.OffsetDateTime

@Entity
@Table(
    indexes = [
        Index(name = "agenda_idx__code_status_agendaNo", columnList = "code,status,agendaNo"),
        Index(name = "agenda_idx__code_status_an_agendaNo", columnList = "code,status,an,agendaNo"),
    ],
)
class Agenda(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false)
    var agendaNo: Long = 0,

    @Column(nullable = false, length = 100)
    var code: String = "",

    @Column(nullable = false, length = 32)
    var status: String = "",

    @Column(nullable = false)
    var an: Long = 0,

    @Lob
    @Column(nullable = true, columnDefinition = "LONGTEXT")
    var data1: String? = null,

    @Lob
    @Column(nullable = true, columnDefinition = "LONGTEXT")
    var data2: String? = null,

    @Lob
    @Column(nullable = true, columnDefinition = "LONGTEXT")
    var data3: String? = null,

    @Column(nullable = false)
    var regDt: OffsetDateTime = OffsetDateTime.now(),

    @Column(nullable = false)
    var updDt: OffsetDateTime = OffsetDateTime.now(),

    @OneToMany(mappedBy = "agenda")
    val polls: List<AgendaPoll> = listOf(),
)

