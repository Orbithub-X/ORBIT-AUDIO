package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioItemStatusTest {
    @Test
    fun generationStatusReflectsCompletedPartialFailedAndInterruptedResults() {
        assertEquals(AudioItemStatus.COMPLETED, AudioItemStatus.afterGeneration(3, 3))
        assertEquals(AudioItemStatus.PARTIAL, AudioItemStatus.afterGeneration(1, 3))
        assertEquals(AudioItemStatus.FAILED, AudioItemStatus.afterGeneration(0, 3))
        assertEquals(AudioItemStatus.INTERRUPTED, AudioItemStatus.afterGeneration(0, 3, interrupted = true))
    }
}
