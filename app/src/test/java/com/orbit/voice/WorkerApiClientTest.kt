package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkerErrorCodeTest {
    @Test
    fun errorCodesMapToDistinctMessages() {
        assertTrue(WorkerApiClient.errorMessage(401, "AUTH_FAILED", null).contains("密码"))
        assertTrue(WorkerApiClient.errorMessage(502, "MODEL_UNAVAILABLE", null).contains("模型"))
        assertTrue(WorkerApiClient.errorMessage(422, "CONTENT_REJECTED", null).contains("拒绝"))
        assertTrue(WorkerApiClient.errorMessage(429, "RATE_LIMITED", 45).contains("45"))
    }

    @Test
    fun errorBodyParsesCodeAndRetryAfter() {
        val parsed = WorkerApiClient.parseErrorBody(
            """{"error":"x","code":"RATE_LIMITED","retryAfterSeconds":30}"""
        )
        assertEquals("RATE_LIMITED", parsed.code)
        assertEquals(30, parsed.retryAfterSeconds)
        assertEquals(null, WorkerApiClient.parseErrorBody("not json").code)
    }
}
