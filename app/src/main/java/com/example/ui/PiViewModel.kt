package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.engine.AgentConversationMessage
import com.example.engine.AgentLoopEvent
import com.example.engine.AndroidLinuxEnv
import com.example.engine.BadgeKind
import com.example.engine.CostRow
import com.example.engine.DiffLine
import com.example.engine.DiffLineKind
import com.example.engine.ExtUiOps
import com.example.engine.LinuxBackend
import com.example.engine.LinuxDistro
import com.example.engine.LinuxEnvDiagnostics
import com.example.engine.LlamaCpuCatalogItem
import com.example.engine.LocalGgufModel
import com.example.engine.McpToolDef
import com.example.engine.OllamaCatalogModel
import com.example.engine.OllamaLocalModel
import com.example.engine.PI_COMMANDS
import com.example.engine.PI_MODELS
import com.example.engine.PaletteAction
import com.example.engine.PermDecision
import com.example.engine.PiAgentClient
import com.example.engine.PiAttachment
import com.example.engine.PiAttachmentUtils
import com.example.engine.PiBackgroundService
import com.example.engine.PiBansosExtension
import com.example.engine.PiBansosRelay
import com.example.engine.PiCheckpointStore
import com.example.engine.PiExportUtils
import com.example.engine.PiExtModeDef
import com.example.engine.PiExtPanelAction
import com.example.engine.PiExtPanelDef
import com.example.engine.PiExtStatusPill
import com.example.engine.PiExtToolbarButton
import com.example.engine.PiExtWidget
import com.example.engine.PiExtensionItem
import com.example.engine.PiExtensionStore
import com.example.engine.PiFxSettings
import com.example.engine.PiKeyStore
import com.example.engine.PiLocalCpuEngine
import com.example.engine.PiMcpClient
import com.example.engine.PiMode
import com.example.engine.PiNativeBridge
import com.example.engine.PiOllamaManager
import com.example.engine.PiPreferences
import com.example.engine.PiPricing
import com.example.engine.PiProvider
import com.example.engine.PiProviderConfig
import com.example.engine.PiSessionStore
import com.example.engine.PiSkillsStore
import com.example.engine.PiSoundSynth
import com.example.engine.PiTab
import com.example.engine.PiThemeId
import com.example.engine.PiUiState
import com.example.engine.PiWebFetcher
import com.example.engine.SlashCommand
import com.example.engine.PtyMode
import com.example.engine.PtySessionController
import com.example.engine.PtyUiState
import com.example.engine.RootfsInstaller
import com.example.engine.TermEntry
import com.example.engine.ToastMessage
import com.example.engine.ToolKind
import com.example.engine.Vt100TerminalBuffer
import com.example.engine.WorkspaceImporter
import com.example.engine.WorkspaceProjectStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.random.Random

data class PtyTabInfo(
    val id: String,
    val label: String,
    val running: Boolean = false,
    val mode: PtyMode = PtyMode.ANDROID_SH
)

class PiViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = PiPreferences(application)
    private val keyStore = PiKeyStore(application)
    private val sessionStore = PiSessionStore(application)
    private val skillsStore = PiSkillsStore(application)
    private val extensionStore = PiExtensionStore(application)
    private val checkpointStore = PiCheckpointStore(application)
    private val projectStore = WorkspaceProjectStore(application)
    private val mcpClient = PiMcpClient(application, keyStore)
    private val agentClient = PiAgentClient()

    private var ptyTabSeq = 1
    private val ptySessions = linkedMapOf<String, PtySessionController>()
    private val _activePtyTabId = MutableStateFlow("pty_1")
    val activePtyTabId: StateFlow<String> = _activePtyTabId.asStateFlow()
    private val _ptyTabs = MutableStateFlow(listOf(PtyTabInfo(id = "pty_1", label = ">_ 1")))
    val ptyTabs: StateFlow<List<PtyTabInfo>> = _ptyTabs.asStateFlow()
    private val _ptyState = MutableStateFlow(PtyUiState())
    val ptyState: StateFlow<PtyUiState> = _ptyState.asStateFlow()
    private var ptyObserverJob: Job? = null

    private fun activePtyController(): PtySessionController =
        ptySessions[_activePtyTabId.value] ?: ptySessions.values.first()

    val terminalBuffer: Vt100TerminalBuffer get() = activePtyController().terminalBuffer

    private val _state = MutableStateFlow(PiUiState())
    val state: StateFlow<PiUiState> = _state.asStateFlow()

    private val conversationHistory = mutableListOf<AgentConversationMessage>()
    private var activeJob: Job? = null
    private var pendingPermId: String? = null
    private var pendingPermDeferred: CompletableDeferred<PermDecision>? = null
    private var pendingQuestionId: String? = null
    private var pendingQuestionDeferred: CompletableDeferred<String>? = null
    private val runtimeExtPills = linkedMapOf<String, List<PiExtStatusPill>>()
    private val runtimeExtWidgets = linkedMapOf<String, List<PiExtWidget>>()
    private val runtimeExtModes = linkedMapOf<String, List<PiExtModeDef>>()
    private val runtimeExtToolbarButtons = linkedMapOf<String, List<PiExtToolbarButton>>()
    private val runtimeExtPanels = linkedMapOf<String, List<PiExtPanelDef>>()
    private var toastSeq = 0L
    private var historyIndex = -1

    init {
        val savedTheme = prefs.loadTheme()
        val savedFx = prefs.loadFx()
        val savedBackend = prefs.loadBackend()
        val savedDistro = prefs.loadDistro()
        val savedAlwaysAllowed = prefs.loadAlwaysAllowed()
        val activeSessionId = prefs.loadActiveSessionId()
        val savedProvider = keyStore.loadProviderConfig()
        val savedKeyReady = !savedProvider.provider.requiresKey || keyStore.hasKey(savedProvider.provider.key)
        val savedServers = mcpClient.loadServers()
        val savedSkills = skillsStore.loadSkills()
        val rawExtensions = extensionStore.loadExtensions()
        val savedExtensions = rawExtensions.firstOrNull { it.id == PiBansosExtension.EXTENSION_ID }?.let { existing ->
            val hasRelayCmd = existing.commands.any { it.cmd == "/bansos-relay" }
            val hasRelayAction = existing.ui.widgets.any { w -> w.actions.any { it.cmd == "/bansos-relay" } }
            if (hasRelayCmd && hasRelayAction) rawExtensions
            else extensionStore.addOrReplaceExtension(PiBansosExtension.buildExtensionItem().copy(enabled = existing.enabled))
        } ?: rawExtensions
        PiSoundSynth.enabled = savedFx.sound

        val projects = projectStore.listProjects()
        val activeProject = projectStore.getActiveProject()
        val diag = AndroidLinuxEnv.inspect(application, savedDistro, activeProject.path)
        val effectiveBackend = if (savedBackend == LinuxBackend.CHROOT && !diag.hasRoot) LinuxBackend.PROOT else savedBackend
        val plan = PiNativeBridge.buildLaunchPlan(
            backend = effectiveBackend,
            distro = savedDistro,
            diag = diag,
            binds = listOf("/sdcard", "/dev", "/proc", "/sys", "/tmp"),
            link2Symlink = true,
            killOnExit = true
        )

        val activeProjectId = activeProject.id
        val candidateSessionId = activeProject.lastSessionId
            .takeIf { it.isNotBlank() && sessionStore.loadSession(it)?.projectId == activeProjectId }
            ?: sessionStore.listSessionsForProject(activeProjectId).firstOrNull()?.id
            ?: activeSessionId.takeIf {
                val loaded = sessionStore.loadSession(it)
                loaded == null || loaded.projectId == activeProjectId
            }
            ?: sessionStore.newSessionId()
        if (candidateSessionId != activeProject.lastSessionId) {
            projectStore.setProjectLastSessionId(activeProjectId, candidateSessionId)
        }
        if (candidateSessionId != activeSessionId) {
            prefs.saveActiveSessionId(candidateSessionId)
        }

        val loadedSession = sessionStore.loadSession(candidateSessionId)
        if (loadedSession != null) conversationHistory.addAll(loadedSession.messages)

        val seedEntries = buildInitialEntries(
            diag = diag,
            providerConfig = savedProvider,
            keyReady = savedKeyReady,
            loaded = loadedSession
        )

        _state.update {
            it.copy(
                themeId = savedTheme,
                fx = savedFx,
                backend = effectiveBackend,
                distro = savedDistro,
                envDiagnostics = diag,
                launchPlan = plan,
                rootfsSizeMb = RootfsInstaller.calculateDirSizeBytes(File(diag.rootfsDir)) / (1024L * 1024L),
                checkpointCount = checkpointStore.count(),
                providerConfig = savedProvider,
                providerKeyReady = savedKeyReady,
                activeSessionId = candidateSessionId,
                savedSessions = sessionStore.listSessions(),
                workspaceProjects = projectStore.listProjects(),
                activeProjectId = activeProjectId,
                mcpServers = savedServers,
                extensions = savedExtensions,
                extStatusPills = savedExtensions.filter { it.enabled }.flatMap { it.ui.statusPills },
                extWidgets = savedExtensions.filter { it.enabled }.flatMap { it.ui.widgets },
                extModes = savedExtensions.filter { it.enabled }.flatMap { it.ui.modes },
                extToolbarButtons = savedExtensions.filter { it.enabled }.flatMap { it.ui.toolbarButtons },
                extPanels = savedExtensions.filter { it.enabled }.flatMap { it.ui.panels },
                activeExtModeId = prefs.loadActiveExtModeId()?.takeIf { savedId ->
                    savedExtensions.filter { it.enabled }.flatMap { it.ui.modes }.any { it.fullId == savedId || it.id == savedId }
                },
                skills = savedSkills,
                alwaysAllowedCommands = savedAlwaysAllowed,
                tokIn = loadedSession?.tokIn ?: 0,
                tokOut = loadedSession?.tokOut ?: 0,
                costUsd = loadedSession?.costUsd ?: 0.0,
                exchanges = loadedSession?.messages?.count { m -> m.role == "assistant" } ?: 0,
                ollamaHostUrl = if (savedProvider.provider == PiProvider.OLLAMA) PiOllamaManager.deriveHostUrl(savedProvider.baseUrl) else PiOllamaManager.DEFAULT_HOST_URL,
                ollamaInstalled = PiOllamaManager.findBinaryInRootfs(diag) != null,
                localCpuInstalled = PiLocalCpuEngine.findServerBinaryInRootfs(diag) != null,
                localCpuGgufModels = PiLocalCpuEngine.listLocalGgufModels(diag),
                localEngineMode = if (
                    PiOllamaManager.findBinaryInRootfs(diag) != null &&
                    PiLocalCpuEngine.findServerBinaryInRootfs(diag) == null
                ) "ollama" else "cpu_lite",
                entries = seedEntries
            )
        }

        // Inicializar primera pestaña PTY + servicio en primer plano (Android 15 specialUse)
        val initialPty = makePtyController("pty_1")
        ptySessions["pty_1"] = initialPty
        observeActivePty("pty_1")

        PiBackgroundService.setStopListener {
            viewModelScope.launch {
                interrupt()
                stopAllPty()
            }
        }

        if (savedServers.any { it.enabled }) {
            refreshMcpTools(silent = true)
        }

        if (savedExtensions.any { it.id == PiBansosExtension.EXTENSION_ID && it.enabled }) {
            viewModelScope.launch(Dispatchers.IO) {
                val probe = PiBansosExtension.probeLocalDaemonSnapshot()
                if (probe.alive) {
                    val models = probe.models.distinct().ifEmpty { listOf("auto") }
                    val needsAutoSwitch = savedProvider.provider.requiresKey && !savedKeyReady
                    val nextCfg = if (needsAutoSwitch) {
                        val picked = models.firstOrNull() ?: "auto"
                        val updated = savedProvider.copy(
                            provider = PiProvider.CUSTOM,
                            model = picked,
                            baseUrl = "${PiBansosExtension.LOCAL_DAEMON_BASE}/v1/chat/completions"
                        )
                        keyStore.saveProviderConfig(updated)
                        updated
                    } else savedProvider
                    _state.update {
                        it.copy(
                            bansosDaemonAlive = true,
                            extProviderModels = if (needsAutoSwitch || it.providerConfig.baseUrl.startsWith(PiBansosExtension.LOCAL_DAEMON_BASE)) models else it.extProviderModels,
                            providerConfig = nextCfg,
                            providerKeyReady = if (needsAutoSwitch) true else it.providerKeyReady
                        )
                    }
                }
            }
        }

        if (savedProvider.provider == PiProvider.OLLAMA ||
            PiOllamaManager.findBinaryInRootfs(diag) != null ||
            PiLocalCpuEngine.findServerBinaryInRootfs(diag) != null
        ) {
            refreshOllamaStatus(silent = true)
        }

        viewModelScope.launch {
            while (true) {
                delay(1000L)
                _state.update { it.copy(elapsedSecs = it.elapsedSecs + 1) }
            }
        }
    }

    override fun onCleared() {
        PiBackgroundService.setStopListener(null)
        agentClient.cancelActiveCall()
        PiOllamaManager.cancelActivePull()
        PiLocalCpuEngine.cancelActiveGgufDownload()
        PiBansosExtension.stopManagedDaemon()
        ptyObserverJob?.cancel()
        ptySessions.values.forEach { it.stop() }
        PiBackgroundService.stop(getApplication())
        super.onCleared()
    }

    private fun syncBgServiceIdle() {
        val anyPtyRunning = ptySessions.values.any { it.state.value.running }
        val st = _state.value
        if (!st.busy && !st.rootfsBusy && !st.bansosInstallBusy && !st.ollamaInstallBusy && !st.localCpuInstallBusy &&
            st.ollamaPullingModel == null && st.localCpuDownloadingName == null && !anyPtyRunning
        ) {
            PiBackgroundService.stop(getApplication())
        }
    }

    private fun uid(): String = UUID.randomUUID().toString().take(8)
    private fun nowTime(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    private fun persistCurrentSession() {
        val st = _state.value
        val msgSnapshot = synchronized(conversationHistory) { conversationHistory.toList() }
        val entriesSnapshot = st.entries
        val sessionId = st.activeSessionId
        val projectId = st.activeProjectId
        val tokIn = st.tokIn
        val tokOut = st.tokOut
        val costUsd = st.costUsd
        viewModelScope.launch(Dispatchers.IO) {
            persistSessionSnapshot(sessionId, projectId, msgSnapshot, entriesSnapshot, tokIn, tokOut, costUsd)
        }
    }

    private suspend fun persistCurrentSessionAsync() {
        val st = _state.value
        val msgSnapshot = synchronized(conversationHistory) { conversationHistory.toList() }
        val entriesSnapshot = st.entries
        val sessionId = st.activeSessionId
        val projectId = st.activeProjectId
        val tokIn = st.tokIn
        val tokOut = st.tokOut
        val costUsd = st.costUsd
        withContext(Dispatchers.IO) {
            persistSessionSnapshot(sessionId, projectId, msgSnapshot, entriesSnapshot, tokIn, tokOut, costUsd)
        }
    }

    private fun persistSessionSnapshot(
        sessionId: String,
        projectId: String,
        messages: List<AgentConversationMessage>,
        entries: List<TermEntry>,
        tokIn: Int,
        tokOut: Int,
        costUsd: Double
    ) {
        sessionStore.saveSession(
            id = sessionId,
            messages = messages,
            entries = entries,
            tokIn = tokIn,
            tokOut = tokOut,
            costUsd = costUsd,
            projectId = projectId
        )
        projectStore.setProjectLastSessionId(projectId, sessionId)
        val refreshed = sessionStore.listSessions()
        _state.update { it.copy(savedSessions = refreshed) }
    }

    // ---------------------------------------------------------
    // Navegación, diálogos, tema y consola
    // ---------------------------------------------------------

    fun selectTab(tab: PiTab) {
        _state.update { it.copy(activeTab = tab) }
        PiSoundSynth.tick()
    }

    private fun inspectCurrentEnv(distro: LinuxDistro = _state.value.distro): LinuxEnvDiagnostics =
        AndroidLinuxEnv.inspect(getApplication(), distro, projectStore.getActiveProject().path)

    fun setProjectsDialogOpen(open: Boolean) {
        if (open) {
            val projects = projectStore.listProjects()
            val activeId = projectStore.getActiveProjectId()
            _state.update {
                it.copy(
                    projectsDialogOpen = true,
                    workspaceProjects = projects,
                    activeProjectId = activeId
                )
            }
            PiSoundSynth.tick()
        } else {
            _state.update { it.copy(projectsDialogOpen = false) }
        }
    }

    fun toggleShowAllChatEntries() {
        _state.update { it.copy(showAllChatEntries = !it.showAllChatEntries) }
        PiSoundSynth.tick()
    }

    private fun resolveProjectSessionId(project: com.example.engine.WorkspaceProject): String {
        val savedLast = project.lastSessionId
        if (savedLast.isNotBlank()) {
            val loaded = sessionStore.loadSession(savedLast)
            if (loaded != null && loaded.projectId == project.id) return savedLast
        }
        sessionStore.listSessionsForProject(project.id).firstOrNull()?.id?.let { return it }
        return sessionStore.newSessionId()
    }

    private fun applyActiveProject(
        project: com.example.engine.WorkspaceProject,
        announce: Boolean,
        persistOutgoing: Boolean = true
    ) {
        val prevState = _state.value
        val switchedProject = project.id != prevState.activeProjectId
        if (persistOutgoing && switchedProject && (conversationHistory.isNotEmpty() || prevState.entries.size > 1)) {
            val outMsgSnap = synchronized(conversationHistory) { conversationHistory.toList() }
            sessionStore.saveSession(
                id = prevState.activeSessionId,
                messages = outMsgSnap,
                entries = prevState.entries,
                tokIn = prevState.tokIn,
                tokOut = prevState.tokOut,
                costUsd = prevState.costUsd,
                projectId = prevState.activeProjectId
            )
            projectStore.setProjectLastSessionId(prevState.activeProjectId, prevState.activeSessionId)
        }

        val diag = AndroidLinuxEnv.inspect(getApplication(), prevState.distro, project.path)
        val (exts, _) = extensionStore.scanWorkspaceExtensions(diag.workspaceDir)

        val nextSessionId: String
        val nextEntries: List<TermEntry>
        val nextTokIn: Int
        val nextTokOut: Int
        val nextCost: Double
        val nextExchanges: Int

        if (switchedProject) {
            nextSessionId = resolveProjectSessionId(project)
            projectStore.setProjectLastSessionId(project.id, nextSessionId)
            prefs.saveActiveSessionId(nextSessionId)
            val loaded = sessionStore.loadSession(nextSessionId)
            conversationHistory.clear()
            if (loaded != null) conversationHistory.addAll(loaded.messages)
            nextTokIn = loaded?.tokIn ?: 0
            nextTokOut = loaded?.tokOut ?: 0
            nextCost = loaded?.costUsd ?: 0.0
            nextExchanges = loaded?.messages?.count { it.role == "assistant" } ?: 0
            nextEntries = buildInitialEntries(diag, prevState.providerConfig, prevState.providerKeyReady, loaded)
        } else {
            nextSessionId = prevState.activeSessionId
            nextEntries = prevState.entries
            nextTokIn = prevState.tokIn
            nextTokOut = prevState.tokOut
            nextCost = prevState.costUsd
            nextExchanges = prevState.exchanges
        }

        val projects = projectStore.listProjects()
        _state.update {
            it.copy(
                workspaceProjects = projects,
                activeProjectId = project.id,
                activeSessionId = nextSessionId,
                savedSessions = sessionStore.listSessions(),
                envDiagnostics = diag,
                extensions = exts,
                projectsDialogOpen = false,
                showAllChatEntries = if (switchedProject) false else it.showAllChatEntries,
                attachments = if (switchedProject) emptyList() else it.attachments,
                tokIn = nextTokIn,
                tokOut = nextTokOut,
                costUsd = nextCost,
                exchanges = nextExchanges,
                compacted = if (switchedProject) false else it.compacted,
                entries = nextEntries
            )
        }
        rebuildLaunchPlan(diag = diag)
        syncExtensionUi(exts)
        if (announce) {
            PiSoundSynth.ok()
            val ruleTag = if (project.maxVisibleMessages > 0) " · máx ${project.maxVisibleMessages}" else ""
            showToast("proyecto activo: ${project.name}$ruleTag", "⌂")
            if (!switchedProject) {
                appendEntry(TermEntry.SysMsg(uid(), "⌂ workspace activo: ${project.name} (${project.fileCount} arch.)"))
            }
        }
    }

    fun selectWorkspaceProject(id: String) {
        if (_state.value.busy && id != _state.value.activeProjectId) {
            showToast("interrumpe la ejecución primero (esc) antes de cambiar de proyecto", "⚠", isWarning = true)
            return
        }
        val picked = projectStore.selectProject(id)
        applyActiveProject(picked, announce = true)
    }

    fun createWorkspaceProject(
        name: String,
        description: String = "",
        chatRules: String = "",
        maxVisibleMessages: Int = WorkspaceProjectStore.DEFAULT_MAX_VISIBLE_MESSAGES,
        compactSysMessages: Boolean = false
    ) {
        if (_state.value.busy) {
            showToast("interrumpe la ejecución primero (esc)", "⚠", isWarning = true)
            return
        }
        val res = projectStore.createProject(name, description, chatRules, maxVisibleMessages, compactSysMessages)
        res.onSuccess { created ->
            applyActiveProject(created, announce = true)
        }.onFailure { err ->
            PiSoundSynth.err()
            showToast(err.message ?: "no se pudo crear el proyecto", "✖", isError = true)
        }
    }

    fun updateWorkspaceProject(
        id: String,
        name: String,
        description: String,
        chatRules: String? = null,
        maxVisibleMessages: Int? = null,
        compactSysMessages: Boolean? = null
    ) {
        val res = projectStore.updateProject(id, name, description, chatRules, maxVisibleMessages, compactSysMessages)
        res.onSuccess { updated ->
            _state.update {
                it.copy(
                    workspaceProjects = projectStore.listProjects(),
                    activeProjectId = projectStore.getActiveProjectId(),
                    showAllChatEntries = if (id == it.activeProjectId) false else it.showAllChatEntries
                )
            }
            PiSoundSynth.ok()
            showToast("proyecto y reglas guardados: ${updated.name}", "✔")
        }.onFailure { err ->
            PiSoundSynth.err()
            showToast(err.message ?: "error actualizando proyecto", "✖", isError = true)
        }
    }

    fun deleteWorkspaceProject(id: String) {
        if (_state.value.busy && id == _state.value.activeProjectId) {
            showToast("interrumpe la ejecución primero (esc)", "⚠", isWarning = true)
            return
        }
        val wasActive = id == _state.value.activeProjectId
        val res = projectStore.deleteProject(id)
        res.onSuccess { remaining ->
            sessionStore.deleteSessionsForProject(id)
            if (wasActive) {
                val fallback = projectStore.getActiveProject()
                applyActiveProject(fallback, announce = false, persistOutgoing = false)
            } else {
                _state.update {
                    it.copy(
                        workspaceProjects = remaining,
                        activeProjectId = projectStore.getActiveProjectId(),
                        savedSessions = sessionStore.listSessions()
                    )
                }
            }
            PiSoundSynth.ok()
            showToast("proyecto y sus chats eliminados", "⌫")
        }.onFailure { err ->
            PiSoundSynth.err()
            showToast(err.message ?: "no se pudo eliminar", "✖", isError = true)
        }
    }

    fun setPaletteOpen(open: Boolean) {
        _state.update { it.copy(paletteOpen = open) }
        if (open) PiSoundSynth.tick()
    }

    fun setConsoleSheetOpen(open: Boolean) {
        _state.update { it.copy(consoleSheetOpen = open) }
        if (open) PiSoundSynth.tick()
    }

    fun setProviderDialogOpen(open: Boolean) {
        _state.update { it.copy(providerDialogOpen = open) }
        if (open) PiSoundSynth.tick()
    }

    fun setSessionsDialogOpen(open: Boolean) {
        if (open) _state.update { it.copy(savedSessions = sessionStore.listSessions()) }
        _state.update { it.copy(sessionsDialogOpen = open) }
        if (open) PiSoundSynth.tick()
    }

    fun setMcpDialogOpen(open: Boolean, initialTab: Int = 0) {
        _state.update {
            it.copy(
                mcpDialogOpen = open,
                mcpDialogInitialTab = if (open) initialTab.coerceIn(0, 2) else it.mcpDialogInitialTab
            )
        }
        if (open) PiSoundSynth.tick()
    }

    fun hasStoredKeyFor(provider: PiProvider): Boolean = keyStore.hasKey(provider.key)

    fun saveProviderConfig(config: PiProviderConfig, newApiKey: String?) {
        keyStore.saveProviderConfig(config)
        if (!newApiKey.isNullOrBlank()) keyStore.saveApiKey(config.provider.key, newApiKey)
        val keyReady = !config.provider.requiresKey || keyStore.hasKey(config.provider.key)
        _state.update {
            it.copy(
                providerConfig = config,
                providerKeyReady = keyReady,
                providerDialogOpen = false,
                extProviderModels = if (config.baseUrl.startsWith(PiBansosExtension.LOCAL_DAEMON_BASE)) it.extProviderModels else emptyList()
            )
        }
        PiSoundSynth.ok()
        showToast("proveedor activo: ${config.provider.label} · ${config.model}", "✔")
    }

    suspend fun testProviderConnection(config: PiProviderConfig, newApiKey: String?): Result<String> {
        val effectiveKey = if (!newApiKey.isNullOrBlank()) {
            newApiKey.trim()
        } else {
            withContext(Dispatchers.IO) { runCatching { keyStore.loadApiKey(config.provider.key) }.getOrDefault("") }
        }
        return agentClient.testConnection(config, effectiveKey)
    }

    // ---------------------------------------------------------
    // Multi-sesión y reglas de permisos persistentes
    // ---------------------------------------------------------

    fun createNewSession() {
        if (_state.value.busy) {
            showToast("interrumpe la ejecución primero (esc)", "⚠", isWarning = true)
            return
        }
        val activeProjId = _state.value.activeProjectId
        val newId = sessionStore.newSessionId()
        prefs.saveActiveSessionId(newId)
        projectStore.setProjectLastSessionId(activeProjId, newId)
        conversationHistory.clear()
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
        _state.update {
            it.copy(
                activeSessionId = newId,
                tokIn = 0,
                tokOut = 0,
                costUsd = 0.0,
                exchanges = 0,
                compacted = false,
                showAllChatEntries = false,
                attachments = emptyList(),
                entries = buildInitialEntries(diag, it.providerConfig, it.providerKeyReady, null),
                savedSessions = sessionStore.listSessions(),
                workspaceProjects = projectStore.listProjects()
            )
        }
        PiSoundSynth.ok()
        showToast("nueva sesión en ${_state.value.activeProjectName}", "+")
    }

    fun switchSession(sessionId: String) {
        if (_state.value.busy) {
            showToast("interrumpe la ejecución primero (esc)", "⚠", isWarning = true)
            return
        }
        val loaded = sessionStore.loadSession(sessionId) ?: return
        val targetProj = projectStore.selectProject(loaded.projectId)
        projectStore.setProjectLastSessionId(targetProj.id, sessionId)
        prefs.saveActiveSessionId(sessionId)
        conversationHistory.clear()
        conversationHistory.addAll(loaded.messages)
        val diag = AndroidLinuxEnv.inspect(getApplication(), _state.value.distro, targetProj.path)
        val (exts, _) = extensionStore.scanWorkspaceExtensions(diag.workspaceDir)
        _state.update {
            it.copy(
                activeProjectId = targetProj.id,
                workspaceProjects = projectStore.listProjects(),
                envDiagnostics = diag,
                extensions = exts,
                activeSessionId = sessionId,
                tokIn = loaded.tokIn,
                tokOut = loaded.tokOut,
                costUsd = loaded.costUsd,
                exchanges = loaded.messages.count { m -> m.role == "assistant" },
                compacted = false,
                showAllChatEntries = false,
                attachments = emptyList(),
                entries = buildInitialEntries(diag, it.providerConfig, it.providerKeyReady, loaded),
                savedSessions = sessionStore.listSessions()
            )
        }
        rebuildLaunchPlan(diag = diag)
        syncExtensionUi(exts)
        PiSoundSynth.tick()
        showToast("sesión abierta: ${loaded.title}", "◫")
    }

    fun renameSession(sessionId: String, title: String) {
        sessionStore.renameSession(sessionId, title)
        _state.update { it.copy(savedSessions = sessionStore.listSessions()) }
        showToast("sesión renombrada", "✔")
    }

    fun deleteSession(sessionId: String) {
        val activeProjId = _state.value.activeProjectId
        sessionStore.deleteSession(sessionId)
        val list = sessionStore.listSessions()
        if (sessionId == _state.value.activeSessionId) {
            val next = list.firstOrNull { it.projectId == activeProjId }
            if (next != null) switchSession(next.id) else createNewSession()
        } else {
            _state.update { it.copy(savedSessions = list) }
        }
        showToast("sesión eliminada", "⌫")
    }

    fun exportSessionMarkdown(sessionId: String) {
        val md = sessionStore.exportMarkdown(sessionId)
        PiExportUtils.copyToClipboard(getApplication(), "pi-session.md", md)
        runCatching { PiExportUtils.shareText(getApplication(), "pi-session.md", md) }
        showToast("sesión exportada en Markdown", "↓")
    }

    fun clearAlwaysAllowed() {
        prefs.saveAlwaysAllowed(emptySet())
        _state.update { it.copy(alwaysAllowedCommands = emptySet()) }
        showToast("reglas «permitir siempre» eliminadas", "↺")
    }

    fun revertLastCheckpoint() {
        val ws = _state.value.envDiagnostics?.workspaceDir ?: return
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { checkpointStore.revertLast(ws) }
            _state.update { it.copy(checkpointCount = checkpointStore.count()) }
            val msg = res.getOrElse { it.message ?: "no hay checkpoints para revertir" }
            if (res.isSuccess) {
                appendEntry(TermEntry.SysMsg(uid(), "↶ $msg"))
                PiSoundSynth.ok()
                showToast(msg, "↶")
            } else {
                showToast(msg, "ℹ", isWarning = true)
            }
        }
    }

    fun forkSessionFromEntry(entryId: String) {
        if (_state.value.busy) {
            showToast("interrumpe la ejecución primero (esc)", "⚠", isWarning = true)
            return
        }
        val st = _state.value
        val idx = st.entries.indexOfFirst { it.id == entryId }
        if (idx < 0) return
        val keptEntries = st.entries.subList(0, idx + 1).toList()
        val msgCount = keptEntries.count { it is TermEntry.UserMsg || it is TermEntry.AgentMsg }
        val keptMsgs = conversationHistory.take(msgCount.coerceAtLeast(1))
        val curTitle = st.savedSessions.firstOrNull { it.id == st.activeSessionId }?.title ?: "sesión"
        val newId = sessionStore.forkSession(curTitle, keptMsgs, keptEntries, st.tokIn, st.tokOut, st.costUsd, projectId = st.activeProjectId)
        switchSession(newId)
        PiSoundSynth.chime()
        showToast("sesión bifurcada (fork)", "⑂")
    }

    fun regenerateLastTurn() {
        if (_state.value.busy) {
            showToast("pi está trabajando — esc para interrumpir", "⚠", isWarning = true)
            return
        }
        val lastUserIdx = conversationHistory.indexOfLast { it.role == "user" }
        if (lastUserIdx < 0) {
            showToast("no hay turno previo que regenerar", "ℹ")
            return
        }
        val lastUserText = conversationHistory[lastUserIdx].content
        while (conversationHistory.size > lastUserIdx) {
            conversationHistory.removeAt(conversationHistory.lastIndex)
        }
        val entries = _state.value.entries.toMutableList()
        val lastUserEntryIdx = entries.indexOfLast { it is TermEntry.UserMsg }
        if (lastUserEntryIdx >= 0) {
            while (entries.size > lastUserEntryIdx) {
                entries.removeAt(entries.lastIndex)
            }
            _state.update { it.copy(entries = entries) }
        }
        submit(lastUserText)
    }

    fun editUserMessage(entryId: String, newText: String) {
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return
        if (_state.value.busy) {
            showToast("interrumpe la ejecución primero (esc)", "⚠", isWarning = true)
            return
        }
        val entries = _state.value.entries
        val entryIdx = entries.indexOfFirst { it.id == entryId && it is TermEntry.UserMsg }
        if (entryIdx < 0) return

        // Cuántos UserMsg aparecen ANTES del mensaje editado (índice 0-based en el historial de usuario)
        val userOrdinal = entries.take(entryIdx).count { it is TermEntry.UserMsg }
        var seenUsers = 0
        var convCutIdx = -1
        for (i in conversationHistory.indices) {
            if (conversationHistory[i].role == "user") {
                if (seenUsers == userOrdinal) {
                    convCutIdx = i
                    break
                }
                seenUsers++
            }
        }
        if (convCutIdx >= 0) {
            while (conversationHistory.size > convCutIdx) {
                conversationHistory.removeAt(conversationHistory.lastIndex)
            }
        }
        val trimmedEntries = entries.take(entryIdx)
        _state.update { it.copy(entries = trimmedEntries, compacted = false) }
        submit(trimmed)
    }

    // ---------------------------------------------------------
    // Adjuntos (Photo Picker / SAF) y carpeta de proyecto SAF
    // ---------------------------------------------------------

    fun addAttachmentFromImage(uri: Uri) {
        viewModelScope.launch {
            val att = PiAttachmentUtils.fromImageUri(getApplication(), uri)
            if (att != null) {
                _state.update { it.copy(attachments = (it.attachments + att).takeLast(4)) }
                showToast("imagen adjunta: ${att.displayName}", "▣")
            } else {
                showToast("no se pudo leer la imagen", "✖", isError = true)
            }
        }
    }

    fun addAttachmentFromDocument(uri: Uri) {
        viewModelScope.launch {
            val att = PiAttachmentUtils.fromDocumentUri(getApplication(), uri)
            if (att != null) {
                _state.update { it.copy(attachments = (it.attachments + att).takeLast(4)) }
                showToast("adjunto: ${att.displayName}", "◫")
            } else {
                showToast("no se pudo leer el archivo", "✖", isError = true)
            }
        }
    }

    fun removeAttachment(id: String) {
        _state.update { it.copy(attachments = it.attachments.filterNot { a -> a.id == id }) }
    }

    fun importWorkspaceFolder(treeUri: Uri) {
        val diag = _state.value.envDiagnostics ?: return
        val ws = File(diag.workspaceDir)
        PiBackgroundService.updateStatus(getApplication(), "Importando carpeta al workspace…")
        viewModelScope.launch {
            val res = WorkspaceImporter.importDocumentTree(getApplication(), treeUri, ws) { msg ->
                _state.update { it.copy(rootfsStatus = msg) }
            }
            syncBgServiceIdle()
            if (res.ok) {
                appendEntry(TermEntry.SysMsg(uid(), "✔ ${res.message}"))
                PiSoundSynth.chime()
                showToast(res.message, "✔")
            } else {
                showToast(res.message, "✖", isError = true)
            }
        }
    }

    fun exportWorkspaceFolder(treeUri: Uri) {
        val diag = _state.value.envDiagnostics ?: return
        val ws = File(diag.workspaceDir)
        PiBackgroundService.updateStatus(getApplication(), "Exportando workspace…")
        viewModelScope.launch {
            val res = WorkspaceImporter.exportWorkspaceToTree(getApplication(), treeUri, ws) { msg ->
                _state.update { it.copy(rootfsStatus = msg) }
            }
            syncBgServiceIdle()
            if (res.ok) {
                appendEntry(TermEntry.SysMsg(uid(), "↑ ${res.message}"))
                PiSoundSynth.chime()
                showToast(res.message, "↑")
            } else {
                showToast(res.message, "✖", isError = true)
            }
        }
    }

    // ---------------------------------------------------------
    // MCP & Skills
    // ---------------------------------------------------------

    fun addMcpServer(name: String, url: String, token: String?, transport: String = "http") {
        val res = mcpClient.addOrUpdateServer(name, url, token, transport = transport)
        if (res.isSuccess) {
            _state.update { it.copy(mcpServers = mcpClient.loadServers()) }
            refreshMcpTools(silent = false)
        } else {
            showToast(res.exceptionOrNull()?.message ?: "configuración MCP inválida", "✖", isError = true)
        }
    }

    fun toggleMcpServer(id: String, enabled: Boolean) {
        val next = mcpClient.toggleServer(id, enabled)
        _state.update { it.copy(mcpServers = next) }
        refreshMcpTools(silent = true)
    }

    fun deleteMcpServer(id: String) {
        val next = mcpClient.removeServer(id)
        _state.update { st -> st.copy(mcpServers = next, mcpTools = st.mcpTools.filterNot { it.serverId == id }) }
        showToast("servidor MCP eliminado", "⌫")
    }

    fun refreshMcpTools(silent: Boolean = false) {
        val enabled = mcpClient.loadServers().filter { it.enabled }
        if (enabled.isEmpty()) {
            _state.update { it.copy(mcpTools = emptyList()) }
            if (!silent) showToast("no hay servidores MCP activos", "ℹ")
            return
        }
        val diag = _state.value.envDiagnostics
        val plan = _state.value.launchPlan
        viewModelScope.launch {
            val all = mutableListOf<McpToolDef>()
            var errors = 0
            enabled.forEach { srv ->
                val res = mcpClient.discoverTools(srv, diag, plan)
                if (res.isSuccess) all += res.getOrDefault(emptyList())
                else {
                    errors++
                    if (!silent) showToast("${srv.name}: ${res.exceptionOrNull()?.message}", "⚠", isWarning = true)
                }
            }
            _state.update { it.copy(mcpTools = all) }
            if (!silent) showToast("MCP: ${all.size} herramientas activas" + if (errors > 0) " ($errors err)" else "", "✔")
        }
    }

    fun addSkill(name: String, description: String, prompt: String) {
        val next = skillsStore.addSkill(name, description, prompt)
        _state.update { it.copy(skills = next) }
        showToast("skill guardada: $name", "✔")
    }

    fun toggleSkill(id: String, enabled: Boolean) {
        _state.update { it.copy(skills = skillsStore.toggleSkill(id, enabled)) }
    }

    fun deleteSkill(id: String) {
        _state.update { it.copy(skills = skillsStore.deleteSkill(id)) }
        showToast("skill eliminada", "⌫")
    }

    // ---------------------------------------------------------
    // Extensiones Pi (manifiestos JSON, scripts PRoot/sh, webhooks)
    // ---------------------------------------------------------

    fun importExtensionFromUri(uri: Uri) {
        val ctx = getApplication<Application>()
        val name = runCatching {
            ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "extension.json"

        viewModelScope.launch {
            val res = extensionStore.importFromUri(uri, name)
            if (res.isSuccess) {
                val item = res.getOrThrow()
                val next = extensionStore.loadExtensions()
                runtimeExtPills.remove(item.id)
                runtimeExtWidgets.remove(item.id)
                _state.update { it.copy(extensions = next) }
                syncExtensionUi(next)
                item.ui.themeId?.let { t -> PiThemeId.fromQuery(t)?.let { applyTheme(it) } }
                PiSoundSynth.chime()
                showToast("extensión cargada: ${item.name}", "✔")
            } else {
                PiSoundSynth.err()
                showToast(res.exceptionOrNull()?.message ?: "error importando extensión", "✖", isError = true)
            }
        }
    }

    fun addQuickExtension(
        name: String,
        description: String,
        slashCmd: String,
        actionType: String,
        payload: String,
        systemPrompt: String
    ) {
        val next = extensionStore.addQuickExtension(name, description, slashCmd, actionType, payload, systemPrompt)
        _state.update { it.copy(extensions = next) }
        syncExtensionUi(next)
        PiSoundSynth.ok()
        showToast("extensión guardada: $name", "✔")
    }

    fun installSampleExtension() {
        val obj = JSONObject(PiExtensionStore.SAMPLE_MANIFEST_JSON)
        val item = extensionStore.parseExtensionJson(obj, defaultSource = "local") ?: return
        val next = extensionStore.addOrReplaceExtension(item)
        runtimeExtPills.remove(item.id)
        runtimeExtWidgets.remove(item.id)
        _state.update { it.copy(extensions = next) }
        syncExtensionUi(next)
        PiSoundSynth.chime()
        showToast("ejemplo instalado: ${item.name} (/audit)", "✔")
    }

    fun installAgentTeamTemplate() {
        val obj = JSONObject(PiExtensionStore.AGENT_TEAM_TEMPLATE_JSON)
        val item = extensionStore.parseExtensionJson(obj, defaultSource = "local") ?: return
        val next = extensionStore.addOrReplaceExtension(item)
        runtimeExtPills.remove(item.id)
        runtimeExtWidgets.remove(item.id)
        runtimeExtModes.remove(item.id)
        runtimeExtToolbarButtons.remove(item.id)
        runtimeExtPanels.remove(item.id)
        _state.update { it.copy(extensions = next) }
        syncExtensionUi(next)
        item.ui.modes.firstOrNull()?.let { selectExtensionMode(it.fullId) }
        PiSoundSynth.chime()
        showToast("plantilla instalada: modo «equipo» + 3 sub-agentes", "◈")
    }

    fun installPiBansosExtension() {
        if (_state.value.bansosInstallBusy) return
        val distro = _state.value.distro
        val diag = inspectCurrentEnv(distro)
        rebuildLaunchPlan(distro = distro, diag = diag)

        if (!diag.rootfsInstalled) {
            PiSoundSynth.err()
            val msg = "pi-bansos requiere una distribución Linux instalada (${distro.label}). Ve a «entorno» e instala Alpine, Ubuntu o Debian primero."
            appendEntry(TermEntry.SysMsg(uid(), msg, isError = true))
            showToast("instala primero Linux en «entorno»", "🔒", isWarning = true)
            _state.update { it.copy(mcpDialogOpen = false, paletteOpen = false) }
            selectTab(PiTab.ENTORNO)
            return
        }

        val plan = _state.value.launchPlan
        if (plan == null || (_state.value.backend == LinuxBackend.PROOT && !diag.prootBinaryPresent && !diag.hasRoot)) {
            PiSoundSynth.err()
            val msg = "No se puede instalar dependencias de pi-bansos: libproot.so no está disponible en ${diag.primaryAbi}."
            appendEntry(TermEntry.SysMsg(uid(), msg, isError = true))
            showToast("PRoot/chroot no disponible en este dispositivo", "✖", isError = true)
            return
        }

        val toolId = uid()
        val startMs = System.currentTimeMillis()
        val logBuilder = StringBuilder()
        appendEntry(
            TermEntry.ToolBlock(
                id = toolId,
                kind = ToolKind.BASH,
                icon = "⚡",
                name = "pi-bansos setup",
                detail = "${distro.key}: Node.js >= 22 + npm + bansos-router",
                badgeText = "instalando…",
                badgeKind = BadgeKind.RUN,
                rawOutput = "preparando instalación de dependencias en ${distro.label}…",
                isOpen = true
            )
        )
        _state.update {
            it.copy(
                bansosInstallBusy = true,
                bansosInstallStatus = "instalando Node.js >= 22 + bansos-router en ${distro.key}…"
            )
        }
        PiBackgroundService.updateStatus(getApplication(), "Instalando dependencias de pi-bansos…")

        viewModelScope.launch {
            try {
                val res = PiBansosExtension.installDependenciesAndStartDaemon(
                    distro = distro,
                    diag = diag,
                    launchPlan = plan,
                    onProgress = { line ->
                        synchronized(logBuilder) {
                            logBuilder.appendLine(line)
                        }
                        val preview = synchronized(logBuilder) { logBuilder.toString().trimEnd().takeLast(6000) }
                        _state.update { st ->
                            st.copy(
                                bansosInstallStatus = line.take(96),
                                entries = st.entries.map { e ->
                                    if (e is TermEntry.ToolBlock && e.id == toolId) e.copy(rawOutput = preview) else e
                                }
                            )
                        }
                    }
                )
                val duration = System.currentTimeMillis() - startMs
                val updatedDiag = inspectCurrentEnv(distro)
                rebuildLaunchPlan(distro = distro, diag = updatedDiag)

                if (res.isSuccess) {
                    val out = res.getOrThrow()
                    updateToolBlock(toolId, true, "✔ deps+ext", out, "", duration)

                    val item = PiBansosExtension.buildExtensionItem()
                    val next = extensionStore.addOrReplaceExtension(item)
                    runtimeExtPills.remove(item.id)
                    runtimeExtWidgets.remove(item.id)
                    _state.update {
                        it.copy(
                            extensions = next,
                            bansosInstallBusy = false,
                            bansosInstallStatus = "✔ pi-bansos instalado",
                            mcpDialogOpen = false
                        )
                    }
                    syncExtensionUi(next)
                    PiSoundSynth.chime()
                    showToast("dependencias y pi-bansos instalados (/bansos)", "⚡")
                    if (!_state.value.busy) {
                        submit("/bansos status")
                    }
                } else {
                    val errText = res.exceptionOrNull()?.message ?: "error instalando dependencias de pi-bansos"
                    updateToolBlock(toolId, false, "✖ error", errText, "", duration)
                    _state.update {
                        it.copy(
                            bansosInstallBusy = false,
                            bansosInstallStatus = "error instalando dependencias"
                        )
                    }
                    PiSoundSynth.err()
                    appendEntry(TermEntry.SysMsg(uid(), "pi-bansos NO se instaló porque fallaron sus dependencias en Linux.", isError = true))
                    showToast("falló instalación de dependencias", "✖", isError = true)
                }
            } finally {
                _state.update { it.copy(bansosInstallBusy = false) }
                syncBgServiceIdle()
            }
        }
    }

    fun toggleExtension(id: String, enabled: Boolean) {
        if (id == PiBansosExtension.EXTENSION_ID && enabled) {
            val diag = inspectCurrentEnv(_state.value.distro)
            if (!diag.rootfsInstalled) {
                PiSoundSynth.err()
                showToast("pi-bansos requiere rootfs Linux instalado", "🔒", isWarning = true)
                return
            }
        }
        val next = extensionStore.toggleExtension(id, enabled)
        var nextProvider = _state.value.providerConfig
        var nextExtModels = _state.value.extProviderModels
        if (!enabled) {
            if (id == PiBansosExtension.EXTENSION_ID) {
                PiBansosExtension.stopManagedDaemon()
                if (nextProvider.baseUrl.startsWith(PiBansosExtension.LOCAL_DAEMON_BASE)) {
                    nextProvider = PiProviderConfig()
                    keyStore.saveProviderConfig(nextProvider)
                }
                nextExtModels = emptyList()
            }
            runtimeExtPills.remove(id)
            runtimeExtWidgets.remove(id)
        }
        val keyReady = !nextProvider.provider.requiresKey || keyStore.hasKey(nextProvider.provider.key)
        _state.update {
            it.copy(
                extensions = next,
                providerConfig = nextProvider,
                providerKeyReady = keyReady,
                extProviderModels = nextExtModels,
                bansosDaemonAlive = if (!enabled && id == PiBansosExtension.EXTENSION_ID) false else it.bansosDaemonAlive
            )
        }
        syncExtensionUi(next)
        PiSoundSynth.tick()
    }

    fun deleteExtension(id: String) {
        var nextProvider = _state.value.providerConfig
        var nextExtModels = _state.value.extProviderModels
        if (id == PiBansosExtension.EXTENSION_ID) {
            PiBansosExtension.stopManagedDaemon()
            if (nextProvider.baseUrl.startsWith(PiBansosExtension.LOCAL_DAEMON_BASE)) {
                nextProvider = PiProviderConfig()
                keyStore.saveProviderConfig(nextProvider)
            }
            nextExtModels = emptyList()
        }
        val next = extensionStore.deleteExtension(id)
        runtimeExtPills.remove(id)
        runtimeExtWidgets.remove(id)
        runtimeExtModes.remove(id)
        runtimeExtToolbarButtons.remove(id)
        runtimeExtPanels.remove(id)
        val keyReady = !nextProvider.provider.requiresKey || keyStore.hasKey(nextProvider.provider.key)
        _state.update {
            it.copy(
                extensions = next,
                providerConfig = nextProvider,
                providerKeyReady = keyReady,
                extProviderModels = nextExtModels,
                bansosDaemonAlive = if (id == PiBansosExtension.EXTENSION_ID) false else it.bansosDaemonAlive
            )
        }
        syncExtensionUi(next)
        showToast("extensión eliminada", "⌫")
    }

    fun dismissExtensionWidget(extensionId: String, widgetId: String) {
        val current = _state.value.extWidgets.filter { it.extensionId == extensionId && it.id != widgetId }
        runtimeExtWidgets[extensionId] = current
        syncExtensionUi()
        PiSoundSynth.tick()
    }

    private fun syncExtensionUi(exts: List<PiExtensionItem> = _state.value.extensions) {
        val enabled = exts.filter { it.enabled }
        val enabledIds = enabled.map { it.id }.toSet()
        runtimeExtPills.keys.retainAll(enabledIds)
        runtimeExtWidgets.keys.retainAll(enabledIds)
        runtimeExtModes.keys.retainAll(enabledIds)
        runtimeExtToolbarButtons.keys.retainAll(enabledIds)
        runtimeExtPanels.keys.retainAll(enabledIds)
        val pills = enabled.flatMap { ext -> runtimeExtPills[ext.id] ?: ext.ui.statusPills }
        val widgets = enabled.flatMap { ext -> runtimeExtWidgets[ext.id] ?: ext.ui.widgets }
        val modes = enabled.flatMap { ext -> runtimeExtModes[ext.id] ?: ext.ui.modes }
        val toolbarButtons = enabled.flatMap { ext -> runtimeExtToolbarButtons[ext.id] ?: ext.ui.toolbarButtons }
        val panels = enabled.flatMap { ext -> runtimeExtPanels[ext.id] ?: ext.ui.panels }
        val currentModeId = _state.value.activeExtModeId
        val validModeId = currentModeId?.takeIf { mid -> modes.any { it.fullId == mid || it.id == mid } }
        if (validModeId != currentModeId) {
            prefs.saveActiveExtModeId(validModeId)
        }
        val currentPanelId = _state.value.activeExtPanelId
        val validPanelId = currentPanelId?.takeIf { pid -> panels.any { it.fullId == pid || it.id == pid } }
        _state.update {
            it.copy(
                extStatusPills = pills,
                extWidgets = widgets,
                extModes = modes,
                extToolbarButtons = toolbarButtons,
                extPanels = panels,
                activeExtModeId = validModeId,
                activeExtPanelId = validPanelId
            )
        }
    }

    private fun applyExtensionUiOps(extensionId: String, extensionName: String, ops: ExtUiOps) {
        if (ops.reloadExtensions) {
            reloadExtensionsAndContext()
        }
        if (ops.clearUi) {
            runtimeExtPills.remove(extensionId)
            runtimeExtWidgets.remove(extensionId)
            runtimeExtModes.remove(extensionId)
            runtimeExtToolbarButtons.remove(extensionId)
            runtimeExtPanels.remove(extensionId)
        }
        ops.statusPills?.let { runtimeExtPills[extensionId] = it }
        ops.widgets?.let { runtimeExtWidgets[extensionId] = it }
        ops.modes?.let { runtimeExtModes[extensionId] = it }
        ops.toolbarButtons?.let { runtimeExtToolbarButtons[extensionId] = it }
        ops.panels?.let { runtimeExtPanels[extensionId] = it }
        if (
            ops.clearUi || ops.statusPills != null || ops.widgets != null ||
            ops.modes != null || ops.toolbarButtons != null || ops.panels != null
        ) {
            syncExtensionUi()
        }
        ops.theme?.let { query ->
            PiThemeId.fromQuery(query)?.let { applyTheme(it) }
        }
        ops.setMode?.let { target ->
            when (target.lowercase()) {
                "build" -> selectBuiltinMode(PiMode.BUILD)
                "plan" -> selectBuiltinMode(PiMode.PLAN)
                else -> selectExtensionMode(target)
            }
        }
        ops.openPanel?.let { target -> openExtensionPanel(target) }
        ops.providerOverride?.let { ov ->
            val prov = PiProvider.fromKey(ov.providerKey)
            val prev = _state.value.providerConfig
            val extModels = ov.models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val chosenModel = ov.model.ifBlank { extModels.firstOrNull() ?: prov.defaultModel }
            val updated = prev.copy(
                provider = prov,
                model = chosenModel,
                baseUrl = ov.baseUrl.ifBlank { prov.defaultBaseUrl }
            )
            keyStore.saveProviderConfig(updated)
            val keyReady = !prov.requiresKey || keyStore.hasKey(prov.key)
            val nextIdx = if (extModels.isNotEmpty()) extModels.indexOf(chosenModel).coerceAtLeast(0) else _state.value.modelIndex
            _state.update {
                it.copy(
                    providerConfig = updated,
                    providerKeyReady = keyReady,
                    extProviderModels = extModels,
                    bansosDaemonAlive = if (ov.baseUrl.startsWith(PiBansosExtension.LOCAL_DAEMON_BASE)) true else it.bansosDaemonAlive,
                    modelIndex = nextIdx
                )
            }
        }
        ops.card?.let { c ->
            appendEntry(
                TermEntry.ExtensionUiCard(
                    id = uid(),
                    extensionId = extensionId,
                    extensionName = extensionName,
                    title = c.title,
                    subtitle = c.subtitle,
                    badge = c.badge,
                    accent = c.accent,
                    body = c.body,
                    rows = c.rows,
                    actions = c.actions
                )
            )
        }
        ops.notify?.let { n ->
            showToast(n.message, n.icon, isWarning = n.isWarning, isError = n.isError)
        }
    }

    fun reloadExtensionsAndContext() {
        val diag = inspectCurrentEnv(_state.value.distro)
        rebuildLaunchPlan(diag = diag)
        val (exts, wsCount) = extensionStore.scanWorkspaceExtensions(diag.workspaceDir)
        val skills = skillsStore.loadSkills()
        _state.update { it.copy(extensions = exts, skills = skills) }
        syncExtensionUi(exts)
        refreshMcpTools(silent = true)
        PiSoundSynth.ok()
        val msg = "recargado: ${exts.count { it.enabled }} extensiones ($wsCount en .pi/extensions), ${skills.count { it.enabled }} skills, ${_state.value.mcpTools.size} MCP tools"
        appendEntry(TermEntry.SysMsg(uid(), msg))
        showToast(msg, "↻")
    }

    // ---------------------------------------------------------
    // Fx, sonido, modo, modelo, export
    // ---------------------------------------------------------

    fun setPromptText(text: String) {
        if (text.length > _state.value.promptText.length) PiSoundSynth.key()
        _state.update { it.copy(promptText = text) }
    }

    fun applyTheme(themeId: PiThemeId, silent: Boolean = false) {
        prefs.saveTheme(themeId)
        _state.update { it.copy(themeId = themeId) }
        if (!silent) {
            PiSoundSynth.sweep()
            showToast("tema «${themeId.label.lowercase()}» aplicado", "✔")
        }
    }

    fun updateFx(transform: (PiFxSettings) -> PiFxSettings) {
        val next = transform(_state.value.fx)
        prefs.saveFx(next)
        PiSoundSynth.enabled = next.sound
        _state.update { it.copy(fx = next) }
    }

    fun toggleSound() {
        val next = !_state.value.fx.sound
        PiSoundSynth.enabled = next
        updateFx { it.copy(sound = next) }
        if (next) PiSoundSynth.ok()
        showToast(if (next) "sonido activado" else "todo silenciado", if (next) "♪" else "∅")
    }

    fun resetDesign() {
        val defaults = PiFxSettings()
        prefs.saveFx(defaults)
        PiSoundSynth.enabled = defaults.sound
        _state.update { it.copy(fx = defaults) }
        applyTheme(PiThemeId.PHOSPHOR, silent = true)
        PiSoundSynth.ok()
        showToast("diseño restablecido a fósforo", "↺")
    }

    fun randomizeDesign() {
        val pick = PiThemeId.entries[Random.nextInt(PiThemeId.entries.size)]
        val nextFx = PiFxSettings(
            glow = 0.25f + Random.nextFloat() * 0.65f,
            bloom = 0.20f + Random.nextFloat() * 0.70f,
            scanlines = 0.04f + Random.nextFloat() * 0.30f,
            curvatureDp = (2 + Random.nextInt(25)).toFloat(),
            fontSizeSp = (24 + Random.nextInt(10)) / 2f,
            lineHeight = (28 + Random.nextInt(9)) / 20f,
            typingSpeed = (6 + Random.nextInt(17)) / 10f,
            flicker = Random.nextFloat() > 0.35f,
            particles = Random.nextFloat() > 0.25f,
            sound = _state.value.fx.sound
        )
        prefs.saveFx(nextFx)
        _state.update { it.copy(fx = nextFx) }
        applyTheme(pick, silent = true)
        PiSoundSynth.sweep()
        showToast("diseño aleatorizado — «${pick.label.lowercase()}»", "⚄")
    }

    fun toggleMode() {
        val st = _state.value
        val custom = st.extModes
        if (custom.isEmpty()) {
            val next = if (st.mode == PiMode.BUILD) PiMode.PLAN else PiMode.BUILD
            selectBuiltinMode(next)
            return
        }
        val order = buildList<String> {
            add("builtin:build")
            add("builtin:plan")
            custom.forEach { add("ext:${it.fullId}") }
        }
        val currentKey = st.activeExtMode?.let { "ext:${it.fullId}" }
            ?: if (st.mode == PiMode.BUILD) "builtin:build" else "builtin:plan"
        val nextKey = order[(order.indexOf(currentKey) + 1) % order.size]
        when {
            nextKey == "builtin:build" -> selectBuiltinMode(PiMode.BUILD)
            nextKey == "builtin:plan" -> selectBuiltinMode(PiMode.PLAN)
            nextKey.startsWith("ext:") -> selectExtensionMode(nextKey.removePrefix("ext:"))
        }
    }

    fun setModePickerOpen(open: Boolean) {
        _state.update { it.copy(modePickerOpen = open) }
        if (open) PiSoundSynth.tick()
    }

    fun selectBuiltinMode(mode: PiMode) {
        prefs.saveActiveExtModeId(null)
        _state.update { it.copy(mode = mode, activeExtModeId = null, modePickerOpen = false) }
        PiSoundSynth.tick()
        showToast(
            if (mode == PiMode.PLAN) "modo plan — pide permiso antes de editar/ejecutar"
            else "modo build — ejecución ágil",
            "●"
        )
    }

    fun selectExtensionMode(modeIdOrFullId: String) {
        val target = _state.value.extModes.firstOrNull {
            it.fullId == modeIdOrFullId || it.id.equals(modeIdOrFullId, ignoreCase = true) ||
                it.label.equals(modeIdOrFullId, ignoreCase = true)
        }
        if (target == null) {
            showToast("modo no encontrado: $modeIdOrFullId", "⚠", isWarning = true)
            return
        }
        prefs.saveActiveExtModeId(target.fullId)
        _state.update { it.copy(activeExtModeId = target.fullId, modePickerOpen = false) }
        PiSoundSynth.chime()
        val subHint = if (target.subagents.isNotEmpty()) " (${target.subagents.size} sub-agentes)" else ""
        showToast("modo ${target.label}$subHint", target.icon)
    }

    fun openExtensionPanel(panelIdOrFullId: String) {
        val target = _state.value.extPanels.firstOrNull {
            it.fullId == panelIdOrFullId || it.id.equals(panelIdOrFullId, ignoreCase = true)
        }
        if (target == null) {
            showToast("panel no encontrado: $panelIdOrFullId", "⚠", isWarning = true)
            return
        }
        _state.update { it.copy(activeExtPanelId = target.fullId) }
        PiSoundSynth.tick()
    }

    fun dismissExtensionPanel() {
        _state.update { it.copy(activeExtPanelId = null) }
    }

    fun onExtensionToolbarButtonClick(btn: PiExtToolbarButton) {
        val act = btn.action.trim()
        when {
            act.startsWith("mode:", ignoreCase = true) -> {
                val target = act.substringAfter(':').trim()
                when (target.lowercase()) {
                    "build" -> selectBuiltinMode(PiMode.BUILD)
                    "plan" -> selectBuiltinMode(PiMode.PLAN)
                    else -> selectExtensionMode(target)
                }
            }
            act.startsWith("panel:", ignoreCase = true) -> {
                openExtensionPanel(act.substringAfter(':').trim())
            }
            else -> submit(act)
        }
    }

    fun executeExtensionPanelAction(
        panel: PiExtPanelDef,
        action: PiExtPanelAction,
        fieldValues: Map<String, String>
    ) {
        if (action.actionType == "close") {
            dismissExtensionPanel()
            return
        }
        if (action.closeOnRun) {
            dismissExtensionPanel()
        }
        var resolved = action.target
        fieldValues.forEach { (k, v) ->
            resolved = resolved.replace("{{$k}}", v)
        }
        when (action.actionType.lowercase()) {
            "mode" -> {
                when (resolved.trim().lowercase()) {
                    "build" -> selectBuiltinMode(PiMode.BUILD)
                    "plan" -> selectBuiltinMode(PiMode.PLAN)
                    else -> selectExtensionMode(resolved.trim())
                }
            }
            "command", "prompt" -> {
                if (resolved.isNotBlank()) submit(resolved)
            }
            "shell", "script", "http" -> {
                val diag = _state.value.envDiagnostics ?: return
                viewModelScope.launch {
                    val isLocal = action.actionType != "http"
                    if (isLocal) {
                        val verdict = awaitPermission("${panel.extensionName}: ${resolved.take(120)}", isRealShell = true)
                        if (verdict == PermDecision.DENY) {
                            appendEntry(TermEntry.SysMsg(uid(), "acción de panel cancelada por el usuario"))
                            return@launch
                        }
                    }
                    val toolId = uid()
                    appendEntry(
                        TermEntry.ToolBlock(
                            toolId,
                            if (isLocal) ToolKind.BASH else ToolKind.READ,
                            "⚡",
                            panel.title,
                            action.label,
                            "running",
                            BadgeKind.RUN,
                            rawOutput = "ejecutando panel…",
                            isOpen = true
                        )
                    )
                    val start = System.currentTimeMillis()
                    val payload = JSONObject().put("panel", panel.id).put("action", action.id).put("input", resolved)
                        .apply { fieldValues.forEach { (k, v) -> put(k, v) } }
                    val res = extensionStore.executeTarget(action.actionType, resolved, payload, diag, _state.value.launchPlan)
                    val ok = res.isSuccess
                    val rawOut = res.getOrElse { it.message ?: "error" }
                    val uiOps = if (ok) extensionStore.parseUiOpsFromOutput(panel.extensionId, panel.extensionName, rawOut) else null
                    val displayOut = uiOps?.textOutput ?: rawOut
                    updateToolBlock(toolId, ok, if (ok) "✔ panel" else "✖ error", displayOut, "", System.currentTimeMillis() - start)
                    if (uiOps != null) applyExtensionUiOps(panel.extensionId, panel.extensionName, uiOps)
                    if (ok) PiSoundSynth.chime() else PiSoundSynth.err()
                }
            }
        }
    }

    private fun isBansosExtensionEnabled(): Boolean =
        _state.value.extensions.any { it.id == PiBansosExtension.EXTENSION_ID && it.enabled }

    private fun isBansosProviderActive(): Boolean =
        isBansosExtensionEnabled() && _state.value.providerConfig.provider != PiProvider.OLLAMA

    fun setModelPickerOpen(open: Boolean) {
        _state.update { it.copy(modelPickerOpen = open) }
        if (open) {
            PiSoundSynth.tick()
            when {
                _state.value.providerConfig.provider == PiProvider.OLLAMA -> refreshOllamaStatus(silent = true)
                isBansosExtensionEnabled() -> refreshBansosModelsForPicker()
            }
        }
    }

    fun refreshBansosModelsForPicker() {
        if (!isBansosExtensionEnabled()) return
        viewModelScope.launch {
            _state.update { it.copy(bansosPickerBusy = true) }
            val probe = PiBansosExtension.probeLocalDaemonSnapshot()
            _state.update { st ->
                st.copy(
                    bansosPickerBusy = false,
                    bansosDaemonAlive = probe.alive,
                    extProviderModels = if (probe.alive) probe.models.distinct().ifEmpty { listOf("auto") } else st.extProviderModels
                )
            }
        }
    }

    fun startBansosDaemonForPicker() {
        if (!isBansosExtensionEnabled()) return
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
        val plan = _state.value.launchPlan
        if (!diag.rootfsInstalled || plan == null) {
            showToast("instala primero Linux en «entorno»", "⚠", isWarning = true)
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(bansosPickerBusy = true) }
            val started = PiBansosExtension.startManagedDaemon(plan)
            val probe = PiBansosExtension.probeLocalDaemonSnapshot()
            val alive = started || probe.alive
            val models = if (alive) probe.models.distinct().ifEmpty { listOf("auto") } else emptyList()
            _state.update { st ->
                st.copy(
                    bansosPickerBusy = false,
                    bansosDaemonAlive = alive,
                    extProviderModels = if (alive) models else st.extProviderModels
                )
            }
            if (alive) {
                PiSoundSynth.chime()
                showToast("daemon bansosd activo (${models.size} modelos)", "⚡")
            } else {
                PiSoundSynth.err()
                showToast("bansosd no respondió — revisa logs", "⚠", isWarning = true)
            }
        }
    }

    fun selectModelFromPicker(model: String) {
        val target = model.trim()
        if (target.isEmpty()) return
        if (_state.value.providerConfig.provider == PiProvider.OLLAMA) {
            val isGguf = target.endsWith(".gguf", ignoreCase = true) ||
                _state.value.localCpuGgufModels.any { it.filename == target }
            if (isGguf) {
                useLocalCpuGgufModel(target, closeDialogs = true)
            } else {
                useOllamaModel(target, closeDialogs = true)
            }
            return
        }
        if (isBansosProviderActive()) {
            viewModelScope.launch {
                _state.update { it.copy(bansosPickerBusy = true) }
                var probe = PiBansosExtension.probeLocalDaemonSnapshot()
                if (!probe.alive) {
                    val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
                    val plan = _state.value.launchPlan
                    if (diag.rootfsInstalled && plan != null) {
                        val started = PiBansosExtension.startManagedDaemon(plan)
                        if (started) probe = PiBansosExtension.probeLocalDaemonSnapshot()
                    }
                }
                if (!probe.alive) {
                    _state.update { it.copy(bansosPickerBusy = false, bansosDaemonAlive = false) }
                    PiSoundSynth.err()
                    showToast("bansosd no respondió (:17070) — revisa logs", "⚠", isWarning = true)
                    return@launch
                }
                val models = probe.models.distinct().ifEmpty { listOf(target) }
                val chosen = if (target in models) target else models.first()
                val endpoint = "${PiBansosExtension.LOCAL_DAEMON_BASE}/v1/chat/completions"
                val updated = _state.value.providerConfig.copy(
                    provider = PiProvider.CUSTOM,
                    model = chosen,
                    baseUrl = endpoint
                )
                keyStore.saveProviderConfig(updated)
                val idx = models.indexOf(chosen).coerceAtLeast(0)
                _state.update {
                    it.copy(
                        providerConfig = updated,
                        providerKeyReady = true,
                        extProviderModels = models,
                        modelIndex = idx,
                        bansosDaemonAlive = true,
                        bansosPickerBusy = false,
                        modelPickerOpen = false
                    )
                }
                PiSoundSynth.ok()
                showToast("modelo pi-bansos: $chosen", "⚡")
            }
        } else {
            val pool = _state.value.extProviderModels.ifEmpty { PI_MODELS }
            val updated = _state.value.providerConfig.copy(model = target)
            keyStore.saveProviderConfig(updated)
            val idx = pool.indexOf(target).takeIf { it >= 0 } ?: _state.value.modelIndex
            _state.update { it.copy(providerConfig = updated, modelIndex = idx, modelPickerOpen = false) }
            PiSoundSynth.ok()
            showToast("modelo: $target", "◉")
        }
    }

    fun setBansosRelayDialogOpen(open: Boolean) {
        _state.update { it.copy(bansosRelayDialogOpen = open) }
        if (open) refreshBansosRelay()
    }

    fun refreshBansosRelay() {
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
        val plan = _state.value.launchPlan
        viewModelScope.launch {
            _state.update { it.copy(bansosRelayBusy = true) }
            val next = PiBansosRelay.queryState(diag, plan)
            _state.update { it.copy(bansosRelayBusy = false, bansosRelayState = next) }
        }
    }

    fun toggleBansosRelay(enabled: Boolean) {
        runBansosRelayMutation(
            action = if (enabled) "on" else "off",
            url = null,
            okMessage = if (enabled) "relay activado" else "relay desactivado (salida directa)"
        )
    }

    fun addBansosRelayUrl(url: String) {
        runBansosRelayMutation("url", url, "URL de relay guardada")
    }

    fun useBansosRelayUrl(url: String) {
        runBansosRelayMutation("use", url, "relay activado")
    }

    fun removeBansosRelayUrl(url: String) {
        runBansosRelayMutation("remove", url, "relay eliminado")
    }

    private fun runBansosRelayMutation(action: String, url: String?, okMessage: String) {
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
        val plan = _state.value.launchPlan
        viewModelScope.launch {
            _state.update { it.copy(bansosRelayBusy = true) }
            val res = PiBansosRelay.runAction(action, url, diag, plan)
            res.fold(
                onSuccess = { next ->
                    _state.update { it.copy(bansosRelayBusy = false, bansosRelayState = next) }
                    PiSoundSynth.ok()
                    showToast(okMessage, "⇄")
                },
                onFailure = { err ->
                    val refreshed = PiBansosRelay.queryState(diag, plan)
                        .copy(error = err.message ?: "No se pudo ejecutar bansos relay $action")
                    _state.update { it.copy(bansosRelayBusy = false, bansosRelayState = refreshed) }
                    PiSoundSynth.err()
                    showToast(err.message?.take(80) ?: "error en relay", "⚠", isWarning = true)
                }
            )
        }
    }

    // ---------------------------------------------------------
    // Ollama: descarga, servidor local, búsqueda, pull y activación
    // ---------------------------------------------------------

    fun setOllamaDialogOpen(open: Boolean, initialHostUrl: String? = null) {
        val nextHost = initialHostUrl?.let { PiOllamaManager.deriveHostUrl(it) } ?: _state.value.ollamaHostUrl
        _state.update {
            it.copy(
                ollamaDialogOpen = open,
                ollamaHostUrl = nextHost
            )
        }
        if (open) {
            PiSoundSynth.tick()
            refreshOllamaStatus(silent = true)
        }
    }

    fun setOllamaHostUrl(rawUrl: String) {
        _state.update { it.copy(ollamaHostUrl = rawUrl) }
    }

    fun refreshOllamaStatus(silent: Boolean = false) {
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
        val plan = _state.value.launchPlan
        val host = PiOllamaManager.deriveHostUrl(_state.value.ollamaHostUrl)
        viewModelScope.launch {
            if (!silent) _state.update { it.copy(ollamaBusy = true) }
            val snap = PiOllamaManager.probeSnapshot(diag, plan, host)
            val cpuSnap = PiLocalCpuEngine.probeSnapshot(diag)
            _state.update { st ->
                val ollamaSelected = st.providerConfig.provider == PiProvider.OLLAMA
                val localNames = (snap.localModels.map { it.name } + cpuSnap.ggufModels.map { it.filename }).distinct()
                st.copy(
                    ollamaBusy = false,
                    ollamaInstalled = snap.installed,
                    ollamaCliVersion = snap.cliVersion,
                    ollamaServerAlive = snap.serverAlive,
                    ollamaHostUrl = snap.hostUrl,
                    ollamaLocalModels = snap.localModels,
                    ollamaRunningModels = snap.runningModels,
                    ollamaLogs = PiOllamaManager.recentLogs(),
                    localCpuInstalled = cpuSnap.installed,
                    localCpuServerAlive = cpuSnap.serverAlive,
                    localCpuActiveModel = cpuSnap.activeModel,
                    localCpuGgufModels = cpuSnap.ggufModels,
                    localCpuLogs = PiLocalCpuEngine.recentLogs(),
                    localCpuStatusText = when {
                        cpuSnap.serverAlive -> "llama-server activo (${cpuSnap.activeModel.ifBlank { "listo" }}) · :11435"
                        cpuSnap.installed -> "llama.cpp CPU listo · ${cpuSnap.ggufModels.size} modelos .gguf"
                        diag.rootfsInstalled -> "motor ligero CPU (~35 MB) listo para descargar"
                        else -> "instala Linux en «entorno» para usar el motor CPU ligero"
                    },
                    extProviderModels = if (ollamaSelected && localNames.isNotEmpty()) localNames else st.extProviderModels,
                    ollamaStatusText = when {
                        snap.serverAlive -> "servidor activo en ${snap.hostUrl} · ${snap.localModels.size} modelos locales"
                        snap.installed -> "Ollama instalado${if (snap.cliVersion.isNotBlank()) " (${snap.cliVersion})" else ""} · servidor apagado"
                        diag.rootfsInstalled -> "Ollama no instalado en ${st.distro.key}"
                        else -> "instala Linux en «entorno» o conecta un servidor Ollama remoto"
                    }
                )
            }
        }
    }

    fun installOllama() {
        if (_state.value.ollamaInstallBusy) return
        val distro = _state.value.distro
        val diag = inspectCurrentEnv(distro)
        rebuildLaunchPlan(distro = distro, diag = diag)
        val plan = _state.value.launchPlan
        if (!diag.rootfsInstalled || plan == null) {
            _state.update {
                it.copy(
                    ollamaStatusText = "requiere entorno Linux (${distro.label}) instalado",
                    ollamaDialogOpen = false,
                    providerDialogOpen = false
                )
            }
            selectTab(PiTab.ENTORNO)
            PiSoundSynth.err()
            showToast("instala primero Linux (${distro.label}) en «entorno»", "⚠", isWarning = true)
            return
        }

        val host = PiOllamaManager.deriveHostUrl(_state.value.ollamaHostUrl)
        viewModelScope.launch {
            _state.update {
                it.copy(
                    ollamaInstallBusy = true,
                    ollamaInstallPercent = null,
                    ollamaBusy = true,
                    ollamaStatusText = "preparando descarga de Ollama (${diag.primaryAbi})…"
                )
            }
            PiBackgroundService.updateStatus(getApplication(), "Descargando Ollama en ${distro.key}…")
            var lastNotifPct = -1
            try {
                val res = PiOllamaManager.installOllamaInRootfs(
                    context = getApplication(),
                    distro = distro,
                    diag = diag,
                    launchPlan = plan,
                    hostUrl = host,
                    onPercent = { pct ->
                        _state.update { it.copy(ollamaInstallPercent = pct) }
                        if (pct != null && pct / 5 != lastNotifPct) {
                            lastNotifPct = pct / 5
                            PiBackgroundService.updateStatus(getApplication(), "Descargando Ollama ($pct%)…")
                        }
                    },
                    onProgress = { msg ->
                        _state.update { it.copy(ollamaStatusText = msg) }
                    }
                )
                val updatedDiag = inspectCurrentEnv(distro)
                rebuildLaunchPlan(distro = distro, diag = updatedDiag)
                if (res.isSuccess) {
                    val msg = res.getOrThrow()
                    PiSoundSynth.chime()
                    showToast("Ollama descargado y listo", "🦙")
                    appendEntry(TermEntry.SysMsg(uid(), "🦙 $msg"))
                    _state.update {
                        it.copy(
                            ollamaInstallBusy = false,
                            ollamaInstallPercent = null,
                            ollamaBusy = false,
                            ollamaInstalled = true,
                            ollamaStatusText = msg
                        )
                    }
                    refreshOllamaStatus(silent = true)
                } else {
                    val err = res.exceptionOrNull()?.message ?: "error instalando Ollama"
                    PiSoundSynth.err()
                    showToast(err.take(90), "✖", isError = true)
                    _state.update {
                        it.copy(
                            ollamaInstallBusy = false,
                            ollamaInstallPercent = null,
                            ollamaBusy = false,
                            ollamaStatusText = "✖ $err",
                            ollamaLogs = PiOllamaManager.recentLogs()
                        )
                    }
                }
            } finally {
                _state.update { it.copy(ollamaInstallBusy = false, ollamaInstallPercent = null, ollamaBusy = false) }
                syncBgServiceIdle()
            }
        }
    }

    fun cancelOllamaInstall() {
        if (PiOllamaManager.cancelActiveInstall()) {
            _state.update {
                it.copy(
                    ollamaInstallBusy = false,
                    ollamaInstallPercent = null,
                    ollamaBusy = false,
                    ollamaStatusText = "descarga de Ollama pausada (progreso guardado para reanudar)"
                )
            }
            PiSoundSynth.tick()
            showToast("descarga pausada (.part guardado)", "⏸")
        }
    }

    fun startOllamaServer() {
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
        val plan = _state.value.launchPlan
        val host = PiOllamaManager.deriveHostUrl(_state.value.ollamaHostUrl)
        if (!diag.rootfsInstalled || plan == null) {
            showToast("instala primero Linux en «entorno»", "⚠", isWarning = true)
            return
        }
        viewModelScope.launch {
            _state.update {
                it.copy(
                    ollamaBusy = true,
                    ollamaStatusText = "iniciando servidor ollama serve en $host…"
                )
            }
            val ok = PiOllamaManager.startDaemon(plan, host)
            val snap = PiOllamaManager.probeSnapshot(diag, plan, host)
            _state.update { st ->
                st.copy(
                    ollamaBusy = false,
                    ollamaInstalled = snap.installed,
                    ollamaCliVersion = snap.cliVersion,
                    ollamaServerAlive = ok || snap.serverAlive,
                    ollamaHostUrl = snap.hostUrl,
                    ollamaLocalModels = snap.localModels,
                    ollamaRunningModels = snap.runningModels,
                    ollamaLogs = PiOllamaManager.recentLogs(),
                    ollamaStatusText = if (ok || snap.serverAlive) {
                        "servidor Ollama activo en ${snap.hostUrl}"
                    } else {
                        "no respondió en ${snap.hostUrl} (revisa logs)"
                    }
                )
            }
            if (ok || snap.serverAlive) {
                PiSoundSynth.chime()
                showToast("servidor Ollama activo", "🦙")
            } else {
                PiSoundSynth.err()
                showToast("ollama serve no respondió", "⚠", isWarning = true)
            }
        }
    }

    fun stopOllamaServer() {
        val plan = _state.value.launchPlan
        viewModelScope.launch {
            _state.update { it.copy(ollamaBusy = true, ollamaStatusText = "deteniendo servidor Ollama…") }
            PiOllamaManager.stopDaemon(plan)
            _state.update {
                it.copy(
                    ollamaBusy = false,
                    ollamaServerAlive = false,
                    ollamaRunningModels = emptyList(),
                    ollamaLogs = PiOllamaManager.recentLogs(),
                    ollamaStatusText = "servidor Ollama detenido"
                )
            }
            PiSoundSynth.tick()
            showToast("Ollama detenido", "■")
        }
    }

    fun searchOllamaCatalog(query: String, category: String = _state.value.ollamaCategory) {
        val instant = PiOllamaManager.filterCatalog(query, category)
        _state.update {
            it.copy(
                ollamaSearchQuery = query,
                ollamaCategory = category,
                ollamaCatalogModels = instant,
                ollamaSearching = query.trim().length >= 2
            )
        }
        if (query.trim().length < 2) return
        viewModelScope.launch {
            val merged = PiOllamaManager.searchCatalog(query, category)
            if (_state.value.ollamaSearchQuery == query && _state.value.ollamaCategory == category) {
                _state.update { it.copy(ollamaCatalogModels = merged, ollamaSearching = false) }
            }
        }
    }

    fun pullOllamaModel(modelTag: String, autoUseWhenDone: Boolean = false) {
        val cleanTag = PiOllamaManager.sanitizeModelTag(modelTag)
        if (cleanTag == null) {
            PiSoundSynth.err()
            showToast("nombre de modelo inválido (ej: qwen2.5-coder:3b)", "⚠", isWarning = true)
            return
        }
        if (_state.value.ollamaPullingModel != null) {
            showToast("ya hay una descarga en curso (${_state.value.ollamaPullingModel})", "⚠", isWarning = true)
            return
        }
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
        val plan = _state.value.launchPlan
        val host = PiOllamaManager.deriveHostUrl(_state.value.ollamaHostUrl)

        viewModelScope.launch {
            _state.update {
                it.copy(
                    ollamaPullingModel = cleanTag,
                    ollamaPullStatus = "verificando servidor Ollama…",
                    ollamaPullPercent = null
                )
            }
            PiBackgroundService.updateStatus(getApplication(), "Descargando modelo $cleanTag…")
            try {
                var snap = PiOllamaManager.probeSnapshot(diag, plan, host)
                if (!snap.serverAlive) {
                    if (!snap.installed && diag.rootfsInstalled && plan != null) {
                        _state.update { it.copy(ollamaPullStatus = "Ollama no instalado — descarga Ollama primero") }
                        PiSoundSynth.err()
                        showToast("pulsa «descargar ollama» primero", "⚠", isWarning = true)
                        return@launch
                    }
                    if (plan != null && diag.rootfsInstalled) {
                        _state.update { it.copy(ollamaPullStatus = "iniciando ollama serve…") }
                        PiOllamaManager.startDaemon(plan, host)
                        snap = PiOllamaManager.probeSnapshot(diag, plan, host)
                    }
                }
                if (!snap.serverAlive) {
                    _state.update { it.copy(ollamaPullStatus = "✖ servidor Ollama apagado en $host") }
                    PiSoundSynth.err()
                    showToast("inicia el servidor Ollama primero", "⚠", isWarning = true)
                    return@launch
                }

                val res = PiOllamaManager.pullModelStreaming(host, cleanTag) { prog ->
                    val detail = buildString {
                        append(prog.status)
                        if (prog.percent != null) {
                            append(" (${prog.percent}%)")
                        }
                        if (prog.total > 0L) {
                            append(" · ${PiOllamaManager.formatSizeBytes(prog.completed)}/${PiOllamaManager.formatSizeBytes(prog.total)}")
                        }
                    }
                    _state.update {
                        it.copy(
                            ollamaPullStatus = detail,
                            ollamaPullPercent = prog.percent
                        )
                    }
                }

                if (res.isSuccess) {
                    val refreshed = PiOllamaManager.probeSnapshot(diag, plan, host)
                    _state.update {
                        it.copy(
                            ollamaServerAlive = refreshed.serverAlive,
                            ollamaLocalModels = refreshed.localModels,
                            ollamaRunningModels = refreshed.runningModels,
                            ollamaStatusText = "✔ modelo $cleanTag descargado y listo",
                            ollamaPullingModel = null,
                            ollamaPullStatus = "",
                            ollamaPullPercent = null
                        )
                    }
                    PiSoundSynth.chime()
                    showToast("modelo $cleanTag listo para usar", "✔")
                    if (autoUseWhenDone) {
                        useOllamaModel(cleanTag, closeDialogs = false)
                    }
                } else {
                    val err = res.exceptionOrNull()?.message ?: "error descargando $cleanTag"
                    PiSoundSynth.err()
                    showToast(err.take(90), "✖", isError = true)
                    _state.update {
                        it.copy(
                            ollamaPullingModel = null,
                            ollamaPullStatus = "",
                            ollamaPullPercent = null,
                            ollamaStatusText = "✖ $err"
                        )
                    }
                }
            } finally {
                _state.update { it.copy(ollamaPullingModel = null, ollamaPullPercent = null) }
                syncBgServiceIdle()
            }
        }
    }

    fun cancelOllamaPull() {
        if (PiOllamaManager.cancelActivePull()) {
            _state.update {
                it.copy(
                    ollamaPullingModel = null,
                    ollamaPullStatus = "",
                    ollamaPullPercent = null,
                    ollamaStatusText = "descarga cancelada"
                )
            }
            PiSoundSynth.tick()
            showToast("descarga cancelada", "⏹")
        }
    }

    fun deleteOllamaModel(modelTag: String) {
        val host = PiOllamaManager.deriveHostUrl(_state.value.ollamaHostUrl)
        viewModelScope.launch {
            _state.update { it.copy(ollamaBusy = true) }
            val res = PiOllamaManager.deleteModel(host, modelTag)
            val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
            val snap = PiOllamaManager.probeSnapshot(diag, _state.value.launchPlan, host)
            _state.update {
                it.copy(
                    ollamaBusy = false,
                    ollamaLocalModels = snap.localModels,
                    ollamaRunningModels = snap.runningModels,
                    ollamaServerAlive = snap.serverAlive,
                    ollamaStatusText = res.getOrElse { e -> "✖ ${e.message}" }
                )
            }
            if (res.isSuccess) {
                PiSoundSynth.ok()
                showToast("eliminado: $modelTag", "⌫")
            } else {
                PiSoundSynth.err()
                showToast(res.exceptionOrNull()?.message?.take(80) ?: "no se pudo eliminar", "✖", isError = true)
            }
        }
    }

    fun useOllamaModel(modelTag: String, closeDialogs: Boolean = true) {
        val cleanTag = PiOllamaManager.sanitizeModelTag(modelTag) ?: modelTag.trim()
        if (cleanTag.isEmpty()) return
        val host = PiOllamaManager.deriveHostUrl(_state.value.ollamaHostUrl)
        val endpoint = PiOllamaManager.chatCompletionsUrl(host)
        val prev = _state.value.providerConfig
        val updated = prev.copy(
            provider = PiProvider.OLLAMA,
            model = cleanTag,
            baseUrl = endpoint
        )
        keyStore.saveProviderConfig(updated)
        val localNames = _state.value.ollamaLocalModels.map { it.name }.ifEmpty { listOf(cleanTag) }
        val pool = (localNames + cleanTag).distinct()
        val idx = pool.indexOf(cleanTag).coerceAtLeast(0)
        _state.update {
            it.copy(
                providerConfig = updated,
                providerKeyReady = true,
                extProviderModels = pool,
                modelIndex = idx,
                ollamaHostUrl = host,
                ollamaDialogOpen = if (closeDialogs) false else it.ollamaDialogOpen,
                modelPickerOpen = if (closeDialogs) false else it.modelPickerOpen,
                providerDialogOpen = if (closeDialogs) false else it.providerDialogOpen,
                ollamaStatusText = "✔ activo en agente: $cleanTag"
            )
        }
        PiSoundSynth.chime()
        showToast("listo para usar: ollama · $cleanTag", "🦙")

        // Si el servidor local no está arriba pero tenemos Ollama instalado en rootfs, arrancarlo automáticamente
        if (!_state.value.ollamaServerAlive) {
            val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
            val plan = _state.value.launchPlan
            if (diag.rootfsInstalled && plan != null && PiOllamaManager.findBinaryInRootfs(diag) != null) {
                viewModelScope.launch {
                    val up = PiOllamaManager.startDaemon(plan, host)
                    if (up) {
                        val snap = PiOllamaManager.probeSnapshot(diag, plan, host)
                        _state.update {
                            it.copy(
                                ollamaServerAlive = true,
                                ollamaLocalModels = snap.localModels,
                                ollamaStatusText = "servidor activo · $cleanTag listo"
                            )
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------
    // Motor local ligero solo-CPU (llama.cpp ~35 MB + GGUF)
    // ---------------------------------------------------------

    fun setLocalEngineMode(mode: String) {
        val clean = if (mode == "ollama") "ollama" else "cpu_lite"
        _state.update { it.copy(localEngineMode = clean) }
        PiSoundSynth.tick()
    }

    fun installLocalCpuEngine() {
        if (_state.value.localCpuInstallBusy) return
        val distro = _state.value.distro
        val diag = inspectCurrentEnv(distro)
        rebuildLaunchPlan(distro = distro, diag = diag)
        val plan = _state.value.launchPlan
        if (!diag.rootfsInstalled || plan == null) {
            _state.update {
                it.copy(
                    localCpuStatusText = "requiere entorno Linux (${distro.label}) instalado",
                    ollamaDialogOpen = false,
                    providerDialogOpen = false
                )
            }
            selectTab(PiTab.ENTORNO)
            PiSoundSynth.err()
            showToast("instala primero Linux (${distro.label}) en «entorno»", "⚠", isWarning = true)
            return
        }

        viewModelScope.launch {
            _state.update {
                it.copy(
                    localEngineMode = "cpu_lite",
                    localCpuInstallBusy = true,
                    localCpuInstallPercent = null,
                    localCpuStatusText = "consultando binario CPU (${diag.primaryAbi})…"
                )
            }
            PiBackgroundService.updateStatus(getApplication(), "Descargando llama.cpp CPU…")
            var lastNotifPct = -1
            try {
                val res = PiLocalCpuEngine.installLlamaCppCpu(
                    context = getApplication(),
                    distro = distro,
                    diag = diag,
                    launchPlan = plan,
                    onPercent = { pct ->
                        _state.update { it.copy(localCpuInstallPercent = pct) }
                        if (pct != null && pct / 5 != lastNotifPct) {
                            lastNotifPct = pct / 5
                            PiBackgroundService.updateStatus(getApplication(), "Descargando motor CPU ($pct%)…")
                        }
                    },
                    onProgress = { msg ->
                        _state.update { it.copy(localCpuStatusText = msg) }
                    }
                )
                val updatedDiag = inspectCurrentEnv(distro)
                rebuildLaunchPlan(distro = distro, diag = updatedDiag)
                if (res.isSuccess) {
                    val msg = res.getOrThrow()
                    PiSoundSynth.chime()
                    showToast("Motor ligero CPU (~35 MB) listo", "⚡")
                    appendEntry(TermEntry.SysMsg(uid(), "⚡ $msg"))
                    _state.update {
                        it.copy(
                            localCpuInstallBusy = false,
                            localCpuInstallPercent = null,
                            localCpuInstalled = true,
                            localCpuStatusText = msg,
                            localCpuLogs = PiLocalCpuEngine.recentLogs()
                        )
                    }
                    refreshOllamaStatus(silent = true)
                } else {
                    val err = res.exceptionOrNull()?.message ?: "error instalando motor CPU"
                    PiSoundSynth.err()
                    showToast(err.take(90), "✖", isError = true)
                    _state.update {
                        it.copy(
                            localCpuInstallBusy = false,
                            localCpuInstallPercent = null,
                            localCpuStatusText = "✖ $err",
                            localCpuLogs = PiLocalCpuEngine.recentLogs()
                        )
                    }
                }
            } finally {
                _state.update { it.copy(localCpuInstallBusy = false, localCpuInstallPercent = null) }
                syncBgServiceIdle()
            }
        }
    }

    fun cancelLocalCpuInstall() {
        if (PiLocalCpuEngine.cancelActiveInstall()) {
            _state.update {
                it.copy(
                    localCpuInstallBusy = false,
                    localCpuInstallPercent = null,
                    localCpuStatusText = "descarga de motor CPU pausada (progreso guardado para reanudar)"
                )
            }
            PiSoundSynth.tick()
            showToast("descarga pausada (.part guardado)", "⏸")
        }
    }

    fun stopLocalCpuServer() {
        val plan = _state.value.launchPlan
        viewModelScope.launch {
            PiLocalCpuEngine.stopServer(plan)
            _state.update {
                it.copy(
                    localCpuServerAlive = false,
                    localCpuActiveModel = "",
                    localCpuStatusText = "llama-server detenido",
                    localCpuLogs = PiLocalCpuEngine.recentLogs()
                )
            }
            PiSoundSynth.tick()
            showToast("llama-server detenido", "■")
        }
    }

    fun searchLocalCpuCatalog(query: String, category: String = _state.value.localCpuCategory) {
        val instant = PiLocalCpuEngine.filterCuratedGguf(query, category)
        _state.update {
            it.copy(
                localCpuSearchQuery = query,
                localCpuCategory = category,
                localCpuCatalogModels = instant,
                localCpuSearching = query.trim().length >= 2
            )
        }
        if (query.trim().length < 2) return
        viewModelScope.launch {
            val merged = PiLocalCpuEngine.searchHuggingFaceGguf(query, category)
            if (_state.value.localCpuSearchQuery == query && _state.value.localCpuCategory == category) {
                _state.update { it.copy(localCpuCatalogModels = merged, localCpuSearching = false) }
            }
        }
    }

    fun downloadGgufModel(url: String, preferredFilename: String = "", autoUseWhenDone: Boolean = false) {
        if (_state.value.localCpuDownloadingName != null) {
            showToast("ya hay una descarga GGUF activa (${_state.value.localCpuDownloadingName})", "⚠", isWarning = true)
            return
        }
        val cleanName = PiLocalCpuEngine.sanitizeGgufFilename(
            preferredFilename.ifBlank { url.trim().substringAfterLast('/') }
        )
        if (cleanName == null || (!url.trim().startsWith("https://") && !url.trim().startsWith("http://"))) {
            PiSoundSynth.err()
            showToast("URL o nombre de archivo .gguf inválido", "⚠", isWarning = true)
            return
        }
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
        if (!diag.rootfsInstalled) {
            showToast("instala primero Linux en «entorno»", "⚠", isWarning = true)
            return
        }

        viewModelScope.launch {
            _state.update {
                it.copy(
                    localCpuDownloadingName = cleanName,
                    localCpuDownloadStatus = "conectando con Hugging Face…",
                    localCpuDownloadPercent = null
                )
            }
            PiBackgroundService.updateStatus(getApplication(), "Descargando $cleanName…")
            try {
                val res = PiLocalCpuEngine.downloadGgufModel(diag, url, cleanName) { status, pct ->
                    _state.update {
                        it.copy(
                            localCpuDownloadStatus = status,
                            localCpuDownloadPercent = pct
                        )
                    }
                }
                if (res.isSuccess) {
                    val model = res.getOrThrow()
                    val ggufs = PiLocalCpuEngine.listLocalGgufModels(diag)
                    _state.update {
                        it.copy(
                            localCpuGgufModels = ggufs,
                            localCpuDownloadingName = null,
                            localCpuDownloadStatus = "",
                            localCpuDownloadPercent = null,
                            localCpuStatusText = "✔ ${model.filename} listo (${PiOllamaManager.formatSizeBytes(model.sizeBytes)})"
                        )
                    }
                    PiSoundSynth.chime()
                    showToast("${model.filename} descargado", "✔")
                    if (autoUseWhenDone) {
                        useLocalCpuGgufModel(model.filename, closeDialogs = false)
                    }
                } else {
                    val err = res.exceptionOrNull()?.message ?: "error descargando GGUF"
                    PiSoundSynth.err()
                    showToast(err.take(90), "✖", isError = true)
                    _state.update {
                        it.copy(
                            localCpuDownloadingName = null,
                            localCpuDownloadStatus = "",
                            localCpuDownloadPercent = null,
                            localCpuStatusText = "✖ $err"
                        )
                    }
                }
            } finally {
                _state.update { it.copy(localCpuDownloadingName = null, localCpuDownloadPercent = null) }
                syncBgServiceIdle()
            }
        }
    }

    fun cancelGgufDownload() {
        if (PiLocalCpuEngine.cancelActiveGgufDownload()) {
            _state.update {
                it.copy(
                    localCpuDownloadingName = null,
                    localCpuDownloadStatus = "",
                    localCpuDownloadPercent = null,
                    localCpuStatusText = "descarga GGUF cancelada"
                )
            }
            PiSoundSynth.tick()
            showToast("descarga cancelada", "⏹")
        }
    }

    fun deleteGgufModel(filename: String) {
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
        val res = PiLocalCpuEngine.deleteLocalGgufModel(diag, filename)
        val ggufs = PiLocalCpuEngine.listLocalGgufModels(diag)
        _state.update {
            it.copy(
                localCpuGgufModels = ggufs,
                localCpuStatusText = res.getOrElse { e -> "✖ ${e.message}" }
            )
        }
        if (res.isSuccess) {
            PiSoundSynth.ok()
            showToast("eliminado: $filename", "⌫")
        } else {
            PiSoundSynth.err()
            showToast(res.exceptionOrNull()?.message ?: "error eliminando modelo", "✖", isError = true)
        }
    }

    fun useLocalCpuGgufModel(filename: String, closeDialogs: Boolean = true) {
        val cleanName = PiLocalCpuEngine.sanitizeGgufFilename(filename) ?: return
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(_state.value.distro)
        val plan = _state.value.launchPlan
        if (!diag.rootfsInstalled || plan == null) {
            showToast("instala primero Linux en «entorno»", "⚠", isWarning = true)
            return
        }
        if (PiLocalCpuEngine.findServerBinaryInRootfs(diag) == null) {
            showToast("pulsa «descargar motor CPU (~35 MB)» primero", "⚠", isWarning = true)
            return
        }

        val prev = _state.value.providerConfig
        val endpoint = PiOllamaManager.chatCompletionsUrl(PiLocalCpuEngine.DEFAULT_HOST_URL)
        val updated = prev.copy(
            provider = PiProvider.OLLAMA,
            model = cleanName,
            baseUrl = endpoint
        )
        keyStore.saveProviderConfig(updated)
        val pool = (_state.value.localCpuGgufModels.map { it.filename } + _state.value.ollamaLocalModels.map { it.name } + cleanName).distinct()
        val idx = pool.indexOf(cleanName).coerceAtLeast(0)

        _state.update {
            it.copy(
                providerConfig = updated,
                providerKeyReady = true,
                extProviderModels = pool,
                modelIndex = idx,
                localEngineMode = "cpu_lite",
                localCpuActiveModel = cleanName,
                ollamaDialogOpen = if (closeDialogs) false else it.ollamaDialogOpen,
                modelPickerOpen = if (closeDialogs) false else it.modelPickerOpen,
                providerDialogOpen = if (closeDialogs) false else it.providerDialogOpen,
                localCpuStatusText = "iniciando llama-server con $cleanName…"
            )
        }

        viewModelScope.launch {
            val ok = PiLocalCpuEngine.startServerWithModel(diag, plan, cleanName)
            _state.update {
                it.copy(
                    localCpuServerAlive = ok,
                    localCpuActiveModel = if (ok) cleanName else "",
                    localCpuLogs = PiLocalCpuEngine.recentLogs(),
                    localCpuStatusText = if (ok) {
                        "✔ motor CPU activo (:11435) · $cleanName"
                    } else {
                        "✖ llama-server no respondió (revisa logs)"
                    }
                )
            }
            if (ok) {
                PiSoundSynth.chime()
                showToast("listo en solo-CPU: $cleanName", "⚡")
            } else {
                PiSoundSynth.err()
                showToast("llama-server no respondió — revisa logs", "⚠", isWarning = true)
            }
        }
    }

    fun cycleModel() {
        val pool = _state.value.extProviderModels.ifEmpty { PI_MODELS }
        val nextIdx = (_state.value.modelIndex + 1) % pool.size
        val nextModel = pool[nextIdx]
        val updatedCfg = _state.value.providerConfig.copy(model = nextModel)
        keyStore.saveProviderConfig(updatedCfg)
        _state.update { it.copy(modelIndex = nextIdx, providerConfig = updatedCfg) }
        PiSoundSynth.ok()
        showToast("modelo: $nextModel", "◉")
    }

    fun cycleThinking() {
        val levels = listOf("off", "low", "medium", "high")
        val cur = _state.value.providerConfig.thinkingLevel.lowercase()
        val next = levels[(levels.indexOf(cur).coerceAtLeast(0) + 1) % levels.size]
        val updatedCfg = _state.value.providerConfig.copy(thinkingLevel = next)
        keyStore.saveProviderConfig(updatedCfg)
        _state.update { it.copy(providerConfig = updatedCfg) }
        PiSoundSynth.tick()
        showToast("razonamiento: $next", "◉")
    }

    fun toggleDemoTask(taskId: String) {
        _state.update { st ->
            st.copy(demoTasks = st.demoTasks.map { t -> if (t.id == taskId) t.copy(done = !t.done) else t })
        }
        PiSoundSynth.tick()
    }

    fun toggleToolOpen(entryId: String) {
        _state.update { st ->
            st.copy(entries = st.entries.map { e ->
                if (e is TermEntry.ToolBlock && e.id == entryId) e.copy(isOpen = !e.isOpen) else e
            })
        }
        PiSoundSynth.tick()
    }

    fun copyToClipboard(label: String, text: String) {
        PiExportUtils.copyToClipboard(getApplication(), label, text)
        PiSoundSynth.ok()
        showToast("$label copiado", "⧉")
    }

    fun exportThemeJson() {
        val st = _state.value
        val json = PiExportUtils.buildThemeJson(st.themeId, st.fx)
        PiExportUtils.copyToClipboard(getApplication(), "pi-theme-${st.themeId.key}.json", json)
        runCatching { PiExportUtils.shareText(getApplication(), "pi-theme-${st.themeId.key}.json", json) }
        PiSoundSynth.chime()
        showToast("pi-theme-${st.themeId.key}.json listo y copiado", "↓")
    }

    fun copyCssVars() = copyToClipboard("variables css", PiExportUtils.buildCssVars(_state.value.themeId, _state.value.fx))
    fun copyAnsi16() = copyToClipboard("paleta ansi-16", PiExportUtils.buildAnsiJson(_state.value.themeId))

    fun showToast(
        text: String,
        icon: String = "✔",
        isWarning: Boolean = false,
        isError: Boolean = false,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null
    ) {
        val id = ++toastSeq
        val toast = ToastMessage(id, icon, text, isWarning, isError, actionLabel, onAction)
        _state.update { it.copy(toasts = (it.toasts + toast).takeLast(3)) }
        viewModelScope.launch {
            delay(if (onAction != null) 6000L else 3800L)
            dismissToast(id)
        }
    }

    fun dismissToast(id: Long) {
        _state.update { st -> st.copy(toasts = st.toasts.filterNot { it.id == id }) }
    }

    // ---------------------------------------------------------
    // PTY interactivo VT100/xterm (Rust JNI · multi-pestaña)
    // ---------------------------------------------------------

    private fun makePtyController(tabId: String): PtySessionController {
        val ctrl = PtySessionController(viewModelScope)
        ctrl.setRunningListener { running, label ->
            refreshPtyTabsSnapshot()
            if (running) PiBackgroundService.updateStatus(getApplication(), label)
            else syncBgServiceIdle()
        }
        return ctrl
    }

    private fun observeActivePty(tabId: String) {
        ptyObserverJob?.cancel()
        val ctrl = ptySessions[tabId] ?: return
        _ptyState.value = ctrl.state.value
        ptyObserverJob = viewModelScope.launch {
            ctrl.state.collect { st ->
                _ptyState.value = st
                refreshPtyTabsSnapshot()
            }
        }
    }

    private fun refreshPtyTabsSnapshot() {
        _ptyTabs.update { tabs ->
            tabs.map { info ->
                val st = ptySessions[info.id]?.state?.value
                info.copy(running = st?.running ?: false, mode = st?.mode ?: info.mode)
            }
        }
    }

    fun createPtyTab() {
        if (ptySessions.size >= 6) {
            showToast("máximo 6 pestañas PTY simultáneas", "⚠", isWarning = true)
            return
        }
        ptyTabSeq++
        val id = "pty_$ptyTabSeq"
        val ctrl = makePtyController(id)
        ptySessions[id] = ctrl
        _ptyTabs.update { it + PtyTabInfo(id = id, label = ">_ $ptyTabSeq") }
        _activePtyTabId.value = id
        observeActivePty(id)
        PiSoundSynth.tick()
    }

    fun switchPtyTab(tabId: String) {
        if (!ptySessions.containsKey(tabId)) return
        _activePtyTabId.value = tabId
        observeActivePty(tabId)
        PiSoundSynth.tick()
    }

    fun closePtyTab(tabId: String) {
        if (ptySessions.size <= 1) {
            stopPty()
            return
        }
        val removed = ptySessions.remove(tabId)
        removed?.stop()
        val remaining = _ptyTabs.value.filterNot { it.id == tabId }
        _ptyTabs.value = remaining
        if (_activePtyTabId.value == tabId) {
            val nextId = remaining.last().id
            _activePtyTabId.value = nextId
            observeActivePty(nextId)
        }
        syncBgServiceIdle()
        PiSoundSynth.tick()
    }

    fun startPty(mode: PtyMode): Boolean {
        val diag = _state.value.envDiagnostics ?: return false
        val ok = activePtyController().start(mode, diag, _state.value.launchPlan, _state.value.distro)
        refreshPtyTabsSnapshot()
        return ok
    }

    fun stopPty() {
        activePtyController().stop()
        refreshPtyTabsSnapshot()
    }

    private fun stopAllPty() {
        ptySessions.values.forEach { it.stop() }
        refreshPtyTabsSnapshot()
    }

    fun sendPtyLine(line: String) = activePtyController().sendLine(line)
    fun sendPtyRaw(data: String) = activePtyController().sendRaw(data)
    fun sendPtyArrow(dir: Char) = activePtyController().sendArrow(dir)
    fun resizePty(rows: Int, cols: Int) = activePtyController().resize(rows, cols)
    fun clearPtyOutput() = activePtyController().clearOutput()

    // ---------------------------------------------------------
    // Entorno Linux / proot / chroot / Rootfs (.tar.gz / .tar.zst)
    // ---------------------------------------------------------

    fun selectBackend(backend: LinuxBackend) {
        val diag = _state.value.envDiagnostics ?: return
        if (backend == LinuxBackend.CHROOT && !diag.hasRoot) {
            PiSoundSynth.err()
            showToast("chroot requiere root — sin su/Magisk/KernelSU", "⚠", isWarning = true)
            return
        }
        prefs.saveBackend(backend)
        rebuildLaunchPlan(backend = backend)
        PiSoundSynth.ok()
        showToast("backend: ${backend.label}", "✔")
    }

    fun selectDistro(distro: LinuxDistro) {
        prefs.saveDistro(distro)
        val diag = inspectCurrentEnv(distro)
        rebuildLaunchPlan(distro = distro, diag = diag)
        PiSoundSynth.tick()
        showToast("distro seleccionada: ${distro.label}", "◉")
    }

    fun toggleBind(bindPath: String) {
        val cur = _state.value.binds
        val next = if (bindPath in cur) cur - bindPath else cur + bindPath
        _state.update { it.copy(binds = next) }
        rebuildLaunchPlan(binds = next)
        PiSoundSynth.tick()
    }

    fun toggleLink2Symlink() {
        val next = !_state.value.link2Symlink
        _state.update { it.copy(link2Symlink = next) }
        rebuildLaunchPlan(link2Symlink = next)
        PiSoundSynth.tick()
    }

    fun toggleKillOnExit() {
        val next = !_state.value.killOnExit
        _state.update { it.copy(killOnExit = next) }
        rebuildLaunchPlan(killOnExit = next)
        PiSoundSynth.tick()
    }

    fun refreshDiagnostics() {
        val diag = inspectCurrentEnv(_state.value.distro)
        rebuildLaunchPlan(diag = diag)
        PiSoundSynth.ok()
        showToast("diagnóstico actualizado", "↺")
    }

    private fun rebuildLaunchPlan(
        backend: LinuxBackend = _state.value.backend,
        distro: LinuxDistro = _state.value.distro,
        diag: LinuxEnvDiagnostics = _state.value.envDiagnostics ?: inspectCurrentEnv(distro),
        binds: List<String> = _state.value.binds,
        link2Symlink: Boolean = _state.value.link2Symlink,
        killOnExit: Boolean = _state.value.killOnExit
    ) {
        val plan = PiNativeBridge.buildLaunchPlan(backend, distro, diag, binds, link2Symlink, killOnExit)
        _state.update { it.copy(backend = backend, distro = distro, envDiagnostics = diag, launchPlan = plan) }
        viewModelScope.launch(Dispatchers.IO) {
            val rootfsFile = File(diag.rootfsDir)
            if (rootfsFile.exists()) {
                val sizeMb = RootfsInstaller.calculateDirSizeBytes(rootfsFile) / (1024L * 1024L)
                _state.update { it.copy(rootfsSizeMb = sizeMb) }
            } else {
                _state.update { it.copy(rootfsSizeMb = 0L) }
            }
        }
    }

    fun testLaunchPlanInTerminal() {
        val plan = _state.value.launchPlan ?: return
        val cmd = plan.renderShellLine()
        selectTab(PiTab.TERMINAL)
        appendEntry(
            TermEntry.ToolBlock(
                id = uid(),
                kind = ToolKind.BASH,
                icon = "$",
                name = _state.value.backend.key,
                detail = "${_state.value.distro.label} · ${_state.value.envDiagnostics?.primaryAbi ?: "arm64"}",
                badgeText = if (plan.usedNativeRust) "✔ rust jni" else "✔ plan listo",
                badgeKind = if (plan.warnings.isEmpty()) BadgeKind.OK else BadgeKind.INFO,
                duration = "0.01s",
                rawOutput = buildString {
                    appendLine(cmd)
                    if (plan.warnings.isNotEmpty()) {
                        appendLine()
                        plan.warnings.forEach { appendLine("warn: $it") }
                    }
                },
                copyPayload = cmd,
                isOpen = true
            )
        )
        PiSoundSynth.chime()
    }

    fun installDistroRootfs(distro: LinuxDistro = _state.value.distro) {
        if (_state.value.rootfsBusy) return
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(distro)
        val targetDir = File(getApplication<Application>().filesDir, "rootfs/${distro.key}")
        prefs.saveDistro(distro)
        _state.update {
            it.copy(
                distro = distro,
                rootfsBusy = true,
                rootfsPercent = null,
                rootfsStatus = "iniciando ${distro.label}…"
            )
        }
        PiBackgroundService.updateStatus(getApplication(), "Instalando ${distro.key}…")
        viewModelScope.launch {
            var lastNotifPct = -1
            val res = RootfsInstaller.installDistroFromOfficialCdn(
                context = getApplication(),
                distro = distro,
                primaryAbi = diag.primaryAbi,
                targetDir = targetDir,
                onPercent = { pct ->
                    _state.update { it.copy(rootfsPercent = pct) }
                    if (pct != null && pct / 5 != lastNotifPct) {
                        lastNotifPct = pct / 5
                        PiBackgroundService.updateStatus(getApplication(), "Instalando ${distro.key} ($pct%)…")
                    }
                },
                onProgress = { msg ->
                    _state.update { it.copy(rootfsStatus = msg) }
                }
            )
            val nextDiag = inspectCurrentEnv(distro)
            rebuildLaunchPlan(distro = distro, diag = nextDiag)
            _state.update { it.copy(rootfsBusy = false, rootfsPercent = null, rootfsStatus = res.message) }
            syncBgServiceIdle()
            if (res.ok) {
                PiSoundSynth.chime()
                showToast("${distro.key} listo (${res.filesExtracted} entradas)", "✔")
            } else {
                PiSoundSynth.err()
                showToast(res.message, "✖", isError = true)
            }
        }
    }

    fun installAlpineRootfs() = installDistroRootfs(LinuxDistro.ALPINE_321)

    fun installRootfsFromUri(uri: Uri, displayName: String) {
        if (_state.value.rootfsBusy) return
        val targetDistro = _state.value.distro
        val targetDir = File(getApplication<Application>().filesDir, "rootfs/${targetDistro.key}")
        _state.update { it.copy(rootfsBusy = true, rootfsStatus = "leyendo $displayName…") }
        PiBackgroundService.updateStatus(getApplication(), "Extrayendo $displayName…")
        viewModelScope.launch {
            val res = RootfsInstaller.installFromUri(getApplication(), uri, displayName, targetDir) { msg ->
                _state.update { it.copy(rootfsStatus = msg) }
            }
            val nextDiag = inspectCurrentEnv(targetDistro)
            rebuildLaunchPlan(distro = targetDistro, diag = nextDiag)
            _state.update { it.copy(rootfsBusy = false, rootfsStatus = res.message) }
            syncBgServiceIdle()
            if (res.ok) {
                PiSoundSynth.chime()
                showToast("rootfs ${targetDistro.key} instalado (${res.filesExtracted})", "✔")
            } else {
                PiSoundSynth.err()
                showToast(res.message, "✖", isError = true)
            }
        }
    }

    fun deleteInstalledRootfs() {
        if (_state.value.rootfsBusy) return
        val distro = _state.value.distro
        val targetDir = File(getApplication<Application>().filesDir, "rootfs/${distro.key}")
        viewModelScope.launch {
            PiBansosExtension.stopManagedDaemon()
            val ok = withContext(Dispatchers.IO) { RootfsInstaller.deleteRootfs(targetDir) }
            val nextDiag = inspectCurrentEnv(distro)
            rebuildLaunchPlan(distro = distro, diag = nextDiag)
            if (ok && !nextDiag.rootfsInstalled && _state.value.extensions.any { it.id == PiBansosExtension.EXTENSION_ID }) {
                val nextExts = extensionStore.deleteExtension(PiBansosExtension.EXTENSION_ID)
                runtimeExtPills.remove(PiBansosExtension.EXTENSION_ID)
                runtimeExtWidgets.remove(PiBansosExtension.EXTENSION_ID)
                var nextProvider = _state.value.providerConfig
                if (nextProvider.baseUrl.startsWith(PiBansosExtension.LOCAL_DAEMON_BASE)) {
                    nextProvider = PiProviderConfig()
                    keyStore.saveProviderConfig(nextProvider)
                }
                val keyReady = !nextProvider.provider.requiresKey || keyStore.hasKey(nextProvider.provider.key)
                _state.update {
                    it.copy(
                        extensions = nextExts,
                        providerConfig = nextProvider,
                        providerKeyReady = keyReady,
                        extProviderModels = emptyList()
                    )
                }
                syncExtensionUi(nextExts)
            }
            _state.update { it.copy(rootfsStatus = if (ok) "rootfs ${distro.key} eliminado" else "no se pudo eliminar") }
            showToast(if (ok) "rootfs ${distro.key} eliminado" else "error eliminando rootfs", if (ok) "⌫" else "✖", isError = !ok)
        }
    }

    fun bootstrapRootfsPackages() {
        if (_state.value.rootfsBusy) {
            showToast("operación en curso…", "⟳")
            return
        }
        val distro = _state.value.distro
        val diag = _state.value.envDiagnostics ?: inspectCurrentEnv(distro)
        if (!diag.rootfsInstalled) {
            showToast("instala primero un rootfs Linux", "⚠", isWarning = true)
            return
        }
        val plan = _state.value.launchPlan ?: PiNativeBridge.buildLaunchPlan(
            backend = _state.value.backend,
            distro = distro,
            diag = diag,
            binds = _state.value.binds,
            link2Symlink = _state.value.link2Symlink,
            killOnExit = _state.value.killOnExit
        )

        selectTab(PiTab.TERMINAL)
        val toolId = uid()
        val startMs = System.currentTimeMillis()
        val logBuilder = StringBuilder()
        appendEntry(
            TermEntry.ToolBlock(
                id = toolId,
                kind = ToolKind.BASH,
                icon = "↓",
                name = "paquetes dev",
                detail = "${distro.label} · git, python3, nodejs, build",
                badgeText = "instalando…",
                badgeKind = BadgeKind.RUN,
                rawOutput = "iniciando instalación de paquetes dev en ${distro.label}…",
                isOpen = true
            )
        )
        _state.update {
            it.copy(
                rootfsBusy = true,
                rootfsStatus = "instalando paquetes dev (git/python/node) en ${distro.key}…"
            )
        }
        PiBackgroundService.updateStatus(getApplication(), "Instalando paquetes dev en ${distro.key}…")

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cmd = RootfsInstaller.bootstrapPackagesCommand(distro)
                val scriptFile = File(diag.rootfsDir, "tmp/pi-bootstrap-dev.sh").apply {
                    parentFile?.mkdirs()
                    writeText(cmd)
                    setExecutable(true, false)
                }

                val res = AndroidLinuxEnv.executeInRootfs(
                    plan = plan,
                    command = "/bin/sh /tmp/pi-bootstrap-dev.sh",
                    timeoutSeconds = 240L,
                    maxOutputChars = 8000,
                    onOutputLine = { line ->
                        val clean = line.trim()
                        if (clean.isNotEmpty()) {
                            synchronized(logBuilder) {
                                logBuilder.appendLine(clean)
                            }
                            val preview = synchronized(logBuilder) { logBuilder.toString().trimEnd().takeLast(6000) }
                            _state.update { st ->
                                st.copy(
                                    rootfsStatus = clean.take(96),
                                    entries = st.entries.map { e ->
                                        if (e is TermEntry.ToolBlock && e.id == toolId) e.copy(rawOutput = preview) else e
                                    }
                                )
                            }
                        }
                    }
                )
                runCatching { scriptFile.delete() }
                val duration = System.currentTimeMillis() - startMs
                val ok = res.exitCode == 0
                val nextDiag = inspectCurrentEnv(distro)
                rebuildLaunchPlan(diag = nextDiag)

                _state.update {
                    it.copy(
                        rootfsBusy = false,
                        rootfsStatus = if (ok) "paquetes dev instalados en ${distro.key}" else "falló instalación (${res.exitCode})"
                    )
                }
                updateToolBlock(toolId, ok, if (ok) "✔ ok" else "✖ ${res.exitCode}", res.output, "", duration)
                if (ok) {
                    PiSoundSynth.chime()
                    showToast("paquetes dev instalados en ${distro.label}", "✔")
                } else {
                    PiSoundSynth.err()
                    showToast("error instalando paquetes (código ${res.exitCode})", "⚠", isWarning = true)
                }
            } catch (t: Throwable) {
                val duration = System.currentTimeMillis() - startMs
                _state.update { it.copy(rootfsBusy = false, rootfsStatus = "error: ${t.message}") }
                updateToolBlock(toolId, false, "✖ error", t.message ?: "error desconocido", "", duration)
                PiSoundSynth.err()
                showToast("error instalando paquetes: ${t.message}", "⚠", isWarning = true)
            } finally {
                syncBgServiceIdle()
            }
        }
    }

    fun runProotSelfCheck() {
        val diag = _state.value.envDiagnostics ?: return
        selectTab(PiTab.TERMINAL)
        viewModelScope.launch {
            val toolId = uid()
            appendEntry(TermEntry.ToolBlock(toolId, ToolKind.BASH, "$", "proot", "libproot.so --version (W^X · API ${diag.sdkInt})", "running", BadgeKind.RUN, rawOutput = "verificando binario en nativeLibraryDir…", isOpen = true))
            val res = AndroidLinuxEnv.executeProotSelfCheck(diag)
            updateToolBlock(toolId, res.exitCode == 0, if (res.exitCode == 0) "✔ ok" else "✖ ${res.exitCode}", res.output, "", res.durationMs)
            if (res.exitCode == 0) {
                PiSoundSynth.chime()
                showToast("libproot.so operativo bajo W^X", "✔")
            } else {
                PiSoundSynth.err()
                showToast("libproot.so salió con código ${res.exitCode}", "⚠", isWarning = true)
            }
        }
    }

    // ---------------------------------------------------------
    // Historial, permisos persistentes y bucle agente SSE
    // ---------------------------------------------------------

    fun historyUp() {
        val hist = _state.value.history
        if (hist.isEmpty()) return
        historyIndex = (historyIndex - 1).coerceAtLeast(0)
        _state.update { it.copy(promptText = hist[historyIndex]) }
    }

    fun historyDown() {
        val hist = _state.value.history
        if (hist.isEmpty()) return
        historyIndex = (historyIndex + 1).coerceAtMost(hist.size)
        _state.update { it.copy(promptText = if (historyIndex == hist.size) "" else hist[historyIndex]) }
    }

    fun resolvePermission(entryId: String, decision: PermDecision) {
        val entry = _state.value.entries.filterIsInstance<TermEntry.PermissionPrompt>().firstOrNull { it.id == entryId }
        val nextAlways = if (decision == PermDecision.ALWAYS && entry != null) {
            (_state.value.alwaysAllowedCommands + entry.command).also { prefs.saveAlwaysAllowed(it) }
        } else _state.value.alwaysAllowedCommands

        _state.update { st ->
            st.copy(
                entries = st.entries.map {
                    if (it is TermEntry.PermissionPrompt && it.id == entryId) it.copy(decision = decision) else it
                },
                alwaysAllowedCommands = nextAlways
            )
        }
        PiSoundSynth.tick()
        if (entryId == pendingPermId) {
            pendingPermDeferred?.complete(decision)
            pendingPermId = null
            pendingPermDeferred = null
        }
    }

    fun resolvePendingPermissionFromKey(allow: Boolean): Boolean {
        val id = pendingPermId ?: return false
        resolvePermission(id, if (allow) PermDecision.ALLOW else PermDecision.DENY)
        return true
    }

    fun hasPendingPermission(): Boolean = pendingPermId != null

    fun answerQuestion(entryId: String, answer: String) {
        val clean = answer.trim()
        if (clean.isEmpty()) return
        _state.update { st ->
            st.copy(
                entries = st.entries.map {
                    if (it is TermEntry.QuestionPrompt && it.id == entryId) it.copy(answer = clean) else it
                }
            )
        }
        PiSoundSynth.tick()
        if (entryId == pendingQuestionId) {
            pendingQuestionDeferred?.complete(clean)
            pendingQuestionId = null
            pendingQuestionDeferred = null
        }
    }

    fun submit(rawOverride: String? = null) {
        val currentAtts = _state.value.attachments
        val text = (rawOverride ?: _state.value.promptText).trim()
        if (text.isEmpty() && currentAtts.isEmpty()) return
        if (rawOverride != null) {
            if (text.startsWith("mode:", ignoreCase = true)) {
                val target = text.substringAfter(':').trim()
                when (target.lowercase()) {
                    "build" -> selectBuiltinMode(PiMode.BUILD)
                    "plan" -> selectBuiltinMode(PiMode.PLAN)
                    else -> selectExtensionMode(target)
                }
                return
            }
            if (text.startsWith("panel:", ignoreCase = true)) {
                openExtensionPanel(text.substringAfter(':').trim())
                return
            }
        }
        if (_state.value.busy) {
            showToast("pi está trabajando — esc para interrumpir", "⚠", isWarning = true)
            return
        }
        val displayMsg = if (currentAtts.isEmpty()) text else "$text\n[adjuntos: ${currentAtts.joinToString { it.displayName }}]".trim()
        _state.update { st ->
            val nextHist = if (text.isNotEmpty()) st.history + text else st.history
            historyIndex = nextHist.size
            st.copy(promptText = "", attachments = emptyList(), history = nextHist, busy = true, activeTab = PiTab.TERMINAL)
        }
        appendEntry(TermEntry.UserMsg(id = uid(), text = displayMsg, time = nowTime()))
        PiSoundSynth.send()

        activeJob = viewModelScope.launch {
            try {
                if (text.startsWith("/") && currentAtts.isEmpty()) {
                    handleSlashCommand(text)
                } else {
                    handleRealAgentTurn(text.ifBlank { "Analiza los archivos/imágenes adjuntos." }, currentAtts)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                appendEntry(TermEntry.SysMsg(uid(), "error inesperado: ${t.message ?: t.javaClass.simpleName}", isError = true))
                PiSoundSynth.err()
            } finally {
                pendingPermId = null
                pendingPermDeferred?.cancel()
                pendingPermDeferred = null
                pendingQuestionId = null
                pendingQuestionDeferred?.cancel()
                pendingQuestionDeferred = null
                _state.update { it.copy(busy = false) }
                syncBgServiceIdle()
            }
        }
    }

    fun interrupt() {
        if (!_state.value.busy) return
        agentClient.cancelActiveCall()
        activeJob?.cancel()
        activeJob = null
        pendingPermId = null
        pendingPermDeferred?.cancel()
        pendingPermDeferred = null
        pendingQuestionId = null
        pendingQuestionDeferred?.cancel()
        pendingQuestionDeferred = null
        appendEntry(TermEntry.SysMsg(uid(), "⏹ ejecución interrumpida — conexión cancelada", isError = true))
        _state.update { it.copy(busy = false) }
        syncBgServiceIdle()
        PiSoundSynth.err()
    }

    fun clearSession() {
        if (_state.value.busy) {
            showToast("espera a que pi termine (esc interrumpe)", "⚠", isWarning = true)
            return
        }
        val prevEntries = _state.value.entries
        val prevConv = conversationHistory.toList()
        val prevIn = _state.value.tokIn
        val prevOut = _state.value.tokOut
        val prevCost = _state.value.costUsd
        val prevEx = _state.value.exchanges
        val diag = _state.value.envDiagnostics

        conversationHistory.clear()
        sessionStore.deleteSession(_state.value.activeSessionId)
        _state.update {
            it.copy(
                tokIn = 0,
                tokOut = 0,
                costUsd = 0.0,
                exchanges = 0,
                compacted = false,
                entries = listOf(
                    TermEntry.Banner(
                        model = it.activeModel,
                        engineStatus = if (diag?.rustSoLoaded == true) "Rust JNI + VT100 (16KB)" else "Kotlin Mirror"
                    )
                ),
                savedSessions = sessionStore.listSessions()
            )
        }
        PiSoundSynth.tick()
        showToast("sesión limpiada", "✦", actionLabel = "deshacer") {
            conversationHistory.clear()
            conversationHistory.addAll(prevConv)
            _state.update {
                it.copy(entries = prevEntries, tokIn = prevIn, tokOut = prevOut, costUsd = prevCost, exchanges = prevEx)
            }
            persistCurrentSession()
            showToast("sesión restaurada", "↺")
        }
    }

    fun compactSession() {
        if (_state.value.busy) {
            showToast("espera a que pi termine (esc interrumpe)", "⚠", isWarning = true)
            return
        }
        compactSessionInternal(auto = false)
    }

    private fun compactSessionInternal(auto: Boolean) {
        val result = PiNativeBridge.compactMessages(conversationHistory.map { it.role to it.content })
        val summary = result.optString("summary", "sesión compactada")
        val before = result.optInt("before_tokens", _state.value.tokIn + _state.value.tokOut)
        val after = result.optInt("after_tokens", 0)
        conversationHistory.clear()
        conversationHistory.add(AgentConversationMessage("assistant", summary))
        val banner = _state.value.entries.firstOrNull { it is TermEntry.Banner } ?: TermEntry.Banner()
        val label = if (auto) {
            "⧉ auto-compactado al superar 85% de contexto: $summary ($before → $after tok)"
        } else {
            "⧉ $summary ($before → $after tok)"
        }
        _state.update {
            it.copy(
                compacted = true,
                entries = if (auto) it.entries + TermEntry.CompactNote(id = uid(), summary = label)
                else listOf(banner, TermEntry.CompactNote(id = uid(), summary = label))
            )
        }
        persistCurrentSession()
        PiSoundSynth.ok()
        val diag = _state.value.envDiagnostics
        val compactHooks = _state.value.extensions.filter { it.enabled }.flatMap { it.hooks }.filter { it.event == "on_compact" }
        if (diag != null && compactHooks.isNotEmpty()) {
            viewModelScope.launch {
                val payload = JSONObject().put("event", "on_compact").put("before_tokens", before).put("after_tokens", after)
                compactHooks.forEach { h ->
                    extensionStore.executeTarget(h.executor, h.target, payload, diag, _state.value.launchPlan)
                }
            }
        }
        showToast(
            if (auto) "auto-compactado al ≥85% ctx ($before → $after tok)"
            else "contexto compactado ($before → $after tok)",
            "⧉"
        )
    }

    private suspend fun handleSlashCommand(raw: String) {
        val parts = raw.trim().split(Regex("\\s+"))
        val cmd = parts[0].lowercase()
        val arg = parts.drop(1).joinToString(" ")

        // Atajo directo al panel gráfico de relay de pi-bansos
        val argTokens = arg.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val wantsRelayUi = cmd == "/bansos-relay" ||
            (cmd == "/bansos" &&
                argTokens.firstOrNull()?.equals("relay", ignoreCase = true) == true &&
                argTokens.getOrNull(1)?.lowercase() in setOf("ui", "panel", "dialog"))
        if (wantsRelayUi) {
            setBansosRelayDialogOpen(true)
            return
        }

        // Comandos personalizados de extensiones Pi activas primero
        val matchedExtCmd = _state.value.extensions
            .filter { it.enabled }
            .firstNotNullOfOrNull { ext ->
                ext.commands.firstOrNull { it.cmd.equals(cmd, ignoreCase = true) }?.let { ext to it }
            }
        if (matchedExtCmd != null) {
            val (ext, extCmd) = matchedExtCmd
            when (extCmd.actionType.lowercase()) {
                "prompt" -> {
                    val fullPrompt = if (arg.isBlank()) extCmd.payload else "${extCmd.payload}\n$arg"
                    handleRealAgentTurn(fullPrompt, emptyList())
                }
                "shell", "script" -> {
                    val diag = _state.value.envDiagnostics ?: return
                    val cmdLabel = if (extCmd.actionType.equals("script", true)) "script ${ext.name} $arg" else extCmd.payload.replace("{{input}}", arg)
                    val verdict = awaitPermission(cmdLabel, isRealShell = true)
                    if (verdict == PermDecision.DENY) {
                        appendEntry(TermEntry.SysMsg(uid(), "extensión ${ext.name} cancelada por el usuario"))
                        return
                    }
                    val toolId = uid()
                    appendEntry(TermEntry.ToolBlock(toolId, ToolKind.BASH, "⚡", ext.name, extCmd.cmd, "running", BadgeKind.RUN, rawOutput = "ejecutando extensión…", isOpen = true))
                    val start = System.currentTimeMillis()
                    val payload = JSONObject().put("command", extCmd.cmd).put("input", arg).put("workspace", diag.workspaceDir)
                    val res = extensionStore.executeTarget(extCmd.actionType, extCmd.payload, payload, diag, _state.value.launchPlan)
                    val ok = res.isSuccess
                    val rawOut = res.getOrElse { it.message ?: "error" }
                    val uiOps = if (ok) extensionStore.parseUiOpsFromOutput(ext.id, ext.name, rawOut) else null
                    val displayOut = uiOps?.textOutput ?: rawOut
                    updateToolBlock(toolId, ok, if (ok) "✔ ext" else "✖ error", displayOut, "", System.currentTimeMillis() - start)
                    if (uiOps != null) applyExtensionUiOps(ext.id, ext.name, uiOps)
                    if (ok) PiSoundSynth.chime() else PiSoundSynth.err()
                }
                "http" -> {
                    val diag = _state.value.envDiagnostics ?: return
                    val toolId = uid()
                    appendEntry(TermEntry.ToolBlock(toolId, ToolKind.READ, "⚡", ext.name, extCmd.cmd, "running", BadgeKind.RUN, rawOutput = "llamando webhook…", isOpen = true))
                    val start = System.currentTimeMillis()
                    val payload = JSONObject().put("command", extCmd.cmd).put("input", arg)
                    val res = extensionStore.executeTarget("http", extCmd.payload, payload, diag, _state.value.launchPlan)
                    val ok = res.isSuccess
                    val rawOut = res.getOrElse { it.message ?: "error" }
                    val uiOps = if (ok) extensionStore.parseUiOpsFromOutput(ext.id, ext.name, rawOut) else null
                    val displayOut = uiOps?.textOutput ?: rawOut
                    updateToolBlock(toolId, ok, if (ok) "✔ http" else "✖ error", displayOut, "", System.currentTimeMillis() - start)
                    if (uiOps != null) applyExtensionUiOps(ext.id, ext.name, uiOps)
                }
                "builtin" -> {
                    val diag = _state.value.envDiagnostics ?: return
                    val payload = JSONObject().put("command", extCmd.cmd).put("input", arg).put("workspace", diag.workspaceDir)
                    val res = extensionStore.executeTarget("builtin", extCmd.payload, payload, diag, _state.value.launchPlan)
                    val ok = res.isSuccess
                    val rawOut = res.getOrElse { it.message ?: "error" }
                    val uiOps = if (ok) extensionStore.parseUiOpsFromOutput(ext.id, ext.name, rawOut) else null
                    if (uiOps != null) {
                        applyExtensionUiOps(ext.id, ext.name, uiOps)
                        if (uiOps.card == null) {
                            appendEntry(TermEntry.SysMsg(uid(), uiOps.textOutput ?: rawOut))
                        }
                    } else {
                        appendEntry(TermEntry.SysMsg(uid(), rawOut, isError = !ok))
                    }
                    if (ok) PiSoundSynth.chime() else PiSoundSynth.err()
                }
                else -> appendEntry(TermEntry.SysMsg(uid(), "tipo de acción no soportado: ${extCmd.actionType}", isError = true))
            }
            return
        }

        when (cmd) {
            "/help" -> {
                val extCmds = _state.value.extensions.filter { it.enabled }.flatMap { ext ->
                    ext.commands.map { c -> SlashCommand(c.cmd, "[${ext.name}] ${c.description}", c.actionType == "prompt") }
                }
                appendEntry(TermEntry.HelpCard(id = uid(), commands = PI_COMMANDS + extCmds))
                PiSoundSynth.ok()
            }
            "/new" -> createNewSession()
            "/resume", "/sessions" -> setSessionsDialogOpen(true)
            "/projects", "/project" -> setProjectsDialogOpen(true)
            "/name" -> {
                if (arg.isBlank()) {
                    val cur = _state.value.savedSessions.firstOrNull { it.id == _state.value.activeSessionId }?.title ?: "sin título"
                    appendEntry(TermEntry.SysMsg(uid(), "sesión actual: «$cur» — uso: /name <título>"))
                } else {
                    renameSession(_state.value.activeSessionId, arg)
                    appendEntry(TermEntry.SysMsg(uid(), "sesión renombrada a «$arg»"))
                }
            }
            "/model" -> {
                if (arg.isBlank()) {
                    setModelPickerOpen(true)
                } else {
                    selectModelFromPicker(arg.trim())
                }
            }
            "/mode" -> {
                val target = arg.trim()
                when (target.lowercase()) {
                    "" -> setModePickerOpen(true)
                    "build" -> selectBuiltinMode(PiMode.BUILD)
                    "plan" -> selectBuiltinMode(PiMode.PLAN)
                    else -> selectExtensionMode(target)
                }
            }
            "/thinking" -> {
                val valid = listOf("off", "low", "medium", "high")
                val norm = arg.lowercase().trim()
                if (norm.isBlank()) {
                    appendEntry(TermEntry.SysMsg(uid(), "razonamiento actual: ${_state.value.providerConfig.thinkingLevel} — uso: /thinking off|low|medium|high"))
                } else if (norm !in valid) {
                    appendEntry(TermEntry.SysMsg(uid(), "nivel inválido: $norm — usa: off | low | medium | high", isError = true))
                } else {
                    val updated = _state.value.providerConfig.copy(thinkingLevel = norm)
                    keyStore.saveProviderConfig(updated)
                    _state.update { it.copy(providerConfig = updated) }
                    PiSoundSynth.ok()
                    appendEntry(TermEntry.SysMsg(uid(), "razonamiento configurado en: $norm"))
                    showToast("thinking: $norm", "◉")
                }
            }
            "/provider", "/settings" -> setProviderDialogOpen(true)
            "/tree" -> {
                val st = _state.value
                val turns = st.entries.filter { it is TermEntry.UserMsg || it is TermEntry.AgentMsg }
                val body = buildString {
                    appendLine("sesión activa: ${st.activeSessionId} · ${st.savedSessions.size} guardadas")
                    appendLine("────────────────────────────────")
                    if (turns.isEmpty()) {
                        appendLine("(sin turnos en esta sesión todavía)")
                    } else {
                        turns.forEachIndexed { idx, e ->
                            when (e) {
                                is TermEntry.UserMsg -> appendLine("├─ [$idx] ❯ ${e.text.replace('\n', ' ').take(64)}")
                                is TermEntry.AgentMsg -> appendLine("│  └─ [$idx] π ${e.markdown.replace('\n', ' ').take(64)}")
                                else -> Unit
                            }
                        }
                    }
                    appendLine()
                    append("usa /fork para bifurcar desde el último turno o pulsa ✎ en un mensaje.")
                }
                appendEntry(TermEntry.ToolBlock(uid(), ToolKind.READ, "⑂", "tree", "${turns.size} nodos", "✔ ok", BadgeKind.OK, "0.01s", rawOutput = body.trimEnd(), copyPayload = body.trimEnd(), isOpen = true))
                PiSoundSynth.ok()
            }
            "/fork" -> {
                val target = _state.value.entries.lastOrNull { it is TermEntry.AgentMsg || it is TermEntry.UserMsg }
                if (target != null) forkSessionFromEntry(target.id)
                else appendEntry(TermEntry.SysMsg(uid(), "no hay mensajes todavía para bifurcar", isError = true))
            }
            "/copy" -> {
                val last = _state.value.entries.filterIsInstance<TermEntry.AgentMsg>().lastOrNull()
                if (last != null && last.markdown.isNotBlank()) copyToClipboard("última respuesta", last.markdown)
                else appendEntry(TermEntry.SysMsg(uid(), "no hay respuesta del asistente que copiar", isError = true))
            }
            "/export" -> {
                val id = _state.value.activeSessionId
                if (arg.equals("json", ignoreCase = true)) {
                    val loaded = sessionStore.loadSession(id)
                    val arr = JSONArray()
                    loaded?.messages?.forEach { m -> arr.put(JSONObject().put("role", m.role).put("content", m.content)) }
                    val json = JSONObject().put("session_id", id).put("model", _state.value.activeModel).put("messages", arr).toString(2)
                    PiExportUtils.copyToClipboard(getApplication(), "pi-session.json", json)
                    runCatching { PiExportUtils.shareText(getApplication(), "pi-session.json", json) }
                    showToast("sesión exportada en JSON", "↓")
                } else {
                    exportSessionMarkdown(id)
                }
            }
            "/share" -> {
                exportSessionMarkdown(_state.value.activeSessionId)
                appendEntry(TermEntry.SysMsg(uid(), "transcripción lista en Share Sheet local (sin subida a servidores externos)."))
            }
            "/extensions" -> setMcpDialogOpen(true, initialTab = 1)
            "/mcp" -> setMcpDialogOpen(true, initialTab = 0)
            "/skills" -> setMcpDialogOpen(true, initialTab = 2)
            "/ollama" -> {
                val parts = arg.trim().split(Regex("\\s+"), limit = 2).filter { it.isNotBlank() }
                val sub = parts.firstOrNull()?.lowercase().orEmpty()
                val rest = parts.getOrNull(1).orEmpty().trim()
                when (sub) {
                    "", "ui", "open" -> setOllamaDialogOpen(true)
                    "lite", "cpu" -> {
                        setLocalEngineMode("cpu_lite")
                        setOllamaDialogOpen(true)
                        if (rest == "install" || rest == "download") installLocalCpuEngine()
                    }
                    "install", "download" -> installOllama()
                    "start" -> startOllamaServer()
                    "stop" -> stopOllamaServer()
                    "pull" -> if (rest.isBlank()) setOllamaDialogOpen(true) else pullOllamaModel(rest, autoUseWhenDone = true)
                    "use" -> if (rest.isBlank()) setOllamaDialogOpen(true) else useOllamaModel(rest, closeDialogs = true)
                    "delete", "rm" -> if (rest.isBlank()) setOllamaDialogOpen(true) else deleteOllamaModel(rest)
                    "search" -> {
                        setOllamaDialogOpen(true)
                        if (rest.isNotBlank()) searchOllamaCatalog(rest)
                    }
                    "list", "models" -> {
                        refreshOllamaStatus(silent = false)
                        val names = _state.value.ollamaLocalModels.joinToString("\n") {
                            "• ${it.name} (${PiOllamaManager.formatSizeBytes(it.sizeBytes)})"
                        }.ifBlank { "(sin modelos Ollama descargados)" }
                        val ggufs = _state.value.localCpuGgufModels.joinToString("\n") {
                            "• ${it.filename} (${PiOllamaManager.formatSizeBytes(it.sizeBytes)})"
                        }.ifBlank { "(sin modelos GGUF)" }
                        appendEntry(TermEntry.SysMsg(uid(), "⚡ Modelos GGUF (CPU ligero :11435):\n$ggufs\n\n🦙 Modelos Ollama (${_state.value.ollamaHostUrl}):\n$names"))
                    }
                    else -> {
                        setOllamaDialogOpen(true)
                        searchOllamaCatalog(arg.trim())
                    }
                }
            }
            "/reload" -> reloadExtensionsAndContext()
            "/pty" -> {
                selectTab(PiTab.PTY)
                if (!ptyState.value.running) {
                    val mode = if (_state.value.envDiagnostics?.rootfsInstalled == true) PtyMode.PROOT_LINUX else PtyMode.ANDROID_SH
                    startPty(mode)
                }
            }
            "/find" -> {
                val diag = _state.value.envDiagnostics ?: return
                val pattern = arg.ifBlank { "*" }
                val res = agentClient.findWorkspaceFiles(diag.workspaceDir, ".", pattern)
                val ok = res.isSuccess
                val out = res.getOrElse { it.message ?: "error" }
                appendEntry(TermEntry.ToolBlock(uid(), ToolKind.READ, "⌕", "find", pattern, if (ok) "✔ ok" else "✖ error", if (ok) BadgeKind.OK else BadgeKind.ERR, "0.01s", rawOutput = out, copyPayload = out, isOpen = true))
            }
            "/grep" -> {
                if (arg.isBlank()) appendEntry(TermEntry.SysMsg(uid(), "uso: /grep <texto>", isError = true))
                else runLocalWorkspaceTool(JSONObject().put("tool", "grep_search").put("query", arg), "grep", arg)
            }
            "/web", "/search" -> {
                if (arg.isBlank()) {
                    appendEntry(TermEntry.SysMsg(uid(), "uso: /web <consulta> — busca en la web sin API key", isError = true))
                } else {
                    val toolId = uid()
                    val start = System.currentTimeMillis()
                    appendEntry(TermEntry.ToolBlock(toolId, ToolKind.READ, "⌕", "web_search", arg, "running", BadgeKind.RUN, rawOutput = "buscando en la web…", isOpen = true))
                    val res = PiWebFetcher.search(arg, maxResults = 6)
                    val out = if (res.ok && res.hits.isNotEmpty()) {
                        buildString {
                            appendLine("motor: ${res.engine} · ${res.hits.size} resultados para «${res.query}»")
                            appendLine()
                            res.hits.forEachIndexed { idx, hit ->
                                appendLine("${idx + 1}. ${hit.title}")
                                appendLine("   ${hit.url}")
                                if (hit.snippet.isNotBlank()) appendLine("   ${hit.snippet}")
                                appendLine()
                            }
                        }.trimEnd()
                    } else {
                        res.error ?: "sin resultados para «$arg»"
                    }
                    updateToolBlock(
                        id = toolId,
                        ok = res.ok,
                        badge = if (res.ok) "✔ ${res.hits.size}" else "✖ error",
                        output = out,
                        diffText = "",
                        durationMs = System.currentTimeMillis() - start
                    )
                    if (res.ok) PiSoundSynth.chime() else PiSoundSynth.err()
                }
            }
            "/hotkeys" -> selectTab(PiTab.ATAJOS)
            "/changelog" -> {
                val notes = """
                    Pi Terminal v0.9.4
                    • UI compacta: barra superior corregida sin salto vertical en pantallas estrechas
                    • Comandos Pi completos (/new, /resume, /name, /model, /thinking, /tree, /fork, /copy, /export, /share, /reload, /extensions, /find, /grep, /hotkeys, /changelog)
                    • Extensiones Pi seguras (JSON manifest, scripts PRoot/sh/js/py, comandos /slash, tools LLM y hooks HTTP anti-SSRF)
                    • Herramienta find_files añadida junto a read/write/edit/delete/move/list/grep/web_fetch/run_shell/git_*/subagent/MCP
                    • Selector de razonamiento (/thinking off·low·medium·high) para Anthropic y OpenAI
                """.trimIndent()
                appendEntry(TermEntry.ToolBlock(uid(), ToolKind.READ, "ℹ", "changelog", "v0.9.4", "✔ ok", BadgeKind.OK, "0.00s", rawOutput = notes, copyPayload = notes, isOpen = true))
            }
            "/theme" -> {
                val target = if (arg.isBlank()) null else PiThemeId.fromQuery(arg)
                if (target != null) applyTheme(target)
                else {
                    val names = PiThemeId.entries.joinToString(" · ") { it.label.lowercase() }
                    appendEntry(TermEntry.SysMsg(uid(), "temas: $names — uso: /theme ámbar"))
                }
            }
            "/backend" -> when (arg.lowercase()) {
                "proot" -> selectBackend(LinuxBackend.PROOT)
                "chroot" -> selectBackend(LinuxBackend.CHROOT)
                else -> appendEntry(TermEntry.SysMsg(uid(), "uso: /backend proot | /backend chroot"))
            }
            "/env" -> {
                val diag = inspectCurrentEnv(_state.value.distro)
                rebuildLaunchPlan(diag = diag)
                val spec = PiPricing.specFor(_state.value.providerConfig.provider, _state.value.activeModel)
                val body = buildString {
                    appendLine("Android: ${diag.androidRelease} (API ${diag.sdkInt})")
                    appendLine("ABI: ${diag.primaryAbi} · página ${diag.pageSizeBytes}B (16KB: ${diag.is16KbReady})")
                    appendLine("Motor: ${PiNativeBridge.engineLabel} · VT100/xterm-256color")
                    appendLine("libproot.so: ${diag.prootBinaryPresent} · libproot_loader.so: ${diag.loaderBinaryPresent}")
                    appendLine("Root: ${if (diag.hasRoot) "✔ ${diag.rootMethod}" else "✖ no detectado"}")
                    appendLine("Rootfs ${_state.value.distro.key}: ${if (diag.rootfsInstalled) "✔ instalado" else "pendiente"}")
                    appendLine("Proveedor LLM: ${_state.value.providerConfig.provider.label} (${_state.value.activeModel} · think=${_state.value.providerConfig.thinkingLevel} · ctx ${PiPricing.formatWindowLabel(spec.contextWindowTokens)})")
                    appendLine("MCP tools: ${_state.value.mcpTools.size} · Ext activas: ${_state.value.extensions.count { it.enabled }} · Skills: ${_state.value.skills.count { it.enabled }}")
                    appendLine("Workspace: ${diag.workspaceDir}")
                }
                appendEntry(TermEntry.ToolBlock(uid(), ToolKind.READ, "◫", "env", "diagnóstico real", "✔ ok", BadgeKind.OK, "0.01s", rawOutput = body.trimEnd(), copyPayload = body.trimEnd(), isOpen = true))
                PiSoundSynth.ok()
            }
            "/git" -> {
                val sub = arg.ifBlank { "status -sb" }
                val useRootfs = _state.value.envDiagnostics?.rootfsInstalled == true
                runShellCommand("git $sub", inRootfs = useRootfs)
            }
            "/clone" -> {
                if (arg.isBlank() || (!arg.startsWith("https://") && !arg.startsWith("git@"))) {
                    appendEntry(TermEntry.SysMsg(uid(), "uso: /clone https://github.com/usuario/repo.git", isError = true))
                } else {
                    val useRootfs = _state.value.envDiagnostics?.rootfsInstalled == true
                    val safeUrl = arg.replace("'", "'\"'\"'")
                    runShellCommand("git clone '$safeUrl'", inRootfs = useRootfs)
                }
            }
            "/sh" -> {
                if (arg.isBlank()) appendEntry(TermEntry.SysMsg(uid(), "uso: /sh <comando>", isError = true))
                else runShellCommand(arg, inRootfs = false)
            }
            "/linux" -> {
                if (arg.isBlank()) appendEntry(TermEntry.SysMsg(uid(), "uso: /linux <comando>", isError = true))
                else runShellCommand(arg, inRootfs = true)
            }
            "/ls" -> {
                val rel = arg.ifBlank { "." }
                runLocalWorkspaceTool(JSONObject().put("tool", "list_files").put("path", rel), "ls", rel)
            }
            "/read" -> {
                if (arg.isBlank()) appendEntry(TermEntry.SysMsg(uid(), "uso: /read <archivo>", isError = true))
                else runLocalWorkspaceTool(JSONObject().put("tool", "read_file").put("path", arg), "read", arg)
            }
            "/compact" -> compactSession()
            "/undo" -> revertLastCheckpoint()
            "/clear" -> clearSession()
            "/cost" -> {
                val st = _state.value
                val spec = PiPricing.specFor(st.providerConfig.provider, st.activeModel)
                appendEntry(
                    TermEntry.CostCard(
                        id = uid(),
                        rows = listOf(
                            CostRow("tokens entrada", "↑ ${st.tokIn}", "$${"%.2f".format(spec.inputPerMillion)}/1M"),
                            CostRow("tokens salida", "↓ ${st.tokOut}", "$${"%.2f".format(spec.outputPerMillion)}/1M"),
                            CostRow("total sesión", "${st.tokIn + st.tokOut}", "$${"%.4f".format(st.costUsd)}", isTotal = true)
                        ),
                        footer = "${st.providerConfig.provider.label} · ${st.activeModel} · ctx ${PiPricing.formatWindowLabel(spec.contextWindowTokens)}"
                    )
                )
            }
            "/diff" -> {
                val lastDiff = _state.value.entries.filterIsInstance<TermEntry.ToolBlock>().lastOrNull { it.diffLines.isNotEmpty() || it.kind == ToolKind.EDIT }
                if (lastDiff != null) toggleToolOpen(lastDiff.id)
                else appendEntry(TermEntry.SysMsg(uid(), "no hay diffs en esta sesión todavía", isError = true))
            }
            else -> appendEntry(TermEntry.SysMsg(uid(), "comando desconocido: $cmd — usa /help", isError = true))
        }
    }

    private suspend fun runLocalWorkspaceTool(reqBase: JSONObject, name: String, detail: String) {
        val diag = _state.value.envDiagnostics ?: return
        val req = reqBase.put("base_dir", diag.workspaceDir)
        val res = withContext(Dispatchers.IO) { PiNativeBridge.executeWorkspaceTool(req) }
        val ok = res.optBoolean("ok", false)
        val out = when {
            !ok -> res.optString("error", "error")
            name == "ls" -> {
                val arr = res.optJSONArray("entries") ?: JSONArray()
                (0 until arr.length()).joinToString("\n") { arr.getString(it) }.ifBlank { "(workspace vacío)" }
            }
            name == "grep" -> {
                val arr = res.optJSONArray("hits") ?: JSONArray()
                (0 until arr.length()).joinToString("\n") { arr.getString(it) }.ifBlank { "(sin coincidencias)" }
            }
            else -> res.optString("content", res.toString())
        }
        appendEntry(TermEntry.ToolBlock(uid(), ToolKind.READ, "◫", name, detail, if (ok) "✔ ok" else "✖ error", if (ok) BadgeKind.OK else BadgeKind.ERR, "0.01s", rawOutput = out, copyPayload = out, isOpen = true))
    }

    private suspend fun runShellCommand(
        command: String,
        inRootfs: Boolean,
        timeoutSeconds: Long = if (inRootfs) 60L else 15L
    ) {
        val diag = _state.value.envDiagnostics ?: return
        if (inRootfs && !diag.rootfsInstalled) {
            appendEntry(TermEntry.SysMsg(uid(), "rootfs no instalado todavía — ve a «entorno» e instala Alpine, Ubuntu o Debian", isError = true))
            return
        }
        val verdict = awaitPermission(command, isRealShell = true)
        if (verdict == PermDecision.DENY) {
            appendEntry(TermEntry.SysMsg(uid(), "comando cancelado por el usuario"))
            return
        }
        val toolId = uid()
        appendEntry(TermEntry.ToolBlock(toolId, ToolKind.BASH, "$", if (inRootfs) "linux" else "sh", command, "running", BadgeKind.RUN, rawOutput = "ejecutando…", isOpen = true))
        val res = if (inRootfs && _state.value.launchPlan != null) {
            AndroidLinuxEnv.executeInRootfs(
                plan = _state.value.launchPlan!!,
                command = "cd '${diag.workspaceDir.replace("'", "'\"'\"'")}' 2>/dev/null || true; $command",
                timeoutSeconds = timeoutSeconds
            )
        } else {
            AndroidLinuxEnv.executeShell(command, diag.workspaceDir)
        }
        updateToolBlock(toolId, res.exitCode == 0, if (res.exitCode == 0) "✔ ok" else "✖ ${res.exitCode}", res.output, if (command.contains("diff") && res.exitCode == 0) res.output else "", res.durationMs)
        if (res.exitCode == 0) PiSoundSynth.chime() else PiSoundSynth.err()
    }

    private suspend fun handleRealAgentTurn(userText: String, attachments: List<PiAttachment>) {
        if (_state.value.contextPercent >= 85 && conversationHistory.size > 4 && !_state.value.compacted) {
            compactSessionInternal(auto = true)
        }
        var cfg = _state.value.providerConfig
        var url = cfg.baseUrl.trim().ifBlank { cfg.provider.defaultBaseUrl }
        var apiKey = withContext(Dispatchers.IO) { runCatching { keyStore.loadApiKey(cfg.provider.key) }.getOrDefault("") }
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            appendEntry(TermEntry.SysMsg(uid(), "URL base inválida: debe iniciar con http:// o https://", isError = true))
            PiSoundSynth.err()
            return
        }
        val diag = _state.value.envDiagnostics ?: withContext(Dispatchers.IO) { inspectCurrentEnv(_state.value.distro) }

        val thinkId = uid()
        val needsBansosDaemon = isBansosExtensionEnabled() && (
            (cfg.provider.requiresKey && apiKey.isBlank()) ||
                url.startsWith(PiBansosExtension.LOCAL_DAEMON_BASE)
            )
        if (needsBansosDaemon) {
            appendEntry(TermEntry.ThinkLine(id = thinkId, label = "conectando con extensión pi-bansos…", done = false))
            var probe = PiBansosExtension.probeLocalDaemonSnapshot()
            if (!probe.alive) {
                val plan = _state.value.launchPlan
                if (diag.rootfsInstalled && plan != null) {
                    updateThink(thinkId, "iniciando daemon pi-bansos (:17070)…", false)
                    val started = PiBansosExtension.startManagedDaemon(plan)
                    if (started) {
                        probe = PiBansosExtension.probeLocalDaemonSnapshot()
                    }
                }
            }
            if (!probe.alive) {
                updateThink(thinkId, "daemon pi-bansos no respondió", true)
                _state.update { it.copy(bansosDaemonAlive = false) }
                val logs = PiBansosExtension.recentDaemonLogs().takeLast(1200)
                appendEntry(
                    TermEntry.ExtensionUiCard(
                        id = uid(),
                        extensionId = PiBansosExtension.EXTENSION_ID,
                        extensionName = PiBansosExtension.EXTENSION_NAME,
                        title = "No se pudo conectar con pi-bansos",
                        subtitle = PiBansosExtension.LOCAL_DAEMON_BASE,
                        badge = "daemon off",
                        accent = "amber",
                        body = "No se solicitó API key porque tienes pi-bansos activo, pero el daemon local (:17070) no respondió.\n$logs",
                        rows = emptyList(),
                        actions = listOf(
                            com.example.engine.PiExtWidgetAction("iniciar daemon", "/bansos start", "green"),
                            com.example.engine.PiExtWidgetAction("ver logs", "/bansos logs", "pri"),
                            com.example.engine.PiExtWidgetAction("doctor", "/bansos doctor", "violet")
                        )
                    )
                )
                PiSoundSynth.err()
                showToast("daemon pi-bansos no respondió (:17070)", "⚠", isWarning = true)
                return
            }
            val models = probe.models.distinct().ifEmpty { listOf("auto") }
            val pickedModel = if (cfg.model in models) cfg.model else models.first()
            val endpoint = "${PiBansosExtension.LOCAL_DAEMON_BASE}/v1/chat/completions"
            cfg = cfg.copy(
                provider = PiProvider.CUSTOM,
                model = pickedModel,
                baseUrl = endpoint
            )
            apiKey = ""
            keyStore.saveProviderConfig(cfg)
            _state.update {
                it.copy(
                    providerConfig = cfg,
                    providerKeyReady = true,
                    extProviderModels = models,
                    modelIndex = models.indexOf(pickedModel).coerceAtLeast(0),
                    bansosDaemonAlive = true
                )
            }
        } else if (cfg.provider.requiresKey && apiKey.isBlank()) {
            appendEntry(TermEntry.SysMsg(uid(), "Falta la API key de ${cfg.provider.label}. Configúrala con /provider (botón API) o elige Ollama local.", isError = true))
            PiSoundSynth.err()
            showToast("configura tu API key en «API»", "⚠", isWarning = true)
            return
        } else {
            appendEntry(TermEntry.ThinkLine(id = thinkId, label = "conectando (SSE) con ${cfg.provider.label}…", done = false))
        }

        synchronized(conversationHistory) {
            conversationHistory.add(AgentConversationMessage("user", userText))
        }
        persistCurrentSessionAsync()
        PiBackgroundService.updateStatus(getApplication(), "Agente Pi (${_state.value.activeModel})…")

        updateThink(thinkId, "conectando (SSE) con ${cfg.model}…", false)
        val toolIdByCallId = mutableMapOf<String, String>()
        val streamEntryId = mutableMapOf<String, String>()
        var todoCardId: String? = null
        val liveThinking = StringBuilder()
        var lastThinkUiMs = 0L

        val activeExts = _state.value.extensions.filter { it.enabled }
        val startHooks = activeExts.flatMap { it.hooks }.filter { it.event == "before_agent_start" }
        if (startHooks.isNotEmpty()) {
            val payload = JSONObject().put("event", "before_agent_start").put("prompt", userText).put("workspace", diag.workspaceDir)
            startHooks.forEach { h ->
                extensionStore.executeTarget(h.executor, h.target, payload, diag, _state.value.launchPlan)
            }
        }

        val activeProject = _state.value.activeProject
            ?: withContext(Dispatchers.IO) { projectStore.getActiveProject() }
        val activeMode = _state.value.activeExtMode
        val effectiveCfg = if (activeMode != null && activeMode.preferredModel.isNotBlank()) {
            cfg.copy(model = activeMode.preferredModel)
        } else cfg
        val historySnapshot = synchronized(conversationHistory) { conversationHistory.toList() }
        val reply = agentClient.runAgentTurn(
            config = effectiveCfg,
            apiKey = apiKey,
            history = historySnapshot,
            attachments = attachments,
            activeSkills = _state.value.skills.filter { it.enabled },
            activeExtensions = activeExts,
            extensionStore = extensionStore,
            mcpTools = _state.value.mcpTools,
            mcpServers = _state.value.mcpServers.filter { it.enabled },
            mcpClient = mcpClient,
            diag = diag,
            backend = _state.value.backend,
            distro = _state.value.distro,
            launchPlan = _state.value.launchPlan,
            checkpointStore = checkpointStore,
            projectName = activeProject.name,
            projectRules = activeProject.chatRules,
            activeMode = activeMode,
            readOnlyMode = activeMode?.permissionPolicy == "readonly",
            onEvent = { ev ->
                when (ev) {
                    is AgentLoopEvent.Status -> updateThink(thinkId, ev.label, false)
                    is AgentLoopEvent.ThinkingDelta -> {
                        if (ev.text.isNotEmpty()) {
                            liveThinking.append(ev.text)
                            if (liveThinking.length > 240) {
                                liveThinking.delete(0, liveThinking.length - 240)
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastThinkUiMs >= 100L) {
                                lastThinkUiMs = now
                                val snippet = liveThinking.toString().replace('\n', ' ').trim().takeLast(90)
                                if (snippet.isNotEmpty()) updateThink(thinkId, "pensando: $snippet", false)
                            }
                        }
                    }
                    is AgentLoopEvent.ToolStarted -> {
                        val entryId = uid()
                        toolIdByCallId[ev.callId] = entryId
                        appendEntry(TermEntry.ToolBlock(entryId, ev.kind, if (ev.kind == ToolKind.BASH) "$" else if (ev.kind == ToolKind.EDIT) "✎" else "◫", ev.name, ev.detail, "running", BadgeKind.RUN, rawOutput = "ejecutando…", isOpen = false))
                    }
                    is AgentLoopEvent.ToolFinished -> {
                        toolIdByCallId[ev.callId]?.let { entryId ->
                            updateToolBlock(entryId, ev.ok, ev.summaryBadge, ev.output, ev.diffText, ev.durationMs)
                        }
                        if (ev.name == "write_file" || ev.name == "edit_file" || ev.name == "multi_edit" || ev.name == "delete_file" || ev.name == "move_file") {
                            _state.update { it.copy(checkpointCount = checkpointStore.count()) }
                        }
                    }
                    is AgentLoopEvent.TodoUpdated -> {
                        val existingId = todoCardId
                        if (existingId == null) {
                            val newId = uid()
                            todoCardId = newId
                            appendEntry(TermEntry.TodoCard(id = newId, items = ev.items))
                        } else {
                            _state.update { st ->
                                st.copy(entries = st.entries.map {
                                    if (it is TermEntry.TodoCard && it.id == existingId) it.copy(items = ev.items) else it
                                })
                            }
                        }
                    }
                    is AgentLoopEvent.ExtensionUiOpsEvent -> {
                        applyExtensionUiOps(ev.extensionId, ev.extensionName, ev.ops)
                    }
                    is AgentLoopEvent.AssistantStreamStart -> {
                        val entryId = uid()
                        streamEntryId[ev.streamId] = entryId
                        appendEntry(TermEntry.AgentMsg(id = entryId, markdown = "", isStreaming = true))
                    }
                    is AgentLoopEvent.AssistantStreamUpdate -> {
                        val entryId = streamEntryId[ev.streamId] ?: return@runAgentTurn
                        _state.update { st ->
                            st.copy(entries = st.entries.map {
                                if (it is TermEntry.AgentMsg && it.id == entryId) it.copy(markdown = ev.markdown, isStreaming = true) else it
                            })
                        }
                    }
                    is AgentLoopEvent.AssistantStreamEnd -> {
                        val entryId = streamEntryId[ev.streamId] ?: return@runAgentTurn
                        _state.update { st ->
                            st.copy(entries = st.entries.map {
                                if (it is TermEntry.AgentMsg && it.id == entryId) it.copy(markdown = ev.markdown, isStreaming = false, meta = cfg.model) else it
                            })
                        }
                    }
                    is AgentLoopEvent.Usage -> {
                        val addCost = if (cfg.baseUrl.startsWith(PiBansosExtension.LOCAL_DAEMON_BASE)) 0.0
                            else PiPricing.calculateCostUsd(cfg.provider, cfg.model, ev.inputTokens, ev.outputTokens)
                        _state.update { it.copy(tokIn = it.tokIn + ev.inputTokens, tokOut = it.tokOut + ev.outputTokens, costUsd = it.costUsd + addCost) }
                    }
                    is AgentLoopEvent.Error -> {
                        updateThink(thinkId, "error en agente", true)
                        appendEntry(TermEntry.SysMsg(uid(), ev.message, isError = true))
                        PiSoundSynth.err()
                    }
                }
            },
            requestPermission = { cmd, isRealShell ->
                when (activeMode?.permissionPolicy) {
                    "readonly" -> PermDecision.DENY
                    "allow" -> if (!isRealShell) PermDecision.ALLOW else awaitPermission(cmd, isRealShell = true)
                    "ask" -> awaitPermission(cmd, isRealShell = isRealShell)
                    else -> if (_state.value.mode == PiMode.BUILD && !isRealShell) PermDecision.ALLOW else awaitPermission(cmd, isRealShell = isRealShell)
                }
            },
            requestQuestion = { q, opts -> awaitQuestion(q, opts) }
        )

        updateThink(thinkId, "${cfg.provider.label} · ${cfg.model}", true)
        if (reply != null) {
            synchronized(conversationHistory) {
                conversationHistory.add(reply)
            }
            _state.update { it.copy(exchanges = it.exchanges + 1) }
            persistCurrentSessionAsync()
            PiSoundSynth.ok()
        }
    }

    private fun updateThink(id: String, label: String, done: Boolean) {
        _state.update { st ->
            st.copy(entries = st.entries.map {
                if (it is TermEntry.ThinkLine && it.id == id) it.copy(label = label, done = done) else it
            })
        }
    }

    private fun updateToolBlock(id: String, ok: Boolean, badge: String, output: String, diffText: String, durationMs: Long) {
        val diffLines = if (diffText.isNotBlank()) {
            diffText.lines().map { line ->
                when {
                    line.startsWith("@@") -> DiffLine(DiffLineKind.HUNK, "@@", line)
                    line.startsWith("+") -> DiffLine(DiffLineKind.ADD, "+", line.removePrefix("+").trimStart())
                    line.startsWith("-") -> DiffLine(DiffLineKind.DEL, "−", line.removePrefix("-").trimStart())
                    else -> DiffLine(DiffLineKind.CTX, " ", line)
                }
            }
        } else emptyList()

        _state.update { st ->
            st.copy(entries = st.entries.map { entry ->
                if (entry is TermEntry.ToolBlock && entry.id == id) {
                    entry.copy(
                        badgeText = badge,
                        badgeKind = if (diffLines.isNotEmpty() && ok) BadgeKind.DIFF else if (ok) BadgeKind.OK else BadgeKind.ERR,
                        duration = "${"%.2f".format(durationMs / 1000.0)}s",
                        diffLines = diffLines,
                        rawOutput = output,
                        copyPayload = output,
                        isOpen = !ok || diffLines.isNotEmpty() || entry.isOpen
                    )
                } else entry
            })
        }
    }

    private suspend fun awaitPermission(command: String, isRealShell: Boolean = false): PermDecision {
        if (command in _state.value.alwaysAllowedCommands) {
            appendEntry(TermEntry.PermissionPrompt(uid(), command, PermDecision.ALWAYS, isRealShell))
            return PermDecision.ALWAYS
        }
        val id = uid()
        val deferred = CompletableDeferred<PermDecision>()
        pendingPermId = id
        pendingPermDeferred = deferred
        appendEntry(TermEntry.PermissionPrompt(id, command, PermDecision.PENDING, isRealShell))
        return deferred.await()
    }

    private suspend fun awaitQuestion(question: String, options: List<String>): String {
        val id = uid()
        val deferred = CompletableDeferred<String>()
        pendingQuestionId = id
        pendingQuestionDeferred = deferred
        appendEntry(TermEntry.QuestionPrompt(id = id, question = question, options = options, answer = null))
        return deferred.await()
    }

    private fun appendEntry(entry: TermEntry) {
        _state.update { it.copy(entries = it.entries + entry) }
    }

    fun buildPaletteActions(): List<PaletteAction> {
        val themes = PiThemeId.entries.map { id ->
            PaletteAction("theme_${id.key}", "◉", "Tema: ${id.label}", "tema") { applyTheme(id) }
        }
        return listOf(
            PaletteAction("open_provider", "⚙", "Configurar proveedor / API key", "byok") { setProviderDialogOpen(true) },
            PaletteAction(
                "open_ollama",
                "⚡",
                "IA local: motor CPU ligero (~35 MB) / Ollama",
                "/ollama"
            ) { setOllamaDialogOpen(true) },
            PaletteAction("open_sessions", "◫", "Sesiones & importar carpeta", "multi") { setSessionsDialogOpen(true) },
            PaletteAction("open_projects", "⌂", "Proyectos del workspace", _state.value.activeProjectName) { setProjectsDialogOpen(true) },
            PaletteAction("open_mcp", "⚡", "Servidores MCP", "/mcp") { setMcpDialogOpen(true, initialTab = 0) },
            PaletteAction("open_mode", "◈", "Selector de agente / modo", _state.value.activeModeLabel) { setModePickerOpen(true) },
            PaletteAction("open_ext", "⚡", "Extensiones Pi", "/extensions") { setMcpDialogOpen(true, initialTab = 1) },
            PaletteAction(
                "install_bansos",
                "⚡",
                "Instalar / abrir pi-bansos",
                if (_state.value.envDiagnostics?.rootfsInstalled == true) "/bansos" else "requiere Linux"
            ) { installPiBansosExtension() },
            PaletteAction("bansos_relay", "⇄", "Relay de pi-bansos", "/bansos-relay") { setBansosRelayDialogOpen(true) },
            PaletteAction("reload_ext", "↻", "Recargar extensiones & skills", "/reload") { reloadExtensionsAndContext() },
            PaletteAction("cmd_tree", "⑂", "Árbol de sesión & fork", "/tree") { submit("/tree") },
            PaletteAction("cmd_thinking", "◉", "Ciclar razonamiento (/thinking)", _state.value.providerConfig.thinkingLevel) {
                val lvls = listOf("off", "low", "medium", "high")
                val next = lvls[(lvls.indexOf(_state.value.providerConfig.thinkingLevel) + 1) % lvls.size]
                submit("/thinking $next")
            },
            PaletteAction("open_pty", ">_", "Abrir Terminal VT100/xterm", "pty") { selectTab(PiTab.PTY) },
            PaletteAction("open_env", "◫", "Entorno Linux (proot/chroot/.zst)", "rootfs") { selectTab(PiTab.ENTORNO) }
        ) + themes + listOf(
            PaletteAction("export_json", "↓", "Exportar tema (JSON)", "compartir") { exportThemeJson() },
            PaletteAction("copy_css", "⧉", "Copiar variables CSS", "portapapeles") { copyCssVars() },
            PaletteAction("copy_ansi", "▦", "Copiar paleta ANSI-16", "portapapeles") { copyAnsi16() },
            PaletteAction("open_console", "⚙", "Abrir Consola de Diseño", "crt/fx") { setConsoleSheetOpen(true) },
            PaletteAction("random", "⚄", "Aleatorizar diseño", "diseño") { randomizeDesign() },
            PaletteAction("reset", "↺", "Restablecer diseño", "diseño") { resetDesign() },
            PaletteAction("clear", "✦", "Limpiar sesión", "⌃L") { clearSession() },
            PaletteAction("compact", "⧉", "Compactar contexto (Rust)", "/compact") { compactSession() },
            PaletteAction("mode", "●", "Alternar modo plan / build", "modo") { toggleMode() },
            PaletteAction("sound", "♪", if (_state.value.fx.sound) "Silenciar todo" else "Activar sonido", "audio") { toggleSound() },
            PaletteAction("help", "ℹ", "Ayuda de comandos", "/help") { submit("/help") },
            PaletteAction("interrupt", "⏹", "Interrumpir ejecución", "esc") { interrupt() }
        )
    }

    private fun buildInitialEntries(
        diag: LinuxEnvDiagnostics,
        providerConfig: PiProviderConfig,
        keyReady: Boolean,
        loaded: PiSessionStore.LoadedSession?
    ): List<TermEntry> {
        val list = mutableListOf<TermEntry>(
            TermEntry.Banner(
                model = providerConfig.model,
                engineStatus = if (diag.rustSoLoaded) "Rust JNI + VT100 (16KB)" else "Kotlin Mirror"
            ),
            TermEntry.SysMsg(
                id = "boot_status",
                text = "nativo: libpi_engine.so=${diag.rustSoLoaded} · libproot.so=${diag.prootBinaryPresent} · rootfs=${diag.rootfsInstalled} · SSE + VT100 + MCP + zstd listos"
            ),
            TermEntry.SysMsg(
                id = "boot_provider",
                text = if (keyReady) {
                    "agente listo: ${providerConfig.provider.label} (${providerConfig.model}). Usa /mcp, /sessions, /git o /pty."
                } else {
                    "configura tu API key con /provider (o Ollama local) para usar el agente con SSE y tool calling. /pty, /sh, /ls, /read, /sessions y /env ya funcionan."
                }
            )
        )
        if (loaded != null && loaded.entries.isNotEmpty()) {
            list.addAll(loaded.entries.takeLast(60))
        } else if (loaded != null && loaded.messages.isNotEmpty()) {
            loaded.messages.takeLast(12).forEachIndexed { idx, msg ->
                if (msg.role == "user") list.add(TermEntry.UserMsg("hist_u_$idx", msg.content, "guard."))
                else list.add(TermEntry.AgentMsg("hist_a_$idx", msg.content))
            }
        }
        return list
    }
}
