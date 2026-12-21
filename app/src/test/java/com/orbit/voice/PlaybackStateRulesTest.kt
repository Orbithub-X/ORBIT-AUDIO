package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStateRulesTest {
    @Test fun remainingTimeIsClampedAndRejectsUnknownDuration() {
        assertEquals(7_000L, PlaybackStateRules.remainingDurationMs(10_000L, 3_000L))
        assertEquals(0L, PlaybackStateRules.remainingDurationMs(10_000L, 12_000L))
        assertEquals(10_000L, PlaybackStateRules.remainingDurationMs(10_000L, -5L))
        assertNull(PlaybackStateRules.remainingDurationMs(null, 0L))
        assertNull(PlaybackStateRules.remainingDurationMs(-1L, 0L))
    }

    @Test fun unknownAndNegativeDurationsAreNormalized() {
        assertNull(PlaybackStateRules.normalizedDurationMs(Long.MIN_VALUE, Long.MIN_VALUE))
        assertNull(PlaybackStateRules.normalizedDurationMs(-1L, Long.MIN_VALUE))
        assertEquals(0L, PlaybackStateRules.normalizedDurationMs(0L, Long.MIN_VALUE))
    }

    @Test fun supportedSpeedsAreExactlyTheSixRequiredValues() {
        assertEquals(listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f), PlaybackStateRules.supportedSpeeds)
        PlaybackStateRules.supportedSpeeds.forEach { assertTrue(PlaybackStateRules.isSupportedSpeed(it)) }
        assertFalse(PlaybackStateRules.isSupportedSpeed(1.1f))
    }

    @Test fun mediaIdRoundTripsArticleAndSegment() {
        val mediaId = PlaybackStateRules.mediaId("article-123", 4)
        assertEquals("article-123", PlaybackStateRules.articleIdFromMediaId(mediaId))
        assertNull(PlaybackStateRules.articleIdFromMediaId(null))
        assertNull(PlaybackStateRules.articleIdFromMediaId("invalid"))
    }

    @Test fun relativeSeekStaysWithinSegmentAndClampsBoundaries() {
        val durations = listOf(60_000L, 60_000L, 60_000L)
        assertEquals(PlaybackStateRules.SeekTarget(1, 35_000L),
            PlaybackStateRules.relativeSeekTarget(1, 20_000L, durations, 15_000L))
        assertEquals(PlaybackStateRules.SeekTarget(1, 5_000L),
            PlaybackStateRules.relativeSeekTarget(1, 20_000L, durations, -15_000L))
        assertEquals(PlaybackStateRules.SeekTarget(0, 0L),
            PlaybackStateRules.relativeSeekTarget(0, 5_000L, durations, -15_000L))
        assertEquals(PlaybackStateRules.SeekTarget(2, 60_000L),
            PlaybackStateRules.relativeSeekTarget(2, 55_000L, durations, 15_000L))
    }

    @Test fun relativeSeekCrossesOnlyQueuedSegments() {
        val durations = listOf(60_000L, 60_000L)
        assertEquals(PlaybackStateRules.SeekTarget(1, 10_000L),
            PlaybackStateRules.relativeSeekTarget(0, 55_000L, durations, 15_000L))
        assertEquals(PlaybackStateRules.SeekTarget(0, 50_000L),
            PlaybackStateRules.relativeSeekTarget(1, 5_000L, durations, -15_000L))
        assertEquals(PlaybackStateRules.SeekTarget(1, 0L),
            PlaybackStateRules.relativeSeekTarget(0, 45_000L, durations, 15_000L))
    }

    @Test fun relativeSeekHandlesShortAndUnknownDurations() {
        assertEquals(PlaybackStateRules.SeekTarget(2, 3_000L),
            PlaybackStateRules.relativeSeekTarget(0, 8_000L, listOf(10_000L, 5_000L, 60_000L), 15_000L))
        assertEquals(PlaybackStateRules.SeekTarget(1, 0L),
            PlaybackStateRules.relativeSeekTarget(2, 2_000L, listOf(60_000L, null, 60_000L), -15_000L))
        assertNull(PlaybackStateRules.relativeSeekTarget(0, 0L, emptyList(), 15_000L))
        assertNull(PlaybackStateRules.relativeSeekTarget(3, 0L, listOf(60_000L), 15_000L))
    }
}
