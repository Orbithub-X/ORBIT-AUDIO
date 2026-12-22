package com.orbit.voice

import kotlin.math.PI
import kotlin.math.sin

/**
 * Pure rules for the premium feel and smoothness polish batch.
 * Kept free of Compose types so the motion targets stay unit testable.
 */
object PolishRules {
    fun pressScale(pressed: Boolean): Float = if (pressed) 0.97f else 1f

    fun thumbSizeDp(dragging: Boolean): Int = if (dragging) 26 else 18

    fun trackHeightDp(dragging: Boolean): Int = if (dragging) 6 else 4

    fun dragPositionMs(fraction: Float, durationMs: Long?): Long {
        if (durationMs == null || durationMs <= 0L) return 0L
        return (fraction.coerceIn(0f, 1f) * durationMs).toLong()
    }

    /**
     * Wave bars only move while audio is really playing. Paused bars rest
     * at a fixed low scale so the visual never implies playback.
     */
    fun waveBarScale(isPlaying: Boolean, phase: Float, index: Int): Float {
        if (!isPlaying) return 0.45f
        val wave = sin((phase * 2f * PI + index * 0.9).toFloat())
        return (0.72f + 0.28f * wave).coerceIn(0.44f, 1f)
    }
}
