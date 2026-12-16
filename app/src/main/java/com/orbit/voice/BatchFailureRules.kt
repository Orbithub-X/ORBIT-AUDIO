package com.orbit.voice

internal object BatchFailureRules {
    const val CONSECUTIVE_FAILURE_LIMIT = 3
    fun isTransient(errorCode: String?): Boolean =
        errorCode in setOf("RATE_LIMITED", "UPSTREAM_TIMEOUT", "UPSTREAM_UNAVAILABLE", null)
    fun shouldStopBatch(errorCode: String?, consecutiveFailures: Int): Boolean =
        errorCode == "MODEL_UNAVAILABLE" ||
            (isTransient(errorCode) && consecutiveFailures >= CONSECUTIVE_FAILURE_LIMIT)
}
