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
}
