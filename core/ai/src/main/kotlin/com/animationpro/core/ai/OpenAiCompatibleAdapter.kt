package com.animationpro.core.ai

import com.animationpro.core.model.ProviderId
import okhttp3.OkHttpClient

/**
 * Configurable OpenAI-compatible adapter for Ollama, OpenRouter, Groq, LM Studio, or vLLM.
 * API key is optional (omitted when blank for local unauthenticated Ollama servers).
 */
class OpenAiCompatibleAdapter(
    client: OkHttpClient = OpenAiAdapter.defaultHttpClient(),
    redactor: SecretRedactor = SecretRedactor(),
) : OpenAiAdapter(
    client = client,
    redactor = redactor,
    providerId = ProviderId.OPENAI_COMPATIBLE,
)
