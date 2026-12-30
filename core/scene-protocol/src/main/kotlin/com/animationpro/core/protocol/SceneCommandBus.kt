package com.animationpro.core.protocol

import com.animationpro.core.model.ErrorCode
import com.animationpro.core.model.SceneSnapshot
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * Single validated entry point for manual UI gestures, Undo/Redo, premade
 * animation templates, and BYOK AI agent tool calls.
 *
 * Guarantees:
 * - Strict validation BEFORE touching [backend]
 * - Failed commands never push onto [history]
 * - Read-only, render, I/O, and `undo_last`/`redo` never push onto [history]
 * - Mutating commands capture `beforeCheckpoint`, execute, and push onto
 *   [history] only when `result.ok == true`
 * - `coalesceKey` stays outside wire JSON so drag sliders coalesce cleanly
 *   without altering the C ABI or LLM schema contract
 */
class SceneCommandBus(
    private val backend: SceneEngineBackend,
    val history: HistoryStack = HistoryStack(),
) {
    private val lock = Any()

    fun dispatchJson(rawJson: String, coalesceKey: String? = null): CommandResult {
        val validation = CommandValidator.validateJson(rawJson)
        return when (validation) {
            is ValidationResult.Invalid -> validation.toCommandResult()
            is ValidationResult.Valid -> dispatchValidated(validation.command, coalesceKey)
        }
    }

    fun dispatch(command: SceneCommand, coalesceKey: String? = null): CommandResult {
        val validation = CommandValidator.validate(command)
        return when (validation) {
            is ValidationResult.Invalid -> validation.toCommandResult()
            is ValidationResult.Valid -> dispatchValidated(validation.command, coalesceKey)
        }
    }

    fun redo(steps: Int = 1, commandId: String = "redo"): CommandResult = synchronized(lock) {
        if (steps < 1 || steps > 50) {
            return CommandResult.failure(
                commandId = commandId,
                tool = "redo",
                code = ErrorCode.INVALID_ARGUMENT,
                message = "Redo steps must be in 1..50, got $steps",
            )
        }
        val plan = history.peekRedoSteps(steps)
            ?: return CommandResult.failure(
                commandId = commandId,
                tool = "redo",
                code = ErrorCode.NOT_FOUND,
                message = "Nothing to redo",
            )
        val restored = try {
            backend.restoreCheckpoint(plan.checkpoint)
        } catch (e: Exception) {
            return CommandResult.failure(
                commandId = commandId,
                tool = "redo",
                code = ErrorCode.IO_ERROR,
                message = "Failed to restore checkpoint during redo: ${e.message ?: e::class.simpleName}",
            )
        }
        if (!restored) {
            return CommandResult.failure(
                commandId = commandId,
                tool = "redo",
                code = ErrorCode.IO_ERROR,
                message = "Failed to restore checkpoint during redo",
            )
        }
        history.redoSteps(plan.stepCount)
        CommandResult.success(
            commandId = commandId,
            tool = "redo",
            message = "Redid ${plan.stepCount} step(s)",
            data = buildJsonObject {
                put("steps", plan.stepCount)
                put("undoSize", history.undoSize)
                put("redoSize", history.redoSize)
            },
        )
    }

    fun getSnapshot(
        maxObjects: Int = 200,
        includeKeyframes: Boolean = false,
        includeMaterials: Boolean = false,
    ): SceneSnapshot = synchronized(lock) {
        backend.getSnapshot(maxObjects, includeKeyframes, includeMaterials)
    }

    fun clearHistory() = synchronized(lock) {
        history.clear()
    }

    private fun dispatchValidated(command: SceneCommand, coalesceKey: String?): CommandResult =
        synchronized(lock) {
            val schema = ToolCatalog[command.tool]
                ?: return CommandResult.failure(
                    command.commandId, command.tool, ErrorCode.UNSUPPORTED_TOOL,
                    "Unknown tool '${command.tool}'",
                )

            if (command.tool == "undo_last") {
                return handleUndoLast(command)
            }

            if (!schema.isMutating) {
                return backend.execute(command)
            }

            val before = backend.captureCheckpoint()
            val result = backend.execute(command)
            if (result.ok) {
                val after = backend.captureCheckpoint()
                history.record(
                    HistoryEntry(
                        commandId = command.commandId,
                        tool = command.tool,
                        batchId = command.batchId,
                        coalesceKey = coalesceKey,
                        beforeCheckpoint = before,
                        afterCheckpoint = after,
                    ),
                )
            }
            result
        }

    private fun handleUndoLast(command: SceneCommand): CommandResult {
        val batchId = (command.arguments["batchId"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content

        if (batchId != null) {
            val plan = history.peekUndoBatch(batchId)
                ?: return CommandResult.failure(
                    command.commandId, command.tool, ErrorCode.NOT_FOUND,
                    "No history entries found for batchId '$batchId'",
                )
            val restored = try {
                backend.restoreCheckpoint(plan.checkpoint)
            } catch (e: Exception) {
                return CommandResult.failure(
                    command.commandId, command.tool, ErrorCode.IO_ERROR,
                    "Failed to restore checkpoint during undo_last: ${e.message ?: e::class.simpleName}",
                )
            }
            if (!restored) {
                return CommandResult.failure(
                    command.commandId, command.tool, ErrorCode.IO_ERROR,
                    "Failed to restore checkpoint during undo_last",
                )
            }
            history.undoBatch(batchId)
            return CommandResult.success(
                command.commandId, command.tool,
                "Rolled back batch '$batchId'",
                buildJsonObject {
                    put("batchId", batchId)
                    put("undoSize", history.undoSize)
                    put("redoSize", history.redoSize)
                },
            )
        } else {
            val steps = (command.arguments["steps"] as? JsonPrimitive)?.intOrNull ?: 1
            val plan = history.peekUndoSteps(steps)
                ?: return CommandResult.failure(
                    command.commandId, command.tool, ErrorCode.NOT_FOUND,
                    "Nothing to undo",
                )
            val restored = try {
                backend.restoreCheckpoint(plan.checkpoint)
            } catch (e: Exception) {
                return CommandResult.failure(
                    command.commandId, command.tool, ErrorCode.IO_ERROR,
                    "Failed to restore checkpoint during undo_last: ${e.message ?: e::class.simpleName}",
                )
            }
            if (!restored) {
                return CommandResult.failure(
                    command.commandId, command.tool, ErrorCode.IO_ERROR,
                    "Failed to restore checkpoint during undo_last",
                )
            }
            history.undoSteps(plan.stepCount)
            return CommandResult.success(
                command.commandId, command.tool,
                "Undid up to $steps step(s)",
                buildJsonObject {
                    put("steps", plan.stepCount)
                    put("undoSize", history.undoSize)
                    put("redoSize", history.redoSize)
                },
            )
        }
    }
}
