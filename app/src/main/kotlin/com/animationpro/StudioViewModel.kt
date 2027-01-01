package com.animationpro

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.animationpro.core.ai.AgentMessage
import com.animationpro.core.ai.AgentRole
import com.animationpro.core.ai.AgentStreamEvent
import com.animationpro.core.ai.AgentToolCall
import com.animationpro.core.ai.AnthropicAdapter
import com.animationpro.core.ai.ApprovalDecision
import com.animationpro.core.ai.ByokAgentRunner
import com.animationpro.core.ai.GeminiAdapter
import com.animationpro.core.ai.LlmProviderConfig
import com.animationpro.core.ai.OpenAiAdapter
import com.animationpro.core.ai.OpenAiCompatibleAdapter
import com.animationpro.core.datastore.McpSettings
import com.animationpro.core.datastore.McpSettingsRepository
import com.animationpro.core.datastore.SecureKeyVault
import com.animationpro.core.enginebridge.BlenderRuntimeInstaller
import com.animationpro.core.enginebridge.McpClient
import com.animationpro.core.enginebridge.McpForegroundService
import com.animationpro.core.enginebridge.McpLaunchConfig
import com.animationpro.core.enginebridge.UiActionHandler
import com.animationpro.core.enginebridge.UiLoopbackBridge
import com.animationpro.core.model.DockTab
import com.animationpro.core.model.InteractionMode
import com.animationpro.core.model.McpServerStatus
import com.animationpro.core.model.McpTrafficEntry
import com.animationpro.core.model.ObjectType
import com.animationpro.core.model.PlaybackStateHolder
import com.animationpro.core.model.ProviderId
import com.animationpro.core.model.PythonExecAuditEntry
import com.animationpro.core.model.PythonExecMode
import com.animationpro.core.model.RenderEngine
import com.animationpro.core.model.RenderJobState
import com.animationpro.core.model.SceneObjectSummary
import com.animationpro.core.model.ShadingMode
import com.animationpro.core.model.StudioTheme
import com.animationpro.core.model.StudioUiState
import com.animationpro.core.model.ToolId
import com.animationpro.core.model.WorkspaceTab
import com.animationpro.feature.aiassistant.ChatEntry
import com.animationpro.feature.aiassistant.PendingApprovalUi
import com.animationpro.feature.aiassistant.ProviderUiProfile
import com.animationpro.feature.inspector.LightingCameraState
import com.animationpro.feature.inspector.MaterialParamsState
import com.animationpro.feature.inspector.RenderConfigState
import com.animationpro.feature.mcpconsole.BpyOperatorSummary
import com.animationpro.feature.outliner.PrimitiveType
import com.animationpro.feature.viewport.ModifierLatchState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Single Source of Truth ViewModel for Animation Pro's 11" tablet studio shell.
 *
 * Strictly separates low-frequency [uiState] from high-frequency [playbackState]
 * ([PlaybackStateHolder]) so playback ticks only recompose `TimelinePanel`.
 */
class StudioViewModel(application: Application) : AndroidViewModel(application), UiActionHandler {

    private val appContext = application.applicationContext
    private val keyVault = SecureKeyVault.create(appContext)
    private val mcpSettingsRepo = McpSettingsRepository.create(appContext)

    /** Isolated high-frequency timeline playback holder (collected ONLY by TimelinePanel). */
    val playbackState = PlaybackStateHolder(
        initialFrame = 1,
        initialFrameRange = 1..120,
        initialFps = 30,
    )

    private val _uiState = MutableStateFlow(
        StudioUiState(
            projectName = "Untitled.blend",
            activeWorkspace = WorkspaceTab.LAYOUT,
            activeDockTab = DockTab.OUTLINER,
            isRightDockOpen = true,
            isTimelineExpanded = true,
            sceneObjects = emptyList(),
        ),
    )
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private val _modifierLatch = MutableStateFlow(ModifierLatchState())
    val modifierLatch: StateFlow<ModifierLatchState> = _modifierLatch.asStateFlow()

    private val _materialParams = MutableStateFlow(MaterialParamsState())
    val materialParams: StateFlow<MaterialParamsState> = _materialParams.asStateFlow()

    private val _lightingCamera = MutableStateFlow(LightingCameraState())
    val lightingCamera: StateFlow<LightingCameraState> = _lightingCamera.asStateFlow()

    private val _renderConfig = MutableStateFlow(RenderConfigState())
    val renderConfig: StateFlow<RenderConfigState> = _renderConfig.asStateFlow()

