package com.animationpro.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/**
 * MCP tool definition returned by `POST /mcp` (`tools/list`).
 * Consumed directly as the Single Source of Truth by `:core:ai`.
 */
@Serializable
data class McpToolDefinition(
    val name: String,
    val description: String = "",
    val inputSchema: JsonObject = buildJsonObject {},
    val category: String? = null,
)

/**
 * Content block returned inside an MCP `tools/call` result.
 */
@Serializable
sealed interface McpContentBlock {
    @Serializable
    data class Text(val text: String) : McpContentBlock

    @Serializable
    data class Image(
        val data: String,
        val mimeType: String = "image/png",
    ) : McpContentBlock
}

/**
 * Normalized result of invoking a tool via `POST /mcp` (`tools/call`).
 */
@Serializable
data class McpToolCallResult(
    val content: List<McpContentBlock> = emptyList(),
    val isError: Boolean = false,
    val rawJson: String = "",
) {
    /** Concatenated textual summary suitable for feeding back to an LLM. */
    fun toSummaryText(): String {
        val parts = content.map { block ->
            when (block) {
                is McpContentBlock.Text -> block.text
                is McpContentBlock.Image -> "[image ${block.mimeType} base64:${block.data.length} chars]"
            }
        }
        return if (parts.isNotEmpty()) parts.joinToString("\n") else rawJson
    }

    /** Returns the first base64-encoded image block, if any. */
    fun firstImage(): McpContentBlock.Image? =
        content.filterIsInstance<McpContentBlock.Image>().firstOrNull()
}

/**
 * Resource descriptor returned by `resources/list`.
 */
@Serializable
data class McpResourceDefinition(
    val uri: String,
    val name: String,
    val description: String = "",
    val mimeType: String = "application/json",
)

/**
 * Prompt argument descriptor inside [McpPromptDefinition].
 */
@Serializable
data class McpPromptArgument(
    val name: String,
    val description: String = "",
    val required: Boolean = false,
)

/**
 * Prompt descriptor returned by `prompts/list`.
 */
@Serializable
data class McpPromptDefinition(
    val name: String,
    val description: String = "",
    val arguments: List<McpPromptArgument> = emptyList(),
)

/**
 * SSOT transport contract connecting the BYOK AI Agent (`:core:ai`, pure JVM)
 * to the in-app MCP server client (`:core:engine-bridge`, Android library)
 * without introducing any Android dependency in `:core:ai`.
 */
interface McpToolTransport {
    suspend fun listTools(
        cursor: String? = null,
        query: String? = null,
        category: String? = null,
        includeAllBpy: Boolean = false,
        limit: Int = 50,
    ): List<McpToolDefinition>

    suspend fun callTool(
        name: String,
        arguments: JsonObject,
    ): McpToolCallResult

    /**
     * Push a Blender undo step marker before an AI agent turn so the user can
     * roll back the entire turn with a single tap.
     */
    suspend fun pushUndoMarker(label: String): Boolean = false
}
