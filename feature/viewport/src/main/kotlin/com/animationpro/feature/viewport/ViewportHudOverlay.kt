package com.animationpro.feature.viewport

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animationpro.core.designsystem.AnDimens
import com.animationpro.core.designsystem.AnTheme
import com.animationpro.core.designsystem.AnTypography
import com.animationpro.core.designsystem.StudioIcon
import com.animationpro.core.designsystem.StudioIconView
import com.animationpro.core.model.InteractionMode
import com.animationpro.core.model.ShadingMode

/**
 * Latchable touch/stylus modifier keys forwarded to Blender's viewport input pipeline.
 */
@Immutable
data class ModifierLatchState(
    val shift: Boolean = false,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
)

/**
 * Floating translucent HUD overlay positioned around the edges of the live Blender 5.3.1
 * Vulkan viewport.
 *
 * The center of the `Box` intentionally has NO background, clickable, or pointerInput
 * modifier so all pan/orbit/zoom/sculpt touches pass straight through to `ANativeWindow`.
 */
@Composable
fun ViewportHudOverlay(
    shadingMode: ShadingMode,
    interactionMode: InteractionMode,
    selectedObjectName: String?,
    showOverlays: Boolean,
    showGizmos: Boolean,
    cameraViewActive: Boolean,
    modifierLatch: ModifierLatchState,
    onShadingModeSelected: (ShadingMode) -> Unit,
    onToggleOverlays: () -> Unit,
    onToggleGizmos: () -> Unit,
    onToggleCameraView: () -> Unit,
    onAiSnapshotClick: () -> Unit,
    onToggleShift: () -> Unit,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors

    Box(modifier = modifier.fillMaxSize()) {
        // Top-left compact mode & selection readout pill
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(AnDimens.SpaceSm)
                .clip(RoundedCornerShape(AnDimens.RadiusMd))
                .background(colors.hudSurface)
                .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
                .padding(horizontal = AnDimens.SpaceMd, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
        ) {
            Text(
                text = interactionMode.name.lowercase().replaceFirstChar { it.uppercase() },
                color = colors.accentBlue,
                style = AnTypography.Badge,
                maxLines = 1,
            )
            if (!selectedObjectName.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .background(colors.border)
                        .padding(horizontal = 0.5.dp, vertical = 6.dp),
                )
                Text(
                    text = selectedObjectName,
                    color = colors.textPrimary,
                    style = AnTypography.Caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Top-right floating viewport controls
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(AnDimens.SpaceSm)
                .clip(RoundedCornerShape(AnDimens.RadiusLg))
                .background(colors.hudSurface)
                .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusLg))
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            HudShadingPill(
                label = "Wire",
                selected = shadingMode == ShadingMode.WIREFRAME,
                onClick = { onShadingModeSelected(ShadingMode.WIREFRAME) },
            )
            HudShadingPill(
                label = "Solid",
                selected = shadingMode == ShadingMode.SOLID,
                onClick = { onShadingModeSelected(ShadingMode.SOLID) },
            )
            HudShadingPill(
                label = "Material",
                selected = shadingMode == ShadingMode.MATERIAL_PREVIEW,
                onClick = { onShadingModeSelected(ShadingMode.MATERIAL_PREVIEW) },
            )
            HudShadingPill(
                label = "Rendered",
                selected = shadingMode == ShadingMode.RENDERED,
                onClick = { onShadingModeSelected(ShadingMode.RENDERED) },
            )

            HudDivider()

            HudToggleButton(
                label = "OV",
                selected = showOverlays,
                contentDescription = "Toggle Viewport Overlays",
                onClick = onToggleOverlays,
            )
            HudToggleButton(
                label = "GZ",
                selected = showGizmos,
                contentDescription = "Toggle Transform Gizmos",
                onClick = onToggleGizmos,
            )
            HudIconToggleButton(
                icon = StudioIcon.Camera,
                selected = cameraViewActive,
                contentDescription = "Toggle Camera View",
                onClick = onToggleCameraView,
            )

            HudDivider()

            // AI Snapshot action pill
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clickable(role = Role.Button, onClick = onAiSnapshotClick)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(AnDimens.RadiusMd))
                        .background(colors.aiViolet.copy(alpha = 0.2f))
                        .border(AnDimens.Hairline, colors.aiViolet.copy(alpha = 0.7f), RoundedCornerShape(AnDimens.RadiusMd))
                        .padding(horizontal = AnDimens.SpaceSm, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    StudioIconView(
                        icon = StudioIcon.Sparkle,
                        tint = colors.aiViolet,
                        size = 15.dp,
                    )
                    Text(
                        text = "AI Snap",
                        color = colors.textPrimary,
                        style = AnTypography.Caption,
                        maxLines = 1,
                    )
                }
            }
        }

        // Bottom-left touch/stylus modifier latch pills
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(AnDimens.SpaceSm)
                .clip(RoundedCornerShape(AnDimens.RadiusLg))
                .background(colors.hudSurface)
                .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusLg))
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            HudToggleButton(
                label = "Shift",
                selected = modifierLatch.shift,
                accentColor = colors.selectionActive,
                contentDescription = "Latch Shift modifier",
                onClick = onToggleShift,
            )
            HudToggleButton(
                label = "Ctrl",
                selected = modifierLatch.ctrl,
                accentColor = colors.selectionActive,
                contentDescription = "Latch Ctrl modifier",
                onClick = onToggleCtrl,
            )
            HudToggleButton(
                label = "Alt",
                selected = modifierLatch.alt,
                accentColor = colors.selectionActive,
                contentDescription = "Latch Alt modifier",
                onClick = onToggleAlt,
            )
        }
    }
}

