package com.orbit.voice

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

data class PlaybackQueue(
    val articleId: String,
    val articleTitle: String,
    val items: List<MediaItem>,
    val startIndex: Int
)

/**
 * Builds a queue exclusively from completed Room segments whose original MP3
 * files pass AudioFileStore validation. Original segment numbers are retained.
 */
class PlaybackQueueFactory(
    private val repository: AudioRepository
) {
    suspend fun buildArticleQueue(
        articleId: String,
        startSegmentIndex: Int = 1
    ): PlaybackQueue? {
        require(startSegmentIndex > 0)
        val article = repository.getItem(articleId) ?: return null
        val segments = repository.getSegments(articleId)
        val valid = ArrayList<Pair<AudioSegmentEntity, java.io.File>>()
        for (segment in segments.sortedBy { it.segmentIndex }) {
            if (segment.status != AudioSegmentStatus.COMPLETED) continue
            val file = repository.resolvePlayableFile(segment) ?: continue
            valid += segment to file
        }
        if (valid.isEmpty()) return null

        val mediaItems = valid.map { (segment, file) ->
            MediaItem.Builder()
                .setMediaId(PlaybackStateRules.mediaId(articleId, segment.segmentIndex))
                .setUri(Uri.fromFile(file))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("${article.title} · 第 ${segment.segmentIndex} 段")
                        .setDisplayTitle("${article.title} · 第 ${segment.segmentIndex} 段")
                        .setSubtitle("第 ${segment.segmentIndex} 段")
                        .setArtist("Orbit Audio")
                        .setAlbumTitle("Orbit Audio")
                        .setIsPlayable(true)
                        .build()
                )
                .build()
        }
        val start = valid.indexOfFirst { it.first.segmentIndex >= startSegmentIndex }
            .takeIf { it >= 0 } ?: 0
        return PlaybackQueue(article.id, article.title, mediaItems, start)
    }

    suspend fun buildSegmentQueue(articleId: String, segmentIndex: Int): PlaybackQueue? =
        buildArticleQueue(articleId, segmentIndex)
}
