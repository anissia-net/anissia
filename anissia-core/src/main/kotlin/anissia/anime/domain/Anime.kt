package anissia.anime.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.OneToMany
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.UpdateTimestamp
import org.hibernate.annotations.DynamicUpdate
import java.time.OffsetDateTime

@Entity
@DynamicUpdate
@Table(
    uniqueConstraints = [
        UniqueConstraint(name = "anime_uk__subject", columnNames = ["subject"]),
    ],
    indexes = [
        Index(name = "anime_idx__status_week_time", columnList = "status,week,time"),
        Index(name = "anime_idx__status_animeNo", columnList = "status,animeNo"),
        Index(name = "anime_idx__autocorrect", columnList = "autocorrect"),
        Index(name = "anime_idx__deleted_at", columnList = "deletedAt,animeNo"),
    ],
)
class Anime(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false)
    var animeNo: Long = 0,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: AnimeStatus = AnimeStatus.ON,

    @Column(nullable = false, length = 1)
    var week: String = "",

    @Column(nullable = false, length = 5)
    var time: String = "",

    @Column(nullable = false, length = 100)
    var subject: String = "",

    @Column(nullable = false, length = 100)
    var originalSubject: String = "",

    @Column(nullable = false, length = 512)
    var autocorrect: String = "",

    @Column(nullable = false, length = 64)
    var genres: String = "",

    @Column(nullable = false, length = 10)
    var startDate: String = "",

    @Column(nullable = false, length = 10)
    var endDate: String = "",

    @Column(nullable = false, length = 128)
    var website: String = "",

    @Column(nullable = false, length = 128)
    var x: String = "",

    @Column(nullable = false, length = 512)
    var note: String = "",

    @Column(length = 1024)
    var thumbnail: String? = null,

    @Column
    var deletedAt: OffsetDateTime? = null,

    @Column(nullable = false)
    var captionCount: Int = 0,

    @UpdateTimestamp
    @Column(nullable = false)
    var updDt: OffsetDateTime = OffsetDateTime.now(),

    @OneToMany(mappedBy = "anime")
    val captions: List<AnimeCaption> = listOf(),
)

