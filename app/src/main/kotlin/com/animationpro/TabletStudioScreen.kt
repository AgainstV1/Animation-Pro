package com.animationpro

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animationpro.core.designsystem.AnBrandBadge
import com.animationpro.core.designsystem.AnDimens
import com.animationpro.core.designsystem.AnTheme
import com.animationpro.core.designsystem.AnThemeVariant
import com.animationpro.core.designsystem.AnTypography
import com.animationpro.core.designsystem.CollapsibleSplitter
import com.animationpro.core.designsystem.McpPillStatus
import com.animationpro.core.designsystem.McpStatusPill
import com.animationpro.core.designsystem.SplitterOrientation
import com.animationpro.core.designsystem.StudioIcon
import com.animationpro.core.designsystem.StudioIconView
import com.animationpro.core.designsystem.StudioSectionDivider
import com.animationpro.core.designsystem.WorkspaceTabPill
import com.animationpro.core.model.DockTab
import com.animationpro.core.model.InteractionMode
import com.animationpro.core.model.McpServerStatus
import com.animationpro.core.model.StudioTheme
import com.animationpro.core.model.StudioUiState
import com.animationpro.core.model.ToolId
import com.animationpro.core.model.WorkspaceTab
import com.animationpro.feature.aiassistant.AiAssistantPanel
import com.animationpro.feature.inspector.InspectorPanel
import com.animationpro.feature.inspector.InspectorTab
import com.animationpro.feature.mcpconsole.McpConsolePanel
import com.animationpro.feature.outliner.OutlinerPanel
import com.animationpro.feature.timeline.TimelinePanel
import com.animationpro.feature.viewport.ViewportHudOverlay

/**
 * Responsive Adobe-style 11" landscape tablet studio shell for Animation Pro.
 *
 * - **Expanded (`>= 960.dp`)**: 4-pane dockable studio (Top Bar + Left Tool Rail +
 *   Center pass-through Viewport HUD + Right Collapsible Dock + Bottom Collapsible Timeline).
 * - **Medium (`600..959.dp`)**: compact rail + viewport + slide-over right dock + bottom timeline.
 * - **Compact (`< 600.dp`)**: viewport + bottom nav switching Outliner / Inspector / Timeline / AI / MCP.
 * - **`MCP & AI` workspace tab**: full-height side-by-side split view on wide tablets.
 *
 * Note: High-frequency [StudioViewModel.playbackState] is NEVER collected here; it is passed
 * straight into [TimelinePanel] to keep playback recomposition strictly isolated.
 */
