package com.animationpro.feature.mcpconsole

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animationpro.core.designsystem.AnDimens
import com.animationpro.core.designsystem.AnTheme
import com.animationpro.core.designsystem.AnTypography
import com.animationpro.core.designsystem.McpPillStatus
import com.animationpro.core.designsystem.McpStatusPill
import com.animationpro.core.designsystem.StudioIcon
import com.animationpro.core.designsystem.StudioIconView
import com.animationpro.core.designsystem.StudioPanelHeader
import com.animationpro.core.designsystem.StudioSectionDivider
import com.animationpro.core.model.McpServerStatus
import com.animationpro.core.model.McpTrafficEntry
import com.animationpro.core.model.PythonExecAuditEntry
import com.animationpro.core.model.PythonExecMode

enum class McpConsoleTab(val label: String) {
    SERVER("Server"),
    TRAFFIC("Traffic"),
    BPY_OPS("bpy.ops"),
    AUDIT("Audit"),
}

@Immutable
data class BpyOperatorSummary(
    val operatorId: String,
    val label: String = "",
    val category: String = "",
    val description: String = "",
)

/**
 * In-app MCP `2026-07-28` Server Console:
 * Start/Stop toggle, Loopback/LAN toggle (with warning badge), port editor,
 * masked Bearer token with Copy & Rotate, copyable endpoint URL, live JSON-RPC
 * traffic log, `bpy.ops` search browser, and `python_exec` audit log.
 */