    private val _modifiers = MutableStateFlow<List<String>>(emptyList())
    val modifiers: StateFlow<List<String>> = _modifiers.asStateFlow()

    private val _keyframeFrames = MutableStateFlow<Set<Int>>(emptySet())
    val keyframeFrames: StateFlow<Set<Int>> = _keyframeFrames.asStateFlow()

    // BYOK AI Agent state
    private val _activeProvider = MutableStateFlow(ProviderId.OPENAI)
    val activeProvider: StateFlow<ProviderId> = _activeProvider.asStateFlow()

    private val _providerProfiles = MutableStateFlow<Map<ProviderId, ProviderUiProfile>>(
        ProviderId.entries.associateWith { ProviderUiProfile(it) },
    )
    val providerProfiles: StateFlow<Map<ProviderId, ProviderUiProfile>> = _providerProfiles.asStateFlow()

    private val _chatEntries = MutableStateFlow<List<ChatEntry>>(emptyList())
    val chatEntries: StateFlow<List<ChatEntry>> = _chatEntries.asStateFlow()

    private val _isAgentRunning = MutableStateFlow(false)
    val isAgentRunning: StateFlow<Boolean> = _isAgentRunning.asStateFlow()

    private val _canRollbackTurn = MutableStateFlow(false)
    val canRollbackTurn: StateFlow<Boolean> = _canRollbackTurn.asStateFlow()

    private val _pendingApproval = MutableStateFlow<PendingApprovalUi?>(null)
    val pendingApproval: StateFlow<PendingApprovalUi?> = _pendingApproval.asStateFlow()

    private val _promptPrefill = MutableStateFlow("")
    val promptPrefill: StateFlow<String> = _promptPrefill.asStateFlow()

    // MCP Console state
    private val _mcpSettings = MutableStateFlow(McpSettings())
    val mcpSettings: StateFlow<McpSettings> = _mcpSettings.asStateFlow()

    private val _trafficLog = MutableStateFlow<List<McpTrafficEntry>>(emptyList())
    val trafficLog: StateFlow<List<McpTrafficEntry>> = _trafficLog.asStateFlow()

    private val _auditLog = MutableStateFlow<List<PythonExecAuditEntry>>(emptyList())
    val auditLog: StateFlow<List<PythonExecAuditEntry>> = _auditLog.asStateFlow()

    private val _operators = MutableStateFlow<List<BpyOperatorSummary>>(emptyList())
    val operators: StateFlow<List<BpyOperatorSummary>> = _operators.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val conversationHistory = mutableListOf<AgentMessage>()
    private val pendingApprovals = ConcurrentHashMap<String, CompletableDeferred<ApprovalDecision>>()
    private var uiLoopbackBridge: UiLoopbackBridge? = null
    private var agentJob: Job? = null
    private var playbackTickerJob: Job? = null

    init {
        McpForegroundService.onStopRequested = {
            setMcpRunning(false)
        }
        observeVaultAndSettings()
        bootstrapRuntimeBridge()
    }

    private fun observeVaultAndSettings() {
        viewModelScope.launch {
            keyVault.observeProfiles().collect { profilesMap ->
                _providerProfiles.value = profilesMap.mapValues { (provider, profile) ->
                    ProviderUiProfile(
                        providerId = provider,
                        hasApiKey = profile.hasApiKey,
                        baseUrl = profile.baseUrl,
                        selectedModel = profile.selectedModel,
                        keyFingerprintLast4 = profile.keyFingerprintLast4,
                    )
                }
            }
        }
        viewModelScope.launch {
            val initial = mcpSettingsRepo.getOrCreateSettings()
            _mcpSettings.value = initial
            _uiState.update { state ->
                state.copy(
                    pythonExecMode = initial.pythonExecMode,
                    mcpStatus = state.mcpStatus.copy(
                        host = initial.host,
                        port = initial.port,
                        lanEnabled = initial.lanEnabled,
                    ),
                )
            }
            writeMcpLaunchConfig(initial)

            mcpSettingsRepo.observeSettings().collect { settings ->
                val effective = if (settings.bearerToken.isBlank()) initial else settings
                _mcpSettings.value = effective
                _uiState.update { state ->
                    state.copy(
                        pythonExecMode = effective.pythonExecMode,
                        mcpStatus = state.mcpStatus.copy(
                            host = effective.host,
                            port = effective.port,
                            lanEnabled = effective.lanEnabled,
                        ),
                    )
                }
            }
        }
    }

