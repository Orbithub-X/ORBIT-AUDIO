package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationRulesTest {
    @Test
    fun backClosesPlayerFirstFromAnyScreen() {
        for (screen in listOf("GENERATE", "LIBRARY", "DETAIL", "SETTINGS")) {
            assertEquals(
                NavigationRules.BackAction.CLOSE_PLAYER,
                NavigationRules.backAction(playerOpen = true, playerComposed = true, screen = screen)
            )
        }
        // Still animating closed: back must not fall through to the page.
        assertEquals(
            NavigationRules.BackAction.CLOSE_PLAYER,
            NavigationRules.backAction(playerOpen = false, playerComposed = true, screen = "DETAIL")
        )
    }

    @Test
    fun backFromDetailReturnsToLibrary() {
        assertEquals(
            NavigationRules.BackAction.DETAIL_TO_LIBRARY,
            NavigationRules.backAction(playerOpen = false, playerComposed = false, screen = "DETAIL")
        )
    }

    @Test
    fun backFromTabsReturnsToGenerateAndGenerateExits() {
        assertEquals(
            NavigationRules.BackAction.TAB_TO_GENERATE,
            NavigationRules.backAction(false, false, "LIBRARY")
        )
        assertEquals(
            NavigationRules.BackAction.TAB_TO_GENERATE,
            NavigationRules.backAction(false, false, "SETTINGS")
        )
        assertNull(NavigationRules.backAction(false, false, "GENERATE"))
    }

    @Test
    fun miniPlayerOnlyOnTabsWithMediaAndPlayerClosed() {
        for (screen in listOf("GENERATE", "LIBRARY", "SETTINGS")) {
            assertTrue(NavigationRules.showMiniPlayer(true, screen, false, false))
        }
        assertFalse(NavigationRules.showMiniPlayer(true, "DETAIL", false, false))
        assertFalse(NavigationRules.showMiniPlayer(false, "LIBRARY", false, false))
        assertFalse(NavigationRules.showMiniPlayer(true, "LIBRARY", true, true))
        assertFalse(NavigationRules.showMiniPlayer(true, "LIBRARY", false, true))
    }
}