@Composable
fun TabletStudioScreen(
    viewModel: StudioViewModel,
    hasNativeViewport: Boolean = false,
) {
    val uiState by viewModel.uiState.collectAsState()
    val themeVariant = when (uiState.theme) {
        StudioTheme.DARK_PRO -> AnThemeVariant.DARK_PRO
        StudioTheme.DARK_HIGH_CONTRAST -> AnThemeVariant.DARK_HIGH_CONTRAST
    }

    AnTheme(variant = themeVariant) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(if (hasNativeViewport) Color.Transparent else AnTheme.colors.bgWindow),
        ) {
            val isExpanded = maxWidth >= 960.dp
            val isMedium = maxWidth >= 600.dp && maxWidth < 960.dp

            Column(modifier = Modifier.fillMaxSize()) {
                // Top Adobe-style App Bar
                StudioTopBar(
                    uiState = uiState,
                    compact = !isExpanded,
                    onSelectWorkspace = viewModel::selectWorkspace,
                    onUndo = viewModel::undo,
                    onRedo = viewModel::redo,
                    onMcpPillClick = { viewModel.selectDockTab(DockTab.MCP_CONSOLE) },
                    onRenderMp4Click = {
                        viewModel.selectWorkspace(WorkspaceTab.RENDERING)
                        viewModel.selectDockTab(DockTab.INSPECTOR)
                    },
                )
                StudioSectionDivider()

                // Main Studio Body
                if (uiState.activeWorkspace == WorkspaceTab.MCP_AI && isExpanded) {
                    McpAiSplitWorkspace(
                        viewModel = viewModel,
                        uiState = uiState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                } else if (isExpanded || isMedium) {
                    val density = LocalDensity.current
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        // Left Tool Rail
                        LeftToolRail(
                            interactionMode = uiState.interactionMode,
                            activeTool = uiState.activeTool,
                            onSelectTool = viewModel::selectTool,
                        )
                        StudioSectionDivider(vertical = true)

                        // Center Viewport HUD + Bottom Collapsible Timeline
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                            ) {
                                val latch by viewModel.modifierLatch.collectAsState()
                                ViewportHudOverlay(
                                    shadingMode = uiState.shadingMode,
                                    interactionMode = uiState.interactionMode,
                                    selectedObjectName = uiState.selectedObjectName,
                                    showOverlays = uiState.showOverlays,
                                    showGizmos = uiState.showGizmos,
                                    cameraViewActive = uiState.cameraViewActive,
                                    modifierLatch = latch,
                                    onShadingModeSelected = viewModel::setShadingMode,
                                    onToggleOverlays = viewModel::toggleOverlays,
                                    onToggleGizmos = viewModel::toggleGizmos,
                                    onToggleCameraView = viewModel::toggleCameraView,
                                    onAiSnapshotClick = viewModel::captureAiSnapshot,
                                    onToggleShift = viewModel::toggleShiftLatch,
                                    onToggleCtrl = viewModel::toggleCtrlLatch,
                                    onToggleAlt = viewModel::toggleAltLatch,
                                )
                            }

                            if (uiState.isTimelineExpanded) {
                                CollapsibleSplitter(
                                    orientation = SplitterOrientation.HORIZONTAL,
                                    hitZoneSize = AnDimens.TouchTargetMin,
                                    onDragDelta = { deltaPx ->
                                        val deltaDp = with(density) { deltaPx.toDp().value.toInt() }
                                        viewModel.resizeTimeline(deltaDp)
                                    },
                                )
                            } else {
                                StudioSectionDivider()
                            }

                            val keyframeFrames by viewModel.keyframeFrames.collectAsState()
                            TimelinePanel(
                                playbackState = viewModel.playbackState,
                                expanded = uiState.isTimelineExpanded,
                                autoKeyEnabled = uiState.autoKeyEnabled,
                                keyframeFrames = keyframeFrames,
                                selectedObjectName = uiState.selectedObjectName,
                                onToggleExpanded = viewModel::toggleTimelineExpanded,
                                onToggleAutoKey = viewModel::toggleAutoKey,
                                onInsertKeyframe = viewModel::insertKeyframeAt,
                                onJumpPrevKeyframe = viewModel::jumpPrevKeyframe,
                                onJumpNextKeyframe = viewModel::jumpNextKeyframe,
                                onScrubFrame = viewModel::onScrubFrame,
                                onPlayPauseChanged = viewModel::onPlayPauseChanged,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(
                                        if (uiState.isTimelineExpanded) uiState.timelineHeightDp.dp
                                        else AnDimens.TouchTargetMin,
                                    ),
                            )
                        }

                        // Right Collapsible Dock
                        if (uiState.isRightDockOpen) {
                            CollapsibleSplitter(
                                orientation = SplitterOrientation.VERTICAL,
                                hitZoneSize = AnDimens.TouchTargetMin,
                                onDragDelta = { deltaPx ->
                                    val deltaDp = with(density) { deltaPx.toDp().value.toInt() }
                                    viewModel.resizeRightDock(deltaDp)
                                },
                            )
                            RightDockContainer(
                                viewModel = viewModel,
                                uiState = uiState,
                                modifier = Modifier
                                    .width(uiState.rightDockWidthDp.dp)
                                    .fillMaxHeight(),
                            )
                        } else {
                            StudioSectionDivider(vertical = true)
                            CollapsedDockStrip(onSelectTab = viewModel::selectDockTab)
                        }
                    }
                } else {
                    // Compact (< 600.dp) fallback layout
                    CompactStudioLayout(
                        viewModel = viewModel,
                        uiState = uiState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun StudioTopBar(
    uiState: StudioUiState,
    compact: Boolean,
    onSelectWorkspace: (WorkspaceTab) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onMcpPillClick: () -> Unit,
    onRenderMp4Click: () -> Unit,
) {
    val colors = AnTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = AnDimens.TopBarHeight)
            .background(colors.bgWindowChrome)
            .padding(horizontal = AnDimens.SpaceSm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
    ) {
        AnBrandBadge(size = 30.dp)

        Text(
            text = if (uiState.projectDirty) "${uiState.projectName}*" else uiState.projectName,
            color = colors.textPrimary,
            style = AnTypography.Title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        if (!compact) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                WorkspaceTab.entries.forEach { tab ->
                    WorkspaceTabPill(
                        label = tab.displayName,
                        selected = uiState.activeWorkspace == tab,
                        accentColor = if (tab == WorkspaceTab.MCP_AI) colors.aiViolet else colors.accentBlue,
                        onClick = { onSelectWorkspace(tab) },
                    )
                }
            }
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }

        // Undo / Redo
        TopIconButton(icon = StudioIcon.Undo, contentDescription = "Undo", onClick = onUndo)
        TopIconButton(icon = StudioIcon.Redo, contentDescription = "Redo", onClick = onRedo)

        McpStatusPill(
            status = uiState.mcpStatus.toPillStatus(),
            port = uiState.mcpStatus.port,
            lanEnabled = uiState.mcpStatus.lanEnabled,
            queueDepth = uiState.mcpStatus.queueDepth,
            onClick = onMcpPillClick,
        )

        // Primary Render MP4 CTA
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                .clickable(role = Role.Button, onClick = onRenderMp4Click)
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.accentBlue)
                    .padding(horizontal = AnDimens.SpaceMd, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StudioIconView(icon = StudioIcon.Render, tint = colors.textOnAccent, size = 15.dp)
                Text(
                    text = "Render MP4",
                    color = colors.textOnAccent,
                    style = AnTypography.Label,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun LeftToolRail(
    interactionMode: InteractionMode,
    activeTool: ToolId,
    onSelectTool: (ToolId) -> Unit,
) {
    val colors = AnTheme.colors
    val tools = when (interactionMode) {
        InteractionMode.SCULPT -> listOf(
            ToolId.SELECT to StudioIcon.Select,
            ToolId.SCULPT_BRUSH to StudioIcon.Brush,
            ToolId.MOVE to StudioIcon.Move,
            ToolId.ROTATE to StudioIcon.Rotate,
            ToolId.SCALE to StudioIcon.Scale,
        )
        InteractionMode.EDIT -> listOf(
            ToolId.SELECT to StudioIcon.Select,
            ToolId.MOVE to StudioIcon.Move,
            ToolId.ROTATE to StudioIcon.Rotate,
            ToolId.SCALE to StudioIcon.Scale,
            ToolId.EXTRUDE to StudioIcon.Extrude,
            ToolId.BEVEL to StudioIcon.Bevel,
            ToolId.ADD_PRIMITIVE to StudioIcon.Add,
        )
        else -> listOf(
            ToolId.SELECT to StudioIcon.Select,
            ToolId.MOVE to StudioIcon.Move,
            ToolId.ROTATE to StudioIcon.Rotate,
            ToolId.SCALE to StudioIcon.Scale,
            ToolId.CURSOR to StudioIcon.Cursor,
            ToolId.ADD_PRIMITIVE to StudioIcon.Add,
        )
    }

    Column(
        modifier = Modifier
            .width(AnDimens.LeftRailWidth)
            .fillMaxHeight()
            .background(colors.bgWindowChrome)
            .verticalScroll(rememberScrollState())
            .padding(vertical = AnDimens.SpaceXs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tools.forEach { (toolId, icon) ->
            val selected = toolId == activeTool
            Box(
                modifier = Modifier
                    .size(AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(if (selected) colors.accentBlue.copy(alpha = 0.25f) else Color.Transparent)
                    .border(
                        AnDimens.Hairline,
                        if (selected) colors.accentBlue else Color.Transparent,
                        RoundedCornerShape(AnDimens.RadiusMd),
                    )
                    .clickable(role = Role.Button) { onSelectTool(toolId) },
                contentAlignment = Alignment.Center,
            ) {
                StudioIconView(
                    icon = icon,
                    tint = if (selected) colors.textPrimary else colors.textSecondary,
                    size = 20.dp,
                    contentDescription = toolId.name,
                )
            }
        }
    }
}

@Composable
private fun RightDockContainer(
    viewModel: StudioViewModel,
    uiState: StudioUiState,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    Column(modifier = modifier.background(colors.bgPanel)) {
        // Dock tab strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.bgWindowChrome),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockTab.entries.forEach { tab ->
                val selected = tab == uiState.activeDockTab
                val icon = when (tab) {
                    DockTab.OUTLINER -> StudioIcon.Outliner
                    DockTab.INSPECTOR -> StudioIcon.Inspector
                    DockTab.AI_AGENT -> StudioIcon.Sparkle
                    DockTab.MCP_CONSOLE -> StudioIcon.Server
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                        .background(if (selected) colors.bgPanel else Color.Transparent)
                        .clickable(role = Role.Tab) { viewModel.selectDockTab(tab) },
                    contentAlignment = Alignment.Center,
                ) {
                    StudioIconView(
                        icon = icon,
                        tint = when {
                            selected && tab == DockTab.AI_AGENT -> colors.aiViolet
                            selected -> colors.textPrimary
                            else -> colors.textSecondary
                        },
                        size = 18.dp,
                        contentDescription = tab.displayName,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(AnDimens.TouchTargetMin)
                    .clickable(onClick = viewModel::toggleRightDock),
                contentAlignment = Alignment.Center,
            ) {
                StudioIconView(
                    icon = StudioIcon.Close,
                    tint = colors.textTertiary,
                    size = 15.dp,
                    contentDescription = "Collapse right dock",
                )
            }
        }
        StudioSectionDivider()

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (uiState.activeDockTab) {
                DockTab.OUTLINER -> OutlinerPanel(
                    objects = uiState.sceneObjects,
                    selectedObjectName = uiState.selectedObjectName,
                    onSelectObject = viewModel::selectSceneObject,
                    onToggleVisibility = viewModel::toggleObjectVisibility,
                    onAddPrimitive = viewModel::addPrimitive,
                )
                DockTab.INSPECTOR -> {
                    val selectedObj = uiState.sceneObjects.firstOrNull { it.name == uiState.selectedObjectName }
                    val mods by viewModel.modifiers.collectAsState()
                    val mat by viewModel.materialParams.collectAsState()
                    val lc by viewModel.lightingCamera.collectAsState()
                    val rc by viewModel.renderConfig.collectAsState()
                    InspectorPanel(
                        selectedObject = selectedObj,
                        modifiers = mods,
                        materialParams = mat,
                        lightingCamera = lc,
                        renderConfig = rc,
                        activeRenderJob = uiState.activeRenderJob,
                        initialTab = if (uiState.activeWorkspace == WorkspaceTab.RENDERING) InspectorTab.RENDER else InspectorTab.TRANSFORM,
                        onTransformChange = viewModel::updateTransform,
                        onAddModifier = viewModel::addModifier,
                        onRemoveModifier = viewModel::removeModifier,
                        onMaterialChange = viewModel::updateMaterial,
                        onLightingCameraChange = viewModel::updateLightingCamera,
                        onRenderConfigChange = viewModel::updateRenderConfig,
                        onStartRenderMp4 = viewModel::startRenderMp4,
                        onCancelRender = viewModel::cancelRender,
                    )
                }
                DockTab.AI_AGENT -> AiAssistantPaneHost(viewModel)
                DockTab.MCP_CONSOLE -> McpConsolePaneHost(viewModel, uiState)
            }
        }
    }
}

@Composable
private fun CollapsedDockStrip(
    onSelectTab: (DockTab) -> Unit,
) {
    val colors = AnTheme.colors
    Column(
        modifier = Modifier
            .width(AnDimens.TouchTargetMin)
            .fillMaxHeight()
            .background(colors.bgWindowChrome)
            .padding(vertical = AnDimens.SpaceXs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DockTab.entries.forEach { tab ->
            val icon = when (tab) {
                DockTab.OUTLINER -> StudioIcon.Outliner
                DockTab.INSPECTOR -> StudioIcon.Inspector
                DockTab.AI_AGENT -> StudioIcon.Sparkle
                DockTab.MCP_CONSOLE -> StudioIcon.Server
            }
            Box(
                modifier = Modifier
                    .size(AnDimens.TouchTargetMin)
                    .clickable(onClick = { onSelectTab(tab) }),
                contentAlignment = Alignment.Center,
            ) {
                StudioIconView(icon = icon, tint = colors.textSecondary, size = 18.dp, contentDescription = tab.displayName)
            }
        }
    }
}

@Composable
private fun McpAiSplitWorkspace(
    viewModel: StudioViewModel,
    uiState: StudioUiState,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier) {
        McpConsolePaneHost(
            viewModel = viewModel,
            uiState = uiState,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        StudioSectionDivider(vertical = true)
        AiAssistantPaneHost(
            viewModel = viewModel,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

@Composable
private fun CompactStudioLayout(
    viewModel: StudioViewModel,
    uiState: StudioUiState,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    Column(modifier = modifier) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (uiState.activeDockTab) {
                DockTab.OUTLINER -> OutlinerPanel(
                    objects = uiState.sceneObjects,
                    selectedObjectName = uiState.selectedObjectName,
                    onSelectObject = viewModel::selectSceneObject,
                    onToggleVisibility = viewModel::toggleObjectVisibility,
                    onAddPrimitive = viewModel::addPrimitive,
                )
                DockTab.INSPECTOR -> {
                    val selectedObj = uiState.sceneObjects.firstOrNull { it.name == uiState.selectedObjectName }
                    val mods by viewModel.modifiers.collectAsState()
                    val mat by viewModel.materialParams.collectAsState()
                    val lc by viewModel.lightingCamera.collectAsState()
                    val rc by viewModel.renderConfig.collectAsState()
                    InspectorPanel(
                        selectedObject = selectedObj,
                        modifiers = mods,
                        materialParams = mat,
                        lightingCamera = lc,
                        renderConfig = rc,
                        activeRenderJob = uiState.activeRenderJob,
                        onTransformChange = viewModel::updateTransform,
                        onAddModifier = viewModel::addModifier,
                        onRemoveModifier = viewModel::removeModifier,
                        onMaterialChange = viewModel::updateMaterial,
                        onLightingCameraChange = viewModel::updateLightingCamera,
                        onRenderConfigChange = viewModel::updateRenderConfig,
                        onStartRenderMp4 = viewModel::startRenderMp4,
                        onCancelRender = viewModel::cancelRender,
                    )
                }
                DockTab.AI_AGENT -> AiAssistantPaneHost(viewModel)
                DockTab.MCP_CONSOLE -> McpConsolePaneHost(viewModel, uiState)
            }
        }
        StudioSectionDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.bgWindowChrome),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            DockTab.entries.forEach { tab ->
                val selected = tab == uiState.activeDockTab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                        .clickable { viewModel.selectDockTab(tab) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tab.displayName,
                        color = if (selected) colors.accentBlue else colors.textSecondary,
                        style = AnTypography.Caption,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun AiAssistantPaneHost(
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier,
) {
    val activeProvider by viewModel.activeProvider.collectAsState()
    val profiles by viewModel.providerProfiles.collectAsState()
    val entries by viewModel.chatEntries.collectAsState()
    val isRunning by viewModel.isAgentRunning.collectAsState()
    val canRollback by viewModel.canRollbackTurn.collectAsState()
    val pendingApproval by viewModel.pendingApproval.collectAsState()
    val promptPrefill by viewModel.promptPrefill.collectAsState()

    AiAssistantPanel(
        activeProvider = activeProvider,
        profiles = profiles,
        entries = entries,
        isRunning = isRunning,
        canRollbackTurn = canRollback,
        pendingApproval = pendingApproval,
        promptPrefill = promptPrefill,
        onSelectProvider = viewModel::selectProvider,
        onSaveProviderKey = viewModel::saveProviderKey,
        onClearProviderKey = viewModel::clearProviderKey,
        onSendPrompt = viewModel::sendAgentPrompt,
        onCancelRun = viewModel::cancelAgentRun,
        onRollbackTurn = viewModel::rollbackLastTurn,
        onApprovePythonExec = viewModel::approvePythonExec,
        onDenyPythonExec = viewModel::denyPythonExec,
        modifier = modifier,
    )
}

@Composable
private fun McpConsolePaneHost(
    viewModel: StudioViewModel,
    uiState: StudioUiState,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.mcpSettings.collectAsState()
    val traffic by viewModel.trafficLog.collectAsState()
    val audit by viewModel.auditLog.collectAsState()
    val ops by viewModel.operators.collectAsState()

    McpConsolePanel(
        status = uiState.mcpStatus,
        bearerToken = settings.bearerToken,
        pythonExecMode = settings.pythonExecMode,
        trafficLog = traffic,
        auditLog = audit,
        operators = ops,
        onToggleServer = viewModel::setMcpRunning,
        onToggleLan = viewModel::setLanEnabled,
        onUpdatePort = viewModel::updateMcpPort,
        onRotateToken = viewModel::rotateBearerToken,
        onCopyText = viewModel::copyToClipboard,
        onSetPythonExecMode = viewModel::setPythonExecMode,
        onRefreshOperators = viewModel::refreshOperators,
        onClearTraffic = viewModel::clearTrafficLog,
        modifier = modifier,
    )
}

@Composable
private fun TopIconButton(
    icon: StudioIcon,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(AnDimens.TouchTargetMin)
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        StudioIconView(
            icon = icon,
            tint = AnTheme.colors.textSecondary,
            size = 18.dp,
            contentDescription = contentDescription,
        )
    }
}

private fun McpServerStatus.toPillStatus(): McpPillStatus = when {
    !lastError.isNullOrBlank() -> McpPillStatus.ERROR
    !running -> McpPillStatus.STOPPED
    busy -> McpPillStatus.BUSY
    lanEnabled -> McpPillStatus.RUNNING_LAN
    else -> McpPillStatus.RUNNING
}
