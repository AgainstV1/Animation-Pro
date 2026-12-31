package com.animationpro.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test

class PivotedStudioModelsTest {

    private val json = Json { encodeDefaults = true }

    @Test
    fun workspaceTabsMatchSevenTabletModesAndWireNames() {
        assertThat(WorkspaceTab.entries.map { it.wireName }).containsExactly(
            "layout",
            "modeling",
            "sculpting",
            "shading",
            "animation",
            "rendering",
            "mcp_ai",
        ).inOrder()
        assertThat(WorkspaceTab.fromWireName("MCP_AI")).isEqualTo(WorkspaceTab.MCP_AI)
        assertThat(WorkspaceTab.fromWireName("unknown")).isNull()
    }

    @Test
    fun dockTabsAndRenderEngineMatchBlender53Spec() {
        assertThat(DockTab.entries.map { it.wireName }).containsExactly(
            "outliner",
            "inspector",
            "ai_agent",
            "mcp_console",
        ).inOrder()
        assertThat(RenderEngine.entries.map { it.wireName }).containsExactly(
            "BLENDER_EEVEE",
            "CYCLES",
        ).inOrder()
        assertThat(PythonExecMode.entries.map { it.wireName }).containsExactly(
            "enabled_with_audit",
            "confirm",
            "disabled",
        ).inOrder()
    }

    @Test
    fun studioUiStateOmitsHighFrequencyPlaybackFieldsAndRoundTripsJson() {
        val fieldNames = StudioUiState::class.java.declaredFields.map { it.name }
        assertThat(fieldNames).doesNotContain("playheadFrame")
        assertThat(fieldNames).doesNotContain("playheadSec")
        assertThat(fieldNames).doesNotContain("isPlaying")

        val state = StudioUiState(
            projectName = "Demo.blend",
            activeWorkspace = WorkspaceTab.ANIMATION,
            activeDockTab = DockTab.AI_AGENT,
            renderEngine = RenderEngine.BLENDER_EEVEE,
            mcpStatus = McpServerStatus(running = true, port = 9876, lanEnabled = true, lanIp = "192.168.1.42"),
        )
        assertThat(state.mcpStatus.endpointUrl).isEqualTo("http://192.168.1.42:9876/mcp")
        val decoded = json.decodeFromString<StudioUiState>(json.encodeToString(state))
        assertThat(decoded).isEqualTo(state)
    }

    @Test
    fun mcpToolCallResultFormatsTextAndImageBlocks() {
        val result = McpToolCallResult(
            content = listOf(
                McpContentBlock.Text("Screenshot captured"),
                McpContentBlock.Image(data = "iVBORw0KGgo=", mimeType = "image/png"),
            ),
            isError = false,
        )
        assertThat(result.firstImage()?.mimeType).isEqualTo("image/png")
        assertThat(result.toSummaryText()).contains("Screenshot captured")
        assertThat(result.toSummaryText()).contains("image/png")
    }
}
