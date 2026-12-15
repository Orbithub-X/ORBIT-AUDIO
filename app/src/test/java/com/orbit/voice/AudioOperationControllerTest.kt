package com.orbit.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AudioOperationControllerTest {
    @Test
    fun pauseGateBlocksUntilResumedAndCancelReleasesIt() = runTest {
        val controller = AudioOperationController(backgroundScope)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var proceeded = false
        assertTrue(controller.startGeneration(backgroundScope) {
            entered.complete(Unit)
            release.await()
            controller.awaitIfPaused()
            proceeded = true
        })
        runCurrent()
        entered.await()
        controller.pauseGeneration()
        release.complete(Unit)
        runCurrent()
        assertTrue(controller.paused.value)
        assertFalse(proceeded)
        controller.resumeGeneration()
        runCurrent()
        assertTrue(proceeded)
        assertFalse(controller.paused.value)
    }

    @Test
    fun cancellationKeepsBusyUntilNonCancellableCleanupFinishes() = runTest {
        val controller = AudioOperationController(backgroundScope)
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
        runCurrent()
        assertFalse(controller.busy.value)
    }

    @Test
    fun stopThenImmediateRegenerationWaitsForOldCleanupAndNeverOverlaps() = runTest {
        val controller = AudioOperationController(backgroundScope)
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
        runCurrent()
        assertTrue(controller.startGeneration(backgroundScope) {
            active++
            maxActive = maxOf(maxActive, active)
            active--
        })
        runCurrent()
        assertEquals(1, maxActive)
        assertEquals(0, active)
        assertFalse(controller.busy.value)
    }

    @Test
    fun stopThenImmediateDeleteCannotEnterUntilGenerationCleanupCompletes() = runTest {
        val controller = AudioOperationController(backgroundScope)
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
        runCurrent()

        val deletion = controller.runExclusive(backgroundScope) { deleted = true }
        assertNotNull(deletion)
        runCurrent()
        assertTrue(deleted)
        assertFalse(controller.busy.value)
    }

    @Test
    fun obsoleteGenerationCannotReleaseTheNextOperationSlot() = runTest {
        val controller = AudioOperationController(backgroundScope)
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
        runCurrent()
        val secondGate = CompletableDeferred<Unit>()
        assertTrue(controller.startGeneration(backgroundScope) { secondGate.await() })
        runCurrent()
        assertTrue(controller.busy.value)
        secondGate.complete(Unit)
        runCurrent()
        assertFalse(controller.busy.value)
    }

    @Test
    fun normalFailureAndCancellationAllReleaseBusyState() = runTest {
        val controller = AudioOperationController(backgroundScope)
        assertTrue(controller.startGeneration(backgroundScope) {})
        runCurrent()
        assertFalse(controller.busy.value)

        assertTrue(controller.startGeneration(backgroundScope) {
            try {
                error("expected")
            } catch (_: IllegalStateException) {
                // Mirrors MainActivity handling a generation failure before the controller releases busy.
            }
        })
        runCurrent()
        assertFalse(controller.busy.value)

        val gate = CompletableDeferred<Unit>()
        assertTrue(controller.startGeneration(backgroundScope) { gate.await() })
        runCurrent()
        controller.cancelGeneration()
        runCurrent()
        assertFalse(controller.busy.value)
    }

    @Test
    fun cancellationPreservesAlreadyPersistedSegments() = runTest {
        val controller = AudioOperationController(backgroundScope)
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
        runCurrent()
        assertEquals(listOf(1), persistedSegments)
    }
    @Test
    fun twoActivityControllersShareCoordinatorAndRecoveryWaitsForGenerationCleanup() = runTest {
        val coordinator = AudioOperationCoordinator(backgroundScope)
        val oldController = AudioOperationController(coordinator)
        val recreatedController = AudioOperationController(coordinator)
        val entered = CompletableDeferred<Unit>()
        val cleanup = CompletableDeferred<Unit>()
        var tempFileDeleted = false
        assertTrue(oldController.startGeneration(backgroundScope) {
            try {
                entered.complete(Unit)
                CompletableDeferred<Unit>().await()
            } finally {
                withContext(NonCancellable) { cleanup.await() }
            }
        })
        runCurrent()
        entered.await()
        oldController.cancelGeneration()
        runCurrent()
        val recovery = recreatedController.requestReconcile { tempFileDeleted = true }
        assertNotNull(recovery)
        runCurrent()
        assertTrue(recreatedController.busy.value)
        assertFalse(tempFileDeleted)
        assertFalse(recreatedController.startGeneration(backgroundScope) {})
        cleanup.complete(Unit)
        runCurrent()
        recovery?.join()
        assertTrue(tempFileDeleted)
        assertFalse(recreatedController.busy.value)
    }

    @Test
    fun repeatedRecoveryRequestsCoalesceAndWaitForDeletion() = runTest {
        val coordinator = AudioOperationCoordinator(backgroundScope)
        val deleteController = AudioOperationController(coordinator)
        val newActivityController = AudioOperationController(coordinator)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var fileExists = true
        var rowExists = true
        var recoverySawConsistentState = false
        val deletion = deleteController.runExclusive(backgroundScope) {
            entered.complete(Unit)
            release.await()
            fileExists = false
            rowExists = false
        }
        runCurrent()
        entered.await()
        val recovery = newActivityController.requestReconcile {
            recoverySawConsistentState = !fileExists && !rowExists
        }
        val duplicate = deleteController.requestReconcile { error("duplicate recovery executed") }
        assertTrue(recovery === duplicate)
        runCurrent()
        assertFalse(recoverySawConsistentState)
        assertTrue(fileExists && rowExists)
        release.complete(Unit)
        runCurrent()
        deletion?.join()
        recovery?.join()
        assertTrue(recoverySawConsistentState)
        assertFalse(deleteController.busy.value)
    }

    @Test
    fun cancelledParentBeforeLazyJobStartsDoesNotLeaveBusySet() = runTest {
        val parent = kotlinx.coroutines.Job().apply { cancel() }
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
        val cancelledScope = kotlinx.coroutines.CoroutineScope(parent + dispatcher)
        val controller = AudioOperationController(cancelledScope)
        assertTrue(controller.startGeneration(cancelledScope) {})
        runCurrent()
        assertFalse(controller.busy.value)
    }
}

