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

/**
 * 7 Adobe-style landscape tablet studio workspace modes.
 * Wire names match `tools_ui_bridge.py` `VALID_WORKSPACES`.
 */
@Serializable
enum class WorkspaceTab(
    val wireName: String,
    val displayName: String,
) {
    @SerialName("layout")
    LAYOUT("layout", "Layout"),

    @SerialName("modeling")
    MODELING("modeling", "Modeling"),

    @SerialName("sculpting")
    SCULPTING("sculpting", "Sculpting"),

    @SerialName("shading")
    SHADING("shading", "Shading"),

    @SerialName("animation")
    ANIMATION("animation", "Animation"),

    @SerialName("rendering")
    RENDERING("rendering", "Rendering"),

    @SerialName("mcp_ai")
    MCP_AI("mcp_ai", "MCP & AI");

    companion object {
        fun fromWireName(value: String): WorkspaceTab? =
            entries.firstOrNull { it.wireName.equals(value.trim(), ignoreCase = true) }
    }
}

/**
 * Right collapsible dock panel tabs.
 * Wire names match `tools_ui_bridge.py` `VALID_PANELS`.
 */
@Serializable
enum class DockTab(
    val wireName: String,
    val displayName: String,
) {
    @SerialName("outliner")
    OUTLINER("outliner", "Outliner"),

    @SerialName("inspector")
    INSPECTOR("inspector", "Inspector"),

    @SerialName("ai_agent")
    AI_AGENT("ai_agent", "AI Agent"),

    @SerialName("mcp_console")
    MCP_CONSOLE("mcp_console", "MCP Console");

    companion object {
        fun fromWireName(value: String): DockTab? =
            entries.firstOrNull { it.wireName.equals(value.trim(), ignoreCase = true) }
    }
}

/**
 * Supported Blender 5.3.1 render engine identifiers.
 * Note: Blender 5.3 uses `BLENDER_EEVEE` (NOT `BLENDER_EEVEE_NEXT`).
 */
@Serializable
enum class RenderEngine(
    val wireName: String,
    val displayName: String,
) {
    @SerialName("BLENDER_EEVEE")
    BLENDER_EEVEE("BLENDER_EEVEE", "EEVEE"),

    @SerialName("CYCLES")
    CYCLES("CYCLES", "Cycles");

    companion object {
        fun fromWireName(value: String): RenderEngine? =
            entries.firstOrNull { it.wireName.equals(value.trim(), ignoreCase = true) }
    }
}

/**
 * Security policy for the `python_exec` MCP tool.
 * Wire names match `animation_pro_mcp/config.py` `VALID_PYTHON_EXEC_MODES`.
 */
@Serializable
enum class PythonExecMode(
    val wireName: String,
    val displayName: String,
) {
    @SerialName("enabled_with_audit")
    ENABLED_WITH_AUDIT("enabled_with_audit", "Enabled (Audited)"),

    @SerialName("confirm")
    CONFIRM("confirm", "Ask Confirmation"),

    @SerialName("disabled")
    DISABLED("disabled", "Disabled");

    companion object {
        fun fromWireName(value: String): PythonExecMode? =
            entries.firstOrNull { it.wireName.equals(value.trim(), ignoreCase = true) }
    }
}

/**
 * Studio dark theme variants.
 * Wire names match `tools_ui_bridge.py` `VALID_THEMES`.
 */
@Serializable
enum class StudioTheme(
    val wireName: String,
    val displayName: String,
) {
    @SerialName("dark_pro")
    DARK_PRO("dark_pro", "Dark Pro"),

    @SerialName("dark_high_contrast")
    DARK_HIGH_CONTRAST("dark_high_contrast", "High Contrast");

    companion object {
        fun fromWireName(value: String): StudioTheme? =
            entries.firstOrNull { it.wireName.equals(value.trim(), ignoreCase = true) }
    }
}

/**
 * Supported BYOK LLM provider identifiers.
 */
@Serializable
enum class ProviderId(
    val wireName: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val requiresApiKey: Boolean,
) {
    @SerialName("openai")
    OPENAI(
        wireName = "openai",
        displayName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4.1",
        requiresApiKey = true,
    ),

    @SerialName("anthropic")
    ANTHROPIC(
        wireName = "anthropic",
        displayName = "Anthropic",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        defaultModel = "claude-sonnet-4-20250514",
        requiresApiKey = true,
    ),

    @SerialName("gemini")
    GEMINI(
        wireName = "gemini",
        displayName = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = "gemini-2.5-pro",
        requiresApiKey = true,
    ),

    @SerialName("openai_compatible")
    OPENAI_COMPATIBLE(
        wireName = "openai_compatible",
        displayName = "OpenAI-Compatible",
        defaultBaseUrl = "http://127.0.0.1:11434/v1",
        defaultModel = "qwen2.5-coder:14b",
        requiresApiKey = false,
    );

    companion object {
        fun fromWireName(value: String): ProviderId? =
            entries.firstOrNull { it.wireName.equals(value.trim(), ignoreCase = true) }
    }
}

