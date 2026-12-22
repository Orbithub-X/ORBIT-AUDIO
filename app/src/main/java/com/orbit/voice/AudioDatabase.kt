package com.orbit.voice

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface AudioDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItem(item: AudioItemEntity)

    @Update
    suspend fun updateItem(item: AudioItemEntity)

    @Query("SELECT * FROM audio_items WHERE id = :id LIMIT 1")
    suspend fun getItem(id: String): AudioItemEntity?

    @Query(
        "SELECT * FROM audio_items ORDER BY (pinnedAt IS NULL) ASC, pinnedAt DESC, " +
            "updatedAt DESC, createdAt DESC"
    )
    suspend fun getAllItems(): List<AudioItemEntity>

    @Query(
        "SELECT * FROM audio_items ORDER BY (pinnedAt IS NULL) ASC, pinnedAt DESC, " +
            "updatedAt DESC, createdAt DESC"
    )
    fun observeItems(): Flow<List<AudioItemEntity>>

    @Query("UPDATE audio_items SET pinnedAt = :pinnedAt WHERE id = :id")
    suspend fun setPinnedAt(id: String, pinnedAt: Long?)

    @Query(
        "SELECT DISTINCT i.* FROM audio_items i " +
            "LEFT JOIN audio_segments s ON s.audioItemId = i.id " +
            "WHERE i.title LIKE :pattern ESCAPE '\\' " +
            "OR s.segmentTitle LIKE :pattern ESCAPE '\\' " +
            "OR s.segmentSummary LIKE :pattern ESCAPE '\\' " +
            "OR s.segmentText LIKE :pattern ESCAPE '\\' " +
            "ORDER BY (i.pinnedAt IS NULL) ASC, i.pinnedAt DESC, i.updatedAt DESC, i.createdAt DESC"
    )
    fun observeSearchItems(pattern: String): Flow<List<AudioItemEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSegment(segment: AudioSegmentEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSegments(segments: List<AudioSegmentEntity>)

    @Query("UPDATE audio_segments SET status = :newStatus WHERE audioItemId = :audioItemId AND status = :pendingStatus")
    suspend fun updatePendingSegmentStatuses(audioItemId: String, pendingStatus: String, newStatus: String)

    @Update
    suspend fun updateSegment(segment: AudioSegmentEntity)

    @Query("SELECT * FROM audio_segments WHERE audioItemId = :audioItemId ORDER BY segmentIndex ASC")
    suspend fun getSegments(audioItemId: String): List<AudioSegmentEntity>

    @Query("SELECT * FROM audio_segments WHERE audioItemId = :audioItemId ORDER BY segmentIndex ASC")
    fun observeSegments(audioItemId: String): Flow<List<AudioSegmentEntity>>

    @Query("SELECT * FROM audio_segments WHERE audioItemId = :audioItemId AND segmentIndex = :segmentIndex LIMIT 1")
    suspend fun getSegment(audioItemId: String, segmentIndex: Int): AudioSegmentEntity?

    @Query("SELECT * FROM audio_segments ORDER BY audioItemId ASC, segmentIndex ASC")
    suspend fun getAllSegments(): List<AudioSegmentEntity>

    @Query("SELECT COUNT(*) FROM audio_segments WHERE audioItemId = :audioItemId AND status = :status")
    suspend fun countSegments(audioItemId: String, status: String): Int

    @Query("DELETE FROM audio_items WHERE id = :id")
    suspend fun deleteItemById(id: String)
}

@Database(
    entities = [AudioItemEntity::class, AudioSegmentEntity::class, PlaybackProgressEntity::class],
    version = 6,
    exportSchema = true
)
abstract class AudioDatabase : RoomDatabase() {
    abstract fun audioDao(): AudioDao
    abstract fun playbackProgressDao(): PlaybackProgressDao

    companion object {
        const val DATABASE_NAME = "orbit_audio.db"

        /**
         * Version 1 already contained the item and segment tables. Version 2 adds
         * the index used by the library's updatedAt ordering. Existing rows survive.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_audio_items_updatedAt ON audio_items(updatedAt)"
                )
            }
        }

        /**
         * Version 3 adds an independent, article-keyed playback position table.
         * The foreign key cascades only when the owning article is intentionally
         * deleted; existing article and segment rows are never rewritten.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS playback_progress (
                        audioItemId TEXT NOT NULL,
                        segmentIndex INTEGER NOT NULL,
                        positionMs INTEGER NOT NULL,
                        playbackSpeed REAL NOT NULL,
                        wasPlaying INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(audioItemId),
                        FOREIGN KEY(audioItemId) REFERENCES audio_items(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )"""
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_playback_progress_updatedAt ON playback_progress(updatedAt)"
                )
            }
        }

        /**
         * Version 4 stores each segment's source text and retry metadata so a
         * failed segment can be regenerated after the process restarts.
         * Existing rows receive blank text and are therefore not retryable.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE audio_segments ADD COLUMN segmentText TEXT NOT NULL DEFAULT ''"
                )
                database.execSQL(
                    "ALTER TABLE audio_segments ADD COLUMN failureReason TEXT"
                )
                database.execSQL(
                    "ALTER TABLE audio_segments ADD COLUMN attemptCount INTEGER NOT NULL DEFAULT 0"
                )
                database.execSQL(
                    "ALTER TABLE audio_segments ADD COLUMN lastAttemptAt INTEGER"
                )
            }
        }

        /**
         * Version 5 adds segment titles and summaries. Existing rows keep all
         * audio and text; blank titles are filled locally during reconcile.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE audio_segments ADD COLUMN segmentTitle TEXT NOT NULL DEFAULT ''"
                )
                database.execSQL(
                    "ALTER TABLE audio_segments ADD COLUMN segmentSummary TEXT NOT NULL DEFAULT ''"
                )
                database.execSQL(
                    "ALTER TABLE audio_segments ADD COLUMN segmentTitleSource TEXT NOT NULL DEFAULT 'LOCAL'"
                )
                database.execSQL(
                    "ALTER TABLE audio_segments ADD COLUMN titleManuallyEdited INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        /**
         * Version 6 adds the pin timestamp. Existing articles stay unpinned
         * (NULL) and keep their rows, segments and playback progress.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE audio_items ADD COLUMN pinnedAt INTEGER"
                )
            }
        }

        @Volatile
        private var instance: AudioDatabase? = null

        fun getInstance(context: Context): AudioDatabase =
            instance ?: synchronized(this) {
                instance ?: newDatabase(context.applicationContext, DATABASE_NAME).also {
                    instance = it
                }
            }

        fun newDatabase(context: Context, databaseName: String): AudioDatabase =
            Room.databaseBuilder(context, AudioDatabase::class.java, databaseName)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .build()
    }
}
