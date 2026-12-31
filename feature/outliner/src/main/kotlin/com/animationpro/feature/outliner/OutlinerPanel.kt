package com.animationpro.feature.outliner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.animationpro.core.designsystem.StudioIcon
import com.animationpro.core.designsystem.StudioIconView
import com.animationpro.core.designsystem.StudioPanelHeader
import com.animationpro.core.designsystem.StudioSectionDivider
import com.animationpro.core.model.ObjectType
import com.animationpro.core.model.SceneObjectSummary

/**
 * Quick-add primitive types exposed by the Outliner's Add menu.
 */
enum class PrimitiveType(
    val wireName: String,
    val label: String,
) {
    CUBE("cube", "Cube"),
    SPHERE("uv_sphere", "Sphere"),
    CYLINDER("cylinder", "Cylinder"),
    CONE("cone", "Cone"),
    TORUS("torus", "Torus"),
    PLANE("plane", "Plane"),
    MONKEY("monkey", "Monkey"),
    LIGHT("light", "Light"),
    CAMERA("camera", "Camera"),
}

/**
 * Searchable Scene Outliner panel showing scene hierarchy, visibility toggles,
 * active selection highlight (`SelectionActive` `#F59E0B`), and quick Add Primitive menu.
 */
@Composable
fun OutlinerPanel(
    objects: List<SceneObjectSummary>,
    selectedObjectName: String?,
    onSelectObject: (String) -> Unit,
    onToggleVisibility: (objectName: String, visible: Boolean) -> Unit,
    onAddPrimitive: (PrimitiveType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    var searchQuery by remember { mutableStateOf("") }
    var showAddMenu by remember { mutableStateOf(false) }

    val filteredObjects = remember(objects, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) objects else objects.filter { it.name.contains(q, ignoreCase = true) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgPanel),
    ) {
        StudioPanelHeader(
            title = "Outliner",
            leadingIcon = StudioIcon.Outliner,
            actions = {
                Box {
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minWidth = AnDimens.TouchTargetMin, minHeight = AnDimens.TouchTargetMin)
                            .clip(RoundedCornerShape(AnDimens.RadiusMd))
                            .clickable(role = Role.Button) { showAddMenu = true }
                            .padding(horizontal = AnDimens.SpaceSm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        StudioIconView(
                            icon = StudioIcon.Add,
                            tint = colors.accentBlue,
                            size = 16.dp,
                            contentDescription = "Add primitive",
                        )
                        Text(
                            text = "Add",
                            color = colors.accentBlue,
                            style = AnTypography.Label,
                        )
                    }
                    DropdownMenu(
                        expanded = showAddMenu,
                        onDismissRequest = { showAddMenu = false },
                        modifier = Modifier.background(colors.bgPanelHeader),
                    ) {
                        PrimitiveType.entries.forEach { primitive ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = primitive.label,
                                        color = colors.textPrimary,
                                        style = AnTypography.Body,
                                    )
                                },
                                onClick = {
                                    showAddMenu = false
                                    onAddPrimitive(primitive)
                                },
                            )
                        }
                    }
                }
            },
        )

        // Search input
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnDimens.SpaceSm, vertical = AnDimens.SpaceSm)
                .clip(RoundedCornerShape(AnDimens.RadiusMd))
                .background(colors.bgPanelDeep)
                .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
                .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                .padding(horizontal = AnDimens.SpaceMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                textStyle = AnTypography.Body.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.borderFocus),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Filter scene objects…",
                            color = colors.textTertiary,
                            style = AnTypography.Body,
                        )
                    }
                    inner()
                },
            )
            if (searchQuery.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(AnDimens.TouchTargetMin)
                        .clickable(role = Role.Button) { searchQuery = "" },
                    contentAlignment = Alignment.Center,
                ) {
                    StudioIconView(
                        icon = StudioIcon.Close,
                        tint = colors.textSecondary,
                        size = 14.dp,
                        contentDescription = "Clear filter",
                    )
                }
            }
        }

        StudioSectionDivider()

        if (filteredObjects.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(AnDimens.SpaceLg),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (objects.isEmpty()) "No objects in scene" else "No matching objects",
                        color = colors.textSecondary,
                        style = AnTypography.Body,
                    )
                    Spacer(modifier = Modifier.height(AnDimens.SpaceSm))
                    if (objects.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                                .clip(RoundedCornerShape(AnDimens.RadiusMd))
                                .background(colors.accentBlue.copy(alpha = 0.2f))
                                .border(AnDimens.Hairline, colors.accentBlue, RoundedCornerShape(AnDimens.RadiusMd))
                                .clickable { onAddPrimitive(PrimitiveType.CUBE) }
                                .padding(horizontal = AnDimens.SpaceMd),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Add Cube",
                                color = colors.textPrimary,
                                style = AnTypography.Label,
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                items(filteredObjects, key = { it.name }) { item ->
                    val isSelected = item.name == selectedObjectName
                    OutlinerRow(
                        item = item,
                        selected = isSelected,
                        onSelect = { onSelectObject(item.name) },
                        onToggleVisibility = { onToggleVisibility(item.name, !item.visible) },
                    )
                    StudioSectionDivider(color = colors.border.copy(alpha = 0.5f))
                }
            }
        }

        // Footer count bar
        StudioSectionDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.bgPanelDeep)
                .padding(horizontal = AnDimens.SpaceMd, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${filteredObjects.size} / ${objects.size} objects",
                color = colors.textTertiary,
                style = AnTypography.TimecodeCompact,
            )
        }
    }
}

