package com.animationpro.core.protocol

import com.animationpro.core.model.SceneSnapshot

/**
 * Abstraction over the live authoritative scene engine (implemented by JNI
 * `NativeEngine` on Android, or deterministic fakes in pure-JVM tests).
 */
interface SceneEngineBackend {
    fun execute(command: SceneCommand): CommandResult
    fun captureCheckpoint(): EngineCheckpoint
    fun restoreCheckpoint(checkpoint: EngineCheckpoint): Boolean
    fun getSnapshot(
        maxObjects: Int = 200,
        includeKeyframes: Boolean = false,
        includeMaterials: Boolean = false,
    ): SceneSnapshot
}
