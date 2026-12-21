package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentTitlesTest {
    @Test fun localTitleUsesHeadingThenFirstClause() {
        assertEquals("清晨的车站", SegmentTitles.localTitle("# 清晨的车站\n正文开始。", 1))
        assertEquals("雨停以后", SegmentTitles.localTitle("雨停以后，街道慢慢亮起来。后来人们出门。", 2))
        assertEquals("第 3 段", SegmentTitles.localTitle("  ", 3))
    }

    @Test fun sampleKeepsBeginningMiddleAndEnd() {
        val text = "开始" + "甲".repeat(2000) + "中间" + "乙".repeat(2000) + "结尾"
        val sampled = SegmentTitles.sampleForCloud(text, 900)
        assertTrue(sampled.length <= 900)
        assertTrue(sampled.startsWith("开始"))
        assertTrue(sampled.endsWith("结尾"))
    }

    @Test fun cloudBatchMustBeComplete() {
        val json = """{"segments":[{"segmentIndex":2,"title":"雨停以后","summary":"街道亮起来。"},{"segmentIndex":1,"title":"清晨车站","summary":"人物等待出发。"}]}"""
        val parsed = SegmentTitles.parseCloudTitles(json, listOf(1, 2))
        assertEquals(listOf(1, 2), parsed.map { it.segmentIndex })
        assertThrows(IllegalArgumentException::class.java) {
            SegmentTitles.parseCloudTitles(json, listOf(1, 2, 3))
        }
    }

    @Test fun manualTitleIsNeverOverwritten() {
        val segment = AudioSegmentEntity(
            id = "item-1", audioItemId = "item", segmentIndex = 1,
            relativePath = "audio/item/segment_0001.mp3",
            status = AudioSegmentStatus.COMPLETED, fileSizeBytes = 1,
            durationMs = null, createdAt = 1, segmentText = "正文",
            segmentTitle = "我的标题", segmentSummary = "我的摘要。",
            segmentTitleSource = SegmentTitleSource.MANUAL, titleManuallyEdited = true
        )
        val updated = SegmentTitles.applyCloudTitle(
            segment, CloudSegmentTitle(1, "云端标题", "云端摘要。")
        )
        assertEquals("我的标题", updated.segmentTitle)
        assertEquals("我的摘要。", updated.segmentSummary)
    }

    @Test fun cloudTitlesRequireSwitchAndAuthentication() {
        assertFalse(SegmentTitles.shouldRequestCloudTitles(enabled = false, authenticated = true))
        assertFalse(SegmentTitles.shouldRequestCloudTitles(enabled = true, authenticated = false))
        assertTrue(SegmentTitles.shouldRequestCloudTitles(enabled = true, authenticated = true))
    }
}
