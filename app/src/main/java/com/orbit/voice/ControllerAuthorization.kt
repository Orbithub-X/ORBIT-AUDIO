package com.orbit.voice

import android.os.Bundle
import android.os.Process
import android.os.Looper
import android.content.Context
import android.os.SystemClock
import java.util.Base64
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommands
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal const val INTERNAL_CONTROLLER_CAPABILITY_HINT =
    "com.orbit.voice.connection.INTERNAL_CONTROLLER_CAPABILITY"

internal enum class ControllerRole {
    INTERNAL,
    MEDIA_NOTIFICATION,
    SYSTEM_UI,
    LEGACY_PLATFORM,
    ANDROID_AUTO_BLUETOOTH,
    TRUSTED_EXTERNAL,
    UNKNOWN
}

internal data class ControllerIdentity(
    val packageName: String,
    val uid: Int,
    val packageNameVerified: Boolean,
    val trusted: Boolean,
    val controllerVersion: Int,
    val capability: String?,
    val isMediaNotificationController: Boolean = false,
    val isAutoCompanionController: Boolean = false,
    val isAutomotiveController: Boolean = false
)

/**
 * A short-lived HMAC capability. The signing key stays in this process and is
 * never placed in connection hints; hints contain only a signed, expiring token.
 */
internal class ControllerCapabilityAuthority(
    secret: ByteArray,
    private val lifetimeMs: Long = DEFAULT_LIFETIME_MS
) {
    private val secret = secret.clone()

    init {
        require(this.secret.size >= 32) { "Capability signing key must contain at least 256 bits" }
        require(lifetimeMs > 0L)
    }

    fun issue(nowElapsedRealtimeMs: Long): String {
        require(nowElapsedRealtimeMs >= 0L)
        val expiresAt = Math.addExact(nowElapsedRealtimeMs, lifetimeMs)
        val nonce = ByteArray(NONCE_BYTES).also(SecureRandom()::nextBytes)
        val payload = ByteBuffer.allocate(PAYLOAD_BYTES)
            .putLong(expiresAt)
            .put(nonce)
            .array()
        val signature = sign(payload)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload + signature)
    }

    fun isValid(capability: String?, nowElapsedRealtimeMs: Long): Boolean {
        if (capability.isNullOrBlank() || nowElapsedRealtimeMs < 0L) return false
        return runCatching {
            val decoded = Base64.getUrlDecoder().decode(capability)
            if (decoded.size != PAYLOAD_BYTES + SIGNATURE_BYTES) return false
            val payload = decoded.copyOfRange(0, PAYLOAD_BYTES)
            val suppliedSignature = decoded.copyOfRange(PAYLOAD_BYTES, decoded.size)
            val expiresAt = ByteBuffer.wrap(payload).long
            if (expiresAt <= nowElapsedRealtimeMs || expiresAt - nowElapsedRealtimeMs > lifetimeMs) {
                return false
            }
            MessageDigest.isEqual(sign(payload), suppliedSignature)
        }.getOrDefault(false)
    }

    private fun sign(payload: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret, "HmacSHA256"))
        return mac.doFinal(payload)
    }

    companion object {
        private const val NONCE_BYTES = 16
        private const val SIGNATURE_BYTES = 32
        private const val PAYLOAD_BYTES = Long.SIZE_BYTES + NONCE_BYTES
        private const val DEFAULT_LIFETIME_MS = 5 * 60 * 1000L

        fun createSecure(): ControllerCapabilityAuthority =
            ControllerCapabilityAuthority(ByteArray(32).also(SecureRandom()::nextBytes))
    }
}

/** Process-local authority shared by PlaybackController and PlaybackService. */
internal object InternalControllerCapability {
    private val authority by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        ControllerCapabilityAuthority.createSecure()
    }

    fun newConnectionHints(): Bundle = Bundle().apply {
        putString(
            INTERNAL_CONTROLLER_CAPABILITY_HINT,
            authority.issue(SystemClock.elapsedRealtime())
        )
    }

    fun verifies(value: String?): Boolean =
        authority.isValid(value, SystemClock.elapsedRealtime())
}