    private fun bootstrapRuntimeBridge() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val bridge = UiLoopbackBridge(handler = this@StudioViewModel)
                bridge.start()
                uiLoopbackBridge = bridge
                BlenderRuntimeInstaller.ensureCleanBlenderArgs(appContext.filesDir)
                val settings = mcpSettingsRepo.getOrCreateSettings()
                writeMcpLaunchConfig(settings)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(mcpStatus = it.mcpStatus.copy(lastError = "UI bridge error: ${err.message}"))
                }
            }
        }
    }

    private fun writeMcpLaunchConfig(settings: McpSettings) {
        val bridge = uiLoopbackBridge
        val config = McpLaunchConfig(
            host = settings.bindHost,
            port = settings.port,
            bearerToken = settings.bearerToken,
            lanEnabled = settings.lanEnabled,
            trustLoopback = settings.effectiveTrustLoopback,
            pythonExecMode = settings.pythonExecMode.wireName,
            uiBridgePort = bridge?.port ?: 0,
            uiBridgeToken = bridge?.token.orEmpty(),
        )
        runCatching {
            BlenderRuntimeInstaller.writeMcpConfigAtomic(appContext.filesDir, config)
        }
    }

    private fun buildMcpClient(): McpClient {
        val s = _mcpSettings.value
        val host = if (s.host == "0.0.0.0") "127.0.0.1" else s.host
        return McpClient(
            baseUrl = "http://$host:${s.port}",
            bearerTokenProvider = { _mcpSettings.value.bearerToken },
        )
    }

    private fun recordTraffic(
        method: String,
        toolOrName: String? = null,
        durationMs: Long = 0L,
        isError: Boolean = false,
        summary: String = "",
        caller: String = "studio",
    ) {
        val entry = McpTrafficEntry(
            id = UUID.randomUUID().toString(),
            timestampMs = System.currentTimeMillis(),
            method = method,
            toolOrName = toolOrName,
            caller = caller,
            durationMs = durationMs,
            isError = isError,
            summary = summary.take(240),
        )
        _trafficLog.update { (listOf(entry) + it).take(200) }
    }

    // -------------------------------------------------------------------------
    // Workspace / Dock / Layout Actions
    // -------------------------------------------------------------------------
    fun selectWorkspace(tab: WorkspaceTab) {
        _uiState.update { state ->
            val mode = when (tab) {
                WorkspaceTab.MODELING -> InteractionMode.EDIT
                WorkspaceTab.SCULPTING -> InteractionMode.SCULPT
                else -> InteractionMode.OBJECT
            }
            val dockTab = when (tab) {
                WorkspaceTab.RENDERING -> DockTab.INSPECTOR
                WorkspaceTab.MCP_AI -> DockTab.MCP_CONSOLE
                else -> state.activeDockTab
            }
            state.copy(
                activeWorkspace = tab,
                interactionMode = mode,
                activeDockTab = dockTab,
                isRightDockOpen = true,
            )
        }
    }

    fun selectDockTab(tab: DockTab) {
        _uiState.update { it.copy(activeDockTab = tab, isRightDockOpen = true) }
    }

    fun toggleRightDock() {
        _uiState.update { it.copy(isRightDockOpen = !it.isRightDockOpen) }
    }

    fun resizeRightDock(deltaDp: Int) {
        _uiState.update {
            // Dragging left increases right dock width
            it.copy(rightDockWidthDp = (it.rightDockWidthDp - deltaDp).coerceIn(240, 440))
        }
    }

    fun toggleTimelineExpanded() {
        _uiState.update { it.copy(isTimelineExpanded = !it.isTimelineExpanded) }
    }

    fun resizeTimeline(deltaDp: Int) {
        _uiState.update {
            // Dragging up increases bottom timeline height
            it.copy(timelineHeightDp = (it.timelineHeightDp - deltaDp).coerceIn(120, 360))
        }
    }

    fun selectTool(tool: ToolId) {
        _uiState.update { it.copy(activeTool = tool) }
    }

    fun setShadingMode(mode: ShadingMode) {
        _uiState.update { it.copy(shadingMode = mode) }
    }

    fun toggleOverlays() = _uiState.update { it.copy(showOverlays = !it.showOverlays) }
    fun toggleGizmos() = _uiState.update { it.copy(showGizmos = !it.showGizmos) }
    fun toggleCameraView() = _uiState.update { it.copy(cameraViewActive = !it.cameraViewActive) }
    fun toggleShiftLatch() = _modifierLatch.update { it.copy(shift = !it.shift) }
    fun toggleCtrlLatch() = _modifierLatch.update { it.copy(ctrl = !it.ctrl) }
    fun toggleAltLatch() = _modifierLatch.update { it.copy(alt = !it.alt) }

    fun toggleAutoKey() = _uiState.update { it.copy(autoKeyEnabled = !it.autoKeyEnabled) }

    fun onPlayPauseChanged(playing: Boolean) {
        playbackTickerJob?.cancel()
        if (playing) {
            playbackTickerJob = viewModelScope.launch {
                while (isActive && playbackState.isPlaying.value) {
                    val frameMs = (1000L / playbackState.fps.value.coerceAtLeast(1)).coerceAtLeast(16L)
                    delay(frameMs)
                    playbackState.tick(loop = true)
                }
            }
        }
    }

    fun onScrubFrame(frame: Int) {
        callMcpBestEffort(
            toolName = "timeline_configure",
            args = buildJsonObject { put("current_frame", frame) },
        )
    }

    fun insertKeyframeAt(frame: Int) {
        val objName = _uiState.value.selectedObjectName ?: return
        _keyframeFrames.update { it + frame }
        callMcpBestEffort(
            toolName = "keyframe_insert",
            args = buildJsonObject {
                put("object_name", objName)
                put("data_path", "location")
                put("frame", frame)
            },
        )
    }

    fun jumpPrevKeyframe(currentFrame: Int) {
        val prev = _keyframeFrames.value.filter { it < currentFrame }.maxOrNull()
            ?: playbackState.frameRange.value.first
        playbackState.seekTo(prev)
    }

    fun jumpNextKeyframe(currentFrame: Int) {
        val next = _keyframeFrames.value.filter { it > currentFrame }.minOrNull()
            ?: playbackState.frameRange.value.last
        playbackState.seekTo(next)
    }

    // -------------------------------------------------------------------------
    // Scene / Outliner / Inspector MCP Calls
    // -------------------------------------------------------------------------
    fun selectSceneObject(name: String) {
        _uiState.update { it.copy(selectedObjectName = name) }
    }

    fun toggleObjectVisibility(name: String, visible: Boolean) {
        _uiState.update { state ->
            state.copy(
                sceneObjects = state.sceneObjects.map {
                    if (it.name == name) it.copy(visible = visible) else it
                },
            )
        }
        callMcpBestEffort(
            toolName = "bpy_execute_operator",
            args = buildJsonObject {
                put("operator_id", "object.hide_view_set")
                put("params", buildJsonObject { put("unselected", false) })
            },
        )
    }

    fun addPrimitive(type: PrimitiveType) {
        val newName = "${type.label}_${_uiState.value.sceneObjects.size + 1}"
        val objType = when (type) {
            PrimitiveType.LIGHT -> ObjectType.LIGHT
            PrimitiveType.CAMERA -> ObjectType.CAMERA
            else -> ObjectType.MESH
        }
        _uiState.update { state ->
            state.copy(
                selectedObjectName = newName,
                projectDirty = true,
                sceneObjects = state.sceneObjects + SceneObjectSummary(name = newName, type = objType),
            )
        }
        callMcpBestEffort(
            toolName = "scene_create_primitive",
            args = buildJsonObject {
                put("primitive_type", type.wireName)
                put("name", newName)
            },
        )
    }

    fun updateTransform(
        location: List<Double>,
        rotationDeg: List<Double>,
        scale: List<Double>,
    ) {
        val name = _uiState.value.selectedObjectName ?: return
        _uiState.update { state ->
            state.copy(
                projectDirty = true,
                sceneObjects = state.sceneObjects.map {
                    if (it.name == name) it.copy(location = location, rotationDeg = rotationDeg, scale = scale) else it
                },
            )
        }
        callMcpBestEffort(
            toolName = "object_transform",
            args = buildJsonObject {
                put("object_name", name)
                putJsonArray("location") { location.forEach { add(it) } }
                putJsonArray("rotation_deg") { rotationDeg.forEach { add(it) } }
                putJsonArray("scale") { scale.forEach { add(it) } }
            },
        )
    }

    fun addModifier(type: String) {
        val name = _uiState.value.selectedObjectName ?: return
        _modifiers.update { it + type }
        callMcpBestEffort(
            toolName = "modifier_add",
            args = buildJsonObject {
                put("object_name", name)
                put("modifier_type", type)
            },
        )
    }

    fun removeModifier(modifierName: String) {
        _modifiers.update { it.filterNot { m -> m == modifierName } }
    }

    fun updateMaterial(params: MaterialParamsState) {
        _materialParams.value = params
    }

    fun updateLightingCamera(params: LightingCameraState) {
        _lightingCamera.value = params
    }

    fun updateRenderConfig(config: RenderConfigState) {
        _renderConfig.value = config
        _uiState.update { it.copy(renderEngine = config.engine) }
        playbackState.setFps(config.fps.coerceIn(1, 240))
        if (config.frameEnd >= config.frameStart) {
            playbackState.setFrameRange(config.frameStart..config.frameEnd)
        }
    }

    fun startRenderMp4() {
        val cfg = _renderConfig.value
        val jobId = "render_${System.currentTimeMillis()}"
        _uiState.update {
            it.copy(
                activeRenderJob = RenderJobState(
                    jobId = jobId,
                    status = "queued",
                    progress = 0f,
                    currentFrame = cfg.frameStart,
                    totalFrames = (cfg.frameEnd - cfg.frameStart + 1).coerceAtLeast(1),
                    fps = cfg.fps,
                ),
            )
        }
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            runCatching {
                buildMcpClient().callTool(
                    name = "render_animation_mp4",
                    arguments = buildJsonObject {
                        put("engine", cfg.engine.wireName)
                        put("width", cfg.width)
                        put("height", cfg.height)
                        put("fps", cfg.fps)
                        put("frame_start", cfg.frameStart)
                        put("frame_end", cfg.frameEnd)
                        put("samples", cfg.samples)
                        put("output_name", cfg.outputName)
                    },
                )
            }.onSuccess { result ->
                recordTraffic(
                    method = "tools/call",
                    toolOrName = "render_animation_mp4",
                    durationMs = System.currentTimeMillis() - started,
                    isError = result.isError,
                    summary = result.toSummaryText(),
                )
                if (result.isError) {
                    _uiState.update {
                        it.copy(activeRenderJob = it.activeRenderJob?.copy(status = "error", error = result.toSummaryText()))
                    }
                }
            }.onFailure { err ->
                recordTraffic(
                    method = "tools/call",
                    toolOrName = "render_animation_mp4",
                    durationMs = System.currentTimeMillis() - started,
                    isError = true,
                    summary = err.message ?: "MCP server unreachable",
                )
                _uiState.update {
                    it.copy(activeRenderJob = it.activeRenderJob?.copy(status = "error", error = err.message))
                }
            }
        }
    }

    fun cancelRender(jobId: String) {
        callMcpBestEffort(
            toolName = "render_job_cancel",
            args = buildJsonObject { put("job_id", jobId) },
        )
        _uiState.update { it.copy(activeRenderJob = it.activeRenderJob?.copy(status = "cancelled")) }
    }

    fun undo() {
        callMcpBestEffort(
            toolName = "bpy_execute_operator",
            args = buildJsonObject { put("operator_id", "ed.undo") },
        )
    }

    fun redo() {
        callMcpBestEffort(
            toolName = "bpy_execute_operator",
            args = buildJsonObject { put("operator_id", "ed.redo") },
        )
    }

    fun captureAiSnapshot() {
        _uiState.update { it.copy(activeDockTab = DockTab.AI_AGENT, isRightDockOpen = true) }
        callMcpBestEffort(toolName = "viewport_screenshot", args = buildJsonObject {})
        _promptPrefill.value = "Inspect the current viewport snapshot and suggest lighting, framing, and animation improvements."
    }

    // -------------------------------------------------------------------------
    // MCP Server Controls
    // -------------------------------------------------------------------------
    fun setMcpRunning(start: Boolean) {
        val settings = _mcpSettings.value
        if (start) {
            writeMcpLaunchConfig(settings)
            runCatching {
                McpForegroundService.start(appContext, settings.bindHost, settings.port, settings.lanEnabled)
            }
        } else {
            // Only ask the service to stop if it is still running; the notification's
            // Stop action already stopped it and invoked onStopRequested -> here.
            if (McpForegroundService.isRunning) {
                runCatching { McpForegroundService.stop(appContext) }
            }
        }
        _uiState.update { it.copy(mcpStatus = it.mcpStatus.copy(running = start, lastError = null)) }
        recordTraffic(
            method = if (start) "service/start" else "service/stop",
            summary = "MCP server ${if (start) "started on ${settings.bindHost}:${settings.port}" else "stopped"}",
        )
    }

    fun setLanEnabled(enabled: Boolean) {
        viewModelScope.launch {
            mcpSettingsRepo.setLanEnabled(enabled)
            val updated = mcpSettingsRepo.getOrCreateSettings()
            _mcpSettings.value = updated
            writeMcpLaunchConfig(updated)
        }
    }

    fun updateMcpPort(port: Int) {
        viewModelScope.launch {
            val current = _mcpSettings.value
            mcpSettingsRepo.updateHostPort(current.host, port)
            val updated = mcpSettingsRepo.getOrCreateSettings()
            _mcpSettings.value = updated
            writeMcpLaunchConfig(updated)
        }
    }

    fun rotateBearerToken() {
        viewModelScope.launch {
            mcpSettingsRepo.rotateBearerToken()
            val updated = mcpSettingsRepo.getOrCreateSettings()
            _mcpSettings.value = updated
            writeMcpLaunchConfig(updated)
            _toastMessage.value = "Bearer token rotated"
        }
    }

    fun setPythonExecMode(mode: PythonExecMode) {
        viewModelScope.launch {
            mcpSettingsRepo.setPythonExecMode(mode)
            val updated = mcpSettingsRepo.getOrCreateSettings()
            _mcpSettings.value = updated
            writeMcpLaunchConfig(updated)
        }
    }

    fun refreshOperators(query: String) {
        viewModelScope.launch {
            runCatching {
                buildMcpClient().listTools(query = query, includeAllBpy = true, limit = 100)
            }.onSuccess { tools ->
                _operators.value = tools.map {
                    BpyOperatorSummary(
                        operatorId = it.name,
                        label = it.description.take(60),
                        category = it.category.orEmpty(),
                        description = it.description,
                    )
                }
            }
        }
    }

    fun clearTrafficLog() {
        _trafficLog.value = emptyList()
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        _toastMessage.value = "Copied $label"
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    // -------------------------------------------------------------------------
    // BYOK AI Agent Controls
    // -------------------------------------------------------------------------
    fun selectProvider(providerId: ProviderId) {
        _activeProvider.value = providerId
    }

    fun saveProviderKey(providerId: ProviderId, apiKey: String, baseUrl: String, model: String) {
        viewModelScope.launch {
            if (apiKey.isNotBlank()) {
                keyVault.saveApiKey(providerId, apiKey, baseUrl, model)
            } else {
                keyVault.updateConfig(providerId, baseUrl, model)
            }
            _toastMessage.value = "Saved ${providerId.displayName} config"
        }
    }

    fun clearProviderKey(providerId: ProviderId) {
        viewModelScope.launch {
            keyVault.deleteApiKey(providerId)
            _toastMessage.value = "Cleared ${providerId.displayName} key"
        }
    }

    fun sendAgentPrompt(prompt: String) {
        if (_isAgentRunning.value || prompt.isBlank()) return
        val provider = _activeProvider.value
        val userEntry = ChatEntry.User(id = UUID.randomUUID().toString(), text = prompt)
        _chatEntries.update { it + userEntry }
        _isAgentRunning.value = true

        agentJob = viewModelScope.launch {
            val profile = keyVault.getProfile(provider)
            val apiKey = keyVault.getDecryptedApiKey(provider).orEmpty()
            val adapter = when (provider) {
                ProviderId.OPENAI -> OpenAiAdapter()
                ProviderId.ANTHROPIC -> AnthropicAdapter()
                ProviderId.GEMINI -> GeminiAdapter()
                ProviderId.OPENAI_COMPATIBLE -> OpenAiCompatibleAdapter()
            }
            val runner = ByokAgentRunner(adapter = adapter, mcpTransport = buildMcpClient())
            val config = LlmProviderConfig(
                providerId = provider,
                apiKey = apiKey,
                baseUrl = profile.baseUrl,
                model = profile.selectedModel,
            )

            val assistantMsgId = UUID.randomUUID().toString()
            val assistantText = StringBuilder()

            runner.runTurn(
                config = config,
                history = conversationHistory.toList(),
                userPrompt = prompt,
                maxSteps = _mcpSettings.value.maxAgentSteps,
                pythonExecMode = _mcpSettings.value.pythonExecMode,
                onApprovalRequired = { call -> awaitApproval(call) },
            ).collect { event ->
                when (event) {
                    is AgentStreamEvent.TextDelta -> {
                        assistantText.append(event.delta)
                        upsertAssistantEntry(assistantMsgId, assistantText.toString(), isStreaming = true)
                    }
                    is AgentStreamEvent.ToolCallStart -> {
                        _chatEntries.update {
                            it + ChatEntry.ToolCard(
                                id = "tool_${event.call.id}",
                                step = event.step,
                                toolName = event.call.name,
                                argsPreview = event.call.argumentsJson,
                            )
                        }
                    }
                    is AgentStreamEvent.ToolCallResult -> {
                        _chatEntries.update { list ->
                            list.map { item ->
                                if (item is ChatEntry.ToolCard && item.id == "tool_${event.call.id}") {
                                    item.copy(
                                        resultPreview = event.result.toSummaryText().take(500),
                                        durationMs = event.durationMs,
                                        completed = true,
                                        isError = event.result.isError,
                                    )
                                } else {
                                    item
                                }
                            }
                        }
                        recordTraffic(
                            method = "tools/call",
                            toolOrName = event.call.name,
                            durationMs = event.durationMs,
                            isError = event.result.isError,
                            summary = event.result.toSummaryText(),
                            caller = "byok_agent",
                        )
                    }
                    is AgentStreamEvent.ApprovalRequired -> {
                        _pendingApproval.value = PendingApprovalUi(
                            step = event.step,
                            callId = event.call.id,
                            toolName = event.call.name,
                            codePreview = event.call.argumentsJson,
                        )
                    }
                    is AgentStreamEvent.Error -> {
                        _chatEntries.update {
                            it + ChatEntry.ErrorBanner(
                                id = UUID.randomUUID().toString(),
                                message = event.message,
                            )
                        }
                    }
                    is AgentStreamEvent.Done -> {
                        if (assistantText.isNotEmpty()) {
                            upsertAssistantEntry(assistantMsgId, assistantText.toString(), isStreaming = false)
                            conversationHistory.add(AgentMessage(role = AgentRole.USER, text = prompt))
                            conversationHistory.add(AgentMessage(role = AgentRole.ASSISTANT, text = assistantText.toString()))
                        }
                        _canRollbackTurn.value = !event.cancelled && event.stepsUsed > 0
                        _pendingApproval.value = null
                        _isAgentRunning.value = false
                    }
                }
            }
        }
    }

    private suspend fun awaitApproval(call: AgentToolCall): ApprovalDecision {
        val deferred = CompletableDeferred<ApprovalDecision>()
        pendingApprovals[call.id] = deferred
        return try {
            deferred.await()
        } finally {
            pendingApprovals.remove(call.id)
            _pendingApproval.value = null
        }
    }

    fun approvePythonExec(callId: String) {
        pendingApprovals[callId]?.complete(ApprovalDecision.Approve)
    }

    fun denyPythonExec(callId: String) {
        pendingApprovals[callId]?.complete(ApprovalDecision.Deny("User denied python_exec"))
    }

    fun cancelAgentRun() {
        agentJob?.cancel()
        pendingApprovals.values.forEach { it.complete(ApprovalDecision.Deny("Agent run cancelled")) }
        _pendingApproval.value = null
        _isAgentRunning.value = false
    }

    fun rollbackLastTurn() {
        undo()
        _canRollbackTurn.value = false
    }

    private fun upsertAssistantEntry(id: String, text: String, isStreaming: Boolean) {
        _chatEntries.update { list ->
            val exists = list.any { it.id == id }
            if (exists) {
                list.map { if (it.id == id) ChatEntry.Assistant(id, text, isStreaming) else it }
            } else {
                list + ChatEntry.Assistant(id, text, isStreaming)
            }
        }
    }

    private fun callMcpBestEffort(toolName: String, args: JsonObject) {
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            runCatching { buildMcpClient().callTool(toolName, args) }
                .onSuccess { res ->
                    recordTraffic(
                        method = "tools/call",
                        toolOrName = toolName,
                        durationMs = System.currentTimeMillis() - started,
                        isError = res.isError,
                        summary = res.toSummaryText(),
                    )
                }
                .onFailure { err ->
                    recordTraffic(
                        method = "tools/call",
                        toolOrName = toolName,
                        durationMs = System.currentTimeMillis() - started,
                        isError = true,
                        summary = err.message ?: "MCP disconnected",
                    )
                }
        }
    }

    // -------------------------------------------------------------------------
    // UiActionHandler — all 9 authenticated `ui_*` commands from Python addon
    // -------------------------------------------------------------------------
    override fun setWorkspace(workspace: String): JsonObject {
        val tab = WorkspaceTab.fromWireName(workspace)
            ?: throw IllegalArgumentException("Unknown workspace: $workspace")
        selectWorkspace(tab)
        return buildJsonObject { put("workspace", tab.wireName) }
    }

    override fun togglePanel(panel: String, visible: Boolean, tab: String?): JsonObject {
        when (panel.lowercase()) {
            "right_dock", "outliner", "inspector", "ai_agent", "mcp_console" -> {
                val resolved = tab?.let { DockTab.fromWireName(it) } ?: DockTab.fromWireName(panel)
                _uiState.update {
                    it.copy(
                        isRightDockOpen = visible,
                        activeDockTab = resolved ?: it.activeDockTab,
                    )
                }
            }
            "timeline" -> _uiState.update { it.copy(isTimelineExpanded = visible) }
            else -> throw IllegalArgumentException("Unknown panel: $panel")
        }
        return buildJsonObject {
            put("panel", panel)
            put("visible", visible)
        }
    }

    override fun setAiDrawer(visible: Boolean, promptPrefill: String?): JsonObject {
        _uiState.update {
            it.copy(
                isAiDrawerOpen = visible,
                isRightDockOpen = if (visible) true else it.isRightDockOpen,
                activeDockTab = if (visible) DockTab.AI_AGENT else it.activeDockTab,
            )
        }
        if (promptPrefill != null) {
            _promptPrefill.value = promptPrefill
        }
        return buildJsonObject { put("visible", visible) }
    }

    override fun selectObject(objectName: String): JsonObject {
        _uiState.update { it.copy(selectedObjectName = objectName) }
        return buildJsonObject { put("selected_object", objectName) }
    }

    override fun setFrame(frame: Int): JsonObject {
        playbackState.seekTo(frame)
        return buildJsonObject { put("frame", playbackState.playheadFrame.value) }
    }

    override fun playbackControl(action: String): JsonObject {
        when (action.lowercase()) {
            "play" -> {
                playbackState.play()
                onPlayPauseChanged(true)
            }
            "pause" -> {
                playbackState.pause()
                onPlayPauseChanged(false)
            }
            "stop" -> {
                playbackState.stop()
                onPlayPauseChanged(false)
            }
            "jump_start" -> playbackState.jumpStart()
            "jump_end" -> playbackState.jumpEnd()
            else -> throw IllegalArgumentException("Unknown playback action: $action")
        }
        return buildJsonObject {
            put("action", action)
            put("is_playing", playbackState.isPlaying.value)
            put("frame", playbackState.playheadFrame.value)
        }
    }

    override fun setShadingMode(shadingMode: String): JsonObject {
        val mode = ShadingMode.entries.firstOrNull {
            it.name.equals(shadingMode, ignoreCase = true)
        } ?: throw IllegalArgumentException("Unknown shading mode: $shadingMode")
        setShadingMode(mode)
        return buildJsonObject { put("shading_mode", mode.name.lowercase()) }
    }

    override fun setTheme(theme: String): JsonObject {
        val resolved = StudioTheme.fromWireName(theme)
            ?: throw IllegalArgumentException("Unknown theme: $theme")
        _uiState.update { it.copy(theme = resolved) }
        return buildJsonObject { put("theme", resolved.wireName) }
    }

    override fun getState(): JsonObject {
        val s = _uiState.value
        return buildJsonObject {
            put("project_name", s.projectName)
            put("workspace", s.activeWorkspace.wireName)
            put("right_dock_open", s.isRightDockOpen)
            put("active_dock_tab", s.activeDockTab.wireName)
            put("timeline_expanded", s.isTimelineExpanded)
            put("shading_mode", s.shadingMode.name.lowercase())
            put("theme", s.theme.wireName)
            put("selected_object", s.selectedObjectName)
            put("frame", playbackState.playheadFrame.value)
            put("is_playing", playbackState.isPlaying.value)
            put("fps", playbackState.fps.value)
            put("mcp_running", s.mcpStatus.running)
        }
    }

    override fun onCleared() {
        playbackTickerJob?.cancel()
        agentJob?.cancel()
        uiLoopbackBridge?.close()
        McpForegroundService.onStopRequested = null
        super.onCleared()
    }
}
