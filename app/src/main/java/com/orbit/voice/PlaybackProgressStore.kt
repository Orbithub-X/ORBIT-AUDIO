package com.orbit.voice

data class RestorablePlaybackProgress(
    val progress: PlaybackProgressEntity,
    val article: AudioItemEntity,
    val segment: AudioSegmentEntity
)

/**
 * Persistence boundary for playback position. It never starts playback; callers
 * must explicitly restore the queue and leave it paused until the user presses play.
 */
class PlaybackProgressStore(
    private val database: AudioDatabase,
    private val repository: AudioRepository
) {
    private val dao = database.playbackProgressDao()

    suspend fun save(
        audioItemId: String,
        segmentIndex: Int,
        positionMs: Long,
        playbackSpeed: Float,
        wasPlaying: Boolean
    ) {
        require(segmentIndex > 0)
        require(positionMs >= 0L)
        require(PlaybackStateRules.isSupportedSpeed(playbackSpeed))
        if (repository.getItem(audioItemId) == null) return
        dao.upsert(
            PlaybackProgressEntity(
                audioItemId = audioItemId,
                segmentIndex = segmentIndex,
                positionMs = positionMs,
                playbackSpeed = playbackSpeed,
                wasPlaying = wasPlaying,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun get(audioItemId: String): PlaybackProgressEntity? = dao.get(audioItemId)

    suspend fun getMostRecentRestorable(): RestorablePlaybackProgress? {
        val saved = dao.getMostRecent() ?: return null
        val article = repository.getItem(saved.audioItemId) ?: return null
        val segments = repository.getSegments(saved.audioItemId)
            .filter { it.status == AudioSegmentStatus.COMPLETED }
            .sortedBy { it.segmentIndex }
        if (segments.isEmpty()) return null

        val exact = segments.firstOrNull { it.segmentIndex == saved.segmentIndex }
            ?.takeIf { repository.resolvePlayableFile(it) != null }
        val target = exact ?: segments
            .filter { repository.resolvePlayableFile(it) != null }
            .minByOrNull { kotlin.math.abs(it.segmentIndex - saved.segmentIndex) }
            ?: return null

        // If the saved segment vanished, resume at the nearest surviving segment
        // from its beginning rather than applying an unrelated old offset.
        val normalized = if (target.segmentIndex == saved.segmentIndex) {
            saved
        } else {
            saved.copy(segmentIndex = target.segmentIndex, positionMs = 0L, wasPlaying = false)
        }
        return RestorablePlaybackProgress(normalized, article, target)
    }

    suspend fun delete(audioItemId: String) {
        dao.delete(audioItemId)
    }
}
