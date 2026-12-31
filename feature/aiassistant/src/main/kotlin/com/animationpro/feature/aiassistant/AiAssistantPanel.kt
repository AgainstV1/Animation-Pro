package com.animationpro.feature.aiassistant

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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animationpro.core.ai.PremadeWorkflow
import com.animationpro.core.ai.PremadeWorkflows
import com.animationpro.core.designsystem.AnDimens
import com.animationpro.core.designsystem.AnTheme
import com.animationpro.core.designsystem.AnTypography
import com.animationpro.core.designsystem.StudioIcon
import com.animationpro.core.designsystem.StudioIconView
import com.animationpro.core.designsystem.StudioPanelHeader
import com.animationpro.core.designsystem.StudioSectionDivider
import com.animationpro.core.model.ProviderId

@Immutable
data class ProviderUiProfile(
    val providerId: ProviderId,
    val hasApiKey: Boolean = false,
    val baseUrl: String = providerId.defaultBaseUrl,
    val selectedModel: String = providerId.defaultModel,
    val keyFingerprintLast4: String = "",
)

@Immutable
sealed interface ChatEntry {
    val id: String

    @Immutable
    data class User(
        override val id: String,
        val text: String,
    ) : ChatEntry

    @Immutable
    data class Assistant(
        override val id: String,
        val text: String,
        val isStreaming: Boolean = false,
    ) : ChatEntry

    @Immutable
    data class ToolCard(
        override val id: String,
        val step: Int,
        val toolName: String,
        val argsPreview: String,
        val resultPreview: String = "",
        val durationMs: Long = 0L,
        val completed: Boolean = false,
        val isError: Boolean = false,
    ) : ChatEntry

    @Immutable
    data class ErrorBanner(
        override val id: String,
        val message: String,
    ) : ChatEntry
}

@Immutable
data class PendingApprovalUi(
    val step: Int,
    val callId: String,
    val toolName: String,
    val codePreview: String,
)

/**
 * BYOK AI Agent drawer consuming the in-app MCP server as its SSOT tool bus.
 * Features provider config vault (OpenAI, Anthropic, Gemini, OpenAI-Compatible),
 * 6 Premade Animation Workflow chips, live streaming tool-call cards, inline
 * `python_exec` Approve/Deny card, Cancel, and Roll Back Turn controls.
 */
