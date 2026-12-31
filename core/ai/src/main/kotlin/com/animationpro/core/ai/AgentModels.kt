package com.animationpro.core.ai

import com.animationpro.core.model.McpToolCallResult
import com.animationpro.core.model.McpToolDefinition
import com.animationpro.core.model.ProviderId
import kotlinx.serialization.json.JsonObject

/**
 * Normalized conversation roles passed to every [LlmProviderAdapter].
 */
enum class AgentRole {
    SYSTEM,
    USER,
    ASSISTANT,
    TOOL,
}

/**
 * A single normalized tool invocation requested by an LLM.
 */
data class AgentToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

/**
 * Normalized conversation message shared across OpenAI, Anthropic, Gemini, and OpenAI-Compatible.
 */
data class AgentMessage(
    val role: AgentRole,
    val text: String = "",
    val toolCalls: List<AgentToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val imageBase64: String? = null,
    val imageMimeType: String? = null,
)

/**
 * Configuration passed to a provider adapter for a single turn.
 */
data class LlmProviderConfig(
    val providerId: ProviderId,
    val apiKey: String = "",
    val baseUrl: String = providerId.defaultBaseUrl,
    val model: String = providerId.defaultModel,
    val temperature: Double = 0.2,
    val maxTokens: Int = 4096,
)

/**
 * Final result emitted by a single LLM streaming turn.
 */
data class LlmTurnResult(
    val text: String,
    val toolCalls: List<AgentToolCall> = emptyList(),
    val finishReason: String? = null,
)

/**
 * Decision returned by the UI approval gate when `python_exec` is in `confirm` mode.
 */
sealed interface ApprovalDecision {
    data object Approve : ApprovalDecision
    data class Deny(val reason: String = "User denied python_exec") : ApprovalDecision
    data class Edit(val updatedArguments: JsonObject) : ApprovalDecision
}

/**
 * Normalized streaming events emitted by [ByokAgentRunner] to the AI Agent Drawer UI.
 */
sealed interface AgentStreamEvent {
    data class TextDelta(val delta: String) : AgentStreamEvent

    data class ToolCallStart(
        val step: Int,
        val call: AgentToolCall,
    ) : AgentStreamEvent

    data class ToolCallResult(
        val step: Int,
        val call: AgentToolCall,
        val result: McpToolCallResult,
        val durationMs: Long,
    ) : AgentStreamEvent

    data class ApprovalRequired(
        val step: Int,
        val call: AgentToolCall,
    ) : AgentStreamEvent

    data class Error(
        val message: String,
        val recoverable: Boolean = false,
    ) : AgentStreamEvent

    data class Done(
        val stepsUsed: Int,
        val finalText: String,
        val cancelled: Boolean = false,
    ) : AgentStreamEvent
}

/**
 * Thin provider adapter contract. Implementations convert normalized [AgentMessage]s and
 * SSOT [McpToolDefinition]s into each provider's native HTTP/SSE wire protocol.
 */
interface LlmProviderAdapter {
    val providerId: ProviderId

    suspend fun streamTurn(
        config: LlmProviderConfig,
        messages: List<AgentMessage>,
        tools: List<McpToolDefinition>,
        onTextDelta: suspend (String) -> Unit,
    ): LlmTurnResult

    suspend fun verifyKey(config: LlmProviderConfig): Result<String>
}
