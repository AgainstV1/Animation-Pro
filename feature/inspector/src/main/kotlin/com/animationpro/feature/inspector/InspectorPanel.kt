package com.animationpro.feature.inspector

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animationpro.core.designsystem.AnDimens
import com.animationpro.core.designsystem.AnTheme
import com.animationpro.core.designsystem.AnTypography
import com.animationpro.core.designsystem.HotTextNumberField
import com.animationpro.core.designsystem.StudioAxis
import com.animationpro.core.designsystem.StudioIcon
import com.animationpro.core.designsystem.StudioIconView
import com.animationpro.core.designsystem.StudioPanelHeader
import com.animationpro.core.designsystem.StudioSectionDivider
import com.animationpro.core.model.RenderEngine
import com.animationpro.core.model.RenderJobState
import com.animationpro.core.model.SceneObjectSummary

enum class InspectorTab(val label: String) {
    TRANSFORM("Transform"),
    MODIFIERS("Modifiers"),
    MATERIAL("Material"),
    LIGHTING("Light/Cam"),
    RENDER("Render MP4"),
}

@Immutable
data class MaterialParamsState(
    val materialName: String = "Material",
    val baseColorR: Double = 0.8,
    val baseColorG: Double = 0.8,
    val baseColorB: Double = 0.8,
    val metallic: Double = 0.0,
    val roughness: Double = 0.45,
    val emissionStrength: Double = 0.0,
    val alpha: Double = 1.0,
)

@Immutable
data class LightingCameraState(
    val lightEnergy: Double = 250.0,
    val lightColorR: Double = 1.0,
    val lightColorG: Double = 0.96,
    val lightColorB: Double = 0.92,
    val focalLengthMm: Double = 50.0,
    val clipEnd: Double = 1000.0,
)

@Immutable
data class RenderConfigState(
    val engine: RenderEngine = RenderEngine.BLENDER_EEVEE,
    val width: Int = 1280,
    val height: Int = 720,
    val fps: Int = 30,
    val frameStart: Int = 1,
    val frameEnd: Int = 120,
    val samples: Int = 32,
    val outputName: String = "animation_out.mp4",
)

/**
 * Tabbed Adobe-style Properties Inspector with Transform (`HotTextNumberField` + `AxisBadge`),
 * Modifiers, Principled BSDF Material controls (Blender 5.3.1 — no `use_nodes`),
 * Lighting/Camera settings, and Render / MP4 Export panel.
 */
@Composable
fun InspectorPanel(
    selectedObject: SceneObjectSummary?,
    modifiers: List<String>,
    materialParams: MaterialParamsState,
    lightingCamera: LightingCameraState,
    renderConfig: RenderConfigState,
    activeRenderJob: RenderJobState?,
    initialTab: InspectorTab = InspectorTab.TRANSFORM,
    onTransformChange: (location: List<Double>, rotationDeg: List<Double>, scale: List<Double>) -> Unit,
    onAddModifier: (modifierType: String) -> Unit,
    onRemoveModifier: (modifierName: String) -> Unit,
    onMaterialChange: (MaterialParamsState) -> Unit,
    onLightingCameraChange: (LightingCameraState) -> Unit,
    onRenderConfigChange: (RenderConfigState) -> Unit,
    onStartRenderMp4: () -> Unit,
    onCancelRender: (jobId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgPanel),
    ) {
        StudioPanelHeader(
            title = "Inspector",
            leadingIcon = StudioIcon.Inspector,
        )

        // Sub-tab strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.bgPanelDeep)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = AnDimens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InspectorTab.entries.forEach { tab ->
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

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(AnDimens.SpaceMd),
            verticalArrangement = Arrangement.spacedBy(AnDimens.SpaceMd),
        ) {
            when (activeTab) {
                InspectorTab.TRANSFORM -> TransformSection(
                    obj = selectedObject,
                    onTransformChange = onTransformChange,
                )
                InspectorTab.MODIFIERS -> ModifiersSection(
                    selectedObjectName = selectedObject?.name,
                    modifiers = modifiers,
                    onAddModifier = onAddModifier,
                    onRemoveModifier = onRemoveModifier,
                )
                InspectorTab.MATERIAL -> MaterialSection(
                    params = materialParams,
                    onChange = onMaterialChange,
                )
                InspectorTab.LIGHTING -> LightingCameraSection(
                    params = lightingCamera,
                    onChange = onLightingCameraChange,
                )
                InspectorTab.RENDER -> RenderMp4Section(
                    config = renderConfig,
                    activeJob = activeRenderJob,
                    onConfigChange = onRenderConfigChange,
                    onStartRender = onStartRenderMp4,
                    onCancelRender = onCancelRender,
                )
            }
        }
    }
}

