package com.animationpro.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Scene node object categories matching native C++20 `animpro::scene::ObjectType`.
 */
@Serializable
enum class ObjectType {
    @SerialName("mesh")
    MESH,

    @SerialName("curve")
    CURVE,

    @SerialName("light")
    LIGHT,

    @SerialName("camera")
    CAMERA,

    @SerialName("armature")
    ARMATURE,

    @SerialName("empty")
    EMPTY,

    @SerialName("particle")
    PARTICLE,
}

/**
 * Real-time viewport shading display modes.
 */
@Serializable
enum class ShadingMode {
    @SerialName("wireframe")
    WIREFRAME,

    @SerialName("solid")
    SOLID,

    @SerialName("material_preview")
    MATERIAL_PREVIEW,

    @SerialName("rendered")
    RENDERED,
}

/**
 * Viewport authoring interaction modes.
 */
@Serializable
enum class InteractionMode {
    @SerialName("object")
    OBJECT,

    @SerialName("edit")
    EDIT,

    @SerialName("sculpt")
    SCULPT,

    @SerialName("pose")
    POSE,
}

/**
 * Active studio viewport tool identifiers.
 */
@Serializable
enum class ToolId {
    @SerialName("select")
    SELECT,

    @SerialName("move")
    MOVE,

    @SerialName("rotate")
    ROTATE,

    @SerialName("scale")
    SCALE,

    @SerialName("cursor")
    CURSOR,

    @SerialName("extrude")
    EXTRUDE,

    @SerialName("inset")
    INSET,

    @SerialName("bevel")
    BEVEL,

    @SerialName("loop_cut")
    LOOP_CUT,

    @SerialName("knife")
    KNIFE,

    @SerialName("sculpt_brush")
    SCULPT_BRUSH,

    @SerialName("add_primitive")
    ADD_PRIMITIVE,
}
