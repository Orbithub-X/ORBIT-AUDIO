package com.orbit.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Process-scoped operation gate shared by Activity-facing controller handles. */
internal class AudioOperationCoordinator(private val appScope: CoroutineScope) {
    private val stateLock = Any()
    private val mutex = Mutex()
    private val mutableBusy = MutableStateFlow(false)
    private val mutableStatus = MutableStateFlow("")
    private val mutableProgress = MutableStateFlow(0)
    private val mutableTotal = MutableStateFlow(0)
    private val mutableContentId = MutableStateFlow<String?>(null)
    private val mutablePaused = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = mutableBusy.asStateFlow()
    val status: StateFlow<String> = mutableStatus.asStateFlow()
    val progress: StateFlow<Int> = mutableProgress.asStateFlow()
    val totalProgress: StateFlow<Int> = mutableTotal.asStateFlow()
    val contentId: StateFlow<String?> = mutableContentId.asStateFlow()
    val paused: StateFlow<Boolean> = mutablePaused.asStateFlow()
    private var active: Job? = null
    private var generation: Job? = null
    private var recovery: Job? = null

    fun startGeneration(block: suspend () -> Unit): Boolean = start(true, block) != null
    fun runExclusive(block: suspend () -> Unit): Job? = start(false, block)

    fun requestReconcile(block: suspend () -> Unit): Job? = synchronized(stateLock) {
        recovery?.takeIf { it.isActive }?.let { return@synchronized it }
        mutableBusy.value = true
        lateinit var job: Job
        job = appScope.launch(start = CoroutineStart.LAZY) { mutex.withLock { block() } }
        recovery = job
        job.invokeOnCompletion {
            synchronized(stateLock) {
                if (recovery === job) {
                    recovery = null
                    mutableBusy.value = active?.isActive == true
                }
            }
        }
        job.start()
        job
    }

    fun pauseGeneration() { if (generation?.isActive == true) mutablePaused.value = true }
    fun resumeGeneration() { mutablePaused.value = false }
    suspend fun awaitIfPaused() { mutablePaused.first { !it } }
    fun cancelGeneration() { synchronized(stateLock) { mutablePaused.value = false; generation?.cancel() } }
    fun updateStatus(value: String) { mutableStatus.value = value }
    fun updateProgress(value: Int, total: Int) { mutableProgress.value = value; mutableTotal.value = total }
    fun updateContentId(value: String?) { mutableContentId.value = value }

    private fun start(isGeneration: Boolean, block: suspend () -> Unit): Job? = synchronized(stateLock) {
        if (mutableBusy.value || active?.isActive == true) return@synchronized null
        mutablePaused.value = false
        mutableBusy.value = true
        lateinit var job: Job
        job = appScope.launch(start = CoroutineStart.LAZY) { mutex.withLock { block() } }
        active = job
        generation = if (isGeneration) job else null
        // invokeOnCompletion also runs when a LAZY child is cancelled before start().
        job.invokeOnCompletion {
            synchronized(stateLock) {
                if (active === job) {
                    active = null
                    generation = null
                    mutablePaused.value = false
                    mutableBusy.value = recovery?.isActive == true
                }
            }
        }
        job.start()
        job
    }
}

/** Separate UI handles are safe because they delegate to one Application-owned coordinator. */
internal class AudioOperationController(private val coordinator: AudioOperationCoordinator) {
    constructor(scope: CoroutineScope) : this(AudioOperationCoordinator(scope))
    val busy get() = coordinator.busy
    val status get() = coordinator.status
    val progress get() = coordinator.progress
    val totalProgress get() = coordinator.totalProgress
    val contentId get() = coordinator.contentId
    val paused get() = coordinator.paused
    @Suppress("UNUSED_PARAMETER")
    fun startGeneration(scope: CoroutineScope, block: suspend () -> Unit) = coordinator.startGeneration(block)
    @Suppress("UNUSED_PARAMETER")
    fun runExclusive(scope: CoroutineScope, block: suspend () -> Unit) = coordinator.runExclusive(block)
    fun requestReconcile(block: suspend () -> Unit) = coordinator.requestReconcile(block)
    fun pauseGeneration() = coordinator.pauseGeneration()
    fun resumeGeneration() = coordinator.resumeGeneration()
    suspend fun awaitIfPaused() = coordinator.awaitIfPaused()
    fun cancelGeneration() = coordinator.cancelGeneration()
    fun updateStatus(value: String) = coordinator.updateStatus(value)
    fun updateProgress(value: Int, total: Int) = coordinator.updateProgress(value, total)
    fun updateContentId(value: String?) = coordinator.updateContentId(value)
}