@Composable
private fun TransformSection(
    obj: SceneObjectSummary?,
    onTransformChange: (List<Double>, List<Double>, List<Double>) -> Unit,
) {
    val colors = AnTheme.colors
    if (obj == null) {
        Text(
            text = "Select an object in the Outliner or viewport to edit transforms.",
            color = colors.textSecondary,
            style = AnTypography.Body,
        )
        return
    }

    // Selected object pill
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .background(colors.selectionActive.copy(alpha = 0.14f))
            .border(AnDimens.Hairline, colors.selectionActive.copy(alpha = 0.6f), RoundedCornerShape(AnDimens.RadiusMd))
            .padding(horizontal = AnDimens.SpaceMd, vertical = AnDimens.SpaceSm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = obj.name,
            color = colors.selectionActive,
            style = AnTypography.Title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = obj.type.name,
            color = colors.textSecondary,
            style = AnTypography.Badge,
        )
    }

    val loc = obj.location.padTo3(0.0)
    val rot = obj.rotationDeg.padTo3(0.0)
    val scl = obj.scale.padTo3(1.0)

    Vector3Group(
        title = "LOCATION (m)",
        values = loc,
        suffix = "m",
        sensitivity = 0.05,
        onValuesChange = { onTransformChange(it, rot, scl) },
    )
    Vector3Group(
        title = "ROTATION (°)",
        values = rot,
        suffix = "°",
        sensitivity = 0.5,
        onValuesChange = { onTransformChange(loc, it, scl) },
    )
    Vector3Group(
        title = "SCALE",
        values = scl,
        suffix = "x",
        sensitivity = 0.02,
        minValue = 0.001,
        onValuesChange = { onTransformChange(loc, rot, it) },
    )
}

@Composable
private fun Vector3Group(
    title: String,
    values: List<Double>,
    suffix: String,
    sensitivity: Double,
    minValue: Double? = null,
    onValuesChange: (List<Double>) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(AnDimens.SpaceXs)) {
        Text(
            text = title,
            color = AnTheme.colors.textTertiary,
            style = AnTypography.Badge,
        )
        HotTextNumberField(
            value = values[0],
            axis = StudioAxis.X,
            suffix = suffix,
            sensitivity = sensitivity,
            minValue = minValue,
            onValueChange = { onValuesChange(listOf(it, values[1], values[2])) },
        )
        HotTextNumberField(
            value = values[1],
            axis = StudioAxis.Y,
            suffix = suffix,
            sensitivity = sensitivity,
            minValue = minValue,
            onValueChange = { onValuesChange(listOf(values[0], it, values[2])) },
        )
        HotTextNumberField(
            value = values[2],
            axis = StudioAxis.Z,
            suffix = suffix,
            sensitivity = sensitivity,
            minValue = minValue,
            onValueChange = { onValuesChange(listOf(values[0], values[1], it)) },
        )
    }
}

