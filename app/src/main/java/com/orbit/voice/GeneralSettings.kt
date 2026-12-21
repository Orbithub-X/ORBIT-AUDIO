package com.orbit.voice

import java.util.Locale

enum class ThemeMode(val storedValue: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun fromStored(value: String?): ThemeMode =
            entries.firstOrNull { it.storedValue == value } ?: SYSTEM
    }
}

object GeneralSettingsRules {
    val targetMinuteOptions: List<Int> = listOf(3, 5, 8)

    fun normalizeTargetMinutes(value: Int): Int =
        if (value in targetMinuteOptions) value else 5

    fun normalizeDefaultSpeed(value: Float): Float =
        PlaybackStateRules.supportedSpeeds.firstOrNull { it == value } ?: 1.0f

    fun formatBytes(bytes: Long): String {
        val safeBytes = bytes.coerceAtLeast(0L)
        if (safeBytes < 1024L) return "$safeBytes B"
        val units = listOf("KB", "MB", "GB")
        var value = safeBytes.toDouble()
        var unitIndex = -1
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
    }
}
