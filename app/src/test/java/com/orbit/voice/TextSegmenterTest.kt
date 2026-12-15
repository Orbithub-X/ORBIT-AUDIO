package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TextSegmenterTest {
    @Test fun emptyTextReturnsNoSegments() {
        assertEquals(emptyList<String>(), TextSegmenter.splitText("  \n  ", 100))
    }

    @Test fun shortTextStaysOneSegment() {
        assertEquals(listOf("你好，世界。"), TextSegmenter.splitText("你好，世界。", 100))
    }

    @Test fun newlineIsPreferredCutPoint() {
        val source = "第一段文字内容比较长一些。\n第二段文字内容也比较长一些。\n第三段。"
        val parts = TextSegmenter.splitText(source, 20)
        assertTrue(parts.all { it.length <= 20 })
        assertTrue(parts.first().endsWith("。"))
    }

    @Test fun chinesePunctuationIsPreferredCutPoint() {
        val source = "这是一个比较长的句子，用来测试分段逻辑是否优先在标点处切开，后面还有更多内容继续补充说明。"
        val parts = TextSegmenter.splitText(source, 25)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= 25 })
    }

    @Test fun hardCutWhenNoSuitablePunctuation() {
        val source = "a".repeat(250)
        val parts = TextSegmenter.splitText(source, 100)
        assertEquals(listOf(100, 100, 50), parts.map { it.length })
    }

    @Test fun everySegmentRespectsLimit() {
        val source = ("这是一段中文文本，包含标点。".repeat(50))
        val parts = TextSegmenter.splitText(source, 180)
        assertTrue(parts.isNotEmpty())
        assertTrue(parts.all { it.length <= 180 })
    }
}

class WorkerApiClientTest {
    @Test fun normalizeBaseTrimsTrailingSlash() {
        assertEquals(
            "https://example.workers.dev",
            WorkerApiClient.normalizeBase("  https://example.workers.dev///  ")
        )
    }

    @Test fun normalizeBaseRequiresHttps() {
        assertThrows(IllegalArgumentException::class.java) {
            WorkerApiClient.normalizeBase("http://example.workers.dev")
        }
    }
}
