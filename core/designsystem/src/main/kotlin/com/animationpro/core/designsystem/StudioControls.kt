package com.animationpro.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Axis identifier for color-coded transform badges and hot-text numeric fields.
 */
enum class StudioAxis(val label: String) {
    X("X"),
    Y("Y"),
    Z("Z"),
}

/**
 * Visual status state for [McpStatusPill].
 */
enum class McpPillStatus {
    RUNNING,
    RUNNING_LAN,
    BUSY,
    STOPPED,
    ERROR,
}

/**
 * Drag orientation for [CollapsibleSplitter].
 */
enum class SplitterOrientation {
    /** Vertical divider separating left/right panes (horizontal drag). */
    VERTICAL,

    /** Horizontal divider separating top/bottom panes (vertical drag). */
    HORIZONTAL,
}

/**
 * Crisp `0.75.dp` Adobe-style hairline divider separating studio panels and sections.
 */
@Composable
fun StudioSectionDivider(
    modifier: Modifier = Modifier,
    vertical: Boolean = false,
    color: Color = AnTheme.colors.border,
) {
    val sizeModifier = if (vertical) {
        modifier
            .fillMaxHeight()
            .width(AnDimens.Hairline)
    } else {
        modifier
            .fillMaxWidth()
            .height(AnDimens.Hairline)
    }
    Box(modifier = sizeModifier.background(color))
}

/**
 * Color-coded axis chip (`X` `#E05252`, `Y` `#34C77B`, `Z` `#4B8CF5`).
 */
@Composable
fun AxisBadge(
    axis: StudioAxis,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    val axisColor = when (axis) {
        StudioAxis.X -> colors.axisX
        StudioAxis.Y -> colors.axisY
        StudioAxis.Z -> colors.axisZ
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(AnDimens.RadiusSm))
            .background(axisColor.copy(alpha = 0.2f))
            .border(AnDimens.Hairline, axisColor.copy(alpha = 0.7f), RoundedCornerShape(AnDimens.RadiusSm))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = axis.label,
            color = axisColor,
            style = AnTypography.Badge,
        )
    }
}

/**
 * Adobe-style dock panel header with title, optional leading icon, collapse toggle (`48.dp` target),
 * and trailing actions slot.
 */
@Composable
fun StudioPanelHeader(
    title: String,
    modifier: Modifier = Modifier,
    leadingIcon: StudioIcon? = null,
    collapsed: Boolean = false,
    onToggleCollapse: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = AnTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                .background(colors.bgPanelHeader)
                .padding(horizontal = AnDimens.SpaceSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onToggleCollapse != null) {
                Box(
                    modifier = Modifier
                        .size(AnDimens.TouchTargetMin)
                        .clip(RoundedCornerShape(AnDimens.RadiusMd))
                        .clickable(
                            role = Role.Button,
                            onClick = onToggleCollapse,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    StudioIconView(
                        icon = if (collapsed) StudioIcon.Expand else StudioIcon.Collapse,
                        tint = colors.textSecondary,
                        size = 16.dp,
                        contentDescription = if (collapsed) "Expand $title" else "Collapse $title",
                    )
                }
            }
            if (leadingIcon != null) {
                StudioIconView(
                    icon = leadingIcon,
                    tint = colors.textSecondary,
                    size = 16.dp,
                )
                Spacer(modifier = Modifier.width(AnDimens.SpaceXs))
            }
            Text(
                text = title.uppercase(),
                color = colors.textPrimary,
                style = AnTypography.PanelHeader,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceXs),
                content = actions,
            )
        }
        StudioSectionDivider()
    }
}

/**
 * Compact Adobe-style workspace mode pill with `48.dp` minimum touch height.
 */