@Composable
fun McpConsolePanel(
    status: McpServerStatus,
    bearerToken: String,
    pythonExecMode: PythonExecMode,
    trafficLog: List<McpTrafficEntry>,
    auditLog: List<PythonExecAuditEntry>,
    operators: List<BpyOperatorSummary>,
    onToggleServer: (start: Boolean) -> Unit,
    onToggleLan: (enabled: Boolean) -> Unit,
    onUpdatePort: (Int) -> Unit,
    onRotateToken: () -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
    onSetPythonExecMode: (PythonExecMode) -> Unit,
    onRefreshOperators: (query: String) -> Unit,
    onClearTraffic: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    var activeTab by remember { mutableStateOf(McpConsoleTab.SERVER) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgPanel),
    ) {
        StudioPanelHeader(
            title = "MCP Console",
            leadingIcon = StudioIcon.Server,
            actions = {
                McpStatusPill(
                    status = status.toPillStatus(),
                    port = status.port,
                    lanEnabled = status.lanEnabled,
                    queueDepth = status.queueDepth,
                    onClick = { activeTab = McpConsoleTab.SERVER },
                )
            },
        )

        // Sub-tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.bgPanelDeep)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = AnDimens.SpaceXs),
        ) {
            McpConsoleTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                        .clickable(role = Role.Tab) { activeTab = tab }
                        .padding(horizontal = AnDimens.SpaceSm),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = tab.label,
                            color = if (selected) colors.textPrimary else colors.textSecondary,
                            style = AnTypography.Caption,
                            maxLines = 1,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .width(28.dp)
                                .height(2.dp)
                                .background(if (selected) colors.accentBlue else Color.Transparent),
                        )
                    }
                }
            }
        }
        StudioSectionDivider()

        when (activeTab) {
            McpConsoleTab.SERVER -> ServerConfigTab(
                status = status,
                bearerToken = bearerToken,
                pythonExecMode = pythonExecMode,
                onToggleServer = onToggleServer,
                onToggleLan = onToggleLan,
                onUpdatePort = onUpdatePort,
                onRotateToken = onRotateToken,
                onCopyText = onCopyText,
                onSetPythonExecMode = onSetPythonExecMode,
                modifier = Modifier.weight(1f),
            )
            McpConsoleTab.TRAFFIC -> TrafficLogTab(
                entries = trafficLog,
                onClear = onClearTraffic,
                modifier = Modifier.weight(1f),
            )
            McpConsoleTab.BPY_OPS -> BpyOpsBrowserTab(
                operators = operators,
                onSearch = onRefreshOperators,
                onCopyOperatorId = { onCopyText("Operator ID", it) },
                modifier = Modifier.weight(1f),
            )
            McpConsoleTab.AUDIT -> AuditLogTab(
                entries = auditLog,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ServerConfigTab(
    status: McpServerStatus,
    bearerToken: String,
    pythonExecMode: PythonExecMode,
    onToggleServer: (Boolean) -> Unit,
    onToggleLan: (Boolean) -> Unit,
    onUpdatePort: (Int) -> Unit,
    onRotateToken: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onSetPythonExecMode: (PythonExecMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    var portInput by remember(status.port) { mutableStateOf(status.port.toString()) }
    var revealToken by remember { mutableStateOf(false) }

    val maskedToken = if (bearerToken.length <= 6) {
        "••••••"
    } else {
        "••••••••••••${bearerToken.takeLast(4)}"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(AnDimens.SpaceMd),
        verticalArrangement = Arrangement.spacedBy(AnDimens.SpaceMd),
    ) {
        // Start / Stop & LAN controls
        Row(horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(if (status.running) colors.danger.copy(alpha = 0.2f) else colors.success)
                    .border(
                        AnDimens.Hairline,
                        if (status.running) colors.danger else colors.success,
                        RoundedCornerShape(AnDimens.RadiusMd),
                    )
                    .clickable(role = Role.Button) { onToggleServer(!status.running) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (status.running) "Stop Server" else "Start Server",
                    color = if (status.running) colors.danger else colors.textOnAccent,
                    style = AnTypography.Label,
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(if (status.lanEnabled) colors.warning.copy(alpha = 0.2f) else colors.bgControl)
                    .border(
                        AnDimens.Hairline,
                        if (status.lanEnabled) colors.warning else colors.border,
                        RoundedCornerShape(AnDimens.RadiusMd),
                    )
                    .clickable(role = Role.Switch) { onToggleLan(!status.lanEnabled) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (status.lanEnabled) "LAN: ON" else "Loopback Only",
                    color = if (status.lanEnabled) colors.warning else colors.textPrimary,
                    style = AnTypography.Label,
                )
            }
        }

        if (status.lanEnabled) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.warning.copy(alpha = 0.14f))
                    .border(AnDimens.Hairline, colors.warning, RoundedCornerShape(AnDimens.RadiusMd))
                    .padding(AnDimens.SpaceSm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
            ) {
                StudioIconView(icon = StudioIcon.Warning, tint = colors.warning, size = 16.dp)
                Text(
                    text = "LAN exposure active. Mandatory Bearer token auth is enforced for all clients.",
                    color = colors.warning,
                    style = AnTypography.Caption,
                )
            }
        }

        // Endpoint URL
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "ENDPOINT URL", color = colors.textTertiary, style = AnTypography.Badge)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.bgPanelDeep)
                    .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
                    .padding(start = AnDimens.SpaceMd, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = status.endpointUrl,
                    color = colors.textPrimary,
                    style = AnTypography.TimecodeCompact,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(AnDimens.TouchTargetMin)
                        .clickable { onCopyText("MCP Endpoint URL", status.endpointUrl) },
                    contentAlignment = Alignment.Center,
                ) {
                    StudioIconView(
                        icon = StudioIcon.Copy,
                        tint = colors.accentBlue,
                        size = 16.dp,
                        contentDescription = "Copy Endpoint URL",
                    )
                }
            }
        }

        // Port editor
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
        ) {
            Text(text = "PORT", color = colors.textTertiary, style = AnTypography.Badge)
            BasicTextField(
                value = portInput,
                onValueChange = { portInput = it.filter { ch -> ch.isDigit() }.take(5) },
                singleLine = true,
                textStyle = AnTypography.Timecode.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.borderFocus),
                modifier = Modifier
                    .width(96.dp)
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.bgControl)
                    .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
                    .padding(horizontal = AnDimens.SpaceMd, vertical = AnDimens.SpaceSm),
            )
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.bgControl)
                    .border(AnDimens.Hairline, colors.accentBlue, RoundedCornerShape(AnDimens.RadiusMd))
                    .clickable {
                        portInput.toIntOrNull()?.takeIf { it in 1024..65535 }?.let(onUpdatePort)
                    }
                    .padding(horizontal = AnDimens.SpaceMd),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "Apply", color = colors.accentBlue, style = AnTypography.Label)
            }
        }

        // Bearer Token section
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "BEARER TOKEN", color = colors.textTertiary, style = AnTypography.Badge)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.bgPanelDeep)
                    .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
                    .padding(start = AnDimens.SpaceMd, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (revealToken) bearerToken else maskedToken,
                    color = colors.textPrimary,
                    style = AnTypography.TimecodeCompact,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(AnDimens.TouchTargetMin)
                        .clickable { revealToken = !revealToken },
                    contentAlignment = Alignment.Center,
                ) {
                    StudioIconView(
                        icon = if (revealToken) StudioIcon.EyeOff else StudioIcon.Eye,
                        tint = colors.textSecondary,
                        size = 16.dp,
                        contentDescription = if (revealToken) "Hide token" else "Reveal token",
                    )
                }
                Box(
                    modifier = Modifier
                        .size(AnDimens.TouchTargetMin)
                        .clickable { onCopyText("MCP Bearer Token", bearerToken) },
                    contentAlignment = Alignment.Center,
                ) {
                    StudioIconView(
                        icon = StudioIcon.Copy,
                        tint = colors.accentBlue,
                        size = 16.dp,
                        contentDescription = "Copy Bearer token",
                    )
                }
                Box(
                    modifier = Modifier
                        .size(AnDimens.TouchTargetMin)
                        .clickable(onClick = onRotateToken),
                    contentAlignment = Alignment.Center,
                ) {
                    StudioIconView(
                        icon = StudioIcon.Refresh,
                        tint = colors.warning,
                        size = 16.dp,
                        contentDescription = "Rotate Bearer token",
                    )
                }
            }
        }

        // python_exec security mode selector
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "PYTHON_EXEC POLICY", color = colors.textTertiary, style = AnTypography.Badge)
            Column(verticalArrangement = Arrangement.spacedBy(AnDimens.SpaceXs)) {
                PythonExecMode.entries.forEach { mode ->
                    val selected = mode == pythonExecMode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                            .clip(RoundedCornerShape(AnDimens.RadiusMd))
                            .background(if (selected) colors.accentBlue.copy(alpha = 0.2f) else colors.bgControl)
                            .border(
                                AnDimens.Hairline,
                                if (selected) colors.accentBlue else colors.border,
                                RoundedCornerShape(AnDimens.RadiusMd),
                            )
                            .clickable { onSetPythonExecMode(mode) }
                            .padding(horizontal = AnDimens.SpaceMd),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = mode.displayName,
                            color = if (selected) colors.textPrimary else colors.textSecondary,
                            style = AnTypography.Body,
                        )
                        if (selected) {
                            StudioIconView(icon = StudioIcon.Check, tint = colors.accentBlue, size = 16.dp)
                        }
                    }
                }
            }
        }

        // Status telemetry card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(AnDimens.RadiusMd))
                .background(colors.bgPanelDeep)
                .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
                .padding(AnDimens.SpaceMd),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "PROTOCOL ${status.mcpVersion} · BLENDER ${status.blenderVersion}",
                color = colors.textSecondary,
                style = AnTypography.TimecodeCompact,
            )
            Text(
                text = "Curated tools: ${status.curatedToolCount} · bpy.ops: ${status.totalBpyOpCount} · Queue: ${status.queueDepth}",
                color = colors.textTertiary,
                style = AnTypography.TimecodeCompact,
            )
            if (!status.lastError.isNullOrBlank()) {
                Text(
                    text = status.lastError!!,
                    color = colors.danger,
                    style = AnTypography.Caption,
                )
            }
        }
    }
}

