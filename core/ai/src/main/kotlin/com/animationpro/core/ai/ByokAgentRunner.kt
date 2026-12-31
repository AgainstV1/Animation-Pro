package com.animationpro.core.ai

import com.animationpro.core.model.McpContentBlock
import com.animationpro.core.model.McpToolCallResult
import com.animationpro.core.model.McpToolDefinition
import com.animationpro.core.model.McpToolTransport
import com.animationpro.core.model.PythonExecMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

/**
 * SSOT BYOK AI Agent loop.
 *
 * Fetches tool schemas directly from the in-app MCP server ([McpToolTransport], `POST /mcp`),
 * prepends the Blender 5.3.1 system prompt, streams [AgentStreamEvent]s, enforces `maxSteps`,
 * supports coroutine cancellation, gates `python_exec` behind an approval callback when needed,
 * pushes a turn-level Undo marker before mutations, and redacts all secrets from errors.
 */
class ByokAgentRunner(
    private val adapter: LlmProviderAdapter,
    private val mcpTransport: McpToolTransport,
    private val redactor: SecretRedactor = SecretRedactor(),
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun runTurn(
        config: LlmProviderConfig,
        history: List<AgentMessage>,
        userPrompt: String,
        maxSteps: Int = DEFAULT_MAX_STEPS,
        pythonExecMode: PythonExecMode = PythonExecMode.ENABLED_WITH_AUDIT,
        includeAllBpy: Boolean = false,
        onApprovalRequired: (suspend (AgentToolCall) -> ApprovalDecision)? = null,
    ): Flow<AgentStreamEvent> = flow {
        val clampedMaxSteps = maxSteps.coerceIn(MIN_MAX_STEPS, MAX_MAX_STEPS)
        if (config.apiKey.isNotBlank()) {
            redactor.registerSecret(config.apiKey)
        }

        val tools: List<McpToolDefinition> = try {
            mcpTransport.listTools(includeAllBpy = includeAllBpy, limit = 100)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            emit(
                AgentStreamEvent.Error(
                    message = "Failed to load MCP tools: ${redactor.redact(e.message.orEmpty())}",
                    recoverable = false,
                ),
            )
            emit(AgentStreamEvent.Done(stepsUsed = 0, finalText = "", cancelled = false))
            return@flow
        }

        // Push a single turn-level Undo marker so the user can roll back the whole AI turn.
        runCatching { mcpTransport.pushUndoMarker("AI Turn") }

        val messages = mutableListOf<AgentMessage>()
        if (history.none { it.role == AgentRole.SYSTEM }) {
            messages.add(AgentMessage(role = AgentRole.SYSTEM, text = BLENDER_53_SYSTEM_PROMPT))
        }
        messages.addAll(history)
        messages.add(AgentMessage(role = AgentRole.USER, text = userPrompt))

        var stepsUsed = 0
        var finalAssistantText = ""

        try {
            while (stepsUsed < clampedMaxSteps) {
                stepsUsed += 1
                val turnResult = adapter.streamTurn(
                    config = config,
                    messages = messages,
                    tools = tools,
                    onTextDelta = { delta ->
                        emit(AgentStreamEvent.TextDelta(redactor.redact(delta)))
                    },
                )

                val safeText = redactor.redact(turnResult.text)
                if (safeText.isNotEmpty()) {
                    finalAssistantText = safeText
                }

                messages.add(
                    AgentMessage(
                        role = AgentRole.ASSISTANT,
                        text = turnResult.text,
                        toolCalls = turnResult.toolCalls,
                    ),
                )

                if (turnResult.toolCalls.isEmpty()) {
                    emit(AgentStreamEvent.Done(stepsUsed = stepsUsed, finalText = finalAssistantText))
                    return@flow
                }

                for (call in turnResult.toolCalls) {
                    var effectiveArgs: JsonObject = parseArgsJson(call.argumentsJson)

                    // Security gate for python_exec
                    if (call.name == PYTHON_EXEC_TOOL_NAME) {
                        when (pythonExecMode) {
                            PythonExecMode.DISABLED -> {
                                val denied = McpToolCallResult(
                                    content = listOf(McpContentBlock.Text("python_exec is disabled in MCP security settings.")),
                                    isError = true,
                                )
                                emit(AgentStreamEvent.ToolCallStart(stepsUsed, call))
                                emit(AgentStreamEvent.ToolCallResult(stepsUsed, call, denied, 0L))
                                messages.add(
                                    AgentMessage(
                                        role = AgentRole.TOOL,
                                        text = denied.toSummaryText(),
                                        toolCallId = call.id,
                                        toolName = call.name,
                                    ),
                                )
                                continue
                            }

                            PythonExecMode.CONFIRM -> {
                                emit(AgentStreamEvent.ApprovalRequired(stepsUsed, call))
                                val decision = onApprovalRequired?.invoke(call)
                                    ?: ApprovalDecision.Deny("No approval handler configured")
                                when (decision) {
                                    ApprovalDecision.Approve -> Unit
                                    is ApprovalDecision.Edit -> {
                                        effectiveArgs = decision.updatedArguments
                                    }

                                    is ApprovalDecision.Deny -> {
                                        val denied = McpToolCallResult(
                                            content = listOf(McpContentBlock.Text(decision.reason)),
                                            isError = true,
                                        )
                                        emit(AgentStreamEvent.ToolCallResult(stepsUsed, call, denied, 0L))
                                        messages.add(
                                            AgentMessage(
                                                role = AgentRole.TOOL,
                                                text = denied.toSummaryText(),
                                                toolCallId = call.id,
                                                toolName = call.name,
                                            ),
                                        )
                                        continue
                                    }
                                }
                            }

                            PythonExecMode.ENABLED_WITH_AUDIT -> Unit
                        }
                    }

                    emit(AgentStreamEvent.ToolCallStart(stepsUsed, call))
                    val startedAt = clockMs()
                    val toolResult = try {
                        mcpTransport.callTool(call.name, effectiveArgs)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        McpToolCallResult(
                            content = listOf(
                                McpContentBlock.Text(
                                    "Tool error: ${redactor.redact(e.message ?: e.javaClass.simpleName)}",
                                ),
                            ),
                            isError = true,
                        )
                    }
                    val elapsedMs = (clockMs() - startedAt).coerceAtLeast(0L)
                    val safeSummary = redactor.redact(toolResult.toSummaryText())
                    val firstImg = toolResult.firstImage()

                    emit(AgentStreamEvent.ToolCallResult(stepsUsed, call, toolResult, elapsedMs))
                    messages.add(
                        AgentMessage(
                            role = AgentRole.TOOL,
                            text = safeSummary,
                            toolCallId = call.id,
                            toolName = call.name,
                            imageBase64 = firstImg?.data,
                            imageMimeType = firstImg?.mimeType,
                        ),
                    )
                }
            }

            emit(
                AgentStreamEvent.Error(
                    message = "Reached maxSteps limit ($clampedMaxSteps). Stopping turn safely.",
                    recoverable = true,
                ),
            )
            emit(AgentStreamEvent.Done(stepsUsed = stepsUsed, finalText = finalAssistantText))
        } catch (_: CancellationException) {
            emit(
                AgentStreamEvent.Done(
                    stepsUsed = stepsUsed,
                    finalText = finalAssistantText,
                    cancelled = true,
                ),
            )
        } catch (e: Exception) {
            emit(
                AgentStreamEvent.Error(
                    message = redactor.redact(e.message ?: e.javaClass.simpleName),
                    recoverable = false,
                ),
            )
            emit(AgentStreamEvent.Done(stepsUsed = stepsUsed, finalText = finalAssistantText))
        }
    }

    private fun parseArgsJson(raw: String): JsonObject {
        if (raw.isBlank()) return buildJsonObject {}
        return runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse { buildJsonObject {} }
    }

    companion object {
        const val DEFAULT_MAX_STEPS = 15
        const val MIN_MAX_STEPS = 1
        const val MAX_MAX_STEPS = 40
        const val PYTHON_EXEC_TOOL_NAME = "python_exec"

        val BLENDER_53_SYSTEM_PROMPT: String = """
            You are the built-in Animation Pro AI assistant controlling a real Blender 5.3.1 engine on Android via MCP tools.
            Follow these Blender 5.3.1 rules strictly:
            - Use `BLENDER_EEVEE` (never `BLENDER_EEVEE_NEXT`) for real-time renders.
            - For H.264 MP4 video export, prefer `render_animation_mp4`; if scripting, set `image_settings.media_type = 'VIDEO'` before `file_format = 'FFMPEG'`, `ffmpeg.format = 'MPEG4'`, `ffmpeg.codec = 'H264'`.
            - Do not set deprecated `Material.use_nodes` or `World.use_nodes`; node trees exist by default.
            - Layered Actions use `bpy_extras.anim_utils.action_get_channelbag_for_slot()` rather than `action.fcurves`.
            - Use meters for distances and radians/degrees as specified in each tool schema.
            - Call `viewport_screenshot` to visually inspect framing and lighting before starting a full `render_animation_mp4` job.
        """.trimIndent()
    }
}
