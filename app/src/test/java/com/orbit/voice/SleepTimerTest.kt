package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SleepTimerTest {
    @Before fun reset() = SleepTimer.cancel()

    @Test fun countsDownOnlyWhilePlaying() {
        SleepTimer.setMinutes(10)
        assertFalse(SleepTimer.tick(60_000L, isPlaying = false))
        assertEquals(600_000L, SleepTimer.state.value.remainingMs)
        assertFalse(SleepTimer.tick(60_000L, isPlaying = true))
        assertEquals(540_000L, SleepTimer.state.value.remainingMs)
    }

    @Test fun expiresAndClears() {
        SleepTimer.setMinutes(10)
        assertTrue(SleepTimer.tick(600_000L, isPlaying = true))
        assertEquals(SleepTimerMode.OFF, SleepTimer.state.value.mode)
    }

    @Test fun customMinutesAcceptsBoundaries() {
        assertEquals(1, SleepTimer.parseCustomMinutes("1"))
        assertEquals(45, SleepTimer.parseCustomMinutes(" 45 "))
        assertEquals(180, SleepTimer.parseCustomMinutes("180"))
        SleepTimer.setMinutes(45)
        assertEquals(2_700_000L, SleepTimer.state.value.remainingMs)
    }

    @Test fun customMinutesRejectsInvalidInput() {
        assertNull(SleepTimer.parseCustomMinutes(""))
        assertNull(SleepTimer.parseCustomMinutes("0"))
        assertNull(SleepTimer.parseCustomMinutes("181"))
        assertNull(SleepTimer.parseCustomMinutes("1.5"))
        assertNull(SleepTimer.parseCustomMinutes("abc"))
    }

    @Test fun extendAndCancel() {
        SleepTimer.setMinutes(20)
        SleepTimer.extend()
        assertEquals(1_800_000L, SleepTimer.state.value.remainingMs)
        SleepTimer.cancel()
        assertFalse(SleepTimer.state.value.isActive)
    }

    @Test fun segmentEndOnlyOnAutoTransition() {
        SleepTimer.setSegmentEnd()
        assertFalse(SleepTimer.onSegmentTransition(auto = false))
        assertTrue(SleepTimer.state.value.isActive)
        assertTrue(SleepTimer.onSegmentTransition(auto = true))
        assertFalse(SleepTimer.state.value.isActive)
    }

    @Test fun extendSegmentEndConvertsToTimed() {
        SleepTimer.setSegmentEnd()
        SleepTimer.extend(segmentRemainingMs = 120_000L)
        assertEquals(SleepTimerMode.TIMED, SleepTimer.state.value.mode)
        assertEquals(720_000L, SleepTimer.state.value.remainingMs)
    }
}