@Composable
private fun TrafficLogTab(
    entries: List<McpTrafficEntry>,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnDimens.SpaceMd, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${entries.size} events",
                color = colors.textTertiary,
                style = AnTypography.TimecodeCompact,
            )
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clickable(onClick = onClear)
                    .padding(horizontal = AnDimens.SpaceSm),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "Clear", color = colors.textSecondary, style = AnTypography.Caption)
            }
        }
        StudioSectionDivider()
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(entries, key = { it.id }) { entry ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AnDimens.SpaceMd, vertical = AnDimens.SpaceSm),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = entry.toolOrName?.let { "${entry.method} · $it" } ?: entry.method,
                            color = if (entry.isError) colors.danger else colors.textPrimary,
                            style = AnTypography.TimecodeCompact,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${entry.durationMs}ms",
                            color = colors.textTertiary,
                            style = AnTypography.TimecodeCompact,
                        )
                    }
                    if (entry.summary.isNotBlank()) {
                        Text(
                            text = entry.summary,
                            color = colors.textSecondary,
                            style = AnTypography.Caption,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                StudioSectionDivider(color = colors.border.copy(alpha = 0.45f))
            }
        }
    }
}

@Composable
private fun BpyOpsBrowserTab(
    operators: List<BpyOperatorSummary>,
    onSearch: (String) -> Unit,
    onCopyOperatorId: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    var query by remember { mutableStateOf("") }
    val filtered = remember(operators, query) {
        val q = query.trim()
        if (q.isEmpty()) operators else operators.filter {
            it.operatorId.contains(q, ignoreCase = true) ||
                it.label.contains(q, ignoreCase = true)
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnDimens.SpaceSm),
            horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = query,
                onValueChange = {
                    query = it
                    onSearch(it)
                },
                singleLine = true,
                textStyle = AnTypography.Body.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.borderFocus),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.bgPanelDeep)
                    .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
                    .padding(horizontal = AnDimens.SpaceMd, vertical = AnDimens.SpaceSm),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text(text = "Search bpy.ops…", color = colors.textTertiary, style = AnTypography.Body)
                    }
                    inner()
                },
            )
        }
        StudioSectionDivider()
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(filtered, key = { it.operatorId }) { op ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                        .clickable { onCopyOperatorId(op.operatorId) }
                        .padding(horizontal = AnDimens.SpaceMd, vertical = AnDimens.SpaceSm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = op.operatorId,
                            color = colors.textPrimary,
                            style = AnTypography.TimecodeCompact,
                            maxLines = 1,
                        )
                        if (op.label.isNotBlank()) {
                            Text(
                                text = op.label,
                                color = colors.textSecondary,
                                style = AnTypography.Caption,
                                maxLines = 1,
                            )
                        }
                    }
                    StudioIconView(
                        icon = StudioIcon.Copy,
                        tint = colors.textTertiary,
                        size = 14.dp,
                        contentDescription = "Copy ${op.operatorId}",
                    )
                }
                StudioSectionDivider(color = colors.border.copy(alpha = 0.45f))
            }
        }
    }
}

