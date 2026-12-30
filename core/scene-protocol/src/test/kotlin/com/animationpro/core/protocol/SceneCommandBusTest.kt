package com.animationpro.core.protocol

import com.animationpro.core.model.ErrorCode
import com.animationpro.core.model.SceneSnapshot
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class SceneCommandBusTest {

    private class FakeBackend : SceneEngineBackend {
        var state: String = "init"
        val executedCommands = mutableListOf<String>()
        var failNextWith: ErrorCode? = null

        override fun execute(command: SceneCommand): CommandResult {
            executedCommands += command.commandId
            failNextWith?.let { code ->
                failNextWith = null
                return CommandResult.failure(command.commandId, command.tool, code, "Backend failed")
            }
            if (ToolCatalog[command.tool]?.isMutating == true) {
                state = "$state->${command.commandId}"
            }
            return CommandResult.success(command.commandId, command.tool, "OK")
        }

        override fun captureCheckpoint(): EngineCheckpoint = EngineCheckpoint(state)

        override fun restoreCheckpoint(checkpoint: EngineCheckpoint): Boolean {
            state = checkpoint.payload
            return true
        }

        override fun getSnapshot(maxObjects: Int, includeKeyframes: Boolean, includeMaterials: Boolean): SceneSnapshot =
            SceneSnapshot(objectCount = 1)
    }

    @Test
    fun invalidAndFailedCommandsNeverPushUndo() {
        val backend = FakeBackend()
        val bus = SceneCommandBus(backend)

        // Invalid command never touches backend
        val bad = bus.dispatchJson("""{"commandId":"c0","tool":"set_transform","arguments":{"objectId":"obj_1"}}""")
        assertThat(bad.ok).isFalse()
        assertThat(bad.code).isEqualTo(ErrorCode.INVALID_ARGUMENT)
        assertThat(backend.executedCommands).isEmpty()
        assertThat(bus.history.undoSize).isEqualTo(0)

        // Read-only, render, and save_or_export never push Undo
        assertThat(bus.dispatchJson("""{"commandId":"r1","tool":"get_scene_summary","arguments":{}}""").ok).isTrue()
        assertThat(bus.dispatchJson("""{"commandId":"r2","tool":"render_scene","arguments":{"outputType":"image_png"}}""").ok).isTrue()
        assertThat(bus.dispatchJson("""{"commandId":"r3","tool":"save_or_export","arguments":{"format":"apro","filename":"out.apro"}}""").ok).isTrue()
        assertThat(bus.history.undoSize).isEqualTo(0)

        // Backend failure never pushes Undo
        backend.failNextWith = ErrorCode.NOT_FOUND
        val failRes = bus.dispatchJson("""{"commandId":"f1","tool":"delete_object","arguments":{"objectId":"missing"}}""")
        assertThat(failRes.ok).isFalse()
        assertThat(failRes.code).isEqualTo(ErrorCode.NOT_FOUND)
        assertThat(bus.history.undoSize).isEqualTo(0)
        assertThat(backend.state).isEqualTo("init")
    }

    @Test
    fun mutatingCommandsCoalesceAndUndoBatchRestoresExactState() {
        val backend = FakeBackend()
        val bus = SceneCommandBus(backend)

        // Coalesced drag gesture
        assertThat(
            bus.dispatchJson(
                """{"commandId":"d1","tool":"set_transform","arguments":{"objectId":"obj_1","location":[1,0,0]}}""",
                coalesceKey = "drag:obj_1:loc",
            ).ok,
        ).isTrue()
        assertThat(
            bus.dispatchJson(
                """{"commandId":"d2","tool":"set_transform","arguments":{"objectId":"obj_1","location":[2,0,0]}}""",
                coalesceKey = "drag:obj_1:loc",
            ).ok,
        ).isTrue()
        assertThat(bus.history.undoSize).isEqualTo(1)
        assertThat(backend.state).isEqualTo("init->d1->d2")

        // Multi-tool AI batch
        val batchCmd1 = SceneCommand(
            commandId = "ai1", batchId = "turn_1", source = CommandSource.AI_AGENT,
            tool = "create_collection", arguments = buildJsonObject { put("name", "Props") },
        )
        val batchCmd2 = SceneCommand(
            commandId = "ai2", batchId = "turn_1", source = CommandSource.AI_AGENT,
            tool = "clear_scene", arguments = buildJsonObject { put("keepDefaults", true) },
        )
        assertThat(bus.dispatch(batchCmd1).ok).isTrue()
        assertThat(bus.dispatch(batchCmd2).ok).isTrue()
        assertThat(bus.history.undoSize).isEqualTo(3)
        assertThat(backend.state).isEqualTo("init->d1->d2->ai1->ai2")

        // Atomic batch rollback via undo_last (never pushes itself)
        val undoBatch = bus.dispatchJson("""{"commandId":"u1","tool":"undo_last","arguments":{"batchId":"turn_1"}}""")
        assertThat(undoBatch.ok).isTrue()
        assertThat(backend.state).isEqualTo("init->d1->d2")
        assertThat(bus.history.undoSize).isEqualTo(1)
        assertThat(bus.history.redoSize).isEqualTo(2)

        // Missing batch returns NOT_FOUND
        val missingBatch = bus.dispatchJson("""{"commandId":"u2","tool":"undo_last","arguments":{"batchId":"no_such_batch"}}""")
        assertThat(missingBatch.ok).isFalse()
        assertThat(missingBatch.code).isEqualTo(ErrorCode.NOT_FOUND)

        // Redo restores AI batch
        assertThat(bus.redo(2).ok).isTrue()
        assertThat(backend.state).isEqualTo("init->d1->d2->ai1->ai2")

        // Undo past drag restores initial state cleanly
        assertThat(bus.dispatchJson("""{"commandId":"u3","tool":"undo_last","arguments":{"steps":3}}""").ok).isTrue()
        assertThat(backend.state).isEqualTo("init")
        assertThat(bus.history.undoSize).isEqualTo(0)

        // Further undo returns NOT_FOUND
        val emptyUndo = bus.dispatchJson("""{"commandId":"u4","tool":"undo_last","arguments":{"steps":1}}""")
        assertThat(emptyUndo.ok).isFalse()
        assertThat(emptyUndo.code).isEqualTo(ErrorCode.NOT_FOUND)
    }
}
