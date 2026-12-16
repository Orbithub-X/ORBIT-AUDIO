package com.orbit.voice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
class BatchFailureRulesTest {
    @Test fun stopsAfterThreeTransient() {
        assertFalse(BatchFailureRules.shouldStopBatch("UPSTREAM_UNAVAILABLE", 2))
        assertTrue(BatchFailureRules.shouldStopBatch("UPSTREAM_UNAVAILABLE", 3))
    }
    @Test fun fatalCodesStopImmediately() {
        listOf("MODEL_UNAVAILABLE","AUTH_FAILED","SERVICE_NOT_CONFIGURED","NOT_FOUND").forEach {
            assertTrue(BatchFailureRules.shouldStopBatch(it, 1))
            assertFalse(BatchFailureRules.shouldRetry(it))
        }
    }
    @Test fun contentRejectedContinues() {
        assertFalse(BatchFailureRules.shouldStopBatch("CONTENT_REJECTED", 5))
        assertFalse(BatchFailureRules.shouldRetry("CONTENT_REJECTED"))
    }
    @Test fun transientRetries() {
        assertTrue(BatchFailureRules.shouldRetry("RATE_LIMITED"))
        assertTrue(BatchFailureRules.shouldRetry(null))
    }
}
