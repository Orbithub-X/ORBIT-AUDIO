package com.orbit.voice

import android.content.Context
import android.security.keystore.KeyStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecureCredentialStoreInstrumentedTest {
    private lateinit var context: Context
    private lateinit var store: SecureCredentialStore
    private val preferencesName = "orbit_voice_secure_store_test"
    private val keyAlias = "orbit_voice_secure_store_test_key"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        store = SecureCredentialStore(context, preferencesName, keyAlias)
        store.clear()
    }

    @After
    fun tearDown() {
        store.clear()
    }

    @Test
    fun encryptedPasswordSurvivesStoreRecreationAndIsNotStoredAsPlaintext() {
        val password = "test-password-never-plain"
        store.save("https://example.workers.dev", password)

        val values = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
            .all.values.joinToString()
        assertFalse(values.contains(password))

        val recreatedStore = SecureCredentialStore(context, preferencesName, keyAlias)
        val restored = recreatedStore.load() as CredentialLoadResult.Restored
        assertEquals("https://example.workers.dev", restored.serverUrl)
        assertEquals(password, restored.password)
    }

    @Test
    fun clearRemovesServerAndSavedPasswordAndKeystoreKey() {
        store.save("https://example.workers.dev", "test-password")
        store.clear()

        assertEquals(CredentialLoadResult.Missing(""), store.load())
        val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertFalse(keyStore.containsAlias(keyAlias))
    }

    @Test
    fun corruptedPayloadDoesNotCrashAndIsDiscarded() {
        store.save("https://example.workers.dev", "test-password")
        context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
            .edit().putString("secure_password_ciphertext", "not-valid-base64-data").commit()

        assertTrue(store.load() is CredentialLoadResult.Unreadable)
        assertEquals(
            CredentialLoadResult.Missing("https://example.workers.dev"),
            store.load()
        )
    }

    @Test
    fun missingKeystoreKeyDoesNotCrashAndRequiresPasswordAgain() {
        store.save("https://example.workers.dev", "test-password")
        java.security.KeyStore.getInstance("AndroidKeyStore").apply {
            load(null)
            deleteEntry(keyAlias)
        }

        assertTrue(store.load() is CredentialLoadResult.Unreadable)
        assertEquals(
            CredentialLoadResult.Missing("https://example.workers.dev"),
            store.load()
        )
    }
}
