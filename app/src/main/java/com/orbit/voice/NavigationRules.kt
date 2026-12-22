package com.orbit.voice

/**
 * Pure navigation decisions for the unified UI polish batch. Screen names
 * match the private OrbitScreen enum in MainActivity.
 */
object NavigationRules {
    enum class BackAction { CLOSE_PLAYER, DETAIL_TO_LIBRARY, TAB_TO_GENERATE }

    /**
     * System back priority: an open or still-animating full player closes
     * first and returns to the page underneath; detail returns to the
     * library; other tabs return to the generate tab; the generate tab
     * itself lets the system exit.
     */
    fun backAction(playerOpen: Boolean, playerComposed: Boolean, screen: String): BackAction? = when {
        playerOpen || playerComposed -> BackAction.CLOSE_PLAYER
        screen == "DETAIL" -> BackAction.DETAIL_TO_LIBRARY
        screen == "LIBRARY" || screen == "SETTINGS" -> BackAction.TAB_TO_GENERATE
        else -> null
    }

    /**
     * The mini player only lives on the three tab pages. It hides on the
     * article detail and while the full player is open or animating, so it
     * never flashes underneath the closing player.
     */
    fun showMiniPlayer(
        hasMedia: Boolean,
        screen: String,
        playerOpen: Boolean,
        playerComposed: Boolean
    ): Boolean = hasMedia && !playerOpen && !playerComposed &&
        (screen == "GENERATE" || screen == "LIBRARY" || screen == "SETTINGS")
}
