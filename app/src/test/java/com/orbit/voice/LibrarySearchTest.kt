package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySearchTest {
    @Test
    fun blankQueryShowsFullLibrary() {
        assertNull(LibrarySearchRules.likePattern(""))
        assertNull(LibrarySearchRules.likePattern("   "))
    }

    @Test
    fun keywordBecomesContainsPattern() {
        assertEquals("%雪山%", LibrarySearchRules.likePattern(" 雪山 "))
    }

    @Test
    fun likeWildcardsAreEscaped() {
        assertEquals("%100\\%%", LibrarySearchRules.likePattern("100%"))
        assertEquals("%a\\_b%", LibrarySearchRules.likePattern("a_b"))
        assertEquals("%a\\\\b%", LibrarySearchRules.likePattern("a\\b"))
    }

    @Test
    fun emptyTextNamesKeywordAndOffersClear() {
        val text = LibrarySearchRules.emptyText("不存在的词")
        assertTrue(text.contains("不存在的词"))
        assertTrue(text.contains("清空搜索"))
    }
}
