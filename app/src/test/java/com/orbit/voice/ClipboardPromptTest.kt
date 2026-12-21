package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardPromptTest {
    private val longText = "这是一段足够长的文章内容。".repeat(10)

    @Test fun shortClipboardTextDoesNotPrompt() {
        assertNull(ClipboardPrompt.candidate("短文本"))
        assertNull(ClipboardPrompt.candidate(null))
    }

    @Test fun longClipboardTextPrompts() {
        val candidate = ClipboardPrompt.candidate("  $longText  ")
        assertEquals(longText, candidate)
        assertTrue(ClipboardPrompt.shouldPrompt(candidate, "", null))
    }

    @Test fun handledContentDoesNotPromptAgain() {
        val candidate = ClipboardPrompt.candidate(longText)
        assertFalse(
            ClipboardPrompt.shouldPrompt(
                candidate,
                "",
                ClipboardPrompt.fingerprint(longText)
            )
        )
    }

    @Test fun contentAlreadyInInputDoesNotPrompt() {
        assertFalse(ClipboardPrompt.shouldPrompt(longText, longText, null))
        assertFalse(ClipboardPrompt.shouldPrompt(longText, "旧输入\n\n$longText", null))
    }
}
