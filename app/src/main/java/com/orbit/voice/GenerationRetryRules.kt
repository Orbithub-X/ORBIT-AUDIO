package com.orbit.voice

internal object GenerationRetryRules {
    const val MAX_ATTEMPTS = 3

    fun isTransientHttp(statusCode: Int): Boolean =
        statusCode == 408 || statusCode == 429 || statusCode in 500..599

    fun delayMs(failedAttempt: Int): Long =
        2_000L * failedAttempt.coerceIn(1, MAX_ATTEMPTS)
}
