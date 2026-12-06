package com.orbit.voice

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
    /** Stop and detach a file before its owning article is deleted. */
    fun clearIfPlayingArticle(controller: androidx.media3.session.MediaController, articleId: String): Boolean {
        if (PlaybackStateRules.articleIdFromMediaId(controller.currentMediaItem?.mediaId) != articleId) {
            return false
        }
        controller.stop()
        controller.clearMediaItems()
        return true
    }
}
