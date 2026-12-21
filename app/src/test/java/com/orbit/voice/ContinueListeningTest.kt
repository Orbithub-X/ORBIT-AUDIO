package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinueListeningTest {
    private fun item(
        status: String = AudioItemStatus.COMPLETED,
        total: Int = 8,
        completed: Int = 8
    ) = AudioItemEntity("a1", "长文章", 1L, 2L, status, total, completed)

    @Test
    fun buildsCardWithRemainingSegments() {
        val model = ContinueListeningRules.build(item(), 3, 65_000L, 300_000L)!!
        assertEquals(3, model.segmentIndex)
        assertEquals(5, model.remainingSegments)
        assertFalse(model.generationIncomplete)
        assertTrue(ContinueListeningRules.progressText(model).contains("第 3 / 8 段"))
        assertTrue(ContinueListeningRules.progressText(model).contains("01:05 / 05:00"))
        assertTrue(ContinueListeningRules.progressText(model).contains("后面还有 5 段"))
    }

    @Test
    fun lastSegmentHasNoRemaining() {
        val model = ContinueListeningRules.build(item(), 8, 0L, null)!!
        assertEquals(0, model.remainingSegments)
        assertTrue(ContinueListeningRules.progressText(model).contains("最后一段"))
    }

    @Test
    fun incompleteGenerationShowsStatus() {
        val model = ContinueListeningRules.build(
            item(AudioItemStatus.GENERATING, total = 10, completed = 4), 2, 0L, null
        )!!
        assertTrue(model.generationIncomplete)
        assertEquals("正在生成，已完成 4/10 段", ContinueListeningRules.statusText(model))
    }

    @Test
    fun deletedOrEmptyAudioShowsNoCard() {
        assertNull(ContinueListeningRules.build(null, 1, 0L, null))
        assertNull(ContinueListeningRules.build(item(completed = 0), 1, 0L, null))
        assertNull(ContinueListeningRules.build(item(total = 0, completed = 0), 1, 0L, null))
    }

    @Test
    fun clampsSegmentAndPosition() {
        val model = ContinueListeningRules.build(item(), 99, -5L, 0L)!!
        assertEquals(8, model.segmentIndex)
        assertEquals(0L, model.positionMs)
        assertNull(model.segmentDurationMs)
    }
}
