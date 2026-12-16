package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationRetryRulesTest {
    @Test
    fun transientHttpStatusesAreRetryable() {
        assertTrue(GenerationRetryRules.isTransientHttp(408))
        assertTrue(GenerationRetryRules.isTransientHttp(429))
        assertTrue(GenerationRetryRules.isTransientHttp(502))
        assertFalse(GenerationRetryRules.isTransientHttp(401))
        assertFalse(GenerationRetryRules.isTransientHttp(413))
    }

    @Test
    fun longTextSplitsOnFailureWithinDepthLimit() {
        assertTrue(GenerationRetryRules.shouldSplitOnFailure(1800, 0))
        assertTrue(GenerationRetryRules.shouldSplitOnFailure(900, 1))
        assertFalse(GenerationRetryRules.shouldSplitOnFailure(600, 0))
        assertFalse(GenerationRetryRules.shouldSplitOnFailure(1800, 2))
        assertEquals(900, GenerationRetryRules.splitTargetLength(1800))
        assertEquals(400, GenerationRetryRules.splitTargetLength(700))
    }

    @Test
    fun retryDelayBacksOffByAttempt() {
        assertEquals(3_000L, GenerationRetryRules.delayMs(1))
        assertEquals(8_000L, GenerationRetryRules.delayMs(2))
        assertEquals(20_000L, GenerationRetryRules.delayMs(3))
    }
}
