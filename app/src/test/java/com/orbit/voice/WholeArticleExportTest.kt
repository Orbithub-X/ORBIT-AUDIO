package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WholeArticleExportTest {

    @Test
    fun missingSegmentsCountsUnavailable() {
        assertEquals(0, WholeArticleExportRules.missingSegments(5, 5))
        assertEquals(2, WholeArticleExportRules.missingSegments(5, 3))
        assertEquals(0, WholeArticleExportRules.missingSegments(3, 5))
    }

    @Test
    fun displayNameContainsTitleAndDate() {
        val name = WholeArticleExportRules.displayName("我的文章", partial = false, nowMillis = 0L)
        assertTrue(name.startsWith("我的文章-"))
        assertTrue(name.endsWith(".mp3"))
        assertTrue(Regex(".*-\\d{8}-\\d{6}\\.mp3").matches(name))
    }

    @Test
    fun displayNameMarksPartialAndSanitizes() {
        val name = WholeArticleExportRules.displayName("a/b:c*d?", partial = true, nowMillis = 0L)
        assertTrue(name.contains("部分完成"))
        assertFalse(name.contains("/"))
        assertFalse(name.contains(":"))
        assertFalse(name.contains("*"))
        assertFalse(name.contains("?"))
    }

    @Test
    fun blankTitleFallsBack() {
        assertEquals("Orbit-Audio", WholeArticleExportRules.sanitizeTitle("  ///  "))
    }

    @Test
    fun uniqueDisplayNameAvoidsOverwrite() {
        val existing = setOf("标题-20261222-101530.mp3", "标题-20261222-101530 (2).mp3")
        assertEquals(
            "标题-20261222-101530 (3).mp3",
            WholeArticleExportRules.uniqueDisplayName("标题-20261222-101530.mp3", existing)
        )
        assertEquals(
            "新标题.mp3",
            WholeArticleExportRules.uniqueDisplayName("新标题.mp3", existing)
        )
    }

    @Test
    fun id3v2LengthParsesSynchsafeSize() {
        val header = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
            3, 0, 0,
            0, 0, 1, 0
        )
        assertEquals(10 + 128, WholeArticleExportRules.id3v2Length(header))
        assertEquals(0, WholeArticleExportRules.id3v2Length(ByteArray(10) { 0xFF.toByte() }))
        assertEquals(0, WholeArticleExportRules.id3v2Length(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun id3v1TrailerDetected() {
        val trailer = ByteArray(128)
        trailer[0] = 'T'.code.toByte()
        trailer[1] = 'A'.code.toByte()
        trailer[2] = 'G'.code.toByte()
        assertTrue(WholeArticleExportRules.hasId3v1Trailer(trailer))
        assertFalse(WholeArticleExportRules.hasId3v1Trailer(ByteArray(128)))
    }

    @Test
    fun failureTextIsHumanReadable() {
        assertTrue(
            WholeArticleExportRules.failureText(java.io.IOException("No space left on device"))
                .contains("存储空间不足")
        )
        assertTrue(
            WholeArticleExportRules.failureText(RuntimeException("boom"))
                .contains("没有留下坏文件")
        )
    }
}