@Composable
private fun ModifiersSection(
    selectedObjectName: String?,
    modifiers: List<String>,
    onAddModifier: (String) -> Unit,
    onRemoveModifier: (String) -> Unit,
) {
    val colors = AnTheme.colors
    if (selectedObjectName == null) {
        Text(
            text = "Select a mesh object to manage modifiers.",
            color = colors.textSecondary,
            style = AnTypography.Body,
        )
        return
    }

    Text(
        text = "ADD MODIFIER",
        color = colors.textTertiary,
        style = AnTypography.Badge,
    )
    val presets = listOf(
        "SUBSURF" to "Subsurf",
        "BEVEL" to "Bevel",
        "MIRROR" to "Mirror",
        "SOLIDIFY" to "Solidify",
        "ARRAY" to "Array",
    )
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceXs),
    ) {
        presets.forEach { (type, label) ->
            CompactChipButton(label = "+ $label", onClick = { onAddModifier(type) })
        }
    }

    StudioSectionDivider()

    Text(
        text = "ACTIVE STACK (${modifiers.size})",
        color = colors.textTertiary,
        style = AnTypography.Badge,
    )
    if (modifiers.isEmpty()) {
        Text(
            text = "No modifiers on $selectedObjectName.",
            color = colors.textSecondary,
            style = AnTypography.Caption,
        )
    } else {
        modifiers.forEach { mod ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.bgControl)
                    .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
                    .padding(start = AnDimens.SpaceMd, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = mod,
                    color = colors.textPrimary,
                    style = AnTypography.Body,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = AnDimens.TouchTargetMin, minHeight = AnDimens.TouchTargetMin)
                        .clickable { onRemoveModifier(mod) },
                    contentAlignment = Alignment.Center,
                ) {
                    StudioIconView(
                        icon = StudioIcon.Close,
                        tint = colors.danger,
                        size = 16.dp,
                        contentDescription = "Remove modifier $mod",
                    )
                }
            }
        }
    }
}

@Composable
private fun MaterialSection(
    params: MaterialParamsState,
    onChange: (MaterialParamsState) -> Unit,
) {
    val colors = AnTheme.colors
    Text(
        text = "PRINCIPLED BSDF · ${params.materialName}",
        color = colors.textTertiary,
        style = AnTypography.Badge,
    )

    // Live color swatch preview
    val swatchColor = Color(
        red = params.baseColorR.toFloat().coerceIn(0f, 1f),
        green = params.baseColorG.toFloat().coerceIn(0f, 1f),
        blue = params.baseColorB.toFloat().coerceIn(0f, 1f),
        alpha = params.alpha.toFloat().coerceIn(0f, 1f),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(AnDimens.RadiusMd))
                .background(swatchColor)
                .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd)),
        )
        Text(
            text = "Base Color (Blender 5.3 node tree)",
            color = colors.textSecondary,
            style = AnTypography.Caption,
        )
    }

    HotTextNumberField(
        label = "Red",
        value = params.baseColorR,
        minValue = 0.0,
        maxValue = 1.0,
        sensitivity = 0.01,
        onValueChange = { onChange(params.copy(baseColorR = it)) },
    )
    HotTextNumberField(
        label = "Green",
        value = params.baseColorG,
        minValue = 0.0,
        maxValue = 1.0,
        sensitivity = 0.01,
        onValueChange = { onChange(params.copy(baseColorG = it)) },
    )
    HotTextNumberField(
        label = "Blue",
        value = params.baseColorB,
        minValue = 0.0,
        maxValue = 1.0,
        sensitivity = 0.01,
        onValueChange = { onChange(params.copy(baseColorB = it)) },
    )

    StudioSectionDivider()

    HotTextNumberField(
        label = "Metallic",
        value = params.metallic,
        minValue = 0.0,
        maxValue = 1.0,
        sensitivity = 0.01,
        onValueChange = { onChange(params.copy(metallic = it)) },
    )
    HotTextNumberField(
        label = "Roughness",
        value = params.roughness,
        minValue = 0.0,
        maxValue = 1.0,
        sensitivity = 0.01,
        onValueChange = { onChange(params.copy(roughness = it)) },
    )
    HotTextNumberField(
        label = "Emission",
        value = params.emissionStrength,
        minValue = 0.0,
        maxValue = 100.0,
        sensitivity = 0.2,
        onValueChange = { onChange(params.copy(emissionStrength = it)) },
    )
    HotTextNumberField(
        label = "Alpha",
        value = params.alpha,
        minValue = 0.0,
        maxValue = 1.0,
        sensitivity = 0.01,
        onValueChange = { onChange(params.copy(alpha = it)) },
    )
}

