package com.orbit.voice

import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class ControllerAuthorizationTest {
    private val secret = ByteArray(32) { (it + 1).toByte() }

    @Test
    fun capabilityAcceptsValidTokenAndRejectsMissingWrongAndExpiredTokens() {
        val authority = ControllerCapabilityAuthority(secret)
        val token = authority.issue(10_000L)

        assertTrue(authority.isValid(token, 10_001L))
        assertFalse(authority.isValid(null, 10_001L))
        assertFalse(authority.isValid("", 10_001L))
        assertFalse(authority.isValid(token.dropLast(2) + "xx", 10_001L))
        assertFalse(authority.isValid(token, 10_000L + 5 * 60 * 1000L))
        assertFalse(ControllerCapabilityAuthority(ByteArray(32) { 99 }).isValid(token, 10_001L))
    }

    @Test
    fun packageAndUidMustBothMatchAndUidUnavailableFailsClosed() {
        val authority = ControllerCapabilityAuthority(secret)
        val token = authority.issue(1_000L)

        assertEquals(
            ControllerRole.INTERNAL,
            ControllerAuthorizationPolicy.classify(
                identity("com.orbit.audio", uid = 12_345, capability = token),
                "com.orbit.audio",
                12_345,
                authority.isValid(token, 1_001L)
            )
        )
        assertEquals(
            ControllerRole.TRUSTED_EXTERNAL,
            ControllerAuthorizationPolicy.classify(
                identity("com.orbit.audio", uid = 54_321, capability = token, trusted = true),
                "com.orbit.audio",
                12_345,
                authority.isValid(token, 1_001L)
            )
        )
        assertEquals(
            ControllerRole.UNKNOWN,
            ControllerAuthorizationPolicy.classify(
                identity("com.orbit.audio", uid = -1, capability = token),
                "com.orbit.audio",
                12_345,
                authority.isValid(token, 1_001L)
            )
        )
        assertEquals(
            ControllerRole.UNKNOWN,
            ControllerAuthorizationPolicy.classify(
                identity("com.attacker.spoofed", uid = 12_345, capability = token),
                "com.orbit.audio",
                12_345,
                authority.isValid(token, 1_001L)
            )
        )
        assertEquals(
            ControllerRole.UNKNOWN,
            ControllerAuthorizationPolicy.classify(
                identity("com.orbit.audio", uid = 12_345, capability = token, verified = false),
                "com.orbit.audio",
                12_345,
                authority.isValid(token, 1_001L)
            )
        )
    }

    @Test
    fun trustedControllerWithInvalidCapabilityNeverBecomesInternal() {
        val authority = ControllerCapabilityAuthority(secret)
        val invalid = authority.issue(1_000L)
        assertEquals(
            ControllerRole.TRUSTED_EXTERNAL,
            ControllerAuthorizationPolicy.classify(
                identity("com.orbit.audio", 12_345, invalid, trusted = true),
                "com.orbit.audio",
                12_345,
                capabilityIsValid = false
            )
        )
    }

    @Test
    fun controllerRolesAreClassifiedWithoutUsingTrustedAsInternalProof() {
        val authority = ControllerCapabilityAuthority(secret)
        val cases = listOf(
            identity("ignored", 1, null, mediaNotification = true) to ControllerRole.MEDIA_NOTIFICATION,
            identity("android.media.session.MediaController", -1, null, version = 0) to ControllerRole.LEGACY_PLATFORM,
            identity("com.android.systemui", 1_000, null, trusted = true) to ControllerRole.SYSTEM_UI,
            identity("com.android.systemui", -1, null, trusted = true, verified = false, version = 0) to ControllerRole.SYSTEM_UI,
            identity("com.google.android.projection.gearhead", -1, null, trusted = true, version = 0, autoCompanion = true) to ControllerRole.ANDROID_AUTO_BLUETOOTH,
            identity("com.example.player", 20_001, null, trusted = true) to ControllerRole.TRUSTED_EXTERNAL,
            identity("com.example.unknown", 20_002, null) to ControllerRole.UNKNOWN
        )
        cases.forEach { (controller, expected) ->
            assertEquals(
                expected,
                ControllerAuthorizationPolicy.classify(controller, "com.orbit.audio", 12_345, false)
            )
        }
    }

    @Test
    fun queueCommandsAreGrantedOnlyToInternalRoleAndRestoreByOriginalRole() {
        val internal = ControllerRole.INTERNAL
        val externalRoles = listOf(
            ControllerRole.MEDIA_NOTIFICATION,
            ControllerRole.SYSTEM_UI,
            ControllerRole.LEGACY_PLATFORM,
            ControllerRole.ANDROID_AUTO_BLUETOOTH,
            ControllerRole.TRUSTED_EXTERNAL,
            ControllerRole.UNKNOWN
        )

        val internalInitial = ControllerAuthorizationPolicy.queueEditingCommands(internal, true)
        assertTrue(internalInitial.contains(Player.COMMAND_SET_MEDIA_ITEM))
        assertTrue(internalInitial.contains(Player.COMMAND_CHANGE_MEDIA_ITEMS))

        val revoked = ControllerAuthorizationPolicy.queueEditingCommands(internal, false)
        assertFalse(revoked.contains(Player.COMMAND_SET_MEDIA_ITEM))
        assertFalse(revoked.contains(Player.COMMAND_CHANGE_MEDIA_ITEMS))
        assertTrue(ControllerAuthorizationPolicy.externalPlaybackCommands().contains(Player.COMMAND_PLAY_PAUSE))

        val restored = ControllerAuthorizationPolicy.queueEditingCommands(internal, true)
        assertTrue(restored.contains(Player.COMMAND_SET_MEDIA_ITEM))
        assertTrue(restored.contains(Player.COMMAND_CHANGE_MEDIA_ITEMS))

        externalRoles.forEach { role ->
            val queueCommands = ControllerAuthorizationPolicy.queueEditingCommands(role, true)
            assertFalse("$role must not set a media item", queueCommands.contains(Player.COMMAND_SET_MEDIA_ITEM))
            assertFalse("$role must not change media items", queueCommands.contains(Player.COMMAND_CHANGE_MEDIA_ITEMS))
            assertTrue("$role keeps basic play/pause", ControllerAuthorizationPolicy.externalPlaybackCommands().contains(Player.COMMAND_PLAY_PAUSE))
        }
    }

    @Test
    fun internalPlayerAllowlistIsTimelineIndependentAndRevokesOnlyQueueEditing() {
        // The role allowlist must remain complete even if the Player is connected
        // while its Timeline is empty and therefore exposes fewer dynamic commands.
        val internalGranted = ControllerAuthorizationPolicy.playerCommands(
            ControllerRole.INTERNAL,
            queueEditingEnabled = true
        )
        val commandsThatMustSurviveEmptyTimelineAndRevocation = listOf(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_PREPARE,
            Player.COMMAND_STOP,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SET_SPEED_AND_PITCH
        )
        commandsThatMustSurviveEmptyTimelineAndRevocation.forEach { command ->
            assertTrue("INTERNAL static allowlist must include command $command", internalGranted.contains(command))
        }
        assertTrue(internalGranted.contains(Player.COMMAND_SET_MEDIA_ITEM))
        assertTrue(internalGranted.contains(Player.COMMAND_CHANGE_MEDIA_ITEMS))

        val revoked = ControllerAuthorizationPolicy.playerCommands(
            ControllerRole.INTERNAL,
            queueEditingEnabled = false
        )
        commandsThatMustSurviveEmptyTimelineAndRevocation.forEach { command ->
            assertTrue("Queue revocation must preserve command $command", revoked.contains(command))
        }
        assertFalse(revoked.contains(Player.COMMAND_SET_MEDIA_ITEM))
        assertFalse(revoked.contains(Player.COMMAND_CHANGE_MEDIA_ITEMS))

        val restored = ControllerAuthorizationPolicy.playerCommands(
            ControllerRole.INTERNAL,
            queueEditingEnabled = true
        )
        assertEquals("Restoration must recalculate the original INTERNAL role allowlist", internalGranted, restored)

        listOf(
            ControllerRole.MEDIA_NOTIFICATION,
            ControllerRole.SYSTEM_UI,
            ControllerRole.LEGACY_PLATFORM,
            ControllerRole.ANDROID_AUTO_BLUETOOTH,
            ControllerRole.TRUSTED_EXTERNAL,
            ControllerRole.UNKNOWN
        ).forEach { role ->
            val external = ControllerAuthorizationPolicy.playerCommands(role, queueEditingEnabled = true)
            assertFalse("$role must not receive COMMAND_SET_MEDIA_ITEM", external.contains(Player.COMMAND_SET_MEDIA_ITEM))
            assertFalse("$role must not receive COMMAND_CHANGE_MEDIA_ITEMS", external.contains(Player.COMMAND_CHANGE_MEDIA_ITEMS))
            assertTrue("$role retains the explicit play/pause permission", external.contains(Player.COMMAND_PLAY_PAUSE))
        }
    }

    private fun identity(
        packageName: String,
        uid: Int,
        capability: String?,
        trusted: Boolean = false,
        verified: Boolean = true,
        version: Int = 1,
        mediaNotification: Boolean = false,
        autoCompanion: Boolean = false,
        automotive: Boolean = false
    ) = ControllerIdentity(
        packageName = packageName,
        uid = uid,
        packageNameVerified = verified,
        trusted = trusted,
        controllerVersion = version,
        capability = capability,
        isMediaNotificationController = mediaNotification,
        isAutoCompanionController = autoCompanion,
        isAutomotiveController = automotive
    )
}
