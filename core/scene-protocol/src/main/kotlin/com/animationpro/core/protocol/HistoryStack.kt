package com.animationpro.core.protocol

/**
 * Opaque snapshot checkpoint captured before/after mutating commands.
 */
data class EngineCheckpoint(
    val payload: String,
)

/**
 * Single reversible mutation recorded in [HistoryStack].
 */
data class HistoryEntry(
    val commandId: String,
    val tool: String,
    val batchId: String? = null,
    val coalesceKey: String? = null,
    val beforeCheckpoint: EngineCheckpoint,
    val afterCheckpoint: EngineCheckpoint,
)

/**
 * Planned undo/redo transition computed without mutating [HistoryStack].
 */
data class HistoryPlan(
    val checkpoint: EngineCheckpoint,
    val stepCount: Int,
    val resultingUndoSize: Int,
    val resultingRedoSize: Int,
)

/**
 * Bounded Undo/Redo ring stack supporting:
 * - continuous drag coalescing via `coalesceKey` (keeps earliest `beforeCheckpoint`, latest `afterCheckpoint`)
 * - atomic multi-command AI turn rollback via `batchId`
 * - redo stack invalidation on any new recorded mutation
 */
class HistoryStack(
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    init {
        require(maxEntries >= 1) { "maxEntries must be >= 1, got $maxEntries" }
    }

    private val undoStack = ArrayDeque<HistoryEntry>()
    private val redoStack = ArrayDeque<HistoryEntry>()

    val undoSize: Int get() = undoStack.size
    val redoSize: Int get() = redoStack.size
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun undoEntries(): List<HistoryEntry> = undoStack.toList()
    fun redoEntries(): List<HistoryEntry> = redoStack.toList()

    /**
     * Records a successful mutating command. Clears the redo stack and coalesces
     * continuous drag updates sharing the same non-null [HistoryEntry.coalesceKey]
     * and [HistoryEntry.batchId].
     */
    fun record(entry: HistoryEntry) {
        redoStack.clear()

        val top = undoStack.lastOrNull()
        if (top != null &&
            entry.coalesceKey != null &&
            top.coalesceKey == entry.coalesceKey &&
            top.batchId == entry.batchId
        ) {
            undoStack[undoStack.lastIndex] = top.copy(
                commandId = entry.commandId,
                tool = entry.tool,
                afterCheckpoint = entry.afterCheckpoint,
            )
            return
        }

        undoStack.addLast(entry)
        while (undoStack.size > maxEntries) {
            undoStack.removeFirst()
        }
    }

    /**
     * Returns the checkpoint and step count that [undoSteps] would restore
     * without mutating either stack, or `null` if undo is empty or `steps <= 0`.
     */
    fun peekUndoSteps(steps: Int): HistoryPlan? {
        if (steps <= 0 || undoStack.isEmpty()) return null
        val count = minOf(steps, undoStack.size)
        val targetIndex = undoStack.size - count
        return HistoryPlan(
            checkpoint = undoStack[targetIndex].beforeCheckpoint,
            stepCount = count,
            resultingUndoSize = undoStack.size - count,
            resultingRedoSize = redoStack.size + count,
        )
    }

    /**
     * Undoes up to [steps] entries and returns the checkpoint to restore,
     * or `null` if the undo stack is empty or `steps <= 0`.
     */
    fun undoSteps(steps: Int): EngineCheckpoint? {
        if (steps <= 0 || undoStack.isEmpty()) return null
        var target: EngineCheckpoint? = null
        val count = minOf(steps, undoStack.size)
        repeat(count) {
            val entry = undoStack.removeLast()
            redoStack.addLast(entry)
            target = entry.beforeCheckpoint
        }
        return target
    }

    /**
     * Returns the checkpoint and step count that [undoBatch] would restore
     * without mutating either stack, or `null` if [batchId] is absent.
     */
    fun peekUndoBatch(batchId: String): HistoryPlan? {
        val oldestIndex = undoStack.indexOfFirst { it.batchId == batchId }
        if (oldestIndex < 0) return null
        return peekUndoSteps(undoStack.size - oldestIndex)
    }

    /**
     * Atomically rolls back the oldest entry matching [batchId] along with all
     * newer entries above it onto the redo stack (preserving forward redo order).
     * Returns that oldest entry's `beforeCheckpoint`, or `null` if [batchId] is absent.
     */
    fun undoBatch(batchId: String): EngineCheckpoint? {
        val oldestIndex = undoStack.indexOfFirst { it.batchId == batchId }
        if (oldestIndex < 0) return null
        val entriesToPop = undoStack.size - oldestIndex
        return undoSteps(entriesToPop)
    }

    /**
     * Returns the checkpoint and step count that [redoSteps] would restore
     * without mutating either stack, or `null` if redo is empty or `steps <= 0`.
     */
    fun peekRedoSteps(steps: Int): HistoryPlan? {
        if (steps <= 0 || redoStack.isEmpty()) return null
        val count = minOf(steps, redoStack.size)
        val targetIndex = redoStack.size - count
        return HistoryPlan(
            checkpoint = redoStack[targetIndex].afterCheckpoint,
            stepCount = count,
            resultingUndoSize = undoStack.size + count,
            resultingRedoSize = redoStack.size - count,
        )
    }

    /**
     * Redoes up to [steps] entries and returns the checkpoint to restore,
     * or `null` if the redo stack is empty or `steps <= 0`.
     */
    fun redoSteps(steps: Int): EngineCheckpoint? {
        if (steps <= 0 || redoStack.isEmpty()) return null
        var target: EngineCheckpoint? = null
        val count = minOf(steps, redoStack.size)
        repeat(count) {
            val entry = redoStack.removeLast()
            undoStack.addLast(entry)
            target = entry.afterCheckpoint
        }
        return target
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 100
    }
}