@Composable
private fun LightingCameraSection(
    params: LightingCameraState,
    onChange: (LightingCameraState) -> Unit,
) {
    val colors = AnTheme.colors
    Text(
        text = "LIGHT SETTINGS",
        color = colors.textTertiary,
        style = AnTypography.Badge,
    )
    HotTextNumberField(
        label = "Energy",
        value = params.lightEnergy,
        suffix = " W",
        minValue = 0.0,
        sensitivity = 5.0,
        onValueChange = { onChange(params.copy(lightEnergy = it)) },
    )
    HotTextNumberField(
        label = "Temp R",
        value = params.lightColorR,
        minValue = 0.0,
        maxValue = 1.0,
        sensitivity = 0.01,
        onValueChange = { onChange(params.copy(lightColorR = it)) },
    )
    HotTextNumberField(
        label = "Temp G",
        value = params.lightColorG,
        minValue = 0.0,
        maxValue = 1.0,
        sensitivity = 0.01,
        onValueChange = { onChange(params.copy(lightColorG = it)) },
    )
    HotTextNumberField(
        label = "Temp B",
        value = params.lightColorB,
        minValue = 0.0,
        maxValue = 1.0,
        sensitivity = 0.01,
        onValueChange = { onChange(params.copy(lightColorB = it)) },
    )

    StudioSectionDivider()

    Text(
        text = "CAMERA LENS",
        color = colors.textTertiary,
        style = AnTypography.Badge,
    )
    HotTextNumberField(
        label = "Focal Length",
        value = params.focalLengthMm,
        suffix = " mm",
        minValue = 10.0,
        maxValue = 300.0,
        sensitivity = 0.5,
        onValueChange = { onChange(params.copy(focalLengthMm = it)) },
    )
    HotTextNumberField(
        label = "Clip End",
        value = params.clipEnd,
        suffix = " m",
        minValue = 1.0,
        sensitivity = 10.0,
        onValueChange = { onChange(params.copy(clipEnd = it)) },
    )
}

