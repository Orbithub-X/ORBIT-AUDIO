package com.orbit.voice

import androidx.media3.common.AudioAttributes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.ForwardingPlayer
import android.util.Log
import android.app.PendingIntent
import android.content.Intent
import androidx.media3.session.DefaultMediaNotificationProvider
import android.os.Process
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Serializes progress writes and drops stale queued snapshots per article.
 * A newer checkpoint for another article does not invalidate this article's snapshot.
 */
internal class PlaybackCheckpointWriter {
    private val mutex = Mutex()
    private val versions = ConcurrentHashMap<String, AtomicLong>()

    fun nextVersion(articleId: String): Long =
        versions.computeIfAbsent(articleId) { AtomicLong() }.incrementAndGet()

    suspend fun persist(articleId: String, version: Long, save: suspend () -> Unit) {
        mutex.withLock {
            if (versions[articleId]?.get() == version) save()
        }
    }
}

/**
 * Sole owner of ExoPlayer and MediaSession. UI controllers may disconnect without
 * stopping playback. Progress is checkpointed periodically and on state changes.
 */
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private lateinit var controllerAuthorization: ControllerAuthorizationManager
    private var player: ExoPlayer? = null
    private lateinit var progressStore: PlaybackProgressStore
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val checkpointWriter = PlaybackCheckpointWriter()
    private var checkpointJob: Job? = null
    private var sleepTimerJob: Job? = null

    private val progressListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            checkpointProgress()
        }

        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            if (SleepTimer.onSegmentTransition(reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)) {
                player?.pause()
            }
            checkpointProgress()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            // A seek within the same item is the only discontinuity that should
            // checkpoint the requested destination directly. Media transitions
            // and automatic queue movement are handled by onMediaItemTransition.
            if (reason != Player.DISCONTINUITY_REASON_SEEK) return
            val oldMediaId = oldPosition.mediaItem?.mediaId ?: return
            val newMediaId = newPosition.mediaItem?.mediaId ?: return
            if (oldMediaId != newMediaId) return
            val articleId = PlaybackStateRules.articleIdFromMediaId(newMediaId) ?: return
            val segmentIndex = newMediaId.substringAfterLast('|').toIntOrNull() ?: return
            if (segmentIndex <= 0) return
            val activePlayer = player ?: return
            val checkpoint = ProgressCheckpoint(
                articleId = articleId,
                segmentIndex = segmentIndex,
                positionMs = newPosition.positionMs.coerceAtLeast(0L),
                speed = activePlayer.playbackParameters.speed,
                wasPlaying = activePlayer.playWhenReady,
                version = checkpointWriter.nextVersion(articleId)
            )
            serviceScope.launch { persistCheckpoint(checkpoint) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) SleepTimer.onPlaybackEnded()
            checkpointProgress()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e("ORBIT_PLAYBACK", "Segment playback failed; attempting the next queued segment", error)
            val activePlayer = player ?: return
            if (activePlayer.hasNextMediaItem()) {
                // playWhenReady represents the user's playback intent; isPlaying
                // may be false temporarily while buffering or handling the error.
                val shouldResume = activePlayer.playWhenReady
                activePlayer.seekToNextMediaItem()
                activePlayer.prepare()
                if (shouldResume) {
                    activePlayer.play()
                } else {
                    activePlayer.pause()
                }
            } else {
                activePlayer.stop()
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val repository = (application as OrbitVoiceApplication).audioRepository
        progressStore = PlaybackProgressStore(
            AudioDatabase.getInstance(this),
            repository
        )
        val exoPlayer = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true
            )
            setHandleAudioBecomingNoisy(true)
            addListener(progressListener)
        }
        player = exoPlayer
        controllerAuthorization = ControllerAuthorizationManager(this, packageName, Process.myUid())
        // Headset and notification previous/next must always switch segments.
        // The default seekToPrevious restarts the current item after a few
        // seconds, which feels like the previous button does nothing.
        val sessionPlayer = object : ForwardingPlayer(exoPlayer) {
            override fun seekToPrevious() {
                exoPlayer.seekToPreviousMediaItem()
            }

            override fun seekToNext() {
                exoPlayer.seekToNextMediaItem()
            }
        }
        val sessionActivity = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).putExtra("open_player", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, sessionPlayer)
            .setCallback(controllerAuthorization.callback)
            .setSessionActivity(sessionActivity)
            .build()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId("orbit_playback")
                .setNotificationId(1001)
                .build().apply { setSmallIcon(R.drawable.ic_notification) }
        )

        sleepTimerJob = serviceScope.launch {
            var lastTickMs = System.currentTimeMillis()
            while (isActive) {
                delay(1_000L)
                val nowMs = System.currentTimeMillis()
                val elapsedMs = nowMs - lastTickMs
                lastTickMs = nowMs
                if (SleepTimer.tick(elapsedMs, player?.isPlaying == true)) {
                    player?.pause()
                    checkpointProgress()
                }
            }
        }
        checkpointJob = serviceScope.launch {
            while (isActive) {
                delay(7_500L)
                if (player?.isPlaying == true) {
                    captureProgress()?.let { persistCheckpoint(it) }
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    /** Updates queue-edit permission without changing the controller's original role. */
    internal fun setQueueEditingEnabled(enabled: Boolean) {
        mediaSession?.let { session ->
            if (::controllerAuthorization.isInitialized) {
                controllerAuthorization.setQueueEditingEnabled(session, enabled)
            }
        }
    }

    private fun checkpointProgress() {
        if (!::progressStore.isInitialized) return
        val checkpoint = captureProgress() ?: return
        serviceScope.launch { persistCheckpoint(checkpoint) }
    }

    private data class ProgressCheckpoint(
        val articleId: String,
        val segmentIndex: Int,
        val positionMs: Long,
        val speed: Float,
        val wasPlaying: Boolean,
        val version: Long
    )

    /** Capture ExoPlayer state on its application looper before doing database work. */
    private fun captureProgress(): ProgressCheckpoint? {
        val currentPlayer = player ?: return null
        val mediaId = currentPlayer.currentMediaItem?.mediaId ?: return null
        val articleId = PlaybackStateRules.articleIdFromMediaId(mediaId) ?: return null
        val segmentIndex = mediaId.substringAfterLast('|').toIntOrNull() ?: return null
        if (segmentIndex <= 0) return null
        return ProgressCheckpoint(
            articleId = articleId,
            segmentIndex = segmentIndex,
            positionMs = currentPlayer.currentPosition.coerceAtLeast(0L),
            speed = currentPlayer.playbackParameters.speed,
            wasPlaying = currentPlayer.playWhenReady,
            version = checkpointWriter.nextVersion(articleId)
        )
    }

    private suspend fun persistCheckpoint(checkpoint: ProgressCheckpoint) = withContext(Dispatchers.IO) {
        // Keep the checkpoint mutex and Room suspension on IO so onDestroy can
        // synchronously persist a final snapshot without blocking Main-owned unlocks.
        checkpointWriter.persist(checkpoint.articleId, checkpoint.version) {
            try {
                progressStore.save(
                    audioItemId = checkpoint.articleId,
                    segmentIndex = checkpoint.segmentIndex,
                    positionMs = checkpoint.positionMs,
                    playbackSpeed = checkpoint.speed,
                    wasPlaying = checkpoint.wasPlaying
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("ORBIT_PLAYBACK", "Failed to persist playback checkpoint", error)
            }
        }
    }

    override fun onDestroy() {
        // Stop scheduled writes first, then persist one final player snapshot on IO.
        // Checkpoint mutex ownership and Room suspension are confined to IO, so
        // the final write cannot wait for a lock release that requires the Main looper.
        val finalCheckpoint = if (::progressStore.isInitialized) captureProgress() else null
        checkpointJob?.cancel()
        checkpointJob = null
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        SleepTimer.cancel()
        serviceScope.cancel()
        if (finalCheckpoint != null) {
            try {
                runBlocking(Dispatchers.IO) { persistCheckpoint(finalCheckpoint) }
            } catch (error: Exception) {
                Log.e("ORBIT_PLAYBACK", "Failed to persist final playback checkpoint", error)
            }
        }
        val ownedPlayer = player
        player = null
        ownedPlayer?.removeListener(progressListener)
        mediaSession?.also {
            mediaSession = null
            it.release()
        }
        ownedPlayer?.release()
        super.onDestroy()
    }
}