@Composable
private fun OutlinerRow(
    item: SceneObjectSummary,
    selected: Boolean,
    onSelect: () -> Unit,
    onToggleVisibility: () -> Unit,
) {
    val colors = AnTheme.colors
    val rowBg = if (selected) colors.selectionActive.copy(alpha = 0.16f) else Color.Transparent
    val nameColor = when {
        selected -> colors.selectionActive
        !item.visible -> colors.textTertiary
        else -> colors.textPrimary
    }
    val typeBadge = when (item.type) {
        ObjectType.MESH -> "M"
        ObjectType.CURVE -> "CV"
        ObjectType.LIGHT -> "L"
        ObjectType.CAMERA -> "C"
        ObjectType.ARMATURE -> "A"
        ObjectType.EMPTY -> "E"
        ObjectType.PARTICLE -> "P"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
            .background(rowBg)
            .clickable(role = Role.Button, onClick = onSelect)
            .padding(start = if (item.parentName != null) 24.dp else AnDimens.SpaceSm, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(AnDimens.RadiusPill))
                    .background(colors.selectionActive),
            )
            Spacer(modifier = Modifier.width(6.dp))
        }

        when (item.type) {
            ObjectType.CAMERA -> StudioIconView(
                icon = StudioIcon.Camera,
                tint = if (selected) colors.selectionActive else colors.textSecondary,
                size = 16.dp,
            )
            ObjectType.LIGHT -> StudioIconView(
                icon = StudioIcon.Light,
                tint = if (selected) colors.selectionActive else colors.warning,
                size = 16.dp,
            )
            else -> Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(AnDimens.RadiusSm))
                    .background(colors.bgControl)
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = typeBadge,
                    color = if (selected) colors.selectionActive else colors.textSecondary,
                    style = AnTypography.Badge,
                )
            }
        }

        Spacer(modifier = Modifier.width(AnDimens.SpaceSm))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                color = nameColor,
                style = AnTypography.Body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.parentName != null) {
                Text(
                    text = "↳ ${item.parentName}",
                    color = colors.textTertiary,
                    style = AnTypography.Caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Box(
            modifier = Modifier
                .size(AnDimens.TouchTargetMin)
                .clickable(role = Role.Switch, onClick = onToggleVisibility),
            contentAlignment = Alignment.Center,
        ) {
            StudioIconView(
                icon = if (item.visible) StudioIcon.Eye else StudioIcon.EyeOff,
                tint = if (item.visible) colors.textSecondary else colors.textTertiary,
                size = 18.dp,
                contentDescription = if (item.visible) "Hide ${item.name}" else "Show ${item.name}",
            )
        }
    }
}
