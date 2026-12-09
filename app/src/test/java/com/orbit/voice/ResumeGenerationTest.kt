package com.orbit.voice

import java.net.SocketTimeoutException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeGenerationTest {
    @Test
    fun failureStopsOnThatSegmentAndLeavesLaterSegmentsUntouched() = runTest {
        val requested = mutableListOf<Int>()
        val succeeded = mutableListOf<Int>()
        val result = generateIncompleteSegments(
            segments = snapshots(
                1 to AudioSegmentStatus.COMPLETED,
                2 to AudioSegmentStatus.PENDING,
                3 to AudioSegmentStatus.PENDING,
                4 to AudioSegmentStatus.INTERRUPTED
            ),
            synthesize = { index, _ ->
                requested += index
                if (index == 2) throw IllegalStateException("上游 500")
                byteArrayOf(1)
            },
            onSegmentSucceeded = { index, _ -> succeeded += index },
            delay = { error("不应退避") }
        )

        val stopped = result as SegmentGenerationResult.Stopped
        assertEquals(2, stopped.segmentIndex)
        assertEquals(1, stopped.attempts)
        assertEquals(listOf(2), requested)
        assertTrue(succeeded.isEmpty())
    }

    @Test
    fun resumeRequestsOnlyIncompleteSegments() = runTest {
        val requested = mutableListOf<Int>()
        val result = generateIncompleteSegments(
            segments = snapshots(
                1 to AudioSegmentStatus.COMPLETED,
                2 to AudioSegmentStatus.FAILED,
                3 to AudioSegmentStatus.PENDING
            ),
            synthesize = { index, text ->
                requested += index
                assertEquals("第${index}段", text)
                byteArrayOf(index.toByte())
            },
            onSegmentSucceeded = { _, _ -> }
        )

        assertEquals(SegmentGenerationResult.FinishedAll, result)
        assertEquals(listOf(2, 3), requested)
    }

    @Test
    fun missingSourceTextDoesNotCallTts() = runTest {
        var calls = 0
        val result = generateIncompleteSegments(
            segments = listOf(
                SegmentSnapshot(1, AudioSegmentStatus.COMPLETED, "已有原文"),
                SegmentSnapshot(2, AudioSegmentStatus.FAILED, null),
                SegmentSnapshot(3, AudioSegmentStatus.PENDING, null)
            ),
            synthesize = { _, _ ->
                calls++
                byteArrayOf(1)
            },
            onSegmentSucceeded = { _, _ -> }
        )

        assertEquals(SegmentGenerationResult.MissingSourceText, result)
        assertEquals(0, calls)
    }

    @Test
    fun retryableStatusesAndTimeoutsStopAfterTwoExtraAttempts() = runTest {
        listOf(
            TtsHttpException(429, "rate"),
            TtsHttpException(502, "bad gateway"),
            TtsHttpException(503, "unavailable"),
            SocketTimeoutException("timeout")
        ).forEach { failure ->
            val delays = mutableListOf<Long>()
            var calls = 0
            val result = generateIncompleteSegments(
                segments = snapshots(1 to AudioSegmentStatus.PENDING),
                synthesize = { _, _ ->
                    calls++
                    throw failure
                },
                onSegmentSucceeded = { _, _ -> },
                delay = { delays += it }
            )

            val stopped = result as SegmentGenerationResult.Stopped
            assertEquals(3, calls)
            assertEquals(3, stopped.attempts)
            assertEquals(listOf(1_000L, 3_000L), delays)
            assertEquals(1, stopped.segmentIndex)
        }
    }

    @Test
    fun clientErrorsAreNotRetriedAndLaterSegmentsStayUnrequested() = runTest {
        listOf(401, 413).forEach { status ->
            val requested = mutableListOf<Int>()
            val delays = mutableListOf<Long>()
            val result = generateIncompleteSegments(
                segments = snapshots(
                    1 to AudioSegmentStatus.COMPLETED,
                    2 to AudioSegmentStatus.FAILED,
                    3 to AudioSegmentStatus.PENDING
                ),
                synthesize = { index, _ ->
                    requested += index
                    throw TtsHttpException(status, "HTTP $status")
                },
                onSegmentSucceeded = { _, _ -> },
                delay = { delays += it }
            )

            val stopped = result as SegmentGenerationResult.Stopped
            assertEquals(2, stopped.segmentIndex)
            assertEquals(1, stopped.attempts)
            assertEquals(listOf(2), requested)
            assertTrue(delays.isEmpty())
        }
    }

    @Test
    fun retryThenSuccessContinuesWithRemainingSegments() = runTest {
        val requested = mutableListOf<Int>()
        var failures = 0
        val result = generateIncompleteSegments(
            segments = snapshots(
                1 to AudioSegmentStatus.COMPLETED,
                2 to AudioSegmentStatus.PENDING,
                3 to AudioSegmentStatus.PENDING
            ),
            synthesize = { index, _ ->
                requested += index
                if (index == 2 && failures < 2) {
                    failures++
                    throw TtsHttpException(429, "rate")
                }
                byteArrayOf(1)
            },
            onSegmentSucceeded = { _, _ -> },
            delay = { }
        )

        assertEquals(SegmentGenerationResult.FinishedAll, result)
        assertEquals(listOf(2, 2, 2, 3), requested)
    }

    private fun snapshots(vararg rows: Pair<Int, String>) = rows.map { (index, status) ->
        SegmentSnapshot(index, status, "第${index}段")
    }
}
