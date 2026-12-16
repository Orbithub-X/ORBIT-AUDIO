package com.orbit.voice

internal object GenerationRetryRules {
    const val MAX_ATTEMPTS = 3
    const val MAX_SPLIT_DEPTH = 2
    const val MIN_SPLIT_LENGTH = 600
    const val MAX_RATE_LIMIT_WAIT_SECONDS = 60

    fun shouldSplitOnFailure(textLength: Int, depth: Int): Boolean =
        textLength > MIN_SPLIT_LENGTH && depth < MAX_SPLIT_DEPTH

    fun shouldSplitForError(errorCode: String?, isIoError: Boolean): Boolean =
        isIoError || errorCode in setOf("UPSTREAM_TIMEOUT", "UPSTREAM_UNAVAILABLE", "TEXT_TOO_LONG")

    fun splitTargetLength(textLength: Int): Int =
        maxOf(400, textLength / 2)

    fun isTransientHttp(statusCode: Int): Boolean =
        statusCode == 408 || statusCode == 429 || statusCode in 500..599

    fun delayMs(failedAttempt: Int, jitterMs: Long = 0L): Long {
        val base = when (failedAttempt.coerceIn(1, MAX_ATTEMPTS)) {
            1 -> 3_000L
            2 -> 8_000L
            else -> 20_000L
        }
        return base + jitterMs.coerceIn(0L, 1_000L)
    }

    fun rateLimitWaitSeconds(retryAfterSeconds: Int?): Int? =
        retryAfterSeconds?.takeIf { it in 1..MAX_RATE_LIMIT_WAIT_SECONDS }
}
