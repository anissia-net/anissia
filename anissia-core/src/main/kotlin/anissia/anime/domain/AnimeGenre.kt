package anissia.anime.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table
class AnimeGenre(
    @Id
    @Column(nullable = false, length = 100)
    var genre: String = "",
)

