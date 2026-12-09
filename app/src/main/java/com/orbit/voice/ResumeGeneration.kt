package com.orbit.voice

import java.io.InterruptedIOException
import kotlinx.coroutines.CancellationException

/**
 * One stored segment as seen by the resume planner. Source text is nullable because
 * databases created before it was persisted have no original wording.
 */
internal data class SegmentSnapshot(
    val segmentIndex: Int,
    val status: String,
    val sourceText: String?
)

internal sealed interface ResumePlan {
    data object NothingToResume : ResumePlan
    data object MissingSourceText : ResumePlan
    data class Ready(val segments: List<SegmentSnapshot>) : ResumePlan
}

internal class TtsHttpException(
    val statusCode: Int,
    message: String
) : IllegalStateException(message)

internal data class TtsRetryPolicy(
    val maxExtraAttempts: Int = 2,
    val delaysMs: List<Long> = listOf(1_000L, 3_000L)
)

internal sealed interface SegmentGenerationResult {
    data object MissingSourceText : SegmentGenerationResult
    data object NothingToResume : SegmentGenerationResult
    data object FinishedAll : SegmentGenerationResult
    data class Stopped(
        val segmentIndex: Int,
        val error: Throwable,
        val attempts: Int
    ) : SegmentGenerationResult
}

/** Incomplete segments are resumed in order. Any missing source text blocks the whole item. */
internal fun planResume(segments: List<SegmentSnapshot>): ResumePlan {
    val incomplete = segments
        .filter { it.status != AudioSegmentStatus.COMPLETED }
        .sortedBy { it.segmentIndex }
    if (incomplete.isEmpty()) return ResumePlan.NothingToResume
    if (incomplete.any { it.sourceText.isNullOrBlank() }) return ResumePlan.MissingSourceText
    return ResumePlan.Ready(incomplete)
}

internal fun isRetryableTtsFailure(error: Throwable): Boolean {
    if (error is CancellationException) return false
    if (error is TtsHttpException) {
        return error.statusCode == 429 || error.statusCode == 502 || error.statusCode == 503
    }
    // OkHttp reports connect/read/call timeouts as interrupted IO, not as HTTP statuses.
    return error is InterruptedIOException
}

/**
 * Requests only segments that are not COMPLETED. A failed segment stops the walk;
 * later segments are not marked and are not requested.
 * 429/502/503 and timeouts are retried at most [TtsRetryPolicy.maxExtraAttempts] times.
 */
internal suspend fun generateIncompleteSegments(
    segments: List<SegmentSnapshot>,
    synthesize: suspend (segmentIndex: Int, text: String) -> ByteArray,
    onSegmentStart: suspend (segmentIndex: Int) -> Unit = {},
    onRetry: suspend (segmentIndex: Int, retryNumber: Int, error: Throwable) -> Unit = { _, _, _ -> },
    onSegmentSucceeded: suspend (segmentIndex: Int, bytes: ByteArray) -> Unit,
    delay: suspend (millis: Long) -> Unit = { kotlinx.coroutines.delay(it) },
    isRetryable: (Throwable) -> Boolean = ::isRetryableTtsFailure,
    retryPolicy: TtsRetryPolicy = TtsRetryPolicy()
): SegmentGenerationResult {
    val ready = when (val plan = planResume(segments)) {
        ResumePlan.MissingSourceText -> return SegmentGenerationResult.MissingSourceText
        ResumePlan.NothingToResume -> return SegmentGenerationResult.NothingToResume
        is ResumePlan.Ready -> plan.segments
    }
    for (segment in ready) {
        val text = checkNotNull(segment.sourceText)
        onSegmentStart(segment.segmentIndex)
        var extraAttempts = 0
        while (true) {
            try {
                val bytes = synthesize(segment.segmentIndex, text)
                onSegmentSucceeded(segment.segmentIndex, bytes)
                break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val attempts = extraAttempts + 1
                if (!isRetryable(error) || extraAttempts >= retryPolicy.maxExtraAttempts) {
                    return SegmentGenerationResult.Stopped(segment.segmentIndex, error, attempts)
                }
                onRetry(segment.segmentIndex, extraAttempts + 1, error)
                delay(retryPolicy.delaysMs.getOrElse(extraAttempts) { retryPolicy.delaysMs.last() })
                extraAttempts++
            }
        }
    }
    return SegmentGenerationResult.FinishedAll
}
