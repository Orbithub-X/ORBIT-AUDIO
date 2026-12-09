package com.orbit.voice

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object AudioItemStatus {
    const val GENERATING = "GENERATING"
    const val COMPLETED = "COMPLETED"
    const val PARTIAL = "PARTIAL"
    const val FAILED = "FAILED"
    const val INTERRUPTED = "INTERRUPTED"

    fun afterGeneration(completed: Int, total: Int, interrupted: Boolean = false): String =
        when {
            completed >= total && total > 0 -> COMPLETED
            completed > 0 -> PARTIAL
            interrupted -> INTERRUPTED
            else -> FAILED
        }
}

object AudioSegmentStatus {
    const val PENDING = "PENDING"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"
    const val INTERRUPTED = "INTERRUPTED"
    const val MISSING = "MISSING"
}

@Entity(
    tableName = "audio_items",
    indices = [Index(value = ["updatedAt"])]
)
data class AudioItemEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val status: String,
    val totalSegments: Int,
    val completedSegments: Int
)

@Entity(
    tableName = "audio_segments",
    foreignKeys = [
        ForeignKey(
            entity = AudioItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["audioItemId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["audioItemId"]),
        Index(value = ["audioItemId", "segmentIndex"], unique = true)
    ]
)
data class AudioSegmentEntity(
    @PrimaryKey val id: String,
    val audioItemId: String,
    val segmentIndex: Int,
    val relativePath: String,
    val status: String,
    val fileSizeBytes: Long,
    val durationMs: Long?,
    val createdAt: Long,
    val sourceText: String? = null
)
