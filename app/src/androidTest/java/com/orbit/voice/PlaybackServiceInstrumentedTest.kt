package com.orbit.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
// Keep the denied-state playback assertion ahead of the permission-grant test.
// The test assertion verifies the ADB permission setup before playback starts.
class PlaybackServiceInstrumentedTest {
    @Test
    fun a_servicePlaysPausesResumesChangesSpeedAndClearsFileBeforeDeletion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioFile = File.createTempFile("orbit-playback-test-", ".wav", context.cacheDir)
        InstrumentationRegistry.getInstrumentation().context.assets.open("playback_test.wav").use { input ->
            audioFile.outputStream().use { output -> input.copyTo(output) }
        }

        var releaseCurrentController: (() -> Unit)? = null
        fun connect(): MediaController {
            val future: ListenableFuture<MediaController> = onMain {
                MediaController.Builder(
                    context,
                    SessionToken(context, ComponentName(context, PlaybackService::class.java))
                ).buildAsync()
            }
            val controller = future.get(15, TimeUnit.SECONDS)
            releaseCurrentController = { onMain { MediaController.releaseFuture(future) } }
            return controller
        }

        if (android.os.Build.VERSION.SDK_INT >= 33) {
            // The workflow revokes this permission before Instrumentation starts.
            // Runtime revocation here would kill this process and AndroidJUnitRunner.
            assertEquals(
                PackageManager.PERMISSION_DENIED,
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            )
        }

