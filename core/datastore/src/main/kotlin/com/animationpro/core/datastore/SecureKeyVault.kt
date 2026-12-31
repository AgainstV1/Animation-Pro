package com.animationpro.core.datastore

import android.content.Context
import com.animationpro.core.model.ProviderId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Encrypted provider record persisted inside Jetpack DataStore Preferences.
 * Never contains plaintext API keys.
 */
@Serializable
data class ProviderVaultRecord(
    val providerId: ProviderId,
    val ciphertextBase64: String,
    val ivBase64: String,
    val baseUrl: String,
    val selectedModel: String,
    val keyFingerprintLast4: String,
    val updatedAt: Long,
)

/**
 * Safe UI-facing projection of a provider configuration. Never exposes secrets.
 */
@Serializable
data class ProviderProfile(
    val providerId: ProviderId,
    val hasApiKey: Boolean,
    val baseUrl: String,
    val selectedModel: String,
    val keyFingerprintLast4: String,
    val updatedAt: Long,
)

/**
 * Encrypted BYOK API key vault backed by [KeyCipher] (AndroidKeystore AES-256-GCM in production)
 * and Jetpack DataStore Preferences.
 */
class SecureKeyVault(
    private val cipher: KeyCipher,
    private val store: KeyValueStore,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Encrypt and store an API key + endpoint configuration for [providerId].
     */
    suspend fun saveApiKey(
        providerId: ProviderId,
        apiKey: String,
        baseUrl: String = providerId.defaultBaseUrl,
        selectedModel: String = providerId.defaultModel,
    ) {
        val trimmedKey = apiKey.trim()
        val encrypted = if (trimmedKey.isNotEmpty()) {
            cipher.encrypt(trimmedKey)
        } else {
            EncryptedPayload(ciphertextBase64 = "", ivBase64 = "")
        }
        val record = ProviderVaultRecord(
            providerId = providerId,
            ciphertextBase64 = encrypted.ciphertextBase64,
            ivBase64 = encrypted.ivBase64,
            baseUrl = baseUrl.trim().ifEmpty { providerId.defaultBaseUrl },
            selectedModel = selectedModel.trim().ifEmpty { providerId.defaultModel },
            keyFingerprintLast4 = fingerprint(trimmedKey),
            updatedAt = clockMs(),
        )
        store.putString(keyFor(providerId), json.encodeToString(record))
    }

    /**
     * Update non-secret endpoint settings without replacing an already stored encrypted key.
     */
    suspend fun updateConfig(
        providerId: ProviderId,
        baseUrl: String,
        selectedModel: String,
    ) {
        val existing = readRecord(providerId)
        val record = if (existing != null) {
            existing.copy(
                baseUrl = baseUrl.trim().ifEmpty { providerId.defaultBaseUrl },
                selectedModel = selectedModel.trim().ifEmpty { providerId.defaultModel },
                updatedAt = clockMs(),
            )
        } else {
            ProviderVaultRecord(
                providerId = providerId,
                ciphertextBase64 = "",
                ivBase64 = "",
                baseUrl = baseUrl.trim().ifEmpty { providerId.defaultBaseUrl },
                selectedModel = selectedModel.trim().ifEmpty { providerId.defaultModel },
                keyFingerprintLast4 = "",
                updatedAt = clockMs(),
            )
        }
        store.putString(keyFor(providerId), json.encodeToString(record))
    }

    /**
     * Decrypt and return the stored API key for [providerId], or null if none is stored.
     */
    suspend fun getDecryptedApiKey(providerId: ProviderId): String? {
        val record = readRecord(providerId) ?: return null
        if (record.ciphertextBase64.isEmpty() || record.ivBase64.isEmpty()) {
            return null
        }
        return runCatching {
            cipher.decrypt(
                EncryptedPayload(
                    ciphertextBase64 = record.ciphertextBase64,
                    ivBase64 = record.ivBase64,
                ),
            )
        }.getOrNull()
    }

    suspend fun getRecord(providerId: ProviderId): ProviderVaultRecord? = readRecord(providerId)

    suspend fun getProfile(providerId: ProviderId): ProviderProfile {
        val record = readRecord(providerId) ?: return defaultProfile(providerId)
        return record.toProfile()
    }

    fun observeProfiles(): Flow<Map<ProviderId, ProviderProfile>> =
        store.allEntries.map { entries ->
            buildMap {
                for (provider in ProviderId.entries) {
                    val raw = entries[keyFor(provider)]
                    val record = raw?.let { decodeRecord(it) }
                    put(provider, record?.toProfile() ?: defaultProfile(provider))
                }
            }
        }

    suspend fun deleteApiKey(providerId: ProviderId) {
        store.remove(keyFor(providerId))
    }

    suspend fun clearAll() {
        store.removeAllWithPrefix(KEY_PREFIX)
    }

    private suspend fun readRecord(providerId: ProviderId): ProviderVaultRecord? {
        val raw = store.getString(keyFor(providerId)) ?: return null
        return decodeRecord(raw)
    }

    private fun decodeRecord(raw: String): ProviderVaultRecord? =
        runCatching { json.decodeFromString<ProviderVaultRecord>(raw) }.getOrNull()

    private fun ProviderVaultRecord.toProfile(): ProviderProfile = ProviderProfile(
        providerId = providerId,
        hasApiKey = ciphertextBase64.isNotEmpty() && ivBase64.isNotEmpty(),
        baseUrl = baseUrl,
        selectedModel = selectedModel,
        keyFingerprintLast4 = keyFingerprintLast4,
        updatedAt = updatedAt,
    )

    private fun defaultProfile(providerId: ProviderId): ProviderProfile = ProviderProfile(
        providerId = providerId,
        hasApiKey = false,
        baseUrl = providerId.defaultBaseUrl,
        selectedModel = providerId.defaultModel,
        keyFingerprintLast4 = "",
        updatedAt = 0L,
    )

    companion object {
        const val KEY_PREFIX = "byok_provider_"

        fun create(context: Context): SecureKeyVault = SecureKeyVault(
            cipher = AndroidKeystoreCipher(),
            store = DataStoreKeyValueStore(context),
        )

        fun keyFor(providerId: ProviderId): String = "$KEY_PREFIX${providerId.wireName}"

        /**
         * Produce a non-reversible masked suffix for UI display without leaking short keys.
         */
        fun fingerprint(apiKey: String): String {
            if (apiKey.isEmpty()) return ""
            return if (apiKey.length <= 4) "****" else "…${apiKey.takeLast(4)}"
        }
    }
}
