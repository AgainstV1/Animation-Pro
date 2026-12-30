package com.animationpro.core.model

import kotlinx.serialization.Serializable

/**
 * Right-handed 3D vector in Animation Pro canonical space:
 * - `+Y` is up
 * - `1 unit = 1 meter`
 * - Cameras and directional/spot lights look down local `-Z`
 */
@Serializable
data class Vec3(
    val x: Double = 0.0,
    val y: Double = 0.0,
    val z: Double = 0.0,
) {
    /** Returns true iff all components are finite (neither NaN nor infinite). */
    fun isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
        val ONE = Vec3(1.0, 1.0, 1.0)
        val RIGHT = Vec3(1.0, 0.0, 0.0)
        val UP = Vec3(0.0, 1.0, 0.0)
        val FORWARD = Vec3(0.0, 0.0, -1.0)
    }
}

/**
 * Unit quaternion in glTF 2.0 `[x, y, z, w]` component order.
 * Interpolation uses shortest-arc slerp (`dot < 0` sign flip).
 */
@Serializable
data class Quat(
    val x: Double = 0.0,
    val y: Double = 0.0,
    val z: Double = 0.0,
    val w: Double = 1.0,
) {
    /** Returns true iff all components are finite (neither NaN nor infinite). */
    fun isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite() && w.isFinite()

    companion object {
        val IDENTITY = Quat(0.0, 0.0, 0.0, 1.0)
    }
}

/**
 * Local TRS transform in canonical right-handed `+Y`-up space (`-Z` forward).
 */
@Serializable
data class Transform(
    val location: Vec3 = Vec3.ZERO,
    val rotation: Quat = Quat.IDENTITY,
    val scale: Vec3 = Vec3.ONE,
) {
    /** Returns true iff location, rotation, and scale components are all finite. */
    fun isFinite(): Boolean = location.isFinite() && rotation.isFinite() && scale.isFinite()

    companion object {
        val IDENTITY = Transform()
    }
}
