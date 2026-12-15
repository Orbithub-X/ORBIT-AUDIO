package com.orbit.voice

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface PlaybackProgressDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: PlaybackProgressEntity)

    @Query("SELECT * FROM playback_progress WHERE audioItemId = :audioItemId LIMIT 1")
    suspend fun get(audioItemId: String): PlaybackProgressEntity?

    @Query("SELECT * FROM playback_progress ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getMostRecent(): PlaybackProgressEntity?

    @Query("SELECT * FROM playback_progress")
    suspend fun getAll(): List<PlaybackProgressEntity>

    @Query("DELETE FROM playback_progress WHERE audioItemId = :audioItemId")
    suspend fun delete(audioItemId: String)
}
