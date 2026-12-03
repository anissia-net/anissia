package anissia.activepanel.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Lob
import jakarta.persistence.Table
import java.time.OffsetDateTime

@Entity
@Table
class ActivePanel(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false)
    var apNo: Long = 0,

    @Column(nullable = false)
    var published: Boolean = false,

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
)

