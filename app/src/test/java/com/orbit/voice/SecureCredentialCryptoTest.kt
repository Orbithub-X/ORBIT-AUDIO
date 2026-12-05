package com.orbit.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator

class SecureCredentialCryptoTest {
    private fun newAesKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun encryptDecryptRoundTrip() {
        val key = newAesKey()
        val plaintext = "local-only-password".toByteArray()
        val encrypted = AesGcmCrypto.encrypt(key, plaintext)

        assertEquals(12, encrypted.iv.size)
        assertFalse(encrypted.ciphertext.contentEquals(plaintext))
        assertArrayEquals(plaintext, AesGcmCrypto.decrypt(key, encrypted))
    }

    @Test
    fun eachEncryptionUsesFreshIv() {
        val key = newAesKey()
        val plaintext = "same-password".toByteArray()
        val first = AesGcmCrypto.encrypt(key, plaintext)
        val second = AesGcmCrypto.encrypt(key, plaintext)

        assertFalse(first.iv.contentEquals(second.iv))
        assertFalse(first.ciphertext.contentEquals(second.ciphertext))
    }

    @Test
    fun tamperedCiphertextFailsAuthentication() {
        val key = newAesKey()
        val encrypted = AesGcmCrypto.encrypt(key, "secret".toByteArray())
        val tampered = encrypted.ciphertext.copyOf().also {
            it[it.lastIndex] = (it.last().toInt() xor 1).toByte()
        }

        assertTrue(runCatching {
            AesGcmCrypto.decrypt(key, EncryptedPayload(encrypted.iv, tampered))
        }.isFailure)
    }

    @Test
    fun authenticationHttpStatesAreDistinguished() {
        assertTrue(classifyAuthStatus(200) is AuthResult.Authenticated)
        assertTrue(classifyAuthStatus(401) is AuthResult.Unauthorized)
        assertEquals(503, (classifyAuthStatus(503) as AuthResult.ServerError).statusCode)
        assertEquals(404, (classifyAuthStatus(404) as AuthResult.HttpError).statusCode)
    }
}
