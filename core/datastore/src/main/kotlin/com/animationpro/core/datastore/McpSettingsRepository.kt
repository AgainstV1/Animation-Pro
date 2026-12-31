package com.animationpro.core.datastore

import android.content.Context
import com.animationpro.core.model.PythonExecMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import java.util.Base64

/**
 * Persisted settings for the in-app MCP `2026-07-28` server and BYOK agent guardrails.
 */
@Serializable
data class McpSettings(
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT,
    val lanEnabled: Boolean = false,
    val bearerToken: String = "",
    val trustLoopback: Boolean = false,
    val pythonExecMode: PythonExecMode = PythonExecMode.ENABLED_WITH_AUDIT,
    val maxAgentSteps: Int = DEFAULT_MAX_AGENT_STEPS,
) {
    /** Loopback trust is strictly disabled whenever LAN exposure is enabled. */
    val effectiveTrustLoopback: Boolean
        get() = if (lanEnabled) false else trustLoopback

    val bindHost: String
        get() = if (lanEnabled && (host == "127.0.0.1" || host == "localhost" || host == "::1")) {
            "0.0.0.0"
        } else {
            host
        }

    companion object {
        const val DEFAULT_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 9876
        const val DEFAULT_MAX_AGENT_STEPS = 15
        const val MIN_AGENT_STEPS = 1
        const val MAX_AGENT_STEPS = 40
    }
}

/**
 * Repository persisting MCP server configuration and encrypting the Bearer token at rest
 * using [KeyCipher]. Generates a CSPRNG 32-byte base64url Bearer token on first launch.
 */
