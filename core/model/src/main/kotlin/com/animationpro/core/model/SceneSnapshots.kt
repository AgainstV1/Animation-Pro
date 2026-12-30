package com.animationpro.core.model

import kotlinx.serialization.Serializable

/**
 * Per-node or per-collection visibility/editability/renderability flags.
 */
@Serializable
data class NodeFlagsSnapshot(
    val visible: Boolean = true,
    val locked: Boolean = false,
    val renderable: Boolean = true,
    val wireframe: Boolean = false,
)

/**
 * Immutable summary of a modifier attached to a scene node.
 */
@Serializable
data class ModifierSnapshot(
    val id: String,
    val type: String,
    val viewportEnabled: Boolean = true,
    val renderEnabled: Boolean = true,
)

/**
 * Immutable summary of keyframes targeting a property on a scene node.
 */
@Serializable
data class KeyframeSummarySnapshot(
    val targetId: String,
    val property: String,
    val count: Int = 0,
    val minFrame: Double = 0.0,
    val maxFrame: Double = 0.0,
)

/**
 * Immutable summary of a Principled BSDF material.
 */
@Serializable
data class MaterialSummarySnapshot(
    val id: String,
    val name: String,
    val baseColor: List<Double> = listOf(0.8, 0.8, 0.8, 1.0),
    val metallic: Double = 0.0,
    val roughness: Double = 0.5,
)

/**
 * Immutable collection node snapshot matching native `Scene::buildSummaryJson`.
 */
@Serializable
data class CollectionSnapshot(
    val id: String,
    val name: String,
    val parentCollectionId: String? = null,
    val flags: NodeFlagsSnapshot = NodeFlagsSnapshot(),
)

/**
 * Immutable scene node snapshot synchronized from native engine state on mutation.
 */
@Serializable
data class SceneNodeSnapshot(
    val id: String,
    val name: String,
    val type: ObjectType = ObjectType.EMPTY,
    val collectionId: String = "col_scene",
    val parentId: String? = null,
    val location: List<Double> = listOf(0.0, 0.0, 0.0),
    val rotationDeg: List<Double> = listOf(0.0, 0.0, 0.0),
    val scale: List<Double> = listOf(1.0, 1.0, 1.0),
    val flags: NodeFlagsSnapshot = NodeFlagsSnapshot(),
    val effectiveFlags: NodeFlagsSnapshot = NodeFlagsSnapshot(),
    val meshDataId: String? = null,
    val modifiers: List<ModifierSnapshot> = emptyList(),
)

/**
 * Immutable whole-scene snapshot matching native `Scene::buildSummaryJson`.
 */
@Serializable
data class SceneSnapshot(
    val objectCount: Int = 0,
    val returnedObjectCount: Int = 0,
    val renderableCount: Int = 0,
    val collectionCount: Int = 1,
    val activeCameraId: String? = null,
    val activeObjectId: String? = null,
    val selectedIds: List<String> = emptyList(),
    val frame: Double = 0.0,
    val fps: Double = 24.0,
    val startFrame: Int = 0,
    val endFrame: Int = 240,
    val collections: List<CollectionSnapshot> = listOf(
        CollectionSnapshot(id = "col_scene", name = "Scene Collection"),
    ),
    val objects: List<SceneNodeSnapshot> = emptyList(),
    val keyframes: List<KeyframeSummarySnapshot> = emptyList(),
    val materials: List<MaterialSummarySnapshot> = emptyList(),
)

/**
 * High-frequency viewport telemetry payload emitted on its own isolated `StateFlow`
 * so orbit/playback metrics never recompose toolbars, outliner, or inspector panels.
 */
@Serializable
data class ViewportStats(
    val fps: Float = 0f,
    val frameTimeMs: Float = 0f,
    val triangleCount: Int = 0,
    val drawCallCount: Int = 0,
    val cameraDistance: Float = 6f,
    val orbitYawDeg: Float = 0f,
    val orbitPitchDeg: Float = -15f,
    val shadingMode: ShadingMode = ShadingMode.SOLID,
)
