package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolishRulesTest {
    @Test
    fun pressScaleShrinksOnlyWhilePressed() {
        assertEquals(0.97f, PolishRules.pressScale(true), 0.001f)
        assertEquals(1f, PolishRules.pressScale(false), 0.001f)
    }

    @Test
    fun thumbAndTrackGrowWhileDragging() {
        assertEquals(26, PolishRules.thumbSizeDp(true))
        assertEquals(18, PolishRules.thumbSizeDp(false))
        assertEquals(6, PolishRules.trackHeightDp(true))
        assertEquals(4, PolishRules.trackHeightDp(false))
    }

    @Test
    fun dragPositionClampsAndHandlesUnknownDuration() {
        assertEquals(30_000L, PolishRules.dragPositionMs(0.5f, 60_000L))
        assertEquals(60_000L, PolishRules.dragPositionMs(1.4f, 60_000L))
        assertEquals(0L, PolishRules.dragPositionMs(-0.2f, 60_000L))
        assertEquals(0L, PolishRules.dragPositionMs(0.5f, null))
        assertEquals(0L, PolishRules.dragPositionMs(0.5f, 0L))
    }

    @Test
    fun waveBarsRestWhenPausedAndMoveWhenPlaying() {
        assertEquals(0.45f, PolishRules.waveBarScale(false, 0.3f, 2), 0.001f)
        val scales = (0..4).map { PolishRules.waveBarScale(true, 0.25f, it) }
        assertTrue(scales.all { it in 0.44f..1f })
        assertTrue(scales.distinct().size > 1)
    }
}
