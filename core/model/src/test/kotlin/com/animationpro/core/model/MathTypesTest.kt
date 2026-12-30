package com.animationpro.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test

class MathTypesTest {
    private val json = Json { encodeDefaults = true }

    @Test
    fun defaultsFollowRightHandedYUpMinusZForward() {
        assertThat(Vec3.ZERO).isEqualTo(Vec3(0.0, 0.0, 0.0))
        assertThat(Vec3.ONE).isEqualTo(Vec3(1.0, 1.0, 1.0))
        assertThat(Vec3.RIGHT).isEqualTo(Vec3(1.0, 0.0, 0.0))
        assertThat(Vec3.UP).isEqualTo(Vec3(0.0, 1.0, 0.0))
        assertThat(Vec3.FORWARD).isEqualTo(Vec3(0.0, 0.0, -1.0))
        assertThat(Quat.IDENTITY).isEqualTo(Quat(0.0, 0.0, 0.0, 1.0))
        assertThat(Transform.IDENTITY).isEqualTo(
            Transform(Vec3.ZERO, Quat.IDENTITY, Vec3.ONE),
        )
    }

    @Test
    fun isFiniteDetectsNonFiniteValues() {
        assertThat(Vec3(1.0, -2.5, 3.0).isFinite()).isTrue()
        assertThat(Vec3(Double.NaN, 0.0, 0.0).isFinite()).isFalse()
        assertThat(Vec3(0.0, Double.POSITIVE_INFINITY, 0.0).isFinite()).isFalse()
        assertThat(Vec3(0.0, 0.0, Double.NEGATIVE_INFINITY).isFinite()).isFalse()

        assertThat(Quat.IDENTITY.isFinite()).isTrue()
        assertThat(Quat(0.0, 0.0, Double.NaN, 1.0).isFinite()).isFalse()
        assertThat(Quat(0.0, 0.0, 0.0, Double.POSITIVE_INFINITY).isFinite()).isFalse()

        assertThat(Transform.IDENTITY.isFinite()).isTrue()
        assertThat(Transform(location = Vec3(Double.NaN, 0.0, 0.0)).isFinite()).isFalse()
        assertThat(Transform(rotation = Quat(Double.NEGATIVE_INFINITY, 0.0, 0.0, 1.0)).isFinite()).isFalse()
        assertThat(Transform(scale = Vec3(1.0, 1.0, Double.POSITIVE_INFINITY)).isFinite()).isFalse()
    }

    @Test
    fun jsonRoundTripPreservesValues() {
        val t = Transform(
            location = Vec3(1.5, 2.0, -3.25),
            rotation = Quat(0.0, 0.70710678, 0.0, 0.70710678),
            scale = Vec3(2.0, 0.5, 1.25),
        )
        val encoded = json.encodeToString(t)
        val decoded = json.decodeFromString<Transform>(encoded)
        assertThat(decoded).isEqualTo(t)
    }
}
