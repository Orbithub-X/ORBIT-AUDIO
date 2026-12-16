package com.orbit.voice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
class BatchFailureRulesTest {
    @Test fun stopsAfterThreeTransient() {
        assertFalse(BatchFailureRules.shouldStopBatch("UPSTREAM_UNAVAILABLE", 2))
        assertTrue(BatchFailureRules.shouldStopBatch("UPSTREAM_UNAVAILABLE", 3))
    }
    @Test fun modelUnavailableStopsImmediately() {
        assertTrue(BatchFailureRules.shouldStopBatch("MODEL_UNAVAILABLE", 1))
    }
    @Test fun contentRejectedDoesNotStopBatch() {
        assertFalse(BatchFailureRules.shouldStopBatch("CONTENT_REJECTED", 5))
    }
}