@Composable
fun AiAssistantPanel(
    activeProvider: ProviderId,
    profiles: Map<ProviderId, ProviderUiProfile>,
    entries: List<ChatEntry>,
    isRunning: Boolean,
    canRollbackTurn: Boolean,
    pendingApproval: PendingApprovalUi?,
    promptPrefill: String = "",
    onSelectProvider: (ProviderId) -> Unit,
    onSaveProviderKey: (providerId: ProviderId, apiKey: String, baseUrl: String, model: String) -> Unit,
    onClearProviderKey: (ProviderId) -> Unit,
    onSendPrompt: (String) -> Unit,
    onCancelRun: () -> Unit,
    onRollbackTurn: () -> Unit,
    onApprovePythonExec: (callId: String) -> Unit,
    onDenyPythonExec: (callId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AnTheme.colors
    var showSettings by remember { mutableStateOf(false) }
    var promptText by remember(promptPrefill) { mutableStateOf(promptPrefill) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgPanel),
    ) {
        StudioPanelHeader(
            title = "AI Agent",
            leadingIcon = StudioIcon.Sparkle,
            actions = {
                if (canRollbackTurn) {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = AnDimens.TouchTargetMin, minHeight = AnDimens.TouchTargetMin)
                            .clip(RoundedCornerShape(AnDimens.RadiusMd))
                            .clickable(role = Role.Button, onClick = onRollbackTurn),
                        contentAlignment = Alignment.Center,
                    ) {
                        StudioIconView(
                            icon = StudioIcon.Undo,
                            tint = colors.warning,
                            size = 18.dp,
                            contentDescription = "Roll back last AI turn",
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = AnDimens.TouchTargetMin, minHeight = AnDimens.TouchTargetMin)
                        .clip(RoundedCornerShape(AnDimens.RadiusMd))
                        .background(if (showSettings) colors.aiViolet.copy(alpha = 0.2f) else Color.Transparent)
                        .clickable(role = Role.Button) { showSettings = !showSettings },
                    contentAlignment = Alignment.Center,
                ) {
                    StudioIconView(
                        icon = StudioIcon.Settings,
                        tint = if (showSettings) colors.aiViolet else colors.textSecondary,
                        size = 18.dp,
                        contentDescription = "Configure BYOK API Key",
                    )
                }
            },
        )

        if (showSettings) {
            ByokConfigCard(
                activeProvider = activeProvider,
                profile = profiles[activeProvider] ?: ProviderUiProfile(activeProvider),
                onSelectProvider = onSelectProvider,
                onSave = onSaveProviderKey,
                onClear = onClearProviderKey,
            )
            StudioSectionDivider()
        }

        // Premade animation workflow chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.bgPanelDeep)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = AnDimens.SpaceSm, vertical = AnDimens.SpaceXs),
            horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceXs),
        ) {
            PremadeWorkflows.all.forEach { workflow ->
                WorkflowChip(
                    workflow = workflow,
                    onClick = { promptText = workflow.prompt },
                )
            }
        }
        StudioSectionDivider()

        // Chat transcript & tool-call cards
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(AnDimens.SpaceSm),
            verticalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
        ) {
            if (entries.isEmpty()) {
                item(key = "empty_hint") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(AnDimens.SpaceMd),
                        verticalArrangement = Arrangement.spacedBy(AnDimens.SpaceXs),
                    ) {
                        Text(
                            text = "BYOK Blender 5.3.1 Agent",
                            color = colors.aiViolet,
                            style = AnTypography.Title,
                        )
                        Text(
                            text = "Connected directly to the in-app MCP server (/mcp). Pick a premade workflow above or ask the agent to build, animate, and render your scene into MP4.",
                            color = colors.textSecondary,
                            style = AnTypography.Caption,
                        )
                    }
                }
            }

            items(entries, key = { it.id }) { entry ->
                when (entry) {
                    is ChatEntry.User -> UserBubble(entry.text)
                    is ChatEntry.Assistant -> AssistantBubble(entry.text, entry.isStreaming)
                    is ChatEntry.ToolCard -> ToolCallCardView(entry)
                    is ChatEntry.ErrorBanner -> ErrorBannerView(entry.message)
                }
            }

            if (pendingApproval != null) {
                item(key = "approval_${pendingApproval.callId}") {
                    PythonApprovalCard(
                        approval = pendingApproval,
                        onApprove = { onApprovePythonExec(pendingApproval.callId) },
                        onDeny = { onDenyPythonExec(pendingApproval.callId) },
                    )
                }
            }
        }

        StudioSectionDivider()

        // Composer bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.bgPanelHeader)
                .padding(AnDimens.SpaceSm),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
        ) {
            BasicTextField(
                value = promptText,
                onValueChange = { promptText = it },
                maxLines = 4,
                textStyle = AnTypography.Body.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.aiViolet),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.bgPanelDeep)
                    .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
                    .padding(horizontal = AnDimens.SpaceMd, vertical = AnDimens.SpaceSm),
                decorationBox = { inner ->
                    if (promptText.isEmpty()) {
                        Text(
                            text = "Describe a 3D scene or animation…",
                            color = colors.textTertiary,
                            style = AnTypography.Body,
                        )
                    }
                    inner()
                },
            )

            if (isRunning) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = AnDimens.TouchTargetMin, minHeight = AnDimens.TouchTargetMin)
                        .clip(RoundedCornerShape(AnDimens.RadiusMd))
                        .background(colors.danger.copy(alpha = 0.2f))
                        .border(AnDimens.Hairline, colors.danger, RoundedCornerShape(AnDimens.RadiusMd))
                        .clickable(role = Role.Button, onClick = onCancelRun)
                        .padding(horizontal = AnDimens.SpaceMd),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Cancel",
                        color = colors.danger,
                        style = AnTypography.Label,
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = AnDimens.TouchTargetMin, minHeight = AnDimens.TouchTargetMin)
                        .clip(RoundedCornerShape(AnDimens.RadiusMd))
                        .background(if (promptText.isNotBlank()) colors.aiViolet else colors.bgControl)
                        .clickable(enabled = promptText.isNotBlank(), role = Role.Button) {
                            val toSend = promptText.trim()
                            promptText = ""
                            onSendPrompt(toSend)
                        }
                        .padding(horizontal = AnDimens.SpaceMd),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Send",
                        color = if (promptText.isNotBlank()) colors.textOnAccent else colors.textTertiary,
                        style = AnTypography.Label,
                    )
                }
            }
        }
    }
}

