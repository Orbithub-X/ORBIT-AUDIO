package com.orbit.voice

/** Runtime notification permission policy, isolated for deterministic JVM tests. */
object NotificationPermissionRules {
    const val ANDROID_13_API = 33

    fun requiresRuntimeRequest(sdkInt: Int): Boolean = sdkInt >= ANDROID_13_API

    fun shouldRequest(sdkInt: Int, permissionGranted: Boolean): Boolean =
        requiresRuntimeRequest(sdkInt) && !permissionGranted

    fun ordinaryNotificationsAllowed(sdkInt: Int, permissionGranted: Boolean): Boolean =
        !requiresRuntimeRequest(sdkInt) || permissionGranted
}
