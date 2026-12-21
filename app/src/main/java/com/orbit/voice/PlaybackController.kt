package com.orbit.voice

import android.content.ComponentName
import android.content.Context
import android.os.Looper
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class PlaybackUiState(
    val mediaId: String? = null,
    val isPlaying: Boolean = false,
    val playbackState: Int = Player.STATE_IDLE,
    val currentPositionMs: Long = 0L,
    val durationMs: Long? = null,
    val speed: Float = 1.0f
)

/**
 * UI-facing control boundary. Releasing this controller only disconnects the
 * client; the MediaSessionService continues to own the ExoPlayer lifecycle.
 */
class PlaybackController(
    context: Context,
    private val queueFactory: PlaybackQueueFactory
) : Player.Listener {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var positionJob: Job? = null
    private val _mediaController = MutableStateFlow<MediaController?>(null)
    val mediaController: StateFlow<MediaController?> = _mediaController.asStateFlow()
    private val _playbackState = MutableStateFlow(PlaybackUiState())
    val playbackState: StateFlow<PlaybackUiState> = _playbackState.asStateFlow()

    fun connect() {
        checkMainLooper()
        if (controllerFuture != null) return
        val future = MediaController.Builder(
            appContext,
            SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        ).setConnectionHints(InternalControllerCapability.newConnectionHints()).buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture !== future) {
                MediaController.releaseFuture(future)
                return@addListener
            }
            val connected = runCatching { future.get() }.getOrNull()
            if (connected == null) {
                controllerFuture = null
                return@addListener
            }
            connected.addListener(this)
            _mediaController.value = connected
            publish(connected)
            positionJob?.cancel()
            positionJob = scope.launch {
                while (isActive) {
                    publish(connected)
                    delay(250L)
                }
            }
        }, appContext.mainExecutor)
    }

    /** Disconnects only the UI controller; never stops the service/player. */
    fun disconnect() {
        checkMainLooper()
        val future = controllerFuture ?: return
        controllerFuture = null
        _mediaController.value?.removeListener(this)
        _mediaController.value = null
        positionJob?.cancel()
        positionJob = null
        _playbackState.value = PlaybackUiState()
        MediaController.releaseFuture(future)
    }

    suspend fun playArticle(articleId: String, startSegmentIndex: Int = 1): Boolean {
        val queue = withContext(Dispatchers.IO) {
            queueFactory.buildArticleQueue(articleId, startSegmentIndex)
        } ?: return false
        return withContext(Dispatchers.Main.immediate) {
            val controller = _mediaController.value ?: return@withContext false
            controller.setMediaItems(queue.items, queue.startIndex, 0L)
            controller.prepare()
            controller.play()
            true
        }
    }

    suspend fun playSegment(articleId: String, segmentIndex: Int): Boolean =
        playArticle(articleId, segmentIndex)

    fun play() = withController { it.play() }
    fun pause() = withController { it.pause() }
    fun stop() = withController { it.stop() }
    fun seekTo(positionMs: Long) = withController { it.seekTo(positionMs.coerceAtLeast(0L)) }
    fun seekBy(deltaMs: Long) = withController { controller ->
        val timeline = controller.currentTimeline
        val window = androidx.media3.common.Timeline.Window()
        val durations = (0 until controller.mediaItemCount).map { index ->
            if (timeline.isEmpty) null else PlaybackStateRules.normalizedDurationMs(
                timeline.getWindow(index, window).durationMs,
                androidx.media3.common.C.TIME_UNSET
            )
        }
        val target = PlaybackStateRules.relativeSeekTarget(
            currentIndex = controller.currentMediaItemIndex,
            currentPositionMs = controller.currentPosition,
            durationsMs = durations,
            deltaMs = deltaMs
        ) ?: return@withController
        controller.seekTo(target.mediaItemIndex, target.positionMs)
    }
    fun seekToNext() = withController { it.seekToNextMediaItem() }
    fun seekToPrevious() = withController { it.seekToPreviousMediaItem() }
    fun clearQueue() = withController { it.stop(); it.clearMediaItems() }

    suspend fun clearIfPlayingArticleAndAwait(articleId: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val controller = _mediaController.value ?: return@withContext false
            PlaybackCoordinator.clearIfPlayingArticleAndAwait(controller, articleId)
        }

    fun setPlaybackSpeed(speed: Float) {
        require(PlaybackStateRules.isSupportedSpeed(speed))
        withController { it.setPlaybackParameters(PlaybackParameters(speed)) }
    }

    suspend fun restore(progress: RestorablePlaybackProgress, playWhenReady: Boolean = false): Boolean {
        val queue = withContext(Dispatchers.IO) {
            queueFactory.buildArticleQueue(
                progress.article.id,
                progress.segment.segmentIndex
            )
        } ?: return false
        return withContext(Dispatchers.Main.immediate) {
            val controller = _mediaController.value ?: return@withContext false
            val mediaId = PlaybackStateRules.mediaId(
                progress.article.id,
                progress.segment.segmentIndex
            )
            val index = queue.items.indexOfFirst { it.mediaId == mediaId }
            if (index < 0) return@withContext false
            controller.setMediaItems(queue.items, index, progress.progress.positionMs)
            controller.setPlaybackParameters(PlaybackParameters(progress.progress.playbackSpeed))
            controller.prepare()
            if (playWhenReady) controller.play() else controller.pause()
            true
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        publish(player)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        _mediaController.value?.let(::publish)
    }

    private fun withController(block: (MediaController) -> Unit) {
        checkMainLooper()
        _mediaController.value?.let(block)
    }

    private fun publish(player: Player) {
        _playbackState.value = PlaybackUiState(
            mediaId = player.currentMediaItem?.mediaId,
            isPlaying = player.isPlaying,
            playbackState = player.playbackState,
            currentPositionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = PlaybackStateRules.normalizedDurationMs(player.duration, androidx.media3.common.C.TIME_UNSET),
            speed = player.playbackParameters.speed
        )
    }

    private fun checkMainLooper() {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "PlaybackController must be accessed from the main looper"
        }
    }
}