@Composable
fun WorkspaceTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: StudioIcon? = null,
    accentColor: Color = AnTheme.colors.accentBlue,
) {
    val colors = AnTheme.colors
    val containerColor = if (selected) accentColor.copy(alpha = 0.2f) else Color.Transparent
    val borderColor = if (selected) accentColor else Color.Transparent
    val textColor = if (selected) colors.textPrimary else colors.textSecondary

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(AnDimens.RadiusMd))
                .background(containerColor)
                .border(AnDimens.Hairline, borderColor, RoundedCornerShape(AnDimens.RadiusMd))
                .padding(horizontal = AnDimens.SpaceMd, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceXs),
        ) {
            if (icon != null) {
                StudioIconView(
                    icon = icon,
                    tint = if (selected) accentColor else colors.textSecondary,
                    size = 15.dp,
                )
            }
            Text(
                text = label,
                color = textColor,
                style = AnTypography.Label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * In-app MCP server status pill for the top studio bar.
 * Shows green/amber/red status dot, port label, optional `LAN` badge, and busy queue count.
 */
@Composable
fun McpStatusPill(
    status: McpPillStatus,
    port: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    lanEnabled: Boolean = false,
    queueDepth: Int = 0,
) {
    val colors = AnTheme.colors
    val dotColor = when (status) {
        McpPillStatus.RUNNING, McpPillStatus.RUNNING_LAN -> colors.success
        McpPillStatus.BUSY -> colors.warning
        McpPillStatus.STOPPED, McpPillStatus.ERROR -> colors.danger
    }
    val statusText = when (status) {
        McpPillStatus.RUNNING, McpPillStatus.RUNNING_LAN -> "MCP :$port"
        McpPillStatus.BUSY -> "MCP :$port ($queueDepth)"
        McpPillStatus.STOPPED -> "MCP OFF"
        McpPillStatus.ERROR -> "MCP ERR"
    }

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(AnDimens.RadiusPill))
                .background(colors.bgControl)
                .border(AnDimens.Hairline, dotColor.copy(alpha = 0.55f), RoundedCornerShape(AnDimens.RadiusPill))
                .padding(horizontal = AnDimens.SpaceMd, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = statusText,
                color = colors.textPrimary,
                style = AnTypography.TimecodeCompact,
                maxLines = 1,
            )
            if (lanEnabled || status == McpPillStatus.RUNNING_LAN) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(AnDimens.RadiusSm))
                        .background(colors.warning.copy(alpha = 0.2f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = "LAN",
                        color = colors.warning,
                        style = AnTypography.Badge,
                    )
                }
            }
        }
    }
}

/**
 * Pure helper to clamp and step a numeric value for [HotTextNumberField].
 */
fun clampScrubValue(
    baseValue: Double,
    deltaPx: Float,
    sensitivity: Double,
    minValue: Double?,
    maxValue: Double?,
): Double {
    val raw = baseValue + (deltaPx * sensitivity)
    val lowerClamped = if (minValue != null) raw.coerceAtLeast(minValue) else raw
    return if (maxValue != null) lowerClamped.coerceAtMost(maxValue) else lowerClamped
}

/**
 * Adobe-style drag-scrubbable numeric readout ("hot text") with `tnum` monospace font.
 * Drag horizontally to scrub continuously; tap to enter an exact numeric value via keyboard.
 */
