package com.animationpro.engine

/**
 * Minimal M1 JNI loader stub matching native/jni/animpro_jni.cpp.
 * Full EGL surface management, snapshot Flow synchronization, and offline
 * path-tracer dispatch are implemented in milestone M4.
 */
class NativeEngine : AutoCloseable {
    private var handle: Long = nativeCreate()

    fun executeCommandJson(commandJson: String): String {
        check(handle != 0L) { "NativeEngine has been closed" }
        return nativeExecuteCommand(handle, commandJson)
    }

    fun getSnapshotJson(
        maxObjects: Int = 200,
        includeKeyframes: Boolean = false,
        includeMaterials: Boolean = false,
    ): String {
        check(handle != 0L) { "NativeEngine has been closed" }
        return nativeGetSnapshotJson(handle, maxObjects, includeKeyframes, includeMaterials)
    }

    fun setFrame(frame: Double): Boolean {
        check(handle != 0L) { "NativeEngine has been closed" }
        return nativeSetFrame(handle, frame) == 0
    }

    override fun close() {
        val current = handle
        if (current != 0L) {
            handle = 0L
            nativeDestroy(current)
        }
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeExecuteCommand(handle: Long, commandJson: String): String
    private external fun nativeGetSnapshotJson(
        handle: Long,
        maxObjects: Int,
        includeKeyframes: Boolean,
        includeMaterials: Boolean,
    ): String
    private external fun nativeSetFrame(handle: Long, frame: Double): Int

    companion object {
        init {
            System.loadLibrary("animpro_jni")
        }
    }
}
