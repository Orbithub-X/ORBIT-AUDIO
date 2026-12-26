package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveArticlesTest {
    // Fictional text only. Never put real sensitive content in tests.
    private val fictionalTitle = "虚构小镇的清晨"
    private val fictionalSubtitle = "第 1 段 · 虚构的车站"
    private val fictionalSummary = "虚构人物在清晨出发。"

    @Test fun sensitiveArticleCannotUseCloud() {
        assertFalse(SensitiveArticleRules.canUseCloud(sensitive = true))
        assertTrue(SensitiveArticleRules.canUseCloud(sensitive = false))
    }

    @Test fun cloudTitlesBlockedForSensitiveEvenWhenEnabledAndAuthenticated() {
        assertFalse(
            SensitiveArticleRules.shouldRequestCloudTitles(
                enabled = true, authenticated = true, sensitive = true
            )
        )
        assertFalse(
            SegmentTitles.shouldRequestCloudTitles(
                enabled = true, authenticated = true, sensitive = true
            )
        )
        assertTrue(
            SegmentTitles.shouldRequestCloudTitles(
                enabled = true, authenticated = true, sensitive = false
            )
        )
    }

    @Test fun notificationShowsOnlyPrivateReadingForSensitive() {
        assertEquals(
            "私密朗读",
            SensitiveArticleRules.notificationTitle(fictionalTitle, sensitive = true)
        )
        assertEquals(
            "私密朗读",
            SensitiveArticleRules.notificationSubtitle(fictionalSubtitle, sensitive = true)
        )
        assertEquals(
            "私密朗读",
            SensitiveArticleRules.notificationDescription(fictionalSummary, sensitive = true)
        )
    }

    @Test fun ordinaryArticleNotificationUnchanged() {
        assertEquals(
            fictionalTitle,
            SensitiveArticleRules.notificationTitle(fictionalTitle, sensitive = false)
        )
        assertEquals(
            fictionalSubtitle,
            SensitiveArticleRules.notificationSubtitle(fictionalSubtitle, sensitive = false)
        )
        assertEquals(
            fictionalSummary,
            SensitiveArticleRules.notificationDescription(fictionalSummary, sensitive = false)
        )
    }

    @Test fun markingAndUnmarkingIds() {
        val marked = SensitiveArticleRules.updatedIds(emptySet(), "article-1", sensitive = true)
        assertEquals(setOf("article-1"), marked)
        val markedAgain = SensitiveArticleRules.updatedIds(marked, "article-1", sensitive = true)
        assertEquals(setOf("article-1"), markedAgain)
        val unmarked = SensitiveArticleRules.updatedIds(marked, "article-1", sensitive = false)
        assertEquals(emptySet<String>(), unmarked)
    }

    @Test fun cloudBlockedStopsBatchImmediately() {
        assertTrue(
            BatchFailureRules.shouldStopBatch(
                SensitiveArticleRules.CLOUD_BLOCKED_CODE, consecutiveFailures = 1
            )
        )
        assertFalse(BatchFailureRules.shouldRetry(SensitiveArticleRules.CLOUD_BLOCKED_CODE))
    }
}
