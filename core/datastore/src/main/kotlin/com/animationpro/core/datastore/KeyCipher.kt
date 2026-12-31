package com.animationpro.core.datastore

import kotlinx.serialization.Serializable

/**
 * Base64-encoded AES-GCM ciphertext and random initialization vector.
 */
@Serializable
data class EncryptedPayload(
    val ciphertextBase64: String,
    val ivBase64: String,
)

/**
 * Abstraction over symmetric authenticated encryption so [SecureKeyVault] and
 * [McpSettingsRepository] remain cleanly JVM-testable without AndroidKeyStore hardware.
 */
interface KeyCipher {
    fun encrypt(plaintext: String): EncryptedPayload
    fun decrypt(payload: EncryptedPayload): String
}