        try {
            var controller = connect()
            assertTrue(onMain {
                controller.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) &&
                    controller.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)
            })

            onMain {
                controller.setRepeatMode(Player.REPEAT_MODE_ONE)
                controller.setMediaItem(
                    MediaItem.Builder()
                        .setMediaId(PlaybackStateRules.mediaId("article-test", 2))
                        .setUri(Uri.fromFile(audioFile))
                        .setMediaMetadata(
                            androidx.media3.common.MediaMetadata.Builder()
                                .setTitle("ORBIT QA media notification test")
                                .setDisplayTitle("ORBIT QA media notification test")
                                .setArtist("ORBIT AUDIO")
                                .setIsPlayable(true)
                                .build()
                        )
                        .build()
                )
                controller.prepare()
                controller.play()
            }

            assertTrue(
                "A valid local WAV must reach READY and genuinely enter the playing state",
                awaitControllerState {
                    controller.playbackState == Player.STATE_READY &&
                        controller.duration > 0L &&
                        controller.isPlaying
                }
            )

            assertTrue(
                "MediaSessionService must publish a transport notification even when ordinary notifications are denied",
                awaitMediaNotification(context, "ORBIT QA media notification test")
            )

            onMain { controller.pause() }
            assertTrue(
                "Pause must change the real player state",
                awaitControllerState {
                    !controller.isPlaying && controller.playbackState == Player.STATE_READY
                }
            )

            onMain { controller.setPlaybackParameters(androidx.media3.common.PlaybackParameters(1.5f)) }
            assertEquals(1.5f, onMain { controller.playbackParameters.speed }, 0.001f)

            onMain { controller.play() }
            assertTrue("Resume must return to real playback", awaitControllerState { controller.isPlaying })

            // Releasing an Activity-side Controller must not release the Service-owned player.
            releaseCurrentController?.invoke()
            releaseCurrentController = null
            controller = connect()
            assertTrue(
                "A new Controller must reconnect to the still-playing Service session",
                awaitControllerState {
                    controller.currentMediaItem?.mediaId == "article-test|2" && controller.isPlaying
                }
            )
            assertEquals(1.5f, onMain { controller.playbackParameters.speed }, 0.001f)

            val cleared = runBlocking {
                withContext(Dispatchers.Main) {
                    PlaybackCoordinator.clearIfPlayingArticleAndAwait(controller, "article-test")
                }
            }
            assertTrue("The matching article media must be cleared", cleared)
            assertNull(onMain { controller.currentMediaItem })
            assertEquals(Player.STATE_IDLE, onMain { controller.playbackState })
            assertFalse(onMain { controller.isPlaying })

            // The backing file is deleted only after the Controller has observed detachment.
            assertTrue("The test media file should be deletable after player detachment", audioFile.delete())
            assertFalse(audioFile.exists())
        } finally {
            releaseCurrentController?.invoke()
            audioFile.delete()
        }
    }

    @Test
    fun b_playbackControllerFacadeConnectsAndDisconnectsWithoutOwningPlayer() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as OrbitVoiceApplication
        val playbackController = PlaybackController(
            context,
            PlaybackQueueFactory(app.audioRepository)
        )
        try {
            withContext(Dispatchers.Main.immediate) { playbackController.connect() }
            val connected = withTimeout(15_000L) {
                playbackController.mediaController.first { it != null }
            }
            assertTrue(connected != null)
            withContext(Dispatchers.Main.immediate) { playbackController.disconnect() }
            assertNull(playbackController.mediaController.value)
        } finally {
            withContext(Dispatchers.Main.immediate) { playbackController.disconnect() }
        }
    }

    @Test
    fun c_manifestDeclaresNotificationPermissionAndPlatformGrantCanBeToggled() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val context = ApplicationProvider.getApplicationContext<Context>()
        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        assertTrue(packageInfo.requestedPermissions.orEmpty().contains(Manifest.permission.POST_NOTIFICATIONS))

        // The workflow prepares the denied state before launching the test runner.
        // Granting is safe in-process; revoking is not, because Android kills the target process.
        assertEquals(
            PackageManager.PERMISSION_DENIED,
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
        )
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.POST_NOTIFICATIONS
        )
        assertEquals(
            PackageManager.PERMISSION_GRANTED,
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
        )
    }

    @Test
    fun d_pausedSeekPersistsDestinationWithoutStartingPlayback() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as OrbitVoiceApplication
        val repository = app.audioRepository
        val item = repository.createItem("暂停 Seek 进度验证", 1)
        repository.saveSegment(item.id, 1, byteArrayOf(
            0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64
        ) + ByteArray(512) { (it % 251).toByte() })
        val audioFile = File.createTempFile("orbit-paused-seek-", ".wav", context.cacheDir)
        InstrumentationRegistry.getInstrumentation().context.assets.open("playback_test.wav").use { input ->
            audioFile.outputStream().use { output -> input.copyTo(output) }
        }
        val progressStore = PlaybackProgressStore(AudioDatabase.getInstance(context), repository)
        val future = onMain {
            MediaController.Builder(
                context,
                SessionToken(context, ComponentName(context, PlaybackService::class.java))
            ).buildAsync()
        }
        val controller = future.get(15, TimeUnit.SECONDS)
        try {
            onMain {
                controller.setMediaItem(
                    MediaItem.Builder()
                        .setMediaId(PlaybackStateRules.mediaId(item.id, 1))
                        .setUri(Uri.fromFile(audioFile))
                        .build()
                )
                controller.prepare()
            }
            assertTrue("The local test media must become ready", awaitControllerState {
                controller.playbackState == Player.STATE_READY && controller.duration > 300L
            })
            onMain { controller.pause() }
            assertTrue("The player must remain paused before seeking", awaitControllerState {
                !controller.playWhenReady && !controller.isPlaying
            })

            val targetPositionMs = minOf(500L, onMain { controller.duration / 2L })
            onMain { controller.seekTo(targetPositionMs) }
            withTimeout(5_000L) {
                while (progressStore.get(item.id)?.positionMs != targetPositionMs) {
                    delay(25L)
                }
            }

            val persisted = progressStore.get(item.id)
            assertEquals("The persisted position must be the seek destination", targetPositionMs, persisted?.positionMs)
            assertFalse("A paused seek must persist paused intent", persisted?.wasPlaying ?: true)
            assertFalse("Seeking must not start playback", onMain {
                controller.playWhenReady || controller.isPlaying
            })
        } finally {
            onMain { MediaController.releaseFuture(future) }
            audioFile.delete()
            repository.deleteItem(item.id)
        }
    }

    @Test
    fun e_pausedPlayerErrorAdvancesQueueWithoutStartingPlayback() = runBlocking {
        assertErrorRecoveryPreservesPlayIntent(shouldPlay = false)
    }

    @Test
    fun f_playingPlayerErrorAdvancesQueueAndContinuesPlayback() = runBlocking {
        assertErrorRecoveryPreservesPlayIntent(shouldPlay = true)
    }

    private suspend fun assertErrorRecoveryPreservesPlayIntent(shouldPlay: Boolean) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioFile = File.createTempFile("orbit-error-recovery-", ".wav", context.cacheDir)
        InstrumentationRegistry.getInstrumentation().context.assets.open("playback_test.wav").use { input ->
            audioFile.outputStream().use { output -> input.copyTo(output) }
        }
        val missingFile = File(context.cacheDir, "orbit-intentionally-missing-error-recovery.wav")
        missingFile.delete()
        val future = onMain {
            MediaController.Builder(
                context,
                SessionToken(context, ComponentName(context, PlaybackService::class.java))
            ).buildAsync()
        }
        val controller = future.get(15, TimeUnit.SECONDS)
        try {
            onMain {
                controller.setMediaItems(
                    listOf(
                        MediaItem.Builder()
                            .setMediaId("error-recovery|1")
                            .setUri(Uri.fromFile(missingFile))
                            .build(),
                        MediaItem.Builder()
                            .setMediaId("error-recovery|2")
                            .setUri(Uri.fromFile(audioFile))
                            .build()
                    )
                )
                if (shouldPlay) controller.play() else controller.pause()
                controller.prepare()
            }
            assertTrue("A failed first item must advance to the next queued item", awaitControllerState(15_000L) {
                controller.currentMediaItem?.mediaId == "error-recovery|2" &&
                    controller.playbackState == Player.STATE_READY
            })
            if (shouldPlay) {
                assertTrue("A previously playing queue must resume after error recovery", awaitControllerState {
                    controller.isPlaying
                })
            } else {
                assertFalse("A previously paused queue must remain paused after error recovery", onMain {
                    controller.playWhenReady || controller.isPlaying
                })
            }
        } finally {
            onMain { MediaController.releaseFuture(future) }
            audioFile.delete()
        }
    }

    private fun awaitMediaNotification(context: Context, expectedTitle: String): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        val deadline = SystemClock.uptimeMillis() + 10_000L
        while (SystemClock.uptimeMillis() < deadline) {
            val found = manager.activeNotifications.any { entry ->
                val notification = entry.notification
                notification.category == Notification.CATEGORY_TRANSPORT &&
                    notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                        ?.contains(expectedTitle) == true
            }
            if (found) return true
            SystemClock.sleep(100L)
        }
        return false
    }

    private fun awaitControllerState(
        timeoutMs: Long = 10_000L,
        predicate: () -> Boolean
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (onMain(predicate)) return true
            SystemClock.sleep(25L)
        }
        return onMain(predicate)
    }

    private fun <T> onMain(block: () -> T): T {
        val result = AtomicReference<T>()
        val failure = AtomicReference<Throwable>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            try {
                result.set(block())
            } catch (error: Throwable) {
                failure.set(error)
            }
        }
        failure.get()?.let { throw AssertionError("Main-thread operation failed", it) }
        return result.get()
    }
}
