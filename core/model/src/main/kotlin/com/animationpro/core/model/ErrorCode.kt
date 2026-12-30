package com.animationpro.core.model

import kotlinx.serialization.Serializable

/**
 * Canonical 15-value command result status code contract shared across
 * Kotlin, C++20 C ABI/JNI, `animpro_cli`, and `AGENTS.md`.
 *
 * Note: `NO_ACTIVE_CAMERA` is intentionally NOT an ErrorCode; it is reported
 * as a warning string inside `CommandResult.warnings`.
 */
@Serializable
enum class ErrorCode {
    OK,
    INVALID_ARGUMENT,
    NOT_FOUND,
    DUPLICATE_ID,
    PARENT_CYCLE,
    SHADER_CYCLE,
    CONSTRAINT_CYCLE,
    TOPOLOGY_MISMATCH,
    POLY_BUDGET_EXCEEDED,
    CSG_NON_MANIFOLD,
    UNSUPPORTED_TOOL,
    CANCELLED,
    OUT_OF_MEMORY,
    IO_ERROR,
    RENDER_ERROR;

    /** True only when the command completed with [OK]. */
    val isSuccess: Boolean
        get() = this == OK
}
