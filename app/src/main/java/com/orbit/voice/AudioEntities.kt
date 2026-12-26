package com.orbit.voice

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object AudioItemStatus {
    const val GENERATING = "GENERATING"
    const val COMPLETED = "COMPLETED"
    const val PARTIAL = "PARTIAL"
    const val INTERRUPTED = "INTERRUPTED"
    const val FAILED = "FAILED"
    // Saved on device only; no cloud generation was attempted.
    const val LOCAL_ONLY = "LOCAL_ONLY"

    fun afterGeneration(completedSegments: Int, totalSegments: Int, interrupted: Boolean = false): String {
        require(totalSegments > 0)
        return when {
            completedSegments >= totalSegments -> COMPLETED
            completedSegments > 0 -> PARTIAL
            interrupted -> INTERRUPTED
            else -> FAILED
        }
    }
}

object SegmentTitleSource {
    const val LOCAL = "LOCAL"
    const val CLOUD = "CLOUD"
    const val MANUAL = "MANUAL"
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
    val completedSegments: Int,
    val pinnedAt: Long? = null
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
    @ColumnInfo(defaultValue = "''") val segmentText: String = "",
    val failureReason: String? = null,
    @ColumnInfo(defaultValue = "0") val attemptCount: Int = 0,
    val lastAttemptAt: Long? = null,
    @ColumnInfo(defaultValue = "''") val segmentTitle: String = "",
    @ColumnInfo(defaultValue = "''") val segmentSummary: String = "",
    @ColumnInfo(defaultValue = "'LOCAL'") val segmentTitleSource: String = SegmentTitleSource.LOCAL,
    @ColumnInfo(defaultValue = "0") val titleManuallyEdited: Boolean = false
)
