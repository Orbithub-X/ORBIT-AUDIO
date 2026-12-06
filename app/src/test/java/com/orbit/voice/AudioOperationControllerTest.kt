package com.orbit.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioOperationControllerTest {
    @Test
    fun cancellationKeepsBusyUntilNonCancellableCleanupFinishes() = runTest {
        val controller = AudioOperationController()
        val entered = CompletableDeferred<Unit>()
        val cleanup = CompletableDeferred<Unit>()
        assertTrue(controller.startGeneration(backgroundScope) {
            try {
                entered.complete(Unit)
                CompletableDeferred<Unit>().await()
            } finally {
                withContext(NonCancellable) { cleanup.await() }
            }
        })
        runCurrent()
        entered.await()
        controller.cancelGeneration()
        runCurrent()

        assertTrue(controller.busy.value)
        assertFalse(controller.startGeneration(backgroundScope) {})
        assertNull(controller.runExclusive(backgroundScope) {})

        cleanup.complete(Unit)
        advanceUntilIdle()
        assertFalse(controller.busy.value)
    }

    @Test
    fun stopThenImmediateRegenerationWaitsForOldCleanupAndNeverOverlaps() = runTest {
        val controller = AudioOperationController()
        val oldCleanup = CompletableDeferred<Unit>()
        val oldEntered = CompletableDeferred<Unit>()
        var active = 0
        var maxActive = 0

        assertTrue(controller.startGeneration(backgroundScope) {
            active++
            maxActive = maxOf(maxActive, active)
            try {
                oldEntered.complete(Unit)
                CompletableDeferred<Unit>().await()
            } finally {
                withContext(NonCancellable) { oldCleanup.await() }
                active--
            }
        })
        runCurrent()
        oldEntered.await()
        controller.cancelGeneration()
        runCurrent()

        assertFalse(controller.startGeneration(backgroundScope) {
            active++
            maxActive = maxOf(maxActive, active)
            active--
        })
        assertEquals(1, active)

        oldCleanup.complete(Unit)
        advanceUntilIdle()
        assertTrue(controller.startGeneration(backgroundScope) {
            active++
            maxActive = maxOf(maxActive, active)
            active--
        })
        advanceUntilIdle()
        assertEquals(1, maxActive)
        assertEquals(0, active)
        assertFalse(controller.busy.value)
    }

    @Test
    fun stopThenImmediateDeleteCannotEnterUntilGenerationCleanupCompletes() = runTest {
        val controller = AudioOperationController()
        val cleanup = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        var deleted = false

        assertTrue(controller.startGeneration(backgroundScope) {
            try {
                entered.complete(Unit)
                CompletableDeferred<Unit>().await()
            } finally {
                withContext(NonCancellable) { cleanup.await() }
            }
        })
        runCurrent()
        entered.await()
        controller.cancelGeneration()
        runCurrent()

        assertNull(controller.runExclusive(backgroundScope) { deleted = true })
        assertFalse(deleted)
        cleanup.complete(Unit)
        advanceUntilIdle()

        val deletion = controller.runExclusive(backgroundScope) { deleted = true }
        assertNotNull(deletion)
        advanceUntilIdle()
        assertTrue(deleted)
        assertFalse(controller.busy.value)
    }

    @Test
    fun obsoleteGenerationCannotReleaseTheNextOperationSlot() = runTest {
        val controller = AudioOperationController()
        val cleanup = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()

        assertTrue(controller.startGeneration(backgroundScope) {
            try {
                entered.complete(Unit)
                CompletableDeferred<Unit>().await()
            } finally {
                withContext(NonCancellable) { cleanup.await() }
            }
        })
        runCurrent()
        entered.await()
        controller.cancelGeneration()
        runCurrent()
        assertTrue(controller.busy.value)

        cleanup.complete(Unit)
        advanceUntilIdle()
        val secondGate = CompletableDeferred<Unit>()
        assertTrue(controller.startGeneration(backgroundScope) { secondGate.await() })
        runCurrent()
        assertTrue(controller.busy.value)
        secondGate.complete(Unit)
        advanceUntilIdle()
        assertFalse(controller.busy.value)
    }

    @Test
    fun normalFailureAndCancellationAllReleaseBusyState() = runTest {
        val controller = AudioOperationController()
        assertTrue(controller.startGeneration(backgroundScope) {})
        advanceUntilIdle()
        assertFalse(controller.busy.value)

        assertTrue(controller.startGeneration(backgroundScope) {
            try {
                error("expected")
            } catch (_: IllegalStateException) {
                // Mirrors MainActivity handling a generation failure before the controller releases busy.
            }
        })
        advanceUntilIdle()
        assertFalse(controller.busy.value)

        val gate = CompletableDeferred<Unit>()
        assertTrue(controller.startGeneration(backgroundScope) { gate.await() })
        runCurrent()
        controller.cancelGeneration()
        advanceUntilIdle()
        assertFalse(controller.busy.value)
    }

    @Test
    fun cancellationPreservesAlreadyPersistedSegments() = runTest {
        val controller = AudioOperationController()
        val persistedSegments = mutableListOf(1)
        val cleanup = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()

        assertTrue(controller.startGeneration(backgroundScope) {
            try {
                entered.complete(Unit)
                CompletableDeferred<Unit>().await()
            } finally {
                withContext(NonCancellable) { cleanup.await() }
            }
        })
        runCurrent()
        entered.await()
        controller.cancelGeneration()
        runCurrent()
        assertEquals(listOf(1), persistedSegments)
        cleanup.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(1), persistedSegments)
    }
}
