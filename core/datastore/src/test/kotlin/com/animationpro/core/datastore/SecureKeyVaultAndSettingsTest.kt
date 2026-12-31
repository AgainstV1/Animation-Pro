package com.animationpro.core.datastore

import com.animationpro.core.model.ProviderId
import com.animationpro.core.model.PythonExecMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

class SecureKeyVaultAndSettingsTest {

    /**
     * Real JCE AES-256-GCM cipher for JVM testing (mirrors AndroidKeystoreCipher without KeyStore hardware).
     */
    private class JvmAesGcmCipher : KeyCipher {
        private val secretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun encrypt(plaintext: String): EncryptedPayload {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val enc = Base64.getEncoder()
            return EncryptedPayload(enc.encodeToString(ct), enc.encodeToString(cipher.iv))
        }

        override fun decrypt(payload: EncryptedPayload): String {
            val dec = Base64.getDecoder()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, dec.decode(payload.ivBase64)))
            return String(cipher.doFinal(dec.decode(payload.ciphertextBase64)), Charsets.UTF_8)
        }
    }

    @Test
    fun vaultEncryptsRoundTripsAndNeverStoresPlaintextKey() = runTest {
        val store = InMemoryKeyValueStore()
        val vault = SecureKeyVault(JvmAesGcmCipher(), store, clockMs = { 1700000000000L })
        val secret = "sk-test-super-secret-value-9876"

        vault.saveApiKey(
            providerId = ProviderId.OPENAI,
            apiKey = secret,
            baseUrl = "https://api.openai.com/v1",
            selectedModel = "gpt-4.1",
        )

        val rawStored = store.getString(SecureKeyVault.keyFor(ProviderId.OPENAI))
        assertNotNull(rawStored)
        assertFalse(rawStored!!.contains(secret))

        val decrypted = vault.getDecryptedApiKey(ProviderId.OPENAI)
        assertEquals(secret, decrypted)

        val profile = vault.getProfile(ProviderId.OPENAI)
        assertTrue(profile.hasApiKey)
        assertEquals("…9876", profile.keyFingerprintLast4)
        assertEquals(1700000000000L, profile.updatedAt)

        // Updating endpoint settings preserves encrypted API key.
        vault.updateConfig(ProviderId.OPENAI, "https://custom.proxy/v1", "gpt-4.1-mini")
        assertEquals(secret, vault.getDecryptedApiKey(ProviderId.OPENAI))
        assertEquals("gpt-4.1-mini", vault.getProfile(ProviderId.OPENAI).selectedModel)

        // Delete removes the record.
        vault.deleteApiKey(ProviderId.OPENAI)
        assertNull(vault.getDecryptedApiKey(ProviderId.OPENAI))
        assertFalse(vault.getProfile(ProviderId.OPENAI).hasApiKey)
    }

    @Test
    fun fingerprintMasksShortKeysCompletely() {
        assertEquals("", SecureKeyVault.fingerprint(""))
        assertEquals("****", SecureKeyVault.fingerprint("abc"))
        assertEquals("****", SecureKeyVault.fingerprint("abcd"))
        assertEquals("…5678", SecureKeyVault.fingerprint("sk-12345678"))
    }

    @Test
    fun mcpSettingsGeneratesEncryptedTokenAndDisablesTrustLoopbackOnLan() = runTest {
        val store = InMemoryKeyValueStore()
        val repo = McpSettingsRepository(JvmAesGcmCipher(), store)

        val initial = repo.getOrCreateSettings()
        assertEquals("127.0.0.1", initial.host)
        assertEquals(9876, initial.port)
        assertFalse(initial.lanEnabled)
        assertFalse(initial.trustLoopback)
        assertEquals(PythonExecMode.ENABLED_WITH_AUDIT, initial.pythonExecMode)
        assertTrue(initial.bearerToken.length >= 40)

        // Verify stored token is encrypted, never plaintext.
        val rawToken = store.getString(McpSettingsRepository.KEY_BEARER_TOKEN_ENC)
        assertNotNull(rawToken)
        assertFalse(rawToken!!.contains(initial.bearerToken))

        // Enabling trustLoopback works while LAN is off.
        repo.setTrustLoopback(true)
        assertTrue(repo.getOrCreateSettings().effectiveTrustLoopback)

        // Enabling LAN automatically forces trustLoopback to false and binds 0.0.0.0.
        repo.setLanEnabled(true)
        val lanSettings = repo.getOrCreateSettings()
        assertTrue(lanSettings.lanEnabled)
        assertFalse(lanSettings.trustLoopback)
        assertFalse(lanSettings.effectiveTrustLoopback)
        assertEquals("0.0.0.0", lanSettings.bindHost)

        // Rotating token produces a new token.
        val rotated = repo.rotateBearerToken()
        assertNotEquals(initial.bearerToken, rotated)
        assertEquals(rotated, repo.observeSettings().first().bearerToken)

        // Agent maxSteps clamps to 1..40.
        repo.setMaxAgentSteps(999)
        assertEquals(40, repo.getOrCreateSettings().maxAgentSteps)
        repo.setMaxAgentSteps(0)
        assertEquals(1, repo.getOrCreateSettings().maxAgentSteps)
    }
}
