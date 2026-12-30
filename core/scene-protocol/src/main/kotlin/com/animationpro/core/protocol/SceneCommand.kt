package com.animationpro.core.protocol

import com.animationpro.core.model.ErrorCode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Origin of a [SceneCommand] envelope dispatched through [SceneCommandBus].
 */
@Serializable
enum class CommandSource {
    @SerialName("manual")
    MANUAL,

    @SerialName("ai_agent")
    AI_AGENT,

    @SerialName("template")
    TEMPLATE,

    @SerialName("undo_redo")
    UNDO_REDO,
}

/**
 * Canonical declarative command envelope shared across Kotlin, C++20 C ABI/JNI,
 * `animpro_cli`, premade templates, and BYOK AI agents.
 */
@Serializable
data class SceneCommand(
    val commandId: String,
    val batchId: String? = null,
    val source: CommandSource = CommandSource.MANUAL,
    val tool: String,
    val arguments: JsonObject = JsonObject(emptyMap()),
)

/**
 * Standardized response envelope returned for every executed or rejected command.
 */
@Serializable
data class CommandResult(
    val commandId: String,
    val ok: Boolean,
    val tool: String,
    val code: ErrorCode,
    val message: String,
    val data: JsonObject = JsonObject(emptyMap()),
    val warnings: List<String> = emptyList(),
) {
    companion object {
        fun success(
            commandId: String,
            tool: String,
            message: String = "OK",
            data: JsonObject = JsonObject(emptyMap()),
            warnings: List<String> = emptyList(),
        ): CommandResult = CommandResult(
            commandId = commandId,
            ok = true,
            tool = tool,
            code = ErrorCode.OK,
            message = message,
            data = data,
            warnings = warnings,
        )

        fun failure(
            commandId: String,
            tool: String,
            code: ErrorCode,
            message: String,
            data: JsonObject = JsonObject(emptyMap()),
            warnings: List<String> = emptyList(),
        ): CommandResult = CommandResult(
            commandId = commandId,
            ok = false,
            tool = tool,
            code = if (code == ErrorCode.OK) ErrorCode.INVALID_ARGUMENT else code,
            message = message,
            data = data,
            warnings = warnings,
        )
    }
}
