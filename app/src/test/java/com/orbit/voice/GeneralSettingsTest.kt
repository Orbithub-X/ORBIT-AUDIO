package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneralSettingsTest {
    @Test
    fun themeModeParsesStoredValuesAndFallsBackToSystem() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStored(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStored("unknown"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromStored("light"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromStored("dark"))
    }

    @Test
    fun themeModeResolvesDarkState() {
        assertTrue(ThemeMode.SYSTEM.isDark(systemDark = true))
        assertFalse(ThemeMode.SYSTEM.isDark(systemDark = false))
        assertFalse(ThemeMode.LIGHT.isDark(systemDark = true))
        assertTrue(ThemeMode.DARK.isDark(systemDark = false))
    }

    @Test
    fun invalidPreferencesNormalizeToSafeDefaults() {
        assertEquals(5, GeneralSettingsRules.normalizeTargetMinutes(4))
        assertEquals(8, GeneralSettingsRules.normalizeTargetMinutes(8))
        assertEquals(1.0f, GeneralSettingsRules.normalizeDefaultSpeed(1.1f))
        assertEquals(1.5f, GeneralSettingsRules.normalizeDefaultSpeed(1.5f))
    }

    @Test
    fun storageSizeIsReadable() {
        assertEquals("0 B", GeneralSettingsRules.formatBytes(-1L))
        assertEquals("512 B", GeneralSettingsRules.formatBytes(512L))
        assertEquals("1.0 KB", GeneralSettingsRules.formatBytes(1024L))
        assertEquals("1.5 MB", GeneralSettingsRules.formatBytes(1536L * 1024L))
    }
}
