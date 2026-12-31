package com.animationpro.core.model

import kotlinx.serialization.Serializable

/**
 * Lightweight summary of a Blender scene object displayed in the Outliner and Inspector.
 */
@Serializable
data class SceneObjectSummary(
    val name: String,
    val type: ObjectType = ObjectType.MESH,
    val location: List<Double> = listOf(0.0, 0.0, 0.0),
    val rotationDeg: List<Double> = listOf(0.0, 0.0, 0.0),
    val scale: List<Double> = listOf(1.0, 1.0, 1.0),
    val visible: Boolean = true,
    val parentName: String? = null,
    val materialNames: List<String> = emptyList(),
)

/**
 * State of an async Blender render-to-MP4 or single-frame render job.
 */
@Serializable
data class RenderJobState(
    val jobId: String,
    val status: String = "queued",
    val progress: Float = 0f,
    val currentFrame: Int = 0,
    val totalFrames: Int = 0,
    val fps: Int = 30,
    val outputPath: String? = null,
    val etaSec: Double? = null,
    val error: String? = null,
) {
    val isActive: Boolean
        get() = status == "queued" || status == "running"

    val isCompleted: Boolean
        get() = status == "completed"
}

/**
 * Live status of the embedded in-app MCP `2026-07-28` HTTP server.
 */
@Serializable
data class McpServerStatus(
    val running: Boolean = false,
    val host: String = "127.0.0.1",
    val port: Int = 9876,
    val lanEnabled: Boolean = false,
    val lanIp: String? = null,
    val blenderVersion: String = "5.3.1",
    val mcpVersion: String = "2026-07-28",
    val queueDepth: Int = 0,
    val busy: Boolean = false,
    val curatedToolCount: Int = 0,
    val totalBpyOpCount: Int = 0,
    val lastError: String? = null,
) {
    val endpointUrl: String
        get() {
            val displayHost = if (lanEnabled && !lanIp.isNullOrBlank()) lanIp else host
            return "http://$displayHost:$port/mcp"
        }
}

/**
 * Ring-buffer entry representing one MCP JSON-RPC request/response displayed in MCP Console.
 */
@Serializable
data class McpTrafficEntry(
    val id: String,
    val timestampMs: Long,
    val method: String,
    val toolOrName: String? = null,
    val caller: String = "external",
    val durationMs: Long = 0L,
    val isError: Boolean = false,
    val summary: String = "",
)

/**
 * Ring-buffer audit record for `python_exec` invocations (secrets redacted).
 */
@Serializable
data class PythonExecAuditEntry(
    val id: String,
    val timestampMs: Long,
    val caller: String = "external",
    val codeHash: String = "",
    val codePreview: String = "",
    val durationMs: Long = 0L,
    val isError: Boolean = false,
    val outputPreview: String = "",
)

/**
 * Top-level immutable UI state for the 11" landscape tablet studio shell.
 *
 * PERFORMANCE CONTRACT (SSOT):
 * High-frequency playback fields (`playheadFrame`, `playheadSec`, `isPlaying`) MUST NOT live here.
 * They are owned exclusively by [PlaybackStateHolder] so 24/30/60fps scrubbing/playback never
 * recomposes the top bar, tool rail, outliner, or inspector.
 */
@Serializable
data class StudioUiState(
    val projectName: String = "Untitled.blend",
    val projectDirty: Boolean = false,
    val activeWorkspace: WorkspaceTab = WorkspaceTab.LAYOUT,
    val activeDockTab: DockTab = DockTab.OUTLINER,
    val isRightDockOpen: Boolean = true,
    val rightDockWidthDp: Int = 320,
    val isTimelineExpanded: Boolean = true,
    val timelineHeightDp: Int = 200,
    val isAiDrawerOpen: Boolean = false,
    val shadingMode: ShadingMode = ShadingMode.SOLID,
    val interactionMode: InteractionMode = InteractionMode.OBJECT,
    val activeTool: ToolId = ToolId.SELECT,
    val theme: StudioTheme = StudioTheme.DARK_PRO,
    val renderEngine: RenderEngine = RenderEngine.BLENDER_EEVEE,
    val selectedObjectName: String? = null,
    val sceneObjects: List<SceneObjectSummary> = emptyList(),
    val activeRenderJob: RenderJobState? = null,
    val mcpStatus: McpServerStatus = McpServerStatus(),
    val autoKeyEnabled: Boolean = false,
    val showOverlays: Boolean = true,
    val showGizmos: Boolean = true,
    val cameraViewActive: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val pythonExecMode: PythonExecMode = PythonExecMode.ENABLED_WITH_AUDIT,
)
