package com.orbit.voice

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "playback_progress",
    foreignKeys = [
        ForeignKey(
            entity = AudioItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["audioItemId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["updatedAt"])]
)
data class PlaybackProgressEntity(
    @PrimaryKey val audioItemId: String,
    val segmentIndex: Int,
    val positionMs: Long,
    val playbackSpeed: Float,
    val wasPlaying: Boolean,
    val updatedAt: Long
)