@Composable
private fun ByokConfigCard(
    activeProvider: ProviderId,
    profile: ProviderUiProfile,
    onSelectProvider: (ProviderId) -> Unit,
    onSave: (ProviderId, String, String, String) -> Unit,
    onClear: (ProviderId) -> Unit,
) {
    val colors = AnTheme.colors
    var apiKeyInput by remember(activeProvider) { mutableStateOf("") }
    var baseUrlInput by remember(activeProvider, profile.baseUrl) { mutableStateOf(profile.baseUrl) }
    var modelInput by remember(activeProvider, profile.selectedModel) { mutableStateOf(profile.selectedModel) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bgPanelDeep)
            .padding(AnDimens.SpaceMd),
        verticalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
    ) {
        Text(
            text = "BYOK PROVIDER VAULT (AES-256-GCM)",
            color = colors.textTertiary,
            style = AnTypography.Badge,
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceXs),
        ) {
            ProviderId.entries.forEach { provider ->
                val selected = provider == activeProvider
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                        .clip(RoundedCornerShape(AnDimens.RadiusMd))
                        .background(if (selected) colors.aiViolet.copy(alpha = 0.25f) else colors.bgControl)
                        .border(
                            AnDimens.Hairline,
                            if (selected) colors.aiViolet else colors.border,
                            RoundedCornerShape(AnDimens.RadiusMd),
                        )
                        .clickable { onSelectProvider(provider) }
                        .padding(horizontal = AnDimens.SpaceSm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = provider.displayName,
                        color = if (selected) colors.textPrimary else colors.textSecondary,
                        style = AnTypography.Caption,
                        maxLines = 1,
                    )
                }
            }
        }

        VaultTextField(label = "Model", value = modelInput, onValueChange = { modelInput = it })
        VaultTextField(label = "Base URL", value = baseUrlInput, onValueChange = { baseUrlInput = it })
        VaultTextField(
            label = if (profile.hasApiKey) "API Key (${profile.keyFingerprintLast4})" else "API Key",
            value = apiKeyInput,
            onValueChange = { apiKeyInput = it },
            masked = true,
            placeholder = if (profile.hasApiKey) "Stored · enter new key to replace" else "Paste API key",
        )

        Row(horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.accentBlue)
                    .clickable {
                        onSave(activeProvider, apiKeyInput, baseUrlInput, modelInput)
                        apiKeyInput = ""
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "Save", color = colors.textOnAccent, style = AnTypography.Label)
            }
            if (profile.hasApiKey) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                        .clip(RoundedCornerShape(AnDimens.RadiusMd))
                        .background(colors.danger.copy(alpha = 0.2f))
                        .border(AnDimens.Hairline, colors.danger, RoundedCornerShape(AnDimens.RadiusMd))
                        .clickable { onClear(activeProvider) }
                        .padding(horizontal = AnDimens.SpaceMd),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "Clear", color = colors.danger, style = AnTypography.Label)
                }
            }
        }
    }
}

@Composable
private fun VaultTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    masked: Boolean = false,
    placeholder: String = "",
) {
    val colors = AnTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = label, color = colors.textSecondary, style = AnTypography.Caption)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            visualTransformation = if (masked) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            textStyle = AnTypography.TimecodeCompact.copy(color = colors.textPrimary),
            cursorBrush = SolidColor(colors.borderFocus),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                .clip(RoundedCornerShape(AnDimens.RadiusSm))
                .background(colors.bgControl)
                .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusSm))
                .padding(horizontal = AnDimens.SpaceSm, vertical = AnDimens.SpaceSm),
            decorationBox = { inner ->
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(text = placeholder, color = colors.textTertiary, style = AnTypography.Caption)
                }
                inner()
            },
        )
    }
}

@Composable
private fun WorkflowChip(
    workflow: PremadeWorkflow,
    onClick: () -> Unit,
) {
    val colors = AnTheme.colors
    Column(
        modifier = Modifier
            .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .background(colors.bgControl)
            .border(AnDimens.Hairline, colors.aiViolet.copy(alpha = 0.45f), RoundedCornerShape(AnDimens.RadiusMd))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = AnDimens.SpaceMd, vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = workflow.title, color = colors.textPrimary, style = AnTypography.Caption, maxLines = 1)
        Text(text = workflow.subtitle, color = colors.textTertiary, style = AnTypography.Badge, maxLines = 1)
    }
}

