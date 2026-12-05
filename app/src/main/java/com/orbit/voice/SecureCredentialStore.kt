package com.orbit.voice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the Worker URL in the existing preferences and stores its password
 * only as AES-GCM ciphertext. The non-exportable AES key is managed by Android Keystore.
 */
class SecureCredentialStore(
    context: Context,
    private val preferencesName: String = PREFERENCES_NAME,
    private val keyAlias: String = KEY_ALIAS
) {
    private val preferences = context.applicationContext
        .getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    @Synchronized
    fun save(serverUrl: String, password: String) {
        require(serverUrl.isNotBlank()) { "服务器地址不能为空" }
        require(password.isNotEmpty()) { "访问密码不能为空" }

        val encrypted = AesGcmCrypto.encrypt(getOrCreateKey(), password.toByteArray(Charsets.UTF_8))
        val committed = preferences.edit()
            .putString(KEY_SERVER_URL, serverUrl)
            .putString(KEY_PASSWORD_IV, Base64.encodeToString(encrypted.iv, Base64.NO_WRAP))
            .putString(KEY_PASSWORD_CIPHERTEXT, Base64.encodeToString(encrypted.ciphertext, Base64.NO_WRAP))
            .commit()

        if (!committed) throw IOException("无法保存本地安全配置")
    }

    @Synchronized
    fun load(): CredentialLoadResult {
        val serverUrl = preferences.getString(KEY_SERVER_URL, "").orEmpty()
        val ivValue = preferences.getString(KEY_PASSWORD_IV, null)
        val ciphertextValue = preferences.getString(KEY_PASSWORD_CIPHERTEXT, null)

        if (ivValue == null && ciphertextValue == null) {
            return CredentialLoadResult.Missing(serverUrl)
        }
        if (ivValue.isNullOrBlank() || ciphertextValue.isNullOrBlank()) {
            discardEncryptedPassword()
            return CredentialLoadResult.Unreadable(serverUrl)
        }

        return try {
            val iv = Base64.decode(ivValue, Base64.NO_WRAP)
            val ciphertext = Base64.decode(ciphertextValue, Base64.NO_WRAP)
            val key = loadKey() ?: throw IllegalStateException("Keystore key is missing")
            val plaintext = AesGcmCrypto.decrypt(key, EncryptedPayload(iv, ciphertext))
            CredentialLoadResult.Restored(serverUrl, String(plaintext, Charsets.UTF_8))
        } catch (_: Exception) {
            // Corrupt data or a missing key must not crash app startup.
            discardEncryptedPassword()
            CredentialLoadResult.Unreadable(serverUrl)
        }
    }

    /** Clears the server URL and encrypted password, then removes the Keystore key. */
    @Synchronized
    fun clear() {
        val committed = preferences.edit()
            .remove(KEY_SERVER_URL)
            .remove(KEY_PASSWORD_IV)
            .remove(KEY_PASSWORD_CIPHERTEXT)
            .commit()
        deleteKey()
        if (!committed) throw IOException("无法清除本地配置")
    }

    private fun discardEncryptedPassword() {
        preferences.edit()
            .remove(KEY_PASSWORD_IV)
            .remove(KEY_PASSWORD_CIPHERTEXT)
            .commit()
        runCatching { deleteKey() }
    }

    private fun getOrCreateKey(): SecretKey {
        loadKey()?.let { return it }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun loadKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(keyAlias, null) as? SecretKey
    }

    private fun deleteKey() {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(keyAlias)) keyStore.deleteEntry(keyAlias)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val PREFERENCES_NAME = "orbit_voice"
        private const val KEY_ALIAS = "orbit_voice_access_password_aes"
        private const val KEY_SERVER_URL = "server"
        private const val KEY_PASSWORD_IV = "secure_password_iv"
        private const val KEY_PASSWORD_CIPHERTEXT = "secure_password_ciphertext"
    }
}

internal data class EncryptedPayload(val iv: ByteArray, val ciphertext: ByteArray)

/** JCE AES-GCM primitive separated from Keystore access so its behavior can be unit-tested. */
internal object AesGcmCrypto {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_LENGTH_BITS = 128

    fun encrypt(key: SecretKey, plaintext: ByteArray): EncryptedPayload {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key) // The provider creates a fresh random IV.
        return EncryptedPayload(cipher.iv, cipher.doFinal(plaintext))
    }

    fun decrypt(key: SecretKey, payload: EncryptedPayload): ByteArray {
        require(payload.iv.size == 12) { "Invalid AES-GCM IV" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, payload.iv))
        return cipher.doFinal(payload.ciphertext)
    }
}

internal sealed interface CredentialLoadResult {
    data class Restored(val serverUrl: String, val password: String) : CredentialLoadResult
    data class Missing(val serverUrl: String) : CredentialLoadResult
    data class Unreadable(val serverUrl: String) : CredentialLoadResult
}

internal sealed interface AuthResult {
    data object Authenticated : AuthResult
    data object Unauthorized : AuthResult
    data class ServerError(val statusCode: Int) : AuthResult
    data class HttpError(val statusCode: Int) : AuthResult
    data object NetworkError : AuthResult
}

internal fun classifyAuthStatus(statusCode: Int): AuthResult = when {
    statusCode in 200..299 -> AuthResult.Authenticated
    statusCode == 401 -> AuthResult.Unauthorized
    statusCode >= 500 -> AuthResult.ServerError(statusCode)
    else -> AuthResult.HttpError(statusCode)
}
