package com.orbit.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes generation and destructive library operations.
 * Busy remains true until the operation body, including cancellation cleanup, returns.
 */
internal class AudioOperationController {
    private val stateLock = Any()
    private val operationMutex = Mutex()
    private val mutableBusy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = mutableBusy.asStateFlow()

    private var activeJob: Job? = null
    private var generationJob: Job? = null

    fun startGeneration(scope: CoroutineScope, block: suspend () -> Unit): Boolean =
        startOperation(scope, isGeneration = true, block = block) != null

    fun runExclusive(scope: CoroutineScope, block: suspend () -> Unit): Job? =
        startOperation(scope, isGeneration = false, block = block)

    fun cancelGeneration() {
        synchronized(stateLock) {
            generationJob?.cancel()
        }
    }

    private fun startOperation(
        scope: CoroutineScope,
        isGeneration: Boolean,
        block: suspend () -> Unit
    ): Job? = synchronized(stateLock) {
        if (activeJob?.isCompleted == false || mutableBusy.value) return@synchronized null

        mutableBusy.value = true
        lateinit var launched: Job
        launched = scope.launch(start = CoroutineStart.LAZY) {
            try {
                operationMutex.withLock { block() }
            } finally {
                synchronized(stateLock) {
                    // An obsolete coroutine must never clear a newer operation's state.
                    if (activeJob === launched) {
                        activeJob = null
                        generationJob = null
                        mutableBusy.value = false
                    }
                }
            }
        }
        activeJob = launched
        generationJob = if (isGeneration) launched else null
        launched.start()
        launched
    }
}