@Composable
fun HotTextNumberField(
    value: Double,
    onValueChange: (Double) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    axis: StudioAxis? = null,
    suffix: String = "",
    decimals: Int = 2,
    sensitivity: Double = 0.05,
    minValue: Double? = null,
    maxValue: Double? = null,
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
) {
    val colors = AnTheme.colors
    var isEditing by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var textBuffer by remember { mutableStateOf("") }
    var scrubValue by remember { mutableDoubleStateOf(value) }

    val latestValue by rememberUpdatedState(value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)

    val borderColor = when {
        isEditing || isDragging -> colors.borderFocus
        else -> colors.border
    }

    val valueColor = when (axis) {
        StudioAxis.X -> colors.axisX
        StudioAxis.Y -> colors.axisY
        StudioAxis.Z -> colors.axisZ
        null -> colors.textPrimary
    }

    fun commitText() {
        val cleaned = textBuffer.replace(suffix, "").trim()
        val parsed = cleaned.toDoubleOrNull()
        if (parsed != null) {
            val clamped = clampScrubValue(parsed, 0f, 0.0, minValue, maxValue)
            latestOnValueChange(clamped)
        }
        isEditing = false
    }

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
            .pointerInput(isEditing, sensitivity, minValue, maxValue) {
                if (isEditing) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = {
                        isDragging = true
                        scrubValue = latestValue
                        latestOnDragStart()
                    },
                    onDragEnd = {
                        isDragging = false
                        latestOnDragEnd()
                    },
                    onDragCancel = {
                        isDragging = false
                        latestOnDragEnd()
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        scrubValue = clampScrubValue(
                            baseValue = scrubValue,
                            deltaPx = dragAmount,
                            sensitivity = sensitivity,
                            minValue = minValue,
                            maxValue = maxValue,
                        )
                        latestOnValueChange(scrubValue)
                    },
                )
            }
            .clickable(enabled = !isEditing) {
                textBuffer = AnTypography.formatTransformValue(latestValue, decimals)
                isEditing = true
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(AnDimens.RadiusSm))
                .background(colors.bgControl)
                .border(AnDimens.Hairline, borderColor, RoundedCornerShape(AnDimens.RadiusSm))
                .padding(horizontal = AnDimens.SpaceSm, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (axis != null) {
                AxisBadge(axis = axis)
            } else if (label != null) {
                Text(
                    text = label,
                    color = colors.textSecondary,
                    style = AnTypography.Caption,
                    maxLines = 1,
                )
            }

            if (isEditing) {
                BasicTextField(
                    value = textBuffer,
                    onValueChange = { textBuffer = it },
                    singleLine = true,
                    textStyle = AnTypography.NumericValue.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.borderFocus),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { commitText() },
                    ),
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = AnTypography.formatTransformValue(value, decimals, suffix),
                    color = valueColor,
                    style = AnTypography.NumericValue,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Draggable dock splitter with a guaranteed `>= 48.dp` tablet touch hit zone
 * and a crisp `0.75.dp` visible hairline with centered grip pill.
 */
@Composable
fun CollapsibleSplitter(
    orientation: SplitterOrientation,
    onDragDelta: (Float) -> Unit,
    modifier: Modifier = Modifier,
    hitZoneSize: Dp = AnDimens.TouchTargetMin,
    lineColor: Color = AnTheme.colors.border,
    gripColor: Color = AnTheme.colors.textTertiary,
) {
    val safeHitZone = hitZoneSize.coerceAtLeast(AnDimens.TouchTargetMin)
    var isDragging by remember { mutableStateOf(false) }
    val latestOnDragDelta by rememberUpdatedState(onDragDelta)
    val activeLineColor = if (isDragging) AnTheme.colors.borderFocus else lineColor
    val activeGripColor = if (isDragging) AnTheme.colors.borderFocus else gripColor

    if (orientation == SplitterOrientation.VERTICAL) {
        Box(
            modifier = modifier
                .fillMaxHeight()
                .width(safeHitZone)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { isDragging = true },
                        onDragEnd = { isDragging = false },
                        onDragCancel = { isDragging = false },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            latestOnDragDelta(dragAmount)
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(AnDimens.Hairline)
                    .background(activeLineColor),
            )
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(32.dp)
                    .clip(RoundedCornerShape(AnDimens.RadiusPill))
                    .background(activeGripColor.copy(alpha = if (isDragging) 0.9f else 0.5f)),
            )
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(safeHitZone)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { isDragging = true },
                        onDragEnd = { isDragging = false },
                        onDragCancel = { isDragging = false },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            latestOnDragDelta(dragAmount)
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(AnDimens.Hairline)
                    .background(activeLineColor),
            )
            Box(
                modifier = Modifier
                    .width(32.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(AnDimens.RadiusPill))
                    .background(activeGripColor.copy(alpha = if (isDragging) 0.9f else 0.5f)),
            )
        }
    }
}
