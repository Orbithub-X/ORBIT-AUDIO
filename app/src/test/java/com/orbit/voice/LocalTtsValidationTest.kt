package com.orbit.voice

import org.junit.Assert.assertTrue
import org.junit.Test

class LocalTtsValidationTest {
    @Test
    fun fictionalTextIsLongEnoughForBackgroundCheck() {
        val sentences = fictionalSentences()
        assertTrue(sentences.size >= 100)
        assertTrue(sentences.joinToString("").length >= 4000)
        assertTrue(sentences.all { it.isNotBlank() })
    }
}
