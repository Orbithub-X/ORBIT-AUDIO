package com.orbit.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SleepTimerMode { OFF, TIMED, SEGMENT_END }

data class SleepTimerUiState(
    val mode: SleepTimerMode = SleepTimerMode.OFF,
    val remainingMs: Long = 0L
) {
    val isActive: Boolean get() = mode != SleepTimerMode.OFF
    fun label(): String = when (mode) {
        SleepTimerMode.OFF -> "睡眠定时"
        SleepTimerMode.SEGMENT_END -> "本段结束停"
        SleepTimerMode.TIMED -> {
            val totalSeconds = (remainingMs.coerceAtLeast(0L) + 999L) / 1000L
            "%02d:%02d 后停".format(totalSeconds / 60L, totalSeconds % 60L)
        }
    }
}

/**
 * Process-local sleep timer. Nothing is persisted, so a process restart can
 * never restore an expired timer. PlaybackService owns ticking, which keeps
 * the timer working in background and on the lock screen. Time only counts
 * down while audio is actually playing, so pausing never triggers a stop.
 */
object SleepTimer {
    val optionsMinutes = listOf(10, 20, 30, 60)
    const val MIN_CUSTOM_MINUTES = 1
    const val MAX_CUSTOM_MINUTES = 180

    fun parseCustomMinutes(input: String): Int? =
        input.trim().toIntOrNull()?.takeIf { it in MIN_CUSTOM_MINUTES..MAX_CUSTOM_MINUTES }
    private val _state = MutableStateFlow(SleepTimerUiState())
    val state: StateFlow<SleepTimerUiState> = _state.asStateFlow()

    @Synchronized
    fun setMinutes(minutes: Int) {
        require(minutes in MIN_CUSTOM_MINUTES..MAX_CUSTOM_MINUTES)
        _state.value = SleepTimerUiState(SleepTimerMode.TIMED, minutes * 60_000L)
    }

    @Synchronized
    fun setSegmentEnd() {
        _state.value = SleepTimerUiState(SleepTimerMode.SEGMENT_END, 0L)
    }

    @Synchronized
    fun cancel() {
        _state.value = SleepTimerUiState()
    }

    /** Extends by 10 minutes. Segment-end mode converts to a timed stop. */
    @Synchronized
    fun extend(segmentRemainingMs: Long = 0L) {
        val current = _state.value
        _state.value = when (current.mode) {
            SleepTimerMode.OFF -> current
            SleepTimerMode.TIMED -> current.copy(remainingMs = current.remainingMs + 10 * 60_000L)
            SleepTimerMode.SEGMENT_END -> SleepTimerUiState(
                SleepTimerMode.TIMED,
                segmentRemainingMs.coerceAtLeast(0L) + 10 * 60_000L
            )
        }
    }

    /** Returns true when playback should pause now. */
    @Synchronized
    fun tick(elapsedMs: Long, isPlaying: Boolean): Boolean {
        val current = _state.value
        if (current.mode != SleepTimerMode.TIMED || !isPlaying || elapsedMs <= 0L) return false
        val remaining = current.remainingMs - elapsedMs
        return if (remaining <= 0L) {
            _state.value = SleepTimerUiState()
            true
        } else {
            _state.value = current.copy(remainingMs = remaining)
            false
        }
    }

    /** Returns true when an automatic segment transition should pause. */
    @Synchronized
    fun onSegmentTransition(auto: Boolean): Boolean {
        if (!auto || _state.value.mode != SleepTimerMode.SEGMENT_END) return false
        _state.value = SleepTimerUiState()
        return true
    }

    @Synchronized
    fun onPlaybackEnded(): Boolean {
        if (_state.value.mode != SleepTimerMode.SEGMENT_END) return false
        _state.value = SleepTimerUiState()
        return true
    }
}