@OptIn(UnstableApi::class)
internal object ControllerAuthorizationPolicy {
    private const val LEGACY_CONTROLLER_VERSION = 0
    private const val LEGACY_CONTROLLER_PACKAGE = "android.media.session.MediaController"
    private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
    private val bluetoothPackages = setOf(
        "com.android.bluetooth",
        "com.google.android.bluetooth"
    )

    fun classify(
        identity: ControllerIdentity,
        applicationPackageName: String,
        applicationUid: Int,
        capabilityIsValid: Boolean
    ): ControllerRole {
        if (identity.isMediaNotificationController) return ControllerRole.MEDIA_NOTIFICATION

        val internalIdentityMatches =
            identity.packageName == applicationPackageName &&
                identity.packageNameVerified &&
                identity.uid >= 0 &&
                applicationUid >= 0 &&
                identity.uid == applicationUid

        if (internalIdentityMatches && capabilityIsValid) return ControllerRole.INTERNAL

        if (identity.trusted &&
            identity.packageName == SYSTEM_UI_PACKAGE &&
            ((identity.uid == Process.SYSTEM_UID && identity.packageNameVerified) ||
                (identity.uid < 0 && identity.controllerVersion == LEGACY_CONTROLLER_VERSION))
        ) {
            return ControllerRole.SYSTEM_UI
        }

        // Media3's helpers identify the legacy Android Auto/Automotive controller
        // roles from the platform package/version. They are classification hints,
        // never credentials for internal permissions.
        if (identity.trusted &&
            (identity.isAutoCompanionController || identity.isAutomotiveController)
        ) {
            return ControllerRole.ANDROID_AUTO_BLUETOOTH
        }

        if (identity.trusted &&
            identity.packageName in bluetoothPackages &&
            (identity.packageNameVerified ||
                (identity.uid < 0 && identity.controllerVersion == LEGACY_CONTROLLER_VERSION))
        ) {
            return ControllerRole.ANDROID_AUTO_BLUETOOTH
        }

        if (identity.controllerVersion == LEGACY_CONTROLLER_VERSION ||
            identity.packageName == LEGACY_CONTROLLER_PACKAGE
        ) {
            return ControllerRole.LEGACY_PLATFORM
        }

        return if (identity.trusted) ControllerRole.TRUSTED_EXTERNAL else ControllerRole.UNKNOWN
    }

    fun queueEditingCommands(
        role: ControllerRole,
        queueEditingEnabled: Boolean
    ): Set<Int> = if (role == ControllerRole.INTERNAL && queueEditingEnabled) {
        setOf(Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS)
    } else {
        emptySet()
    }

    /**
     * Dynamic-sensitive playback commands that must remain inside the INTERNAL
     * role's static maximum even when the current Timeline cannot use them yet.
     */
    fun internalRequiredPlaybackCommands(): Set<Int> = setOf(
        Player.COMMAND_PLAY_PAUSE,
        Player.COMMAND_PREPARE,
        Player.COMMAND_STOP,
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SET_SPEED_AND_PITCH
    )

    fun externalPlaybackCommands(): Set<Int> = setOf(
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
        Player.COMMAND_GET_TIMELINE,
        Player.COMMAND_GET_METADATA,
        Player.COMMAND_GET_AUDIO_ATTRIBUTES,
        Player.COMMAND_GET_VOLUME,
        Player.COMMAND_GET_DEVICE_VOLUME,
        Player.COMMAND_GET_TRACKS,
        Player.COMMAND_GET_TEXT,
        Player.COMMAND_PLAY_PAUSE,
        Player.COMMAND_PREPARE,
        Player.COMMAND_STOP,
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SET_SPEED_AND_PITCH
    )

