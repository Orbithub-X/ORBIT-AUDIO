package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationRetryBackoffTest {
    @Test fun backoffDelays() {
        assertEquals(3000L, GenerationRetryRules.delayMs(1))
        assertEquals(8500L, GenerationRetryRules.delayMs(2, 500))
        assertEquals(20000L, GenerationRetryRules.delayMs(3))
    }
    @Test fun rateLimitWaitCap() {
        assertEquals(30, GenerationRetryRules.rateLimitWaitSeconds(30))
        assertNull(GenerationRetryRules.rateLimitWaitSeconds(61))
        assertNull(GenerationRetryRules.rateLimitWaitSeconds(null))
    }
    @Test fun splitOnlySuitableErrors() {
        assertTrue(GenerationRetryRules.shouldSplitForError("UPSTREAM_TIMEOUT", false))
        assertTrue(GenerationRetryRules.shouldSplitForError("TEXT_TOO_LONG", false))
        assertFalse(GenerationRetryRules.shouldSplitForError("RATE_LIMITED", false))
        assertFalse(GenerationRetryRules.shouldSplitForError("AUTH_FAILED", false))
        assertFalse(GenerationRetryRules.shouldSplitForError("CONTENT_REJECTED", false))
    }
}
