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

class SmartSegmenterTest {
    @Test fun englishLongTextFewerPlaybackSegments() {
        val sentence = "The quick brown fox jumps over the lazy dog near the river bank. "
        val source = sentence.repeat(400)
        val parts = TextSegmenter.splitForPlayback(source, 5)
        assertTrue(parts.size in 3..6)
        parts.forEach { assertTrue(TextSegmenter.estimatedMinutes(it) < 8.0) }
    }
    @Test fun chinesePlaybackNearTarget() {
        val source = "这是一段中文内容，用来验证智能分段。".repeat(200)
        val parts = TextSegmenter.splitForPlayback(source, 5)
        assertTrue(parts.size in 2..4)
    }
    @Test fun requestPiecesStaySafe() {
        val source = "word ".repeat(3000)
        val pieces = TextSegmenter.splitForRequest(source)
        assertTrue(pieces.size >= 3)
        pieces.forEach { assertTrue(TextSegmenter.readingUnits(it) <= 1150) }
    }
    @Test fun paragraphsKeepBoundaries() {
        val source = "# 标题\n\n第一段内容。\n\n第二段内容。"
        val parts = TextSegmenter.splitForPlayback(source, 5)
        assertEquals(1, parts.size)
        assertTrue(parts.first().contains("第一段"))
    }
}

// smart segmentation coverage
