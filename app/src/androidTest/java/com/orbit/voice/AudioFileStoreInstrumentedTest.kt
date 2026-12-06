package com.orbit.voice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioFileStoreInstrumentedTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun writesAndReadsFromPersistentFilesDirectory() {
        val store = AudioFileStore(context)
        val bytes = validMp3()
        val saved = store.writeSegment("file-test", 1, bytes)

        assertTrue(saved.file.canonicalPath.startsWith(context.filesDir.canonicalPath))
        assertFalse(saved.file.canonicalPath.startsWith(context.cacheDir.canonicalPath))
        assertArrayEquals(bytes, saved.file.readBytes())
        assertTrue(saved.relativePath.startsWith("audio/file-test/"))
        store.deleteContent("file-test")
    }

    @Test
    fun rejectsJsonPayloadAndCleansFailedTemporaryWrite() {
        val store = AudioFileStore(context)
        try {
            store.writeSegment("json-test", 1, """{"error":"unauthorized"}""".toByteArray())
            fail("JSON must not be saved as MP3")
        } catch (_: java.io.IOException) {
            // Expected: reject before creating the destination.
        }
        val folder = java.io.File(context.filesDir, "audio/json-test")
        assertFalse(folder.exists())
        store.cleanupTemporaryFiles()
    }

    @Test
    fun rejectsTraversalAndDeletingOneContentDoesNotTouchAnother() {
        val store = AudioFileStore(context)
        try {
            store.resolveRelativePath("audio/../../shared/important.mp3")
            fail("Traversal path should be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        val first = store.writeSegment("first-content", 1, validMp3())
        val second = store.writeSegment("second-content", 1, validMp3())
        assertTrue(store.deleteContent("first-content"))
        assertFalse(first.file.exists())
        assertTrue(second.file.exists())
        store.deleteContent("second-content")
    }


    @Test
    fun directoryWriteFailureDoesNotLeavePartialAudio() {
        val root = java.io.File(context.filesDir, "audio")
        assertTrue(root.exists() || root.mkdirs())
        val blocker = java.io.File(root, "write-failure")
        blocker.writeText("not a directory")
        val store = AudioFileStore(context)
        try {
            store.writeSegment("write-failure", 1, validMp3())
            fail("A file used as the content directory must fail")
        } catch (_: java.io.IOException) {
            // Expected; the failed write must not leave a partial file.
        }
        assertTrue(blocker.isFile)
        assertTrue(blocker.listFiles().isNullOrEmpty())
        blocker.delete()
    }

    @Test
    fun separateStoreInstancesForSameDirectoryShareTemporaryFileLock() {
        val first = AudioFileStore(context)
        val second = AudioFileStore(context)
        val directory = java.io.File(context.filesDir, "audio/shared-lock-test").apply { mkdirs() }
        val part = java.io.File(directory, ".segment_0001.mp3.test.part").apply { writeText("partial") }
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val cleanupStarted = java.util.concurrent.CountDownLatch(1)
        val cleanupDone = java.util.concurrent.atomic.AtomicBoolean(false)
        val writer = Thread {
            first.withDirectoryLockForTest {
                entered.countDown()
                release.await()
            }
        }
        writer.start()
        assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val cleaner = Thread { cleanupStarted.countDown(); second.cleanupTemporaryFiles(); cleanupDone.set(true) }
        cleaner.start()
        assertTrue(cleanupStarted.await(5, java.util.concurrent.TimeUnit.SECONDS))
        try {
            assertFalse(cleanupDone.get())
            assertTrue(part.exists())
        } finally {
            release.countDown()
        }
        writer.join(5000)
        cleaner.join(5000)
        assertTrue(cleanupDone.get())
        assertFalse(part.exists())
        first.deleteContent("shared-lock-test")
    }

    private fun validMp3(): ByteArray = byteArrayOf(
        0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64
    ) + ByteArray(512) { it.toByte() }
}
