package com.orbit.voice

internal object GenerationRetryRules {
    const val MAX_ATTEMPTS = 3
    const val MAX_SPLIT_DEPTH = 2
    const val MIN_SPLIT_LENGTH = 600

    fun shouldSplitOnFailure(textLength: Int, depth: Int): Boolean =
        textLength > MIN_SPLIT_LENGTH && depth < MAX_SPLIT_DEPTH

    fun splitTargetLength(textLength: Int): Int =
        maxOf(400, textLength / 2)

    fun isTransientHttp(statusCode: Int): Boolean =
        statusCode == 408 || statusCode == 429 || statusCode in 500..599

    fun delayMs(failedAttempt: Int): Long =
        2_000L * failedAttempt.coerceIn(1, MAX_ATTEMPTS)
}
