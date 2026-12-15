package com.orbit.voice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioRepositoryInstrumentedTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun successfulSegmentRemainsWhenLaterGenerationFails() = runBlocking {
        withRepository("audio-repository-partial.db") { db, store, repository ->
            val item = repository.createItem("三段中文内容", listOf("第一段", "第二段", "第三段"))
            val first = repository.saveSegment(item.id, 1, validMp3())
            repository.recordSegmentAttempt(item.id, 2)
            repository.markSegmentFailed(item.id, 2, "服务限流")
            repository.markGenerationFailed(item.id)

            assertTrue(store.resolveRelativePath(first.relativePath).exists())
            val refreshed = repository.getItem(item.id)
            assertEquals(AudioItemStatus.PARTIAL, refreshed?.status)
            assertEquals(1, refreshed?.completedSegments)
            val segments = repository.getSegments(item.id)
            assertEquals(3, segments.size)
            assertEquals(
                listOf(AudioSegmentStatus.COMPLETED, AudioSegmentStatus.FAILED, AudioSegmentStatus.PENDING),
                segments.map { it.status }
            )
            assertEquals(listOf("第一段", "第二段", "第三段"), segments.map { it.segmentText })
            assertEquals("服务限流", segments[1].failureReason)
            assertEquals(1, segments[1].attemptCount)
        }
    }

    @Test
    fun cancellationMarksPendingSegmentsInterruptedAndPreservesCompletedAudio() = runBlocking {
        withRepository("audio-repository-cancel.db") { _, store, repository ->
            val item = repository.createItem("取消后保留已完成分段", 3)
            val saved = repository.saveSegment(item.id, 1, validMp3())

            repository.markGenerationInterrupted(item.id)

            val refreshed = repository.getItem(item.id)
            assertEquals(AudioItemStatus.PARTIAL, refreshed?.status)
            assertEquals(1, refreshed?.completedSegments)
            val segments = repository.getSegments(item.id)
            assertEquals(
                listOf(
                    AudioSegmentStatus.COMPLETED,
                    AudioSegmentStatus.INTERRUPTED,
                    AudioSegmentStatus.INTERRUPTED
                ),
                segments.map { it.status }
            )
            assertTrue(store.resolveRelativePath(saved.relativePath).isFile)
            assertTrue(repository.resolvePlayableFile(segments.first())?.isFile == true)
        }
    }

    @Test
    fun reconcileRecoversFileWrittenBeforeDatabaseInsert() = runBlocking {
        withRepository("audio-repository-recovery.db") { _, store, repository ->
            val item = repository.createItem("崩溃恢复", 2)
            store.writeSegment(item.id, 1, validMp3())

            repository.reconcile()
            val recovered = repository.getSegments(item.id)
            assertEquals(2, recovered.size)
            assertEquals(1, recovered.first().segmentIndex)
            assertEquals(AudioSegmentStatus.COMPLETED, recovered.first().status)
            assertEquals(AudioSegmentStatus.INTERRUPTED, recovered.last().status)
            assertEquals(AudioItemStatus.PARTIAL, repository.getItem(item.id)?.status)
        }
    }

    @Test
    fun reconcileMarksMissingFilesWithoutCrashing() = runBlocking {
        withRepository("audio-repository-missing.db") { _, store, repository ->
            val item = repository.createItem("丢失文件", 1)
            val segment = repository.saveSegment(item.id, 1, validMp3())
            store.resolveRelativePath(segment.relativePath).delete()

            repository.reconcile()
            val missing = repository.getSegments(item.id).first()
            assertEquals(AudioSegmentStatus.MISSING, missing.status)
            assertNotNull(repository.getItem(item.id))
        }
    }

    @Test
    fun deletingAudioIsSafeAndRemovesFilesAndRows() = runBlocking {
        withRepository("audio-repository-delete.db") { _, store, repository ->
            val item = repository.createItem("删除测试", 1)
            repository.saveSegment(item.id, 1, validMp3())
            val file = store.resolveRelativePath(repository.getSegments(item.id).first().relativePath)
            assertTrue(file.exists())

            repository.deleteItem(item.id)
            assertTrue(!file.exists())
            assertTrue(repository.getSegments(item.id).isEmpty())
            assertEquals(null, repository.getItem(item.id))
        }
    }


    @Test
    fun playbackQueueSortsCompletedSegmentsAndSkipsMissingFiles() = runBlocking {
        withRepository("audio-playback-queue.db") { _, store, repository ->
            val item = repository.createItem("队列排序", 3)
            repository.saveSegment(item.id, 1, validMp3())
            repository.saveSegment(item.id, 2, validMp3())
            repository.saveSegment(item.id, 3, validMp3())
            val segments = repository.getSegments(item.id)
            store.resolveRelativePath(segments.first { it.segmentIndex == 2 }.relativePath).delete()

            val queue = PlaybackQueueFactory(repository).buildArticleQueue(item.id, 2)
            assertNotNull(queue)
            assertEquals(
                listOf(
                    PlaybackStateRules.mediaId(item.id, 1),
                    PlaybackStateRules.mediaId(item.id, 3)
                ),
                queue?.items?.map { it.mediaId }
            )
            assertEquals(1, queue?.startIndex)
        }
    }

    @Test
    fun progressRestoreFallsBackToNearestRemainingPlayableSegment() = runBlocking {
        withRepository("audio-playback-progress-fallback.db") { db, store, repository ->
            val item = repository.createItem("最近有效分段", 3)
            repository.saveSegment(item.id, 1, validMp3())
            repository.saveSegment(item.id, 2, validMp3())
            repository.saveSegment(item.id, 3, validMp3())
            val second = repository.getSegments(item.id).first { it.segmentIndex == 2 }
            store.resolveRelativePath(second.relativePath).delete()

            val progressStore = PlaybackProgressStore(db, repository)
            progressStore.save(item.id, 2, 18_000L, 1.25f, false)
            val restored = progressStore.getMostRecentRestorable()

            assertNotNull(restored)
            assertEquals(1, restored?.segment?.segmentIndex)
            assertEquals(0L, restored?.progress?.positionMs)
            assertFalse(restored?.progress?.wasPlaying ?: true)
        }
    }

    @Test
    fun playbackProgressPersistsRestoresAndCascadesOnArticleDeletion() = runBlocking {
        withRepository("audio-playback-progress.db") { db, _, repository ->
            val item = repository.createItem("进度恢复", 2)
            repository.saveSegment(item.id, 1, validMp3())
            repository.saveSegment(item.id, 2, validMp3())
            val store = PlaybackProgressStore(db, repository)
            store.save(item.id, 2, 23_456L, 1.5f, false)

            val restored = store.getMostRecentRestorable()
            assertNotNull(restored)
            assertEquals(2, restored?.segment?.segmentIndex)
            assertEquals(23_456L, restored?.progress?.positionMs)
            assertEquals(1.5f, restored?.progress?.playbackSpeed)
            assertFalse(restored?.progress?.wasPlaying ?: true)

            repository.deleteItem(item.id)
            assertEquals(null, store.get(item.id))
        }
    }

    @Test
    fun roomAudioPersistenceDoesNotChangeP01EncryptedCredentials() = runBlocking {
        val credentials = SecureCredentialStore(context)
        val name = "audio-p0-1-compatibility.db"
        context.deleteDatabase(name)
        credentials.clear()
        credentials.save("https://example.workers.dev", "p0-1-test-password")
        val db = AudioDatabase.newDatabase(context, name)
        val store = AudioFileStore(context)
        val repository = AudioRepository(db, store)
        try {
            val item = repository.createItem("升级兼容性", 1)
            repository.saveSegment(item.id, 1, validMp3())

            val restored = credentials.load() as CredentialLoadResult.Restored
            assertEquals("https://example.workers.dev", restored.serverUrl)
            assertEquals("p0-1-test-password", restored.password)
            repository.deleteItem(item.id)
        } finally {
            runCatching { credentials.clear() }
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun recoveryWaitsBetweenFileDeletionAndRoomRowDeletion() = runBlocking {
        withRepository("audio-repository-coordinated-delete.db") { db, store, repository ->
            val item = repository.createItem("删除恢复互斥", 1)
            val segment = repository.saveSegment(item.id, 1, validMp3())
            val scope = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate
            )
            val controller = AudioOperationController(AudioOperationCoordinator(scope))
            val filesDeleted = kotlinx.coroutines.CompletableDeferred<Unit>()
            val allowRoomDelete = kotlinx.coroutines.CompletableDeferred<Unit>()
            val deletion = controller.runExclusive(scope) {
                check(store.deleteContent(item.id))
                filesDeleted.complete(Unit)
                allowRoomDelete.await()
                db.audioDao().deleteItemById(item.id)
            }
            filesDeleted.await()
            assertFalse(store.resolveRelativePath(segment.relativePath).exists())
            assertNotNull(repository.getItem(item.id))

            val recovery = controller.requestReconcile { repository.reconcile() }
            assertNotNull(recovery)
            assertNotNull(repository.getItem(item.id))
            allowRoomDelete.complete(Unit)
            deletion?.join()
            recovery?.join()

            assertEquals(null, repository.getItem(item.id))
            assertTrue(repository.getSegments(item.id).isEmpty())
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    private suspend fun withRepository(
        name: String,
        block: suspend (AudioDatabase, AudioFileStore, AudioRepository) -> Unit
    ) {
        context.deleteDatabase(name)
        val db = AudioDatabase.newDatabase(context, name)
        val store = AudioFileStore(context)
        val repository = AudioRepository(db, store)
        try {
            block(db, store, repository)
        } finally {
            runCatching {
                db.audioDao().getAllItems().forEach { store.deleteContent(it.id) }
            }
            db.close()
            context.deleteDatabase(name)
        }
    }

    private fun validMp3(): ByteArray = byteArrayOf(
        0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64
    ) + ByteArray(512) { (it % 251).toByte() }
}
