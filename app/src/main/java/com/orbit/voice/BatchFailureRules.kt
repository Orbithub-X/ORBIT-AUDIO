package com.orbit.voice

internal object BatchFailureRules {
    const val CONSECUTIVE_FAILURE_LIMIT = 3

    private val stopImmediately = setOf(
        "MODEL_UNAVAILABLE", "AUTH_FAILED", "SERVICE_NOT_CONFIGURED", "NOT_FOUND",
        SensitiveArticleRules.CLOUD_BLOCKED_CODE
    )
    private val transientCodes = setOf(
        "RATE_LIMITED", "UPSTREAM_TIMEOUT", "UPSTREAM_UNAVAILABLE"
    )

    fun isTransient(errorCode: String?): Boolean =
        errorCode == null || errorCode in transientCodes

    fun shouldRetry(errorCode: String?): Boolean = isTransient(errorCode)

    fun shouldStopBatch(errorCode: String?, consecutiveFailures: Int): Boolean =
        errorCode in stopImmediately ||
            (isTransient(errorCode) && consecutiveFailures >= CONSECUTIVE_FAILURE_LIMIT)
}
