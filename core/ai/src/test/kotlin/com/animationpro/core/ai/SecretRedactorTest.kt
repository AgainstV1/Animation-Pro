package com.animationpro.core.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SecretRedactorTest {

    @Test
    fun redactsRegisteredSecretsBearerTokensAndKnownKeyFormats() {
        val redactor = SecretRedactor()
        redactor.registerSecret("custom-api-secret-xyz")

        val raw = """
            HTTP 401: Authorization: Bearer abcDEF123456_token
            key=sk-proj-1234567890abcdef1234
            google=AIzaSyA123456789012345678901234
            x-api-key: my-anthropic-secret-key
            custom=custom-api-secret-xyz
        """.trimIndent()

        val cleaned = redactor.redact(raw)
        assertThat(cleaned).doesNotContain("abcDEF123456_token")
        assertThat(cleaned).doesNotContain("sk-proj-1234567890abcdef1234")
        assertThat(cleaned).doesNotContain("AIzaSyA123456789012345678901234")
        assertThat(cleaned).doesNotContain("my-anthropic-secret-key")
        assertThat(cleaned).doesNotContain("custom-api-secret-xyz")
        assertThat(cleaned).contains("[REDACTED]")
    }
}