@Composable
private fun AuditLogTab(
    entries: List<PythonExecAuditEntry>,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    if (entries.isEmpty()) {
        Box(
            modifier = modifier.fillMaxWidth().padding(AnDimens.SpaceLg),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "No python_exec invocations recorded yet.",
                color = colors.textSecondary,
                style = AnTypography.Caption,
            )
        }
        return
    }
    LazyColumn(modifier = modifier.fillMaxWidth()) {
        items(entries, key = { it.id }) { entry ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AnDimens.SpaceMd, vertical = AnDimens.SpaceSm),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${entry.caller} · ${entry.codeHash.take(8)}",
                        color = if (entry.isError) colors.danger else colors.textPrimary,
                        style = AnTypography.TimecodeCompact,
                    )
                    Text(
                        text = "${entry.durationMs}ms",
                        color = colors.textTertiary,
                        style = AnTypography.TimecodeCompact,
                    )
                }
                Text(
                    text = entry.codePreview,
                    color = colors.textSecondary,
                    style = AnTypography.TimecodeCompact,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StudioSectionDivider(color = colors.border.copy(alpha = 0.45f))
        }
    }
}

private fun McpServerStatus.toPillStatus(): McpPillStatus = when {
    !lastError.isNullOrBlank() -> McpPillStatus.ERROR
    !running -> McpPillStatus.STOPPED
    busy -> McpPillStatus.BUSY
    lanEnabled -> McpPillStatus.RUNNING_LAN
    else -> McpPillStatus.RUNNING
}