@Composable
private fun RenderMp4Section(
    config: RenderConfigState,
    activeJob: RenderJobState?,
    onConfigChange: (RenderConfigState) -> Unit,
    onStartRender: () -> Unit,
    onCancelRender: (String) -> Unit,
) {
    val colors = AnTheme.colors

    Text(
        text = "RENDER ENGINE",
        color = colors.textTertiary,
        style = AnTypography.Badge,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm)) {
        RenderEngine.entries.forEach { engine ->
            val selected = config.engine == engine
            CompactChipButton(
                label = engine.displayName,
                selected = selected,
                onClick = { onConfigChange(config.copy(engine = engine)) },
                modifier = Modifier.weight(1f),
            )
        }
    }

    Text(
        text = "RESOLUTION PRESETS",
        color = colors.textTertiary,
        style = AnTypography.Badge,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceXs)) {
        CompactChipButton(
            label = "720p",
            selected = config.width == 1280 && config.height == 720,
            onClick = { onConfigChange(config.copy(width = 1280, height = 720)) },
            modifier = Modifier.weight(1f),
        )
        CompactChipButton(
            label = "1080p",
            selected = config.width == 1920 && config.height == 1080,
            onClick = { onConfigChange(config.copy(width = 1920, height = 1080)) },
            modifier = Modifier.weight(1f),
        )
        CompactChipButton(
            label = "4K",
            selected = config.width == 3840 && config.height == 2160,
            onClick = { onConfigChange(config.copy(width = 3840, height = 2160)) },
            modifier = Modifier.weight(1f),
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm)) {
        HotTextNumberField(
            label = "W",
            value = config.width.toDouble(),
            decimals = 0,
            sensitivity = 4.0,
            minValue = 320.0,
            maxValue = 4096.0,
            onValueChange = { onConfigChange(config.copy(width = it.toInt())) },
            modifier = Modifier.weight(1f),
        )
        HotTextNumberField(
            label = "H",
            value = config.height.toDouble(),
            decimals = 0,
            sensitivity = 4.0,
            minValue = 240.0,
            maxValue = 4096.0,
            onValueChange = { onConfigChange(config.copy(height = it.toInt())) },
            modifier = Modifier.weight(1f),
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm)) {
        HotTextNumberField(
            label = "FPS",
            value = config.fps.toDouble(),
            decimals = 0,
            sensitivity = 0.5,
            minValue = 1.0,
            maxValue = 120.0,
            onValueChange = { onConfigChange(config.copy(fps = it.toInt())) },
            modifier = Modifier.weight(1f),
        )
        HotTextNumberField(
            label = "Samples",
            value = config.samples.toDouble(),
            decimals = 0,
            sensitivity = 1.0,
            minValue = 1.0,
            maxValue = 2048.0,
            onValueChange = { onConfigChange(config.copy(samples = it.toInt())) },
            modifier = Modifier.weight(1f),
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm)) {
        HotTextNumberField(
            label = "Start",
            value = config.frameStart.toDouble(),
            decimals = 0,
            sensitivity = 1.0,
            minValue = 1.0,
            onValueChange = { onConfigChange(config.copy(frameStart = it.toInt())) },
            modifier = Modifier.weight(1f),
        )
        HotTextNumberField(
            label = "End",
            value = config.frameEnd.toDouble(),
            decimals = 0,
            sensitivity = 1.0,
            minValue = config.frameStart.toDouble(),
            onValueChange = { onConfigChange(config.copy(frameEnd = it.toInt())) },
            modifier = Modifier.weight(1f),
        )
    }

    // Output encoding badge
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .background(colors.bgPanelDeep)
            .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
            .padding(AnDimens.SpaceSm),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "FFMPEG · MPEG4 / H.264",
            color = colors.textSecondary,
            style = AnTypography.TimecodeCompact,
        )
        Text(
            text = config.outputName,
            color = colors.textPrimary,
            style = AnTypography.TimecodeCompact,
            maxLines = 1,
        )
    }

    // Active render job card
    if (activeJob != null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(AnDimens.RadiusMd))
                .background(colors.bgPanelDeep)
                .border(
                    AnDimens.Hairline,
                    when {
                        activeJob.error != null -> colors.danger
                        activeJob.isCompleted -> colors.success
                        else -> colors.accentBlue
                    },
                    RoundedCornerShape(AnDimens.RadiusMd),
                )
                .padding(AnDimens.SpaceMd),
            verticalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = activeJob.status.uppercase(),
                    color = when {
                        activeJob.error != null -> colors.danger
                        activeJob.isCompleted -> colors.success
                        else -> colors.accentBlue
                    },
                    style = AnTypography.Badge,
                )
                Text(
                    text = "${activeJob.currentFrame} / ${activeJob.totalFrames}",
                    color = colors.textPrimary,
                    style = AnTypography.TimecodeCompact,
                )
            }
            LinearProgressIndicator(
                progress = { activeJob.progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = if (activeJob.isCompleted) colors.success else colors.accentBlue,
                trackColor = colors.bgControl,
            )
            if (activeJob.error != null) {
                Text(
                    text = activeJob.error!!,
                    color = colors.danger,
                    style = AnTypography.Caption,
                )
            }
            if (!activeJob.outputPath.isNullOrBlank()) {
                Text(
                    text = activeJob.outputPath!!,
                    color = colors.textSecondary,
                    style = AnTypography.TimecodeCompact,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (activeJob.isActive) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                        .clip(RoundedCornerShape(AnDimens.RadiusMd))
                        .background(colors.danger.copy(alpha = 0.2f))
                        .border(AnDimens.Hairline, colors.danger, RoundedCornerShape(AnDimens.RadiusMd))
                        .clickable { onCancelRender(activeJob.jobId) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Cancel Render",
                        color = colors.danger,
                        style = AnTypography.Label,
                    )
                }
            }
        }
    }

    // Primary Export MP4 CTA
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .background(if (activeJob?.isActive == true) colors.bgControl else colors.accentBlue)
            .clickable(enabled = activeJob?.isActive != true, role = Role.Button, onClick = onStartRender)
            .padding(horizontal = AnDimens.SpaceMd),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        StudioIconView(
            icon = StudioIcon.Render,
            tint = colors.textOnAccent,
            size = 18.dp,
        )
        Spacer(modifier = Modifier.width(AnDimens.SpaceSm))
        Text(
            text = if (activeJob?.isActive == true) "Rendering MP4…" else "Export MP4",
            color = colors.textOnAccent,
            style = AnTypography.Title,
        )
    }
}

@Composable
private fun CompactChipButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val colors = AnTheme.colors
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .background(if (selected) colors.accentBlue.copy(alpha = 0.25f) else colors.bgControl)
            .border(
                width = AnDimens.Hairline,
                color = if (selected) colors.accentBlue else colors.border,
                shape = RoundedCornerShape(AnDimens.RadiusMd),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = AnDimens.SpaceSm),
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

private fun List<Double>.padTo3(defaultValue: Double): List<Double> =
    listOf(
        getOrElse(0) { defaultValue },
        getOrElse(1) { defaultValue },
        getOrElse(2) { defaultValue },
    )
