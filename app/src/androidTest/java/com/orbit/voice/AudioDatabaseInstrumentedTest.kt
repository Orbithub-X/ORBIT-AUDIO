package com.orbit.voice

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioDatabaseInstrumentedTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun insertsQueriesOrdersUpdatesAndCascadesSegments() = runBlocking {
        val name = "audio-crud-test.db"
        context.deleteDatabase(name)
        val db = AudioDatabase.newDatabase(context, name)
        try {
            val dao = db.audioDao()
            val item = AudioItemEntity(
                id = "item-crud", title = "测试内容", createdAt = 1L, updatedAt = 1L,
                status = AudioItemStatus.GENERATING, totalSegments = 2, completedSegments = 0
            )
            dao.insertItem(item)
            dao.insertSegment(segment(item.id, 2))
            dao.insertSegment(segment(item.id, 1))

            val items = dao.getAllItems()
            assertEquals(1, items.size)
            assertEquals(item.id, items.first().id)

            val ordered = dao.getSegments(item.id)
            assertEquals(listOf(1, 2), ordered.map { it.segmentIndex })
            assertTrue(runCatching { dao.insertSegment(segment(item.id, 1).copy(id = "${item.id}-duplicate-1")) }.isFailure)

            dao.updateItem(item.copy(status = AudioItemStatus.COMPLETED, completedSegments = 2))
            assertEquals(AudioItemStatus.COMPLETED, dao.getItem(item.id)?.status)

            db.playbackProgressDao().upsert(
                PlaybackProgressEntity(item.id, 2, 12_345L, 1.25f, false, 99L)
            )
            assertEquals(12_345L, db.playbackProgressDao().get(item.id)?.positionMs)

            dao.deleteItemById(item.id)
            assertTrue(dao.getSegments(item.id).isEmpty())
            assertTrue(db.playbackProgressDao().get(item.id) == null)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrationFromVersionOnePreservesExistingAudioRows() {
        val name = "audio-migration-test.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val legacy = SQLiteDatabase.openOrCreateDatabase(file, null)
        legacy.execSQL(
            """CREATE TABLE audio_items (
                id TEXT NOT NULL PRIMARY KEY,
                title TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL,
                status TEXT NOT NULL,
                totalSegments INTEGER NOT NULL,
                completedSegments INTEGER NOT NULL
            )"""
        )
        legacy.execSQL(
            """CREATE TABLE audio_segments (
                id TEXT NOT NULL PRIMARY KEY,
                audioItemId TEXT NOT NULL,
                segmentIndex INTEGER NOT NULL,
                relativePath TEXT NOT NULL,
                status TEXT NOT NULL,
                fileSizeBytes INTEGER NOT NULL,
                durationMs INTEGER,
                createdAt INTEGER NOT NULL,
                FOREIGN KEY(audioItemId) REFERENCES audio_items(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        legacy.execSQL("CREATE INDEX index_audio_segments_audioItemId ON audio_segments(audioItemId)")
        legacy.execSQL(
            "CREATE UNIQUE INDEX index_audio_segments_audioItemId_segmentIndex ON audio_segments(audioItemId, segmentIndex)"
        )
        legacy.execSQL(
            "INSERT INTO audio_items VALUES ('legacy-item','既有条目',10,20,'COMPLETED',1,1)"
        )
        legacy.execSQL(
            "INSERT INTO audio_segments VALUES ('legacy-item-1','legacy-item',1,'audio/legacy-item/segment_0001.mp3','COMPLETED',512,NULL,10)"
        )
        legacy.version = 1
        legacy.close()

        val db = AudioDatabase.newDatabase(context, name)
        try {
            val preserved = runBlocking { db.audioDao().getItem("legacy-item") }
            assertNotNull(preserved)
            assertEquals("既有条目", preserved?.title)
            assertEquals("audio/legacy-item/segment_0001.mp3",
                runBlocking { db.audioDao().getSegments("legacy-item") }.single().relativePath)
            assertEquals(6, db.openHelper.readableDatabase.version)
            val cursor = db.openHelper.readableDatabase.query(
                "PRAGMA index_list('audio_items')", emptyArray()
            )
            var foundUpdatedIndex = false
            cursor.use {
                while (it.moveToNext()) {
                    if (it.getString(it.getColumnIndexOrThrow("name")) == "index_audio_items_updatedAt") {
                        foundUpdatedIndex = true
                    }
                }
            }
            assertTrue(foundUpdatedIndex)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrationFromVersionTwoPreservesExistingAudioRowsAndAddsProgressTable() {
        val name = "audio-migration-v2-v3-test.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val legacy = SQLiteDatabase.openOrCreateDatabase(file, null)
        legacy.execSQL(
            """CREATE TABLE audio_items (
                id TEXT NOT NULL PRIMARY KEY,
                title TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL,
                status TEXT NOT NULL,
                totalSegments INTEGER NOT NULL,
                completedSegments INTEGER NOT NULL
            )"""
        )
        legacy.execSQL(
            """CREATE TABLE audio_segments (
                id TEXT NOT NULL PRIMARY KEY,
                audioItemId TEXT NOT NULL,
                segmentIndex INTEGER NOT NULL,
                relativePath TEXT NOT NULL,
                status TEXT NOT NULL,
                fileSizeBytes INTEGER NOT NULL,
                durationMs INTEGER,
                createdAt INTEGER NOT NULL,
                FOREIGN KEY(audioItemId) REFERENCES audio_items(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        legacy.execSQL("CREATE INDEX index_audio_items_updatedAt ON audio_items(updatedAt)")
        legacy.execSQL("CREATE INDEX index_audio_segments_audioItemId ON audio_segments(audioItemId)")
        legacy.execSQL("CREATE UNIQUE INDEX index_audio_segments_audioItemId_segmentIndex ON audio_segments(audioItemId, segmentIndex)")
        legacy.execSQL("INSERT INTO audio_items VALUES ('v2-item','v2 existing article',10,20,'COMPLETED',1,1)")
        legacy.execSQL("INSERT INTO audio_segments VALUES ('v2-item-1','v2-item',1,'audio/v2-item/segment_0001.mp3','COMPLETED',512,NULL,10)")
        legacy.version = 2
        legacy.close()

        val db = AudioDatabase.newDatabase(context, name)
        try {
            val item = runBlocking { db.audioDao().getItem("v2-item") }
            val segment = runBlocking { db.audioDao().getSegments("v2-item") }.single()
            assertNotNull(item)
            assertEquals("v2 existing article", item?.title)
            assertEquals("audio/v2-item/segment_0001.mp3", segment.relativePath)
            assertEquals(6, db.openHelper.readableDatabase.version)

            val tables = db.openHelper.readableDatabase.query(
                "SELECT name FROM sqlite_master WHERE type='table' AND name='playback_progress'"
            )
            tables.use { assertTrue(it.moveToFirst()) }
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrationFromVersionThreePreservesRowsAndAddsRetryColumns() {
        val name = "audio-migration-v3-v4-test.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val legacy = SQLiteDatabase.openOrCreateDatabase(file, null)
        legacy.execSQL(
            """CREATE TABLE audio_items (
                id TEXT NOT NULL PRIMARY KEY,
                title TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL,
                status TEXT NOT NULL,
                totalSegments INTEGER NOT NULL,
                completedSegments INTEGER NOT NULL
            )"""
        )
        legacy.execSQL(
            """CREATE TABLE audio_segments (
                id TEXT NOT NULL PRIMARY KEY,
                audioItemId TEXT NOT NULL,
                segmentIndex INTEGER NOT NULL,
                relativePath TEXT NOT NULL,
                status TEXT NOT NULL,
                fileSizeBytes INTEGER NOT NULL,
                durationMs INTEGER,
                createdAt INTEGER NOT NULL,
                FOREIGN KEY(audioItemId) REFERENCES audio_items(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        legacy.execSQL(
            """CREATE TABLE playback_progress (
                audioItemId TEXT NOT NULL PRIMARY KEY,
                segmentIndex INTEGER NOT NULL,
                positionMs INTEGER NOT NULL,
                playbackSpeed REAL NOT NULL,
                wasPlaying INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL,
                FOREIGN KEY(audioItemId) REFERENCES audio_items(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        legacy.execSQL("CREATE INDEX index_audio_items_updatedAt ON audio_items(updatedAt)")
        legacy.execSQL("CREATE INDEX index_audio_segments_audioItemId ON audio_segments(audioItemId)")
        legacy.execSQL("CREATE UNIQUE INDEX index_audio_segments_audioItemId_segmentIndex ON audio_segments(audioItemId, segmentIndex)")
        legacy.execSQL("CREATE INDEX index_playback_progress_updatedAt ON playback_progress(updatedAt)")
        legacy.execSQL("INSERT INTO audio_items VALUES ('v3-item','v3 existing article',10,20,'PARTIAL',2,1)")
        legacy.execSQL("INSERT INTO audio_segments VALUES ('v3-item-1','v3-item',1,'audio/v3-item/segment_0001.mp3','COMPLETED',512,NULL,10)")
        legacy.execSQL("INSERT INTO audio_segments VALUES ('v3-item-2','v3-item',2,'audio/v3-item/segment_0002.mp3','FAILED',0,NULL,10)")
        legacy.version = 3
        legacy.close()

        val db = AudioDatabase.newDatabase(context, name)
        try {
            val segments = runBlocking { db.audioDao().getSegments("v3-item") }
            assertEquals(2, segments.size)
            assertEquals("", segments[1].segmentText)
            assertEquals(0, segments[1].attemptCount)
            assertEquals(null, segments[1].failureReason)
            assertEquals(6, db.openHelper.readableDatabase.version)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun migrationFromVersionFourPreservesRowsAndAddsTitleColumns() {
        val name = "audio-migration-v4-v5-test.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val legacy = SQLiteDatabase.openOrCreateDatabase(file, null)
        legacy.execSQL(
            """CREATE TABLE audio_items (
                id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL,
                createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                status TEXT NOT NULL, totalSegments INTEGER NOT NULL,
                completedSegments INTEGER NOT NULL
            )"""
        )
        legacy.execSQL(
            """CREATE TABLE audio_segments (
                id TEXT NOT NULL PRIMARY KEY, audioItemId TEXT NOT NULL,
                segmentIndex INTEGER NOT NULL, relativePath TEXT NOT NULL,
                status TEXT NOT NULL, fileSizeBytes INTEGER NOT NULL,
                durationMs INTEGER, createdAt INTEGER NOT NULL,
                segmentText TEXT NOT NULL DEFAULT '', failureReason TEXT,
                attemptCount INTEGER NOT NULL DEFAULT 0, lastAttemptAt INTEGER,
                FOREIGN KEY(audioItemId) REFERENCES audio_items(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        legacy.execSQL(
            """CREATE TABLE playback_progress (
                audioItemId TEXT NOT NULL PRIMARY KEY, segmentIndex INTEGER NOT NULL,
                positionMs INTEGER NOT NULL, playbackSpeed REAL NOT NULL,
                wasPlaying INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                FOREIGN KEY(audioItemId) REFERENCES audio_items(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        legacy.execSQL("CREATE INDEX index_audio_items_updatedAt ON audio_items(updatedAt)")
        legacy.execSQL("CREATE INDEX index_audio_segments_audioItemId ON audio_segments(audioItemId)")
        legacy.execSQL("CREATE UNIQUE INDEX index_audio_segments_audioItemId_segmentIndex ON audio_segments(audioItemId, segmentIndex)")
        legacy.execSQL("CREATE INDEX index_playback_progress_updatedAt ON playback_progress(updatedAt)")
        legacy.execSQL("INSERT INTO audio_items VALUES ('v4-item','v4 existing article',10,20,'COMPLETED',1,1)")
        legacy.execSQL("INSERT INTO audio_segments VALUES ('v4-item-1','v4-item',1,'audio/v4-item/segment_0001.mp3','COMPLETED',512,NULL,10,'既有正文',NULL,1,10)")
        legacy.version = 4
        legacy.close()

        val db = AudioDatabase.newDatabase(context, name)
        try {
            val segment = runBlocking { db.audioDao().getSegments("v4-item") }.single()
            assertEquals("既有正文", segment.segmentText)
            assertEquals("", segment.segmentTitle)
            assertEquals(SegmentTitleSource.LOCAL, segment.segmentTitleSource)
            assertEquals(false, segment.titleManuallyEdited)
            assertEquals(6, db.openHelper.readableDatabase.version)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun searchMatchesTitleSegmentFieldsAndBodyWithoutDuplicates() = runBlocking {
        val name = "audio-search-test.db"
        context.deleteDatabase(name)
        val db = AudioDatabase.newDatabase(context, name)
        try {
            val dao = db.audioDao()
            val first = AudioItemEntity("search-1", "雪山来信", 1L, 2L, AudioItemStatus.COMPLETED, 2, 2)
            val second = AudioItemEntity("search-2", "海边日记", 1L, 3L, AudioItemStatus.COMPLETED, 1, 1)
            dao.insertItem(first); dao.insertItem(second)
            dao.insertSegment(segment(first.id, 1).copy(segmentTitle = "出发", segmentSummary = "整理行囊", segmentText = "清晨的雪山很安静"))
            dao.insertSegment(segment(first.id, 2).copy(segmentTitle = "雪山之巅", segmentSummary = "登顶", segmentText = "风很大"))
            dao.insertSegment(segment(second.id, 1).copy(segmentTitle = "潮汐", segmentSummary = "看海", segmentText = "浪花拍岸"))

            suspend fun ids(keyword: String) =
                dao.observeSearchItems(LibrarySearchRules.likePattern(keyword)!!).first().map { it.id }

            assertEquals(listOf(first.id), ids("雪山"))
            assertEquals(listOf(first.id), ids("整理行囊"))
            assertEquals(listOf(second.id), ids("浪花"))
            assertTrue(ids("不存在").isEmpty())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }


    @Test
    fun migrationFromVersionFivePreservesRowsAndAddsPinColumn() {
        val name = "audio-migration-v5-v6-test.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val legacy = SQLiteDatabase.openOrCreateDatabase(file, null)
        legacy.execSQL(
            """CREATE TABLE audio_items (
                id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL,
                createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                status TEXT NOT NULL, totalSegments INTEGER NOT NULL,
                completedSegments INTEGER NOT NULL
            )"""
        )
        legacy.execSQL(
            """CREATE TABLE audio_segments (
                id TEXT NOT NULL PRIMARY KEY, audioItemId TEXT NOT NULL,
                segmentIndex INTEGER NOT NULL, relativePath TEXT NOT NULL,
                status TEXT NOT NULL, fileSizeBytes INTEGER NOT NULL,
                durationMs INTEGER, createdAt INTEGER NOT NULL,
                segmentText TEXT NOT NULL DEFAULT '', failureReason TEXT,
                attemptCount INTEGER NOT NULL DEFAULT 0, lastAttemptAt INTEGER,
                segmentTitle TEXT NOT NULL DEFAULT '',
                segmentSummary TEXT NOT NULL DEFAULT '',
                segmentTitleSource TEXT NOT NULL DEFAULT 'LOCAL',
                titleManuallyEdited INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY(audioItemId) REFERENCES audio_items(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        legacy.execSQL(
            """CREATE TABLE playback_progress (
                audioItemId TEXT NOT NULL PRIMARY KEY, segmentIndex INTEGER NOT NULL,
                positionMs INTEGER NOT NULL, playbackSpeed REAL NOT NULL,
                wasPlaying INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                FOREIGN KEY(audioItemId) REFERENCES audio_items(id)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )"""
        )
        legacy.execSQL("CREATE INDEX index_audio_items_updatedAt ON audio_items(updatedAt)")
        legacy.execSQL("CREATE INDEX index_audio_segments_audioItemId ON audio_segments(audioItemId)")
        legacy.execSQL("CREATE UNIQUE INDEX index_audio_segments_audioItemId_segmentIndex ON audio_segments(audioItemId, segmentIndex)")
        legacy.execSQL("CREATE INDEX index_playback_progress_updatedAt ON playback_progress(updatedAt)")
        legacy.execSQL("INSERT INTO audio_items VALUES ('v5-item','v5 existing article',10,20,'COMPLETED',1,1)")
        legacy.execSQL("INSERT INTO audio_segments VALUES ('v5-item-1','v5-item',1,'audio/v5-item/segment_0001.mp3','COMPLETED',512,NULL,10,'既有正文',NULL,1,10,'标题','摘要','LOCAL',0)")
        legacy.execSQL("INSERT INTO playback_progress VALUES ('v5-item',1,3456,1.0,0,99)")
        legacy.version = 5
        legacy.close()

        val db = AudioDatabase.newDatabase(context, name)
        try {
            val item = runBlocking { db.audioDao().getItem("v5-item") }
            assertEquals("v5 existing article", item?.title)
            assertEquals(null, item?.pinnedAt)
            assertEquals("既有正文", runBlocking { db.audioDao().getSegments("v5-item") }.single().segmentText)
            assertEquals(3456L, runBlocking { db.playbackProgressDao().get("v5-item") }?.positionMs)
            assertEquals(6, db.openHelper.readableDatabase.version)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun pinnedItemsSortFirstByPinTimeAndUnpinRestoresOrder() = runBlocking {
        val name = "audio-pin-test.db"
        context.deleteDatabase(name)
        val db = AudioDatabase.newDatabase(context, name)
        try {
            val dao = db.audioDao()
            dao.insertItem(AudioItemEntity("old", "旧文章", 1L, 100L, AudioItemStatus.COMPLETED, 1, 1))
            dao.insertItem(AudioItemEntity("new", "新文章", 2L, 200L, AudioItemStatus.COMPLETED, 1, 1))
            dao.insertItem(AudioItemEntity("mid", "中间文章", 3L, 150L, AudioItemStatus.COMPLETED, 1, 1))
            assertEquals(listOf("new", "mid", "old"), dao.getAllItems().map { it.id })

            dao.setPinnedAt("old", 1000L)
            assertEquals(listOf("old", "new", "mid"), dao.getAllItems().map { it.id })

            dao.setPinnedAt("mid", 2000L)
            assertEquals(listOf("mid", "old", "new"), dao.getAllItems().map { it.id })

            dao.setPinnedAt("mid", null)
            dao.setPinnedAt("old", null)
            assertEquals(listOf("new", "mid", "old"), dao.getAllItems().map { it.id })
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private fun segment(itemId: String, index: Int) = AudioSegmentEntity(
        id = "$itemId-$index",
        audioItemId = itemId,
        segmentIndex = index,
        relativePath = "audio/$itemId/segment_%04d.mp3".format(index),
        status = AudioSegmentStatus.COMPLETED,
        fileSizeBytes = 128,
        durationMs = null,
        createdAt = index.toLong()
    )
}
