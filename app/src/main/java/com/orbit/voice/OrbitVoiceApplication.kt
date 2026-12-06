package com.orbit.voice

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Process-lifetime owner for audio operations and persistence access. */
class OrbitVoiceApplication : Application() {
    internal val operationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val operationCoordinator by lazy { AudioOperationCoordinator(operationScope) }
    val audioRepository by lazy { AudioRepository(this) }
}
