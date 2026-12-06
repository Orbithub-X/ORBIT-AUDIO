package com.orbit.voice

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioOperationLifecycleInstrumentedTest {
    @Test
    fun activityRecreationKeepsGenerationAndNewActivityObservesSharedState() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as OrbitVoiceApplication
        val oldController = AudioOperationController(app.operationCoordinator)
        withTimeout(5_000) { oldController.busy.first { !it } }
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        assertTrue(oldController.startGeneration(app.operationScope) {
            entered.complete(Unit)
            finish.await()
        })
        withTimeout(5_000) { entered.await() }

        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            scenario.onActivity { activity ->
                val currentApp = activity.application as OrbitVoiceApplication
                assertSame(app.operationCoordinator, currentApp.operationCoordinator)
                assertTrue(AudioOperationController(currentApp.operationCoordinator).busy.value)
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                val currentApp = activity.application as OrbitVoiceApplication
                val newController = AudioOperationController(currentApp.operationCoordinator)
                assertSame(app.operationCoordinator, currentApp.operationCoordinator)
                assertTrue(newController.busy.value)
                assertFalse(newController.startGeneration(currentApp.operationScope) {})
            }
        } finally {
            finish.complete(Unit)
            scenario.close()
        }
        withTimeout(5_000) { oldController.busy.first { !it } }
        assertFalse(oldController.busy.value)
    }
}