@Composable
private fun UserBubble(text: String) {
    val colors = AnTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .background(colors.accentBlue.copy(alpha = 0.18f))
            .border(AnDimens.Hairline, colors.accentBlue.copy(alpha = 0.45f), RoundedCornerShape(AnDimens.RadiusMd))
            .padding(AnDimens.SpaceMd),
    ) {
        Text(text = text, color = colors.textPrimary, style = AnTypography.Body)
    }
}

@Composable
private fun AssistantBubble(text: String, isStreaming: Boolean) {
    val colors = AnTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .background(colors.bgPanelDeep)
            .border(AnDimens.Hairline, colors.border, RoundedCornerShape(AnDimens.RadiusMd))
            .padding(AnDimens.SpaceMd),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = text, color = colors.textPrimary, style = AnTypography.Body)
        if (isStreaming) {
            Text(text = "Streaming…", color = colors.aiViolet, style = AnTypography.Badge)
        }
    }
}

@Composable
private fun ToolCallCardView(entry: ChatEntry.ToolCard) {
    val colors = AnTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val statusColor = when {
        !entry.completed -> colors.warning
        entry.isError -> colors.danger
        else -> colors.success
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .background(colors.bgPanelHeader)
            .border(AnDimens.Hairline, statusColor.copy(alpha = 0.55f), RoundedCornerShape(AnDimens.RadiusMd))
            .clickable { expanded = !expanded }
            .padding(AnDimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceXs),
        ) {
            Text(text = "STEP ${entry.step}", color = statusColor, style = AnTypography.Badge)
            Text(
                text = entry.toolName,
                color = colors.textPrimary,
                style = AnTypography.TimecodeCompact,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (entry.completed) "${entry.durationMs}ms" else "…",
                color = colors.textTertiary,
                style = AnTypography.TimecodeCompact,
            )
        }
        if (expanded) {
            if (entry.argsPreview.isNotBlank()) {
                Text(
                    text = entry.argsPreview,
                    color = colors.textSecondary,
                    style = AnTypography.TimecodeCompact,
                )
            }
            if (entry.resultPreview.isNotBlank()) {
                StudioSectionDivider()
                Text(
                    text = entry.resultPreview,
                    color = if (entry.isError) colors.danger else colors.textPrimary,
                    style = AnTypography.TimecodeCompact,
                )
            }
        }
    }
}

@Composable
private fun ErrorBannerView(message: String) {
    val colors = AnTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .background(colors.danger.copy(alpha = 0.16f))
            .border(AnDimens.Hairline, colors.danger, RoundedCornerShape(AnDimens.RadiusMd))
            .padding(AnDimens.SpaceSm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
    ) {
        StudioIconView(icon = StudioIcon.Warning, tint = colors.danger, size = 16.dp)
        Text(text = message, color = colors.danger, style = AnTypography.Caption)
    }
}

@Composable
private fun PythonApprovalCard(
    approval: PendingApprovalUi,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    val colors = AnTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AnDimens.RadiusMd))
            .background(colors.warning.copy(alpha = 0.12f))
            .border(1.dp, colors.warning, RoundedCornerShape(AnDimens.RadiusMd))
            .padding(AnDimens.SpaceMd),
        verticalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceXs),
        ) {
            StudioIconView(icon = StudioIcon.Warning, tint = colors.warning, size = 16.dp)
            Text(
                text = "APPROVAL REQUIRED · ${approval.toolName} (Step ${approval.step})",
                color = colors.warning,
                style = AnTypography.Badge,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(AnDimens.RadiusSm))
                .background(colors.bgMonitorSurround)
                .padding(AnDimens.SpaceSm),
        ) {
            Text(
                text = approval.codePreview,
                color = colors.textPrimary,
                style = AnTypography.TimecodeCompact,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(AnDimens.SpaceSm)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.success)
                    .clickable(role = Role.Button, onClick = onApprove),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "Approve", color = colors.textOnAccent, style = AnTypography.Label)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = AnDimens.TouchTargetMin)
                    .clip(RoundedCornerShape(AnDimens.RadiusMd))
                    .background(colors.danger.copy(alpha = 0.22f))
                    .border(AnDimens.Hairline, colors.danger, RoundedCornerShape(AnDimens.RadiusMd))
                    .clickable(role = Role.Button, onClick = onDeny),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "Deny", color = colors.danger, style = AnTypography.Label)
            }
        }
    }
}
