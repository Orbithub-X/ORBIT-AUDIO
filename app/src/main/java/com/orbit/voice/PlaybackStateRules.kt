package com.orbit.voice

import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** Pure playback helpers shared by the UI and JVM tests. */
object PlaybackStateRules {
    val supportedSpeeds: List<Float> = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    fun remainingDurationMs(durationMs: Long?, positionMs: Long): Long? {
        if (durationMs == null || durationMs < 0L) return null
        return (durationMs - positionMs.coerceAtLeast(0L)).coerceAtLeast(0L)
    }

    fun normalizedDurationMs(durationMs: Long, timeUnset: Long): Long? =
        durationMs.takeIf { it != timeUnset && it >= 0L }

    fun articleIdFromMediaId(mediaId: String?): String? {
        if (mediaId.isNullOrBlank()) return null
        val separator = mediaId.lastIndexOf('|')
        if (separator <= 0 || separator == mediaId.lastIndex) return null
        return mediaId.substring(0, separator)
    }

    fun mediaId(articleId: String, segmentIndex: Int): String {
        require(articleId.isNotBlank())
        require(segmentIndex > 0)
        return "$articleId|$segmentIndex"
    }

    fun isSupportedSpeed(speed: Float): Boolean =
        supportedSpeeds.any { it == speed }
}

object PlaybackCoordinator {
    /**
     * Stop and detach the article media, then wait until the controller has
     * observed an empty timeline and IDLE state before its backing file is deleted.
     *
     * MediaController is application-looper confined; callers must invoke this
     * from that looper (the Activity uses the main thread).
     */
    suspend fun clearIfPlayingArticleAndAwait(
        controller: MediaController,
        articleId: String,
        timeoutMs: Long = 5_000L
    ): Boolean {
        check(Looper.myLooper() == controller.applicationLooper) {
            "MediaController must be accessed from its application looper"
        }
        if (PlaybackStateRules.articleIdFromMediaId(controller.currentMediaItem?.mediaId) != articleId) {
            return false
        }

        controller.stop()
        controller.clearMediaItems()
        withTimeout(timeoutMs) {
            while (controller.currentMediaItem != null || controller.playbackState != Player.STATE_IDLE) {
                delay(16L)
            }
        }
        return true
    }
}
