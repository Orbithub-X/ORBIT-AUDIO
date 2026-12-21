package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.Charset

class FileImportTest {
    @Test fun txtUtf8() {
        val r = FileImport.parse("文章.txt", "标题\n正文内容".toByteArray(Charsets.UTF_8))
        assertEquals("标题", r.title)
        assertTrue(r.text.contains("正文内容"))
    }
    @Test fun txtGbkFallback() {
        val bytes = "中文标题\n这是正文".toByteArray(Charset.forName("GBK"))
        assertEquals("中文标题", FileImport.parse("a.txt", bytes).title)
    }
    @Test fun markdownCleaned() {
        val r = FileImport.parse("a.md", "# 标题\n\n**重点** [链接](https://example.com) `代码`".toByteArray())
        assertEquals("标题", r.title)
        assertTrue(r.text.contains("重点 链接 代码"))
        assertTrue(!r.text.contains("https://"))
    }
    @Test fun emptyAndUnsupportedRejected() {
        try { FileImport.parse("a.txt", ByteArray(0)); fail("empty") } catch (_: IllegalArgumentException) {}
        try { FileImport.parse("a.pdf", "x".toByteArray()); fail("pdf") } catch (_: IllegalArgumentException) {}
    }
    @Test fun tooLargeRejected() {
        try { FileImport.parse("a.txt", ByteArray(FileImport.MAX_BYTES + 1) { 97 }); fail("large") } catch (_: IllegalArgumentException) {}
    }
}
