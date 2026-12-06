package com.orbit.voice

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
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class PlaybackServiceInstrumentedTest {
    @Test
    fun servicePlaysPausesResumesChangesSpeedAndClearsFileBeforeDeletion() {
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