class McpSettingsRepository(
    private val cipher: KeyCipher,
    private val store: KeyValueStore,
    private val random: SecureRandom = SecureRandom(),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Observe live [McpSettings] updates. Decrypts the Bearer token safely.
     */
    fun observeSettings(): Flow<McpSettings> = store.allEntries.map { entries ->
        decodeSettings(entries)
    }

    /**
     * Return current settings, lazily generating and persisting an encrypted CSPRNG Bearer token
     * on first launch.
     */
    suspend fun getOrCreateSettings(): McpSettings {
        val existingHost = store.getString(KEY_HOST) ?: McpSettings.DEFAULT_HOST
        val existingPort = store.getString(KEY_PORT)?.toIntOrNull() ?: McpSettings.DEFAULT_PORT
        val lanEnabled = store.getString(KEY_LAN_ENABLED)?.toBooleanStrictOrNull() ?: false
        val trustLoopback = store.getString(KEY_TRUST_LOOPBACK)?.toBooleanStrictOrNull() ?: false
        val pythonMode = store.getString(KEY_PYTHON_EXEC_MODE)
            ?.let { PythonExecMode.fromWireName(it) }
            ?: PythonExecMode.ENABLED_WITH_AUDIT
        val maxSteps = (store.getString(KEY_MAX_AGENT_STEPS)?.toIntOrNull()
            ?: McpSettings.DEFAULT_MAX_AGENT_STEPS)
            .coerceIn(McpSettings.MIN_AGENT_STEPS, McpSettings.MAX_AGENT_STEPS)

        var token = decryptStoredToken(store.getString(KEY_BEARER_TOKEN_ENC))
        if (token.isNullOrBlank()) {
            token = generateBearerToken(random)
            storeToken(token)
        }

        return McpSettings(
            host = existingHost,
            port = validatePort(existingPort),
            lanEnabled = lanEnabled,
            bearerToken = token,
            trustLoopback = if (lanEnabled) false else trustLoopback,
            pythonExecMode = pythonMode,
            maxAgentSteps = maxSteps,
        )
    }

    suspend fun updateHostPort(host: String, port: Int) {
        val cleanHost = host.trim().ifEmpty { McpSettings.DEFAULT_HOST }
        val validPort = validatePort(port)
        store.putString(KEY_HOST, cleanHost)
        store.putString(KEY_PORT, validPort.toString())
    }

    suspend fun setLanEnabled(enabled: Boolean) {
        store.putString(KEY_LAN_ENABLED, enabled.toString())
        if (enabled) {
            // Mandatory Bearer auth on LAN: automatically disable trust_loopback.
            store.putString(KEY_TRUST_LOOPBACK, "false")
        }
    }

    suspend fun setTrustLoopback(enabled: Boolean) {
        val lanEnabled = store.getString(KEY_LAN_ENABLED)?.toBooleanStrictOrNull() ?: false
        store.putString(KEY_TRUST_LOOPBACK, (enabled && !lanEnabled).toString())
    }

    suspend fun setPythonExecMode(mode: PythonExecMode) {
        store.putString(KEY_PYTHON_EXEC_MODE, mode.wireName)
    }

    suspend fun setMaxAgentSteps(steps: Int) {
        val clamped = steps.coerceIn(McpSettings.MIN_AGENT_STEPS, McpSettings.MAX_AGENT_STEPS)
        store.putString(KEY_MAX_AGENT_STEPS, clamped.toString())
    }

    suspend fun rotateBearerToken(): String {
        val newToken = generateBearerToken(random)
        storeToken(newToken)
        return newToken
    }

    suspend fun setBearerToken(token: String) {
        val trimmed = token.trim()
        require(trimmed.length >= 16) { "Bearer token must be at least 16 characters" }
        storeToken(trimmed)
    }

    private suspend fun storeToken(token: String) {
        val encrypted = cipher.encrypt(token)
        store.putString(KEY_BEARER_TOKEN_ENC, json.encodeToString(encrypted))
    }

    private fun decryptStoredToken(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val payload = json.decodeFromString<EncryptedPayload>(raw)
            cipher.decrypt(payload)
        }.getOrNull()
    }

    private fun decodeSettings(entries: Map<String, String>): McpSettings {
        val lanEnabled = entries[KEY_LAN_ENABLED]?.toBooleanStrictOrNull() ?: false
        val trustLoopback = entries[KEY_TRUST_LOOPBACK]?.toBooleanStrictOrNull() ?: false
        return McpSettings(
            host = entries[KEY_HOST]?.trim().orEmpty().ifEmpty { McpSettings.DEFAULT_HOST },
            port = (entries[KEY_PORT]?.toIntOrNull() ?: McpSettings.DEFAULT_PORT)
                .takeIf { it in 1024..65535 } ?: McpSettings.DEFAULT_PORT,
            lanEnabled = lanEnabled,
            bearerToken = decryptStoredToken(entries[KEY_BEARER_TOKEN_ENC]).orEmpty(),
            trustLoopback = if (lanEnabled) false else trustLoopback,
            pythonExecMode = entries[KEY_PYTHON_EXEC_MODE]
                ?.let { PythonExecMode.fromWireName(it) }
                ?: PythonExecMode.ENABLED_WITH_AUDIT,
            maxAgentSteps = (entries[KEY_MAX_AGENT_STEPS]?.toIntOrNull()
                ?: McpSettings.DEFAULT_MAX_AGENT_STEPS)
                .coerceIn(McpSettings.MIN_AGENT_STEPS, McpSettings.MAX_AGENT_STEPS),
        )
    }

    companion object {
        const val KEY_HOST = "mcp_host"
        const val KEY_PORT = "mcp_port"
        const val KEY_LAN_ENABLED = "mcp_lan_enabled"
        const val KEY_BEARER_TOKEN_ENC = "mcp_bearer_token_enc"
        const val KEY_TRUST_LOOPBACK = "mcp_trust_loopback"
        const val KEY_PYTHON_EXEC_MODE = "mcp_python_exec_mode"
        const val KEY_MAX_AGENT_STEPS = "mcp_max_agent_steps"

        fun create(context: Context): McpSettingsRepository = McpSettingsRepository(
            cipher = AndroidKeystoreCipher(),
            store = DataStoreKeyValueStore(context),
        )

        fun generateBearerToken(random: SecureRandom = SecureRandom()): String {
            val bytes = ByteArray(32)
            random.nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        private fun validatePort(port: Int): Int {
            require(port in 1024..65535) { "MCP port must be in 1024..65535, got $port" }
            return port
        }
    }
}
