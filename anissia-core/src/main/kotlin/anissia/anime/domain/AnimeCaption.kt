package anissia.anime.domain

import anissia.account.domain.Account
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.ForeignKey
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Index
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToOne
import jakarta.persistence.Table
import java.io.Serializable
import java.time.OffsetDateTime

@Entity
@Table(
    indexes = [
        Index(name = "anime_caption_idx__an_updDt", columnList = "an,updDt"),
        Index(name = "anime_caption_idx__updDt", columnList = "updDt"),
    ],
)
@IdClass(AnimeCaption.Key::class)
class AnimeCaption(
    @Id
    @Column(nullable = false)
    var an: Long = 0,

    @Column(nullable = false, length = 10)
    var episode: String = "0",

    @Column(nullable = false)
    var updDt: OffsetDateTime = OffsetDateTime.now(),

    @Column(nullable = false, length = 512)
    var website: String = "",

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(
        name = "an",
        foreignKey = ForeignKey(name = "anime_caption_fk_account"),
        nullable = false,
        insertable = false,
        updatable = false,
    )
    var account: Account? = null,

    @Id
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "animeNo", foreignKey = ForeignKey(name = "anime_caption_fk_anime"))
    var anime: Anime? = null,
) {
    data class Key(val anime: Long = 0, val an: Long = 0) : Serializable

    fun edit(episode: String, updDt: OffsetDateTime, website: String) {
        this.episode = episode
        this.updDt = updDt
        this.website = website
    }
}

