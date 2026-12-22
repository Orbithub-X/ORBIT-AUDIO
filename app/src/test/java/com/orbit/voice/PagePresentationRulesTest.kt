package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class PagePresentationRulesTest {

    @Test
    fun speedLabelUsesOneDecimalMinimum() {
        assertEquals("1.0倍", PagePresentationRules.speedLabel(1.0f))
        assertEquals("2.0倍", PagePresentationRules.speedLabel(2.0f))
        assertEquals("1.5倍", PagePresentationRules.speedLabel(1.5f))
    }

    @Test
    fun speedLabelKeepsQuarterSteps() {
        assertEquals("0.75倍", PagePresentationRules.speedLabel(0.75f))
        assertEquals("1.25倍", PagePresentationRules.speedLabel(1.25f))
        assertEquals("1.75倍", PagePresentationRules.speedLabel(1.75f))
    }

    @Test
    fun articleStatsBlankPromptsPaste() {
        assertEquals("先粘贴文章，再点开始生成", PagePresentationRules.articleStats(0, 0, 5))
    }

    @Test
    fun articleStatsShowsCounts() {
        assertEquals(
            "约 3200 字 · 预计 4 段 · 每段约 5 分钟",
            PagePresentationRules.articleStats(3200, 4, 5)
        )
    }

    @Test
    fun statusKindMapsStoredStatuses() {
        assertEquals(OrbitStatusKind.GENERATING, PagePresentationRules.statusKind(AudioItemStatus.GENERATING))
        assertEquals(OrbitStatusKind.COMPLETED, PagePresentationRules.statusKind(AudioItemStatus.COMPLETED))
        assertEquals(OrbitStatusKind.FAILED, PagePresentationRules.statusKind(AudioItemStatus.FAILED))
        assertEquals(OrbitStatusKind.PAUSED, PagePresentationRules.statusKind(AudioItemStatus.INTERRUPTED))
        assertEquals(OrbitStatusKind.PAUSED, PagePresentationRules.statusKind(AudioItemStatus.PARTIAL))
        assertEquals(OrbitStatusKind.INFO, PagePresentationRules.statusKind("UNKNOWN"))
    }
}