    /**
     * Returns a role-level allowlist independent of the Player's transient Timeline.
     * Media3 intersects this static ceiling with the Player's currently available
     * commands for each Controller connection and subsequent Player state change.
     */
    fun playerCommands(
        role: ControllerRole,
        queueEditingEnabled: Boolean
    ): Player.Commands {
        val builder = Player.Commands.Builder()
        if (role == ControllerRole.INTERNAL) {
            builder.addAllCommands()
            internalRequiredPlaybackCommands().forEach(builder::add)
            if (!queueEditingEnabled) {
                builder.remove(Player.COMMAND_SET_MEDIA_ITEM)
                builder.remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
            }
        } else {
            externalPlaybackCommands().forEach(builder::add)
        }
        return builder.build()
    }

    fun emptySessionCommands(): SessionCommands = SessionCommands.Builder().build()
}

/**
 * Applies the same role policy to first connections and to already-connected
 * controllers. The role map is retained so restoring queue editing never grants
 * a broader permission set than the controller originally received.
 */
@OptIn(UnstableApi::class)
internal class ControllerAuthorizationManager(
    private val context: Context,
    private val applicationPackageName: String,
    private val applicationUid: Int,
    private val capabilityVerifier: (String?) -> Boolean = InternalControllerCapability::verifies
) {
    private val roles = ConcurrentHashMap<MediaSession.ControllerInfo, ControllerRole>()
    private var queueEditingEnabled = true

    val callback: MediaSession.Callback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val role = resolveRole(session, controller)
            roles[controller] = role
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(ControllerAuthorizationPolicy.emptySessionCommands())
                .setAvailablePlayerCommands(
                    ControllerAuthorizationPolicy.playerCommands(
                        role,
                        queueEditingEnabled
                    )
                )
                .build()
        }

        override fun onDisconnected(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ) {
            roles.remove(controller)
        }
    }

    fun setQueueEditingEnabled(session: MediaSession, enabled: Boolean) {
        check(Looper.myLooper() == session.player.applicationLooper) {
            "Controller permissions must be updated on the MediaSession application looper"
        }
        queueEditingEnabled = enabled
        val connected = session.connectedControllers
        connected.forEach { controller -> applyCurrentRole(session, controller) }

        // Platform/System UI controls share the Media Notification Controller's
        // command state. Update that target explicitly even if it is not listed.
        val notificationController = session.mediaNotificationControllerInfo
        if (notificationController != null && connected.none { it == notificationController }) {
            applyCurrentRole(session, notificationController)
        }
    }

    private fun applyCurrentRole(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ) {
        val role = roles[controller] ?: resolveRole(session, controller).also {
            roles[controller] = it
        }
        session.setAvailableCommands(
            controller,
            ControllerAuthorizationPolicy.emptySessionCommands(),
            ControllerAuthorizationPolicy.playerCommands(
                role,
                queueEditingEnabled
            )
        )
    }

    private fun isPackageNameOwnedByUid(packageName: String, uid: Int): Boolean {
        if (uid < 0 || packageName.isBlank()) return false
        return context.packageManager.getPackagesForUid(uid)?.contains(packageName) == true
    }

    private fun resolveRole(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ): ControllerRole {
        val identity = ControllerIdentity(
            packageName = controller.packageName,
            uid = controller.uid,
            packageNameVerified = isPackageNameOwnedByUid(controller.packageName, controller.uid),
            trusted = controller.isTrusted,
            controllerVersion = controller.controllerVersion,
            capability = controller.connectionHints.getString(INTERNAL_CONTROLLER_CAPABILITY_HINT),
            isMediaNotificationController = session.isMediaNotificationController(controller),
            isAutoCompanionController = session.isAutoCompanionController(controller),
            isAutomotiveController = session.isAutomotiveController(controller)
        )
        return ControllerAuthorizationPolicy.classify(
            identity = identity,
            applicationPackageName = applicationPackageName,
            applicationUid = applicationUid,
            capabilityIsValid = capabilityVerifier(identity.capability)
        )
    }
}
