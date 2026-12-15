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
    fun retryDelayBacksOffByAttempt() {
        assertEquals(2_000L, GenerationRetryRules.delayMs(1))
        assertEquals(4_000L, GenerationRetryRules.delayMs(2))
        assertEquals(6_000L, GenerationRetryRules.delayMs(3))
    }
}
