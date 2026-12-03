package anissia.anime.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.io.Serializable

@Entity
@Table(
    indexes = [Index(name = "anime_hit_hour_idx__animeNo_hour", columnList = "animeNo,hour")],
)
@IdClass(AnimeHitHour.Key::class)
class AnimeHitHour(
    @Id
    @Column(nullable = false, length = 10)
    var hour: Long = 0,

    @Id
    @Column(nullable = false)
    var animeNo: Long = 0,

    @Column(nullable = false)
    var hit: Long = 0,
) {
    val key: Key get() = Key(hour, animeNo)

    data class Key(var hour: Long = 0, var animeNo: Long = 0) : Serializable
}

