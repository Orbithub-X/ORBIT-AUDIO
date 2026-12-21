package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareImportTest {
    @Test fun acceptsAllTextTypes() {
        assertTrue(ShareImport.isSupportedTextType("text/plain"))
        assertTrue(ShareImport.isSupportedTextType("text/html"))
        assertTrue(ShareImport.isSupportedTextType("text/*"))
        assertFalse(ShareImport.isSupportedTextType("image/png"))
        assertFalse(ShareImport.isSupportedTextType(null))
    }
    @Test fun mergesTitleAndBody() {
        assertEquals("标题\n\n正文 https://example.com", ShareImport.mergeSharedText("标题", "正文 https://example.com"))
    }
    @Test fun avoidsDuplicateTitle() {
        assertEquals("标题\n正文", ShareImport.mergeSharedText("标题", "标题\n正文"))
    }
    @Test fun emptyShareReturnsNull() {
        assertNull(ShareImport.mergeSharedText(" ", null))
    }
    @Test fun appendKeepsExisting() {
        assertEquals("旧输入\n\n新分享", ShareImport.appendSharedText("旧输入", "新分享"))
    }
}