@Composable
private fun HudShadingPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = AnTheme.colors
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = AnDimens.TouchTargetMin, minHeight = AnDimens.TouchTargetMin)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(AnDimens.RadiusMd))
                .background(if (selected) colors.accentBlue.copy(alpha = 0.28f) else Color.Transparent)
                .border(
                    width = AnDimens.Hairline,
                    color = if (selected) colors.accentBlue else Color.Transparent,
                    shape = RoundedCornerShape(AnDimens.RadiusMd),
                )
                .padding(horizontal = AnDimens.SpaceSm, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = if (selected) colors.textPrimary else colors.textSecondary,
                style = AnTypography.Caption,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun HudToggleButton(
    label: String,
    selected: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    accentColor: Color = AnTheme.colors.accentBlue,
) {
    val colors = AnTheme.colors
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = AnDimens.TouchTargetMin, minHeight = AnDimens.TouchTargetMin)
            .clickable(role = Role.Switch, onClickLabel = contentDescription, onClick = onClick)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(AnDimens.RadiusMd))
                .background(if (selected) accentColor.copy(alpha = 0.25f) else Color.Transparent)
                .border(
                    width = AnDimens.Hairline,
                    color = if (selected) accentColor else Color.Transparent,
                    shape = RoundedCornerShape(AnDimens.RadiusMd),
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = if (selected) colors.textPrimary else colors.textSecondary,
                style = AnTypography.Badge,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun HudIconToggleButton(
    icon: StudioIcon,
    selected: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val colors = AnTheme.colors
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = AnDimens.TouchTargetMin, minHeight = AnDimens.TouchTargetMin)
            .clickable(role = Role.Switch, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(AnDimens.RadiusMd))
                .background(if (selected) colors.accentBlue.copy(alpha = 0.25f) else Color.Transparent)
                .border(
                    width = AnDimens.Hairline,
                    color = if (selected) colors.accentBlue else Color.Transparent,
                    shape = RoundedCornerShape(AnDimens.RadiusMd),
                )
                .padding(6.dp),
            contentAlignment = Alignment.Center,
        ) {
            StudioIconView(
                icon = icon,
                tint = if (selected) colors.textPrimary else colors.textSecondary,
                size = 16.dp,
                contentDescription = contentDescription,
            )
        }
    }
}

@Composable
private fun HudDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .background(AnTheme.colors.border)
            .padding(horizontal = 0.5.dp, vertical = 10.dp),
    )
}
