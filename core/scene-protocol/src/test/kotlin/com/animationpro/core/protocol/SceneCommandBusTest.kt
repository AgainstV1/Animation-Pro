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
        var restoreShouldSucceed: Boolean = true
        var restoreException: RuntimeException? = null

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
            restoreException?.let { throw it }
            if (!restoreShouldSucceed) return false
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

    @Test
    fun restoreCheckpointFailureAndThrowLeaveHistoryIntact() {
        val backend = FakeBackend()
        val bus = SceneCommandBus(backend)

        // Build 3 mutations: s1 (no batch), s2 & s3 (batch "bt1")
        assertThat(
            bus.dispatch(
                SceneCommand("s1", tool = "create_collection", arguments = buildJsonObject { put("name", "C1") }),
            ).ok,
        ).isTrue()
        assertThat(
            bus.dispatch(
                SceneCommand("s2", batchId = "bt1", tool = "create_collection", arguments = buildJsonObject { put("name", "C2") }),
            ).ok,
        ).isTrue()
        assertThat(
            bus.dispatch(
                SceneCommand("s3", batchId = "bt1", tool = "create_collection", arguments = buildJsonObject { put("name", "C3") }),
            ).ok,
        ).isTrue()
        assertThat(bus.history.undoSize).isEqualTo(3)
        assertThat(bus.history.redoSize).isEqualTo(0)

        // 1. undo_last(steps) restore returns false -> stack untouched
        backend.restoreShouldSucceed = false
        val undoFail = bus.dispatchJson("""{"commandId":"uf1","tool":"undo_last","arguments":{"steps":1}}""")
        assertThat(undoFail.ok).isFalse()
        assertThat(undoFail.code).isEqualTo(ErrorCode.IO_ERROR)
        assertThat(backend.state).isEqualTo("init->s1->s2->s3")
        assertThat(bus.history.undoSize).isEqualTo(3)
        assertThat(bus.history.redoSize).isEqualTo(0)

        // 2. undo_last(batchId) restore returns false -> stack untouched
        val batchFail = bus.dispatchJson("""{"commandId":"ubf1","tool":"undo_last","arguments":{"batchId":"bt1"}}""")
        assertThat(batchFail.ok).isFalse()
        assertThat(batchFail.code).isEqualTo(ErrorCode.IO_ERROR)
        assertThat(backend.state).isEqualTo("init->s1->s2->s3")
        assertThat(bus.history.undoSize).isEqualTo(3)
        assertThat(bus.history.redoSize).isEqualTo(0)

        // 3. undo_last(steps) restore throws -> caught as IO_ERROR, stack untouched
        backend.restoreShouldSucceed = true
        backend.restoreException = RuntimeException("restore boom")
        val undoThrow = bus.dispatchJson("""{"commandId":"ut1","tool":"undo_last","arguments":{"steps":1}}""")
        assertThat(undoThrow.ok).isFalse()
        assertThat(undoThrow.code).isEqualTo(ErrorCode.IO_ERROR)
        assertThat(backend.state).isEqualTo("init->s1->s2->s3")
        assertThat(bus.history.undoSize).isEqualTo(3)
        assertThat(bus.history.redoSize).isEqualTo(0)

        // 4. undo_last(batchId) restore throws -> caught as IO_ERROR, stack untouched
        val batchThrow = bus.dispatchJson("""{"commandId":"ubt1","tool":"undo_last","arguments":{"batchId":"bt1"}}""")
        assertThat(batchThrow.ok).isFalse()
        assertThat(batchThrow.code).isEqualTo(ErrorCode.IO_ERROR)
        assertThat(backend.state).isEqualTo("init->s1->s2->s3")
        assertThat(bus.history.undoSize).isEqualTo(3)
        assertThat(bus.history.redoSize).isEqualTo(0)

        // Recover and actually undo 1 step so redo stack has 1 item
        backend.restoreException = null
        assertThat(bus.dispatchJson("""{"commandId":"u_ok","tool":"undo_last","arguments":{"steps":1}}""").ok).isTrue()
        assertThat(backend.state).isEqualTo("init->s1->s2")
        assertThat(bus.history.undoSize).isEqualTo(2)
        assertThat(bus.history.redoSize).isEqualTo(1)

        // 5. redo restore returns false -> stack untouched
        backend.restoreShouldSucceed = false
        val redoFail = bus.redo(1, "rf1")
        assertThat(redoFail.ok).isFalse()
        assertThat(redoFail.code).isEqualTo(ErrorCode.IO_ERROR)
        assertThat(backend.state).isEqualTo("init->s1->s2")
        assertThat(bus.history.undoSize).isEqualTo(2)
        assertThat(bus.history.redoSize).isEqualTo(1)

        // 6. redo restore throws -> caught as IO_ERROR, stack untouched
        backend.restoreShouldSucceed = true
        backend.restoreException = RuntimeException("redo boom")
        val redoThrow = bus.redo(1, "rt1")
        assertThat(redoThrow.ok).isFalse()
        assertThat(redoThrow.code).isEqualTo(ErrorCode.IO_ERROR)
        assertThat(backend.state).isEqualTo("init->s1->s2")
        assertThat(bus.history.undoSize).isEqualTo(2)
        assertThat(bus.history.redoSize).isEqualTo(1)

        // Recover and verify subsequent redo & batch undo work cleanly
        backend.restoreException = null
        val redoOk = bus.redo(5, "r_ok")
        assertThat(redoOk.ok).isTrue()
        assertThat(redoOk.message).contains("1 step(s)")
        assertThat(backend.state).isEqualTo("init->s1->s2->s3")
        assertThat(bus.dispatchJson("""{"commandId":"ub_ok","tool":"undo_last","arguments":{"batchId":"bt1"}}""").ok).isTrue()
        assertThat(backend.state).isEqualTo("init->s1")
        assertThat(bus.history.undoSize).isEqualTo(1)
        assertThat(bus.history.redoSize).isEqualTo(2)
    }
}
