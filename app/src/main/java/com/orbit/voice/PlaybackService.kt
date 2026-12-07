package com.orbit.voice

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Process-independent owner of the playback engine and system media session.
 * The Activity only connects through a MediaController.
 */
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var player: ExoPlayer? = null

    override fun onCreate() {
        super.onCreate()
        val exoPlayer = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true
            )
            setHandleAudioBecomingNoisy(true)
        }
        player = exoPlayer
        // Keep Media3's default notification provider and foreground lifecycle.
        // Media3 mirrors the ExoPlayer state into MediaSession automatically.
        mediaSession = MediaSession.Builder(this, exoPlayer).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        // Detach the session from its player before releasing the engine. Nulling
        // each owner first makes cleanup idempotent if teardown is re-entered.
        mediaSession?.also {
            mediaSession = null
            it.release()
        }
        player?.also {
            player = null
            it.release()
        }
        super.onDestroy()
    }
}
