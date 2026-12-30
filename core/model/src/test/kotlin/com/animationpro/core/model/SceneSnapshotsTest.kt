package com.animationpro.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test

class SceneSnapshotsTest {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }

    @Test
    fun sceneSnapshotDefaultsAndRoundTrip() {
        val defaultSnap = SceneSnapshot()
        assertThat(defaultSnap.fps).isEqualTo(24.0)
        assertThat(defaultSnap.startFrame).isEqualTo(0)
        assertThat(defaultSnap.endFrame).isEqualTo(240)
        assertThat(defaultSnap.collections).hasSize(1)
        assertThat(defaultSnap.collections.first().id).isEqualTo("col_scene")

        val snap = SceneSnapshot(
            objectCount = 1,
            returnedObjectCount = 1,
            renderableCount = 1,
            collectionCount = 1,
            activeCameraId = "obj_0001",
            activeObjectId = "obj_0001",
            selectedIds = listOf("obj_0001"),
            frame = 12.5,
            fps = 30.0,
            startFrame = 0,
            endFrame = 120,
            objects = listOf(
                SceneNodeSnapshot(
                    id = "obj_0001",
                    name = "Camera",
                    type = ObjectType.CAMERA,
                    location = listOf(0.0, 2.0, 6.0),
                    rotationDeg = listOf(-15.0, 0.0, 0.0),
                    modifiers = listOf(ModifierSnapshot(id = "mod_1", type = "subsurf")),
                ),
            ),
            keyframes = listOf(KeyframeSummarySnapshot("obj_0001", "location", count = 3, minFrame = 0.0, maxFrame = 60.0)),
            materials = listOf(MaterialSummarySnapshot("mat_1", "Default", metallic = 0.2, roughness = 0.4)),
        )
        val decoded = json.decodeFromString<SceneSnapshot>(json.encodeToString(snap))
        assertThat(decoded).isEqualTo(snap)
    }

    @Test
    fun viewportStatsRoundTrip() {
        val stats = ViewportStats(
            fps = 59.8f,
            frameTimeMs = 16.7f,
            triangleCount = 14200,
            drawCallCount = 24,
            cameraDistance = 8.5f,
            orbitYawDeg = 42f,
            orbitPitchDeg = -22f,
            shadingMode = ShadingMode.MATERIAL_PREVIEW,
        )
        val decoded = json.decodeFromString<ViewportStats>(json.encodeToString(stats))
        assertThat(decoded).isEqualTo(stats)
    }
}
