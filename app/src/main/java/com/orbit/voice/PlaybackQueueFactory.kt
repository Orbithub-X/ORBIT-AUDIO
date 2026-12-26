package com.orbit.voice

import android.net.Uri
import android.media.MediaMetadataRetriever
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
    private val repository: AudioRepository,
    private val isSensitive: (String) -> Boolean = { false }
) {
    suspend fun buildArticleQueue(
        articleId: String,
        startSegmentIndex: Int = 1
    ): PlaybackQueue? {
        require(startSegmentIndex > 0)
        val article = repository.getItem(articleId) ?: return null
        val sensitive = isSensitive(articleId)
        val segments = repository.getSegments(articleId)
        val valid = ArrayList<Pair<AudioSegmentEntity, java.io.File>>()
        for (segment in segments.sortedBy { it.segmentIndex }) {
            if (segment.status != AudioSegmentStatus.COMPLETED) continue
            val file = repository.resolvePlayableFile(segment) ?: continue
            valid += segment to file
        }
        if (valid.isEmpty()) return null

        val durations = valid.map { (_, file) ->
            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                } finally {
                    retriever.release()
                }
            }.getOrDefault(0L)
        }
        val mediaItems = valid.mapIndexed { index, (segment, file) ->
            val remainingMs = durations.drop(index).sum()
            val remainingText = if (remainingMs > 0L) " · 剩余约 ${((remainingMs + 59999L) / 60000L).coerceAtLeast(1L)} 分钟" else ""
            val segmentTitle = segment.segmentTitle.ifBlank {
                SegmentTitles.localTitle(segment.segmentText, segment.segmentIndex)
            }
            val subtitle = "第 ${segment.segmentIndex} 段 · $segmentTitle$remainingText"
            MediaItem.Builder()
                .setMediaId(PlaybackStateRules.mediaId(articleId, segment.segmentIndex))
                .setUri(Uri.fromFile(file))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(SensitiveArticleRules.notificationTitle(article.title, sensitive))
                        .setDisplayTitle(SensitiveArticleRules.notificationTitle(article.title, sensitive))
                        .setSubtitle(SensitiveArticleRules.notificationSubtitle(subtitle, sensitive))
                        .setDescription(
                            SensitiveArticleRules.notificationDescription(
                                segment.segmentSummary.ifBlank { subtitle }, sensitive
                            )
                        )
                        .setArtworkUri(Uri.parse("android.resource://com.orbit.audio/drawable/ic_notification_large"))
                        .setArtist("Orbit Audio")
                        .setAlbumTitle("Orbit Audio")
                        .setIsPlayable(true)
                        .build()
                )
                .build()
        }
        val start = valid.indexOfFirst { it.first.segmentIndex >= startSegmentIndex }
            .takeIf { it >= 0 } ?: 0
        return PlaybackQueue(
            article.id,
            SensitiveArticleRules.notificationTitle(article.title, sensitive),
            mediaItems,
            start
        )
    }

    suspend fun buildSegmentQueue(articleId: String, segmentIndex: Int): PlaybackQueue? =
        buildArticleQueue(articleId, segmentIndex)
}
