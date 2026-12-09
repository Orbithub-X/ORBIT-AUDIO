package com.orbit.voice

import android.Manifest
import android.util.Log
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
// Keep the denied-state playback assertion ahead of the permission-grant test.
// The test assertion verifies the ADB permission setup before playback starts.
@OptIn(UnstableApi::class)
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
                ).setConnectionHints(InternalControllerCapability.newConnectionHints()).buildAsync()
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
            ).setConnectionHints(InternalControllerCapability.newConnectionHints()).buildAsync()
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
            ).setConnectionHints(InternalControllerCapability.newConnectionHints()).buildAsync()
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


    @Test
    fun g_playingSeekPersistsDestinationAndPreservesPlayIntent() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as OrbitVoiceApplication
        val repository = app.audioRepository
        val item = repository.createItem("播放 Seek 进度验证", 1)
        val audioFile = File.createTempFile("orbit-playing-seek-", ".wav", context.cacheDir)
        InstrumentationRegistry.getInstrumentation().context.assets.open("playback_test.wav").use { input ->
            audioFile.outputStream().use { output -> input.copyTo(output) }
        }
        val progressStore = PlaybackProgressStore(AudioDatabase.getInstance(context), repository)
        val future = onMain {
            MediaController.Builder(
                context,
                SessionToken(context, ComponentName(context, PlaybackService::class.java))
            ).setConnectionHints(InternalControllerCapability.newConnectionHints()).buildAsync()
        }
        val controller = future.get(15, TimeUnit.SECONDS)

        suspend fun logPlaybackSnapshot(stage: String) {
            val player = onMain {
                "playWhenReady=${controller.playWhenReady}, " +
                    "isPlaying=${controller.isPlaying}, " +
                    "playbackState=${controller.playbackState}, " +
                    "currentPosition=${controller.currentPosition}, " +
                    "duration=${controller.duration}, " +
                    "mediaId=${controller.currentMediaItem?.mediaId}"
            }
            val saved = progressStore.get(item.id)
            Log.i(
                "ORBIT_SEEK_TEST",
                "uptimeMs=${SystemClock.uptimeMillis()} stage=$stage player={$player} " +
                    "db={positionMs=${saved?.positionMs}, wasPlaying=${saved?.wasPlaying}}"
            )
        }

        try {
            onMain {
                controller.setMediaItem(
                    MediaItem.Builder()
                        .setMediaId(PlaybackStateRules.mediaId(item.id, 1))
                        .setUri(Uri.fromFile(audioFile))
                        .build()
                )
                controller.prepare()
                controller.play()
            }
            assertTrue("The player must be actively playing before the seek", awaitControllerState {
                controller.playbackState == Player.STATE_READY && controller.isPlaying
            })
            logPlaybackSnapshot("before_seek")

            val targetPositionMs = minOf(500L, onMain { controller.duration / 2L })
            onMain { controller.seekTo(targetPositionMs) }
            logPlaybackSnapshot("immediately_after_seek")

            withTimeout(5_000L) {
                while (progressStore.get(item.id)?.positionMs != targetPositionMs) {
                    delay(25L)
                }
            }
            val persisted = progressStore.get(item.id)
            logPlaybackSnapshot("checkpoint_persisted")
            assertEquals("The Room checkpoint must equal the seek destination", targetPositionMs, persisted?.positionMs)
            assertTrue("A playing seek must persist play intent", persisted?.wasPlaying == true)

            val stateAfterCheckpoint = onMain { controller.playWhenReady }
            assertTrue(
                "Seek/checkpoint processing must preserve playWhenReady even while buffering",
                stateAfterCheckpoint
            )

            var previousSnapshot = ""
            var resumed = false
            withTimeout(5_000L) {
                while (!resumed) {
                    val state = onMain {
                        Triple(
                            "playWhenReady=${controller.playWhenReady}, " +
                                "isPlaying=${controller.isPlaying}, " +
                                "playbackState=${controller.playbackState}, " +
                                "currentPosition=${controller.currentPosition}, " +
                                "duration=${controller.duration}, " +
                                "mediaId=${controller.currentMediaItem?.mediaId}",
                            controller.playWhenReady,
                            controller.playbackState == Player.STATE_READY && controller.isPlaying
                        )
                    }
                    if (state.first != previousSnapshot) {
                        Log.i(
                            "ORBIT_SEEK_TEST",
                            "uptimeMs=${SystemClock.uptimeMillis()} stage=waiting_for_resume player={${state.first}}"
                        )
                        previousSnapshot = state.first
                    }
                    assertTrue(
                        "Play intent was lost while waiting for playback recovery: ${state.first}",
                        state.second
                    )
                    resumed = state.third
                    if (!resumed) delay(25L)
                }
            }
            logPlaybackSnapshot("playback_resumed")
            assertTrue("The player must return to READY and actively play after Seek buffering", resumed)
        } finally {
            onMain { MediaController.releaseFuture(future) }
            audioFile.delete()
            repository.deleteItem(item.id)
        }
    }

    @Test
    fun h_rapidPausedSeeksPersistOnlyTheLastDestination() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as OrbitVoiceApplication
        val repository = app.audioRepository
        val item = repository.createItem("快速连续 Seek 验证", 1)
        val audioFile = File.createTempFile("orbit-rapid-seek-", ".wav", context.cacheDir)
        InstrumentationRegistry.getInstrumentation().context.assets.open("playback_test.wav").use { input ->
            audioFile.outputStream().use { output -> input.copyTo(output) }
        }
        val progressStore = PlaybackProgressStore(AudioDatabase.getInstance(context), repository)
        val future = onMain {
            MediaController.Builder(
                context,
                SessionToken(context, ComponentName(context, PlaybackService::class.java))
            ).setConnectionHints(InternalControllerCapability.newConnectionHints()).buildAsync()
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
            assertTrue(awaitControllerState { controller.playbackState == Player.STATE_READY })
            val duration = onMain { controller.duration }
            val targets = listOf(duration / 4L, duration / 2L, (duration * 3L) / 4L)
            onMain {
                controller.pause()
                controller.seekTo(targets[0])
                controller.seekTo(targets[1])
                controller.seekTo(targets[2])
            }
            withTimeout(5_000L) {
                while (progressStore.get(item.id)?.positionMs != targets.last()) delay(25L)
            }
            assertEquals(targets.last(), progressStore.get(item.id)?.positionMs)
            assertFalse("Rapid seeks must not resume a paused player", onMain {
                controller.playWhenReady || controller.isPlaying
            })
        } finally {
            onMain { MediaController.releaseFuture(future) }
            audioFile.delete()
            repository.deleteItem(item.id)
        }
    }

    @Test
    fun i_seekThenMediaSwitchPersistsProgressToTheCorrectArticles() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as OrbitVoiceApplication
        val repository = app.audioRepository
        val first = repository.createItem("Seek 切换来源文章", 1)
        val second = repository.createItem("Seek 切换目标文章", 1)
        val audioFile = File.createTempFile("orbit-seek-switch-", ".wav", context.cacheDir)
        InstrumentationRegistry.getInstrumentation().context.assets.open("playback_test.wav").use { input ->
            audioFile.outputStream().use { output -> input.copyTo(output) }
        }
        val progressStore = PlaybackProgressStore(AudioDatabase.getInstance(context), repository)
        val future = onMain {
            MediaController.Builder(
                context,
                SessionToken(context, ComponentName(context, PlaybackService::class.java))
            ).setConnectionHints(InternalControllerCapability.newConnectionHints()).buildAsync()
        }
        val controller = future.get(15, TimeUnit.SECONDS)
        try {
            onMain {
                controller.setMediaItems(
                    listOf(
                        MediaItem.Builder()
                            .setMediaId(PlaybackStateRules.mediaId(first.id, 1))
                            .setUri(Uri.fromFile(audioFile))
                            .build(),
                        MediaItem.Builder()
                            .setMediaId(PlaybackStateRules.mediaId(second.id, 1))
                            .setUri(Uri.fromFile(audioFile))
                            .build()
                    )
                )
                controller.prepare()
            }
            assertTrue(awaitControllerState {
                controller.currentMediaItem?.mediaId == PlaybackStateRules.mediaId(first.id, 1) &&
                    controller.playbackState == Player.STATE_READY
            })
            val targetPositionMs = minOf(400L, onMain { controller.duration / 2L })
            onMain {
                controller.pause()
                controller.seekTo(targetPositionMs)
                controller.seekToNextMediaItem()
            }
            assertTrue("The queue must move to the second article", awaitControllerState {
                controller.currentMediaItem?.mediaId == PlaybackStateRules.mediaId(second.id, 1) &&
                    controller.playbackState == Player.STATE_READY
            })
            withTimeout(5_000L) {
                while (progressStore.get(first.id)?.positionMs != targetPositionMs ||
                    progressStore.get(second.id) == null) delay(25L)
            }
            val firstProgress = progressStore.get(first.id)
            val secondProgress = progressStore.get(second.id)
            assertEquals(targetPositionMs, firstProgress?.positionMs)
            assertEquals(1, firstProgress?.segmentIndex)
            assertEquals(1, secondProgress?.segmentIndex)
            assertTrue("The new article must not inherit the old article seek position",
                (secondProgress?.positionMs ?: Long.MAX_VALUE) < targetPositionMs)
        } finally {
            onMain { MediaController.releaseFuture(future) }
            audioFile.delete()
            repository.deleteItem(first.id)
            repository.deleteItem(second.id)
        }
    }

    @Test
    fun j_olderCheckpointCannotOverwriteNewerCheckpoint() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as OrbitVoiceApplication
        val repository = app.audioRepository
        val item = repository.createItem("Checkpoint 并发顺序验证", 1)
        val blockerItem = repository.createItem("Checkpoint Mutex 阻塞验证", 1)
        val independentItem = repository.createItem("Checkpoint 跨文章隔离验证", 1)
        val store = PlaybackProgressStore(AudioDatabase.getInstance(context), repository)
        val writer = PlaybackCheckpointWriter()
        val oldVersion = writer.nextVersion(item.id)
        val oldWriteStarted = CompletableDeferred<Unit>()
        val releaseOldWrite = CompletableDeferred<Unit>()
        try {
            // Case 1: an older database write has already entered its save block.
            // A newer version is generated while it is suspended; the newer write
            // must run after the in-flight old write and become the final Room value.
            val oldWrite = async(Dispatchers.IO) {
                writer.persist(item.id, oldVersion) {
                    oldWriteStarted.complete(Unit)
                    releaseOldWrite.await()
                    store.save(item.id, 1, 111L, 1.0f, false)
                }
            }
            oldWriteStarted.await()
            val newVersion = writer.nextVersion(item.id)
            val newWrite = async(Dispatchers.IO) {
                writer.persist(item.id, newVersion) {
                    store.save(item.id, 1, 222L, 1.0f, false)
                }
            }
            releaseOldWrite.complete(Unit)
            awaitAll(oldWrite, newWrite)
            assertEquals("The newer checkpoint must be the final Room value", 222L, store.get(item.id)?.positionMs)

            // Case 2: hold the writer mutex with another article, then queue an
            // old checkpoint and a newer checkpoint for the target article.
            // UNDISTPATCHED executes each coroutine synchronously until it suspends
            // on the contended Mutex; returning from async therefore means each
            // persist call has reached the lock wait before the blocker is released.
            val blockerVersion = writer.nextVersion(blockerItem.id)
            val blockerEntered = CompletableDeferred<Unit>()
            val releaseBlocker = CompletableDeferred<Unit>()
            val blockerWrite = async(Dispatchers.IO) {
                writer.persist(blockerItem.id, blockerVersion) {
                    blockerEntered.complete(Unit)
                    releaseBlocker.await()
                    store.save(blockerItem.id, 1, 100L, 1.0f, false)
                }
            }
            try {
                blockerEntered.await()

                val queuedOldSaveExecuted = AtomicBoolean(false)
                val queuedNewSaveExecuted = AtomicBoolean(false)
                val queuedOldVersion = writer.nextVersion(item.id)
                val queuedOldWrite = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                    writer.persist(item.id, queuedOldVersion) {
                        queuedOldSaveExecuted.set(true)
                        store.save(item.id, 1, 333L, 1.0f, false)
                    }
                }

                // The old coroutine is now suspended in persist() waiting for the
                // held mutex. Advance the per-article version before queuing new.
                val queuedNewVersion = writer.nextVersion(item.id)
                val queuedNewWrite = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                    writer.persist(item.id, queuedNewVersion) {
                        store.save(item.id, 1, 444L, 1.0f, false)
                        queuedNewSaveExecuted.set(true)
                    }
                }

                // Both UNDISTPATCHED coroutines have reached the contended Mutex
                // before this release. The stale closure must be rejected before
                // Room is called; the new closure must complete its Room write.
                releaseBlocker.complete(Unit)
                awaitAll(blockerWrite, queuedOldWrite, queuedNewWrite)

                assertFalse(
                    "The queued stale checkpoint save closure must never execute",
                    queuedOldSaveExecuted.get()
                )
                assertTrue(
                    "The newest queued checkpoint save closure must execute successfully",
                    queuedNewSaveExecuted.get()
                )
                assertEquals(
                    "The newest checkpoint must be the final Room value",
                    444L,
                    store.get(item.id)?.positionMs
                )
                assertEquals(
                    "A checkpoint for the blocker article must remain intact",
                    100L,
                    store.get(blockerItem.id)?.positionMs
                )

                // Per-article version counters are independent: a write for a third
                // article must not invalidate the latest checkpoint for this article.
                val independentVersion = writer.nextVersion(independentItem.id)
                writer.persist(independentItem.id, independentVersion) {
                    store.save(independentItem.id, 1, 777L, 1.0f, false)
                }
                assertEquals(444L, store.get(item.id)?.positionMs)
                assertEquals(100L, store.get(blockerItem.id)?.positionMs)
                assertEquals(777L, store.get(independentItem.id)?.positionMs)
            } finally {
                // Always unlock the writer, including assertion/Room/await failures,
                // so no child coroutine is stranded behind the test blocker.
                releaseBlocker.complete(Unit)
            }
        } finally {
            releaseOldWrite.complete(Unit)
            repository.deleteItem(item.id)
            repository.deleteItem(blockerItem.id)
            repository.deleteItem(independentItem.id)
        }
    }

    @Test
    fun k_serviceStopPersistsTheFinalPlayingPosition() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as OrbitVoiceApplication
        val repository = app.audioRepository
        val item = repository.createItem("Service 销毁最终进度验证", 1)
        val audioFile = File.createTempFile("orbit-service-destroy-", ".wav", context.cacheDir)
        InstrumentationRegistry.getInstrumentation().context.assets.open("playback_test.wav").use { input ->
            audioFile.outputStream().use { output -> input.copyTo(output) }
        }
        val progressStore = PlaybackProgressStore(AudioDatabase.getInstance(context), repository)
        val serviceIntent = Intent(context, PlaybackService::class.java)
        context.startService(serviceIntent)
        val future = onMain {
            MediaController.Builder(
                context,
                SessionToken(context, ComponentName(context, PlaybackService::class.java))
            ).setConnectionHints(InternalControllerCapability.newConnectionHints()).buildAsync()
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
                controller.play()
            }
            assertTrue(awaitControllerState { controller.isPlaying })
            delay(1_200L)
            val finalPosition = onMain { controller.currentPosition }
            assertTrue("Playback must advance before stopping the service", finalPosition > 300L)
            onMain { MediaController.releaseFuture(future) }
            context.stopService(serviceIntent)
            withTimeout(10_000L) {
                while ((progressStore.get(item.id)?.positionMs ?: 0L) < finalPosition - 500L) {
                    delay(50L)
                }
            }
            val saved = progressStore.get(item.id)
            assertTrue("The final service snapshot must be close to the stopped player position",
                kotlin.math.abs((saved?.positionMs ?: 0L) - finalPosition) < 1_500L)
            assertTrue("The final snapshot must preserve play intent", saved?.wasPlaying == true)
        } finally {
            onMain { MediaController.releaseFuture(future) }
            context.stopService(serviceIntent)
            audioFile.delete()
            repository.deleteItem(item.id)
        }
    }


    @Test
    fun l_internalControllerQueueCommandsCanBeRevokedAndRestoredByRole() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val player = onMain { androidx.media3.exoplayer.ExoPlayer.Builder(context).build() }
        val manager = ControllerAuthorizationManager(context, context.packageName, android.os.Process.myUid())
        val session = onMain {
            androidx.media3.session.MediaSession.Builder(context, player)
                .setCallback(manager.callback)
                .build()
        }
        var internalFuture: ListenableFuture<MediaController>? = null
        var externalFuture: ListenableFuture<MediaController>? = null
        var notificationFuture: ListenableFuture<MediaController>? = null
        var lateInternalFuture: ListenableFuture<MediaController>? = null
        try {
            internalFuture = onMain {
                MediaController.Builder(context, session.token)
                    .setConnectionHints(InternalControllerCapability.newConnectionHints())
                    .buildAsync()
            }
            externalFuture = onMain {
                MediaController.Builder(context, session.token).buildAsync()
            }
            notificationFuture = onMain {
                MediaController.Builder(context, session.token)
                    .setConnectionHints(Bundle().apply {
                        putBoolean(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG, true)
                    })
                    .buildAsync()
            }
            val internal = internalFuture.get(15, TimeUnit.SECONDS)
            val external = externalFuture.get(15, TimeUnit.SECONDS)
            val notification = notificationFuture.get(15, TimeUnit.SECONDS)

            val internalUidCanBeVerified = android.os.Build.VERSION.SDK_INT >= 28
            assertEquals(
                "Only a UID-verifiable internal controller may edit the queue",
                internalUidCanBeVerified,
                onMain {
                    internal.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) &&
                        internal.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )
            assertFalse(
                "A controller without the process capability must not edit the queue",
                onMain {
                    external.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) ||
                        external.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )
            assertTrue(
                "Media Notification Controller must be recognized without an internal capability",
                onMain { session.isMediaNotificationController(session.mediaNotificationControllerInfo!!) }
            )
            assertFalse(
                "Media Notification Controller must not receive queue-edit commands",
                onMain {
                    notification.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) ||
                        notification.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )

            onMain { manager.setQueueEditingEnabled(session, false) }
            assertFalse(
                "Dynamic revocation must remove both queue-edit commands immediately",
                onMain {
                    internal.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) ||
                        internal.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )
            lateInternalFuture = onMain {
                MediaController.Builder(context, session.token)
                    .setConnectionHints(InternalControllerCapability.newConnectionHints())
                    .buildAsync()
            }
            val lateInternal = lateInternalFuture.get(15, TimeUnit.SECONDS)
            assertFalse(
                "A new internal connection must inherit the currently revoked queue policy",
                onMain {
                    lateInternal.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) ||
                        lateInternal.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )
            assertTrue(
                "Dynamic revocation must preserve basic playback commands",
                onMain { internal.isCommandAvailable(Player.COMMAND_PLAY_PAUSE) }
            )
            onMain { manager.setQueueEditingEnabled(session, true) }
            assertEquals(
                "Restoration must follow the original internal role and UID policy",
                internalUidCanBeVerified,
                onMain {
                    internal.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) &&
                        internal.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )
            assertEquals(
                "A controller connected during revocation must restore by its original internal role",
                internalUidCanBeVerified,
                onMain {
                    lateInternal.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) &&
                        lateInternal.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )
            assertFalse(
                "Restoration must not elevate an external controller",
                onMain {
                    external.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) ||
                        external.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )
            assertFalse(
                "Restoration must not elevate the Media Notification Controller",
                onMain {
                    notification.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) ||
                        notification.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )
        } finally {
            internalFuture?.let { onMain { MediaController.releaseFuture(it) } }
            externalFuture?.let { onMain { MediaController.releaseFuture(it) } }
            notificationFuture?.let { onMain { MediaController.releaseFuture(it) } }
            lateInternalFuture?.let { onMain { MediaController.releaseFuture(it) } }
            onMain {
                session.release()
                player.release()
            }
        }
    }

    @Test
    fun m_internalPlayerCommandsFollowTimelineChangesWithoutBroadeningExternalAccess() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioFile = File.createTempFile("orbit-dynamic-commands-", ".wav", context.cacheDir)
        InstrumentationRegistry.getInstrumentation().context.assets.open("playback_test.wav").use { input ->
            audioFile.outputStream().use { output -> input.copyTo(output) }
        }
        val player = onMain { androidx.media3.exoplayer.ExoPlayer.Builder(context).build() }
        val manager = ControllerAuthorizationManager(context, context.packageName, android.os.Process.myUid())
        val session = onMain {
            androidx.media3.session.MediaSession.Builder(context, player)
                .setCallback(manager.callback)
                .build()
        }
        var emptyQueueFuture: ListenableFuture<MediaController>? = null
        var singleItemFuture: ListenableFuture<MediaController>? = null
        var externalFuture: ListenableFuture<MediaController>? = null
        try {
            emptyQueueFuture = onMain {
                MediaController.Builder(context, session.token)
                    .setConnectionHints(InternalControllerCapability.newConnectionHints())
                    .buildAsync()
            }
            val emptyQueueController = emptyQueueFuture.get(15, TimeUnit.SECONDS)

            // On API 26/27 Media3 may not expose a verifiable Controller UID.
            // Keep the existing conservative fail-closed behavior on those releases.
            if (android.os.Build.VERSION.SDK_INT < 28) {
                assertFalse(onMain {
                    emptyQueueController.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) ||
                        emptyQueueController.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                })
                return
            }

            assertFalse(
                "An empty Timeline must not make a seek command part of a permanent denylist",
                onMain { emptyQueueController.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) }
            )
            assertFalse(
                "An empty Timeline has no next item yet",
                onMain { emptyQueueController.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) }
            )

            onMain {
                emptyQueueController.setMediaItem(
                    MediaItem.Builder().setMediaId("dynamic-commands|first")
                        .setUri(Uri.fromFile(audioFile)).build()
                )
                emptyQueueController.prepare()
            }
            assertTrue(
                "Seek must become available after a seekable item is loaded",
                awaitControllerState {
                    emptyQueueController.playbackState == Player.STATE_READY &&
                        emptyQueueController.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                }
            )

            // Connect another INTERNAL Controller while the player has exactly one item.
            singleItemFuture = onMain {
                MediaController.Builder(context, session.token)
                    .setConnectionHints(InternalControllerCapability.newConnectionHints())
                    .buildAsync()
            }
            val singleItemController = singleItemFuture.get(15, TimeUnit.SECONDS)
            assertTrue(onMain {
                singleItemController.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
            })
            assertFalse(
                "A one-item Timeline must not expose Next before a second item exists",
                onMain { singleItemController.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) }
            )

            onMain {
                singleItemController.setMediaItems(
                    listOf(
                        MediaItem.Builder().setMediaId("dynamic-commands|first")
                            .setUri(Uri.fromFile(audioFile)).build(),
                        MediaItem.Builder().setMediaId("dynamic-commands|second")
                            .setUri(Uri.fromFile(audioFile)).build()
                    )
                )
                singleItemController.prepare()
            }
            assertTrue(
                "Next must become available after the Timeline expands to two items",
                awaitControllerState {
                    singleItemController.currentMediaItem?.mediaId == "dynamic-commands|first" &&
                        singleItemController.playbackState == Player.STATE_READY &&
                        singleItemController.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                }
            )

            externalFuture = onMain {
                MediaController.Builder(context, session.token).buildAsync()
            }
            val externalController = externalFuture.get(15, TimeUnit.SECONDS)
            assertFalse(
                "An external Controller must not set the media item",
                onMain { externalController.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) }
            )
            assertFalse(
                "An external Controller must not change the media queue",
                onMain { externalController.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) }
            )

            onMain { manager.setQueueEditingEnabled(session, false) }
            assertFalse(
                "Revocation removes only the two queue-edit commands",
                onMain {
                    singleItemController.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) ||
                        singleItemController.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )
            assertTrue(
                "Seek remains authorized during queue-edit revocation",
                onMain { singleItemController.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) }
            )
            assertTrue(
                "Next remains authorized during queue-edit revocation",
                onMain { singleItemController.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) }
            )
            assertTrue(
                "Play/pause remains authorized during queue-edit revocation",
                onMain { singleItemController.isCommandAvailable(Player.COMMAND_PLAY_PAUSE) }
            )

            val targetPositionMs = minOf(350L, onMain { singleItemController.duration / 2L })
            onMain {
                singleItemController.pause()
                singleItemController.seekTo(targetPositionMs)
            }
            assertTrue(
                "Seek must still execute while queue editing is revoked",
                awaitControllerState {
                    kotlin.math.abs(singleItemController.currentPosition - targetPositionMs) < 150L
                }
            )
            onMain { singleItemController.seekToNextMediaItem() }
            assertTrue(
                "Next must still execute while queue editing is revoked",
                awaitControllerState {
                    singleItemController.currentMediaItem?.mediaId == "dynamic-commands|second" &&
                        singleItemController.playbackState == Player.STATE_READY
                }
            )

            onMain { manager.setQueueEditingEnabled(session, true) }
            assertTrue(
                "Restoration returns queue editing to the original INTERNAL role",
                onMain {
                    singleItemController.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) &&
                        singleItemController.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )
            assertFalse(
                "Restoration must not grant queue editing to an external Controller",
                onMain {
                    externalController.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) ||
                        externalController.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                }
            )
        } finally {
            emptyQueueFuture?.let { onMain { MediaController.releaseFuture(it) } }
            singleItemFuture?.let { onMain { MediaController.releaseFuture(it) } }
            externalFuture?.let { onMain { MediaController.releaseFuture(it) } }
            onMain {
                session.release()
                player.release()
            }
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
