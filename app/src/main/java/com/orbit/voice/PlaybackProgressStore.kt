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
        val progress = dao.getMostRecent() ?: return null
        val article = repository.getItem(progress.audioItemId) ?: return null
        val segment = repository.getSegments(progress.audioItemId)
            .firstOrNull { it.segmentIndex == progress.segmentIndex }
            ?: return null
        if (repository.resolvePlayableFile(segment) == null) return null
        return RestorablePlaybackProgress(progress, article, segment)
    }

    suspend fun delete(audioItemId: String) {
        dao.delete(audioItemId)
    }
}
