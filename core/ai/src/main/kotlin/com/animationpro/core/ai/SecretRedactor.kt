package com.animationpro.core.ai

import java.util.concurrent.CopyOnWriteArraySet

/**
 * Redacts API keys and Bearer tokens from error messages, logs, and tool cards
 * before surfacing them to the UI or persisting history.
 */
class SecretRedactor(
    initialSecrets: Collection<String> = emptyList(),
) {
    private val knownSecrets = CopyOnWriteArraySet<String>()

    init {
        initialSecrets.forEach { registerSecret(it) }
    }

    fun registerSecret(secret: String?) {
        val trimmed = secret?.trim().orEmpty()
        if (trimmed.length >= 6) {
            knownSecrets.add(trimmed)
        }
    }

    fun redact(input: String, extraSecrets: Collection<String> = emptyList()): String {
        var result = input
        val allSecrets = (knownSecrets + extraSecrets.map { it.trim() })
            .filter { it.length >= 6 }
            .sortedByDescending { it.length }

        for (secret in allSecrets) {
            if (result.contains(secret)) {
                result = result.replace(secret, REDACTED)
            }
        }
        result = BEARER_PATTERN.replace(result, "Bearer $REDACTED")
        result = OPENAI_KEY_PATTERN.replace(result, REDACTED)
        result = GEMINI_KEY_PATTERN.replace(result, REDACTED)
        result = X_API_KEY_HEADER_PATTERN.replace(result) { match ->
            "${match.groupValues[1]}$REDACTED"
        }
        return result
    }

    companion object {
        const val REDACTED = "[REDACTED]"

        private val BEARER_PATTERN = Regex("""(?i)Bearer\s+[A-Za-z0-9._~+/=-]{6,}""")
        private val OPENAI_KEY_PATTERN = Regex("""\bsk-[A-Za-z0-9_-]{12,}\b""")
        private val GEMINI_KEY_PATTERN = Regex("""\bAIza[A-Za-z0-9_-]{20,}\b""")
        private val X_API_KEY_HEADER_PATTERN = Regex("""(?i)(x-(?:api|goog-api)-key\s*[:=]\s*)[A-Za-z0-9._~+/=-]+""")
    }
}
