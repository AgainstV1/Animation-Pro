package com.animationpro.core.protocol

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HistoryStackTest {

    @Test
    fun boundedRingDropsOldestEntries() {
        val stack = HistoryStack(maxEntries = 3)
        repeat(5) { i ->
            stack.record(
                HistoryEntry(
                    commandId = "c$i",
                    tool = "set_transform",
                    beforeCheckpoint = EngineCheckpoint("s$i"),
                    afterCheckpoint = EngineCheckpoint("s${i + 1}"),
                ),
            )
        }
        assertThat(stack.undoSize).isEqualTo(3)
        assertThat(stack.undoEntries().map { it.commandId }).containsExactly("c2", "c3", "c4").inOrder()
    }

    @Test
    fun continuousDragCoalescingKeepsEarliestBeforeAndLatestAfter() {
        val stack = HistoryStack()
        stack.record(HistoryEntry("c1", "set_transform", coalesceKey = "drag_obj1", beforeCheckpoint = EngineCheckpoint("s0"), afterCheckpoint = EngineCheckpoint("s1")))
        stack.record(HistoryEntry("c2", "set_transform", coalesceKey = "drag_obj1", beforeCheckpoint = EngineCheckpoint("s1"), afterCheckpoint = EngineCheckpoint("s2")))
        stack.record(HistoryEntry("c3", "set_transform", coalesceKey = "drag_obj1", beforeCheckpoint = EngineCheckpoint("s2"), afterCheckpoint = EngineCheckpoint("s3")))
        // Different key starts a new entry
        stack.record(HistoryEntry("c4", "set_transform", coalesceKey = "drag_obj2", beforeCheckpoint = EngineCheckpoint("s3"), afterCheckpoint = EngineCheckpoint("s4")))

        assertThat(stack.undoSize).isEqualTo(2)
        val first = stack.undoEntries().first()
        assertThat(first.commandId).isEqualTo("c3")
        assertThat(first.beforeCheckpoint).isEqualTo(EngineCheckpoint("s0"))
        assertThat(first.afterCheckpoint).isEqualTo(EngineCheckpoint("s3"))
    }

    @Test
    fun undoBatchRollsBackAtomicallyAndSupportsRedo() {
        val stack = HistoryStack()
        stack.record(HistoryEntry("c1", "create_collection", batchId = "manual_1", beforeCheckpoint = EngineCheckpoint("s0"), afterCheckpoint = EngineCheckpoint("s1")))
        stack.record(HistoryEntry("c2", "add_primitive", batchId = "turn_ai", beforeCheckpoint = EngineCheckpoint("s1"), afterCheckpoint = EngineCheckpoint("s2")))
        stack.record(HistoryEntry("c3", "set_transform", batchId = "turn_ai", beforeCheckpoint = EngineCheckpoint("s2"), afterCheckpoint = EngineCheckpoint("s3")))
        stack.record(HistoryEntry("c4", "set_object_flags", batchId = "turn_ai", beforeCheckpoint = EngineCheckpoint("s3"), afterCheckpoint = EngineCheckpoint("s4")))

        assertThat(stack.undoBatch("missing_batch")).isNull()
        assertThat(stack.undoSize).isEqualTo(4)

        val restored = stack.undoBatch("turn_ai")
        assertThat(restored).isEqualTo(EngineCheckpoint("s1"))
        assertThat(stack.undoSize).isEqualTo(1)
        assertThat(stack.redoSize).isEqualTo(3)

        val redone = stack.redoSteps(3)
        assertThat(redone).isEqualTo(EngineCheckpoint("s4"))
        assertThat(stack.undoSize).isEqualTo(4)
        assertThat(stack.redoSize).isEqualTo(0)

        // New mutation clears redo stack
        assertThat(stack.undoSteps(1)).isEqualTo(EngineCheckpoint("s3"))
        assertThat(stack.redoSize).isEqualTo(1)
        stack.record(HistoryEntry("c5", "set_transform", beforeCheckpoint = EngineCheckpoint("s3"), afterCheckpoint = EngineCheckpoint("s5")))
        assertThat(stack.redoSize).isEqualTo(0)

        stack.clear()
        assertThat(stack.canUndo).isFalse()
        assertThat(stack.canRedo).isFalse()
    }
}
