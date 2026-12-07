package com.orbit.voice

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sole owner of ExoPlayer and MediaSession. UI controllers may disconnect without
 * stopping playback. Progress is checkpointed periodically and on state changes.
 */
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var player: ExoPlayer? = null
    private lateinit var progressStore: PlaybackProgressStore
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val progressMutex = Mutex()
    private var checkpointJob: Job? = null

    private val progressListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            checkpointProgress()
        }

        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            checkpointProgress()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            checkpointProgress()
        }
    }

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
        mediaSession = MediaSession.Builder(this, exoPlayer).build()

        checkpointJob = serviceScope.launch {
            while (isActive) {
                delay(7_500L)
                persistProgress()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    private fun checkpointProgress() {
        if (!::progressStore.isInitialized) return
        serviceScope.launch { persistProgress() }
    }

    private suspend fun persistProgress() {
        val currentPlayer = player ?: return
        val mediaId = currentPlayer.currentMediaItem?.mediaId ?: return
        val articleId = PlaybackStateRules.articleIdFromMediaId(mediaId) ?: return
        val segmentIndex = mediaId.substringAfterLast('|').toIntOrNull() ?: return
        if (segmentIndex <= 0) return
        progressMutex.withLock {
            runCatching {
                progressStore.save(
                    audioItemId = articleId,
                    segmentIndex = segmentIndex,
                    positionMs = currentPlayer.currentPosition.coerceAtLeast(0L),
                    playbackSpeed = currentPlayer.playbackParameters.speed,
                    wasPlaying = currentPlayer.isPlaying
                )
            }
        }
    }

    override fun onDestroy() {
        // Make a best-effort final checkpoint before releasing the service-owned player.
        if (::progressStore.isInitialized) {
            runCatching { runBlocking(Dispatchers.IO) { persistProgress() } }
        }
        checkpointJob?.cancel()
        checkpointJob = null
        serviceScope.cancel()
        player?.also {
            it.removeListener(progressListener)
            player = null
        }
        mediaSession?.also {
            mediaSession = null
            it.release()
        }
        player?.also {
            player = null
            it.release()
        }
        // If player was detached above, retain a local reference for release.
        super.onDestroy()
    }
}
