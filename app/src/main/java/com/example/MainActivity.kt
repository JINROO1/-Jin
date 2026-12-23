package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.engine.PI_MODELS
import com.example.engine.PiBansosExtension
import com.example.engine.PiProvider
import com.example.engine.PiTab
import com.example.ui.PiViewModel
import com.example.ui.components.AmbientAuroraAndParticles
import com.example.ui.components.BansosRelayDialog
import com.example.ui.components.CommandPaletteOverlay
import com.example.ui.components.DesignConsolePanel
import com.example.ui.components.ExtensionPanelDialog
import com.example.ui.components.McpAndSkillsDialog
import com.example.ui.components.ModePickerDialog
import com.example.ui.components.ModelPickerDialog
import com.example.ui.components.OllamaManagerDialog
import com.example.ui.components.ProjectsDialog
import com.example.ui.components.ProviderSettingsDialog
import com.example.ui.components.SessionsDialog
import com.example.ui.components.ToastHostOverlay
import com.example.ui.screens.ComponentsScreen
import com.example.ui.screens.LinuxEnvScreen
import com.example.ui.screens.ShellScreen
import com.example.ui.screens.ShortcutsScreen
import com.example.ui.screens.TerminalScreen
import com.example.ui.screens.TokensScreen
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiPhosphorTheme
import com.example.ui.theme.PiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContent {
            val vm: PiViewModel = viewModel()
            val state by vm.state.collectAsStateWithLifecycle()

            PiPhosphorTheme(themeId = state.themeId, fx = state.fx) {
                PiTerminalAppShell(vm = vm, state = state)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PiTerminalAppShell(
    vm: PiViewModel,
    state: com.example.engine.PiUiState
) {
    val palette = PiTheme.palette
    val ptyState by vm.ptyState.collectAsStateWithLifecycle()
    val ptyTabs by vm.ptyTabs.collectAsStateWithLifecycle()
    val activePtyTabId by vm.activePtyTabId.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) vm.addAttachmentFromImage(uri) }

    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) vm.addAttachmentFromDocument(uri) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) vm.importWorkspaceFolder(uri) }

    val exportFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) vm.exportWorkspaceFolder(uri) }

    val extPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) vm.importExtensionFromUri(uri) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* opcional: la app funciona igual en primer plano si se deniega */ }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    BackHandler(enabled = state.paletteOpen || state.consoleSheetOpen || state.providerDialogOpen || state.sessionsDialogOpen || state.mcpDialogOpen || state.ollamaDialogOpen || state.activeTab != PiTab.TERMINAL) {
        when {
            state.ollamaDialogOpen -> vm.setOllamaDialogOpen(false)
            state.mcpDialogOpen -> vm.setMcpDialogOpen(false)
            state.sessionsDialogOpen -> vm.setSessionsDialogOpen(false)
            state.providerDialogOpen -> vm.setProviderDialogOpen(false)
            state.paletteOpen -> vm.setPaletteOpen(false)
            state.consoleSheetOpen -> vm.setConsoleSheetOpen(false)
            else -> vm.selectTab(PiTab.TERMINAL)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg0)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val mod = ev.isCtrlPressed || ev.isMetaPressed
                when {
                    mod && ev.key == Key.K -> {
                        vm.setPaletteOpen(!state.paletteOpen); true
                    }
                    mod && ev.key == Key.L -> {
                        vm.clearSession(); true
                    }
                    ev.key == Key.Escape -> {
                        when {
                            state.paletteOpen -> { vm.setPaletteOpen(false); true }
                            state.consoleSheetOpen -> { vm.setConsoleSheetOpen(false); true }
                            state.busy -> { vm.interrupt(); true }
                            else -> false
                        }
                    }
                    vm.hasPendingPermission() && ev.key == Key.Y -> {
                        vm.resolvePendingPermissionFromKey(allow = true)
                    }
                    vm.hasPendingPermission() && ev.key == Key.N -> {
                        vm.resolvePendingPermissionFromKey(allow = false)
                    }
                    else -> false
                }
            }
    ) {
        // Fondo vivo con auroras + partículas de fósforo
        AmbientAuroraAndParticles(modifier = Modifier.fillMaxSize())

        // Contenido principal respetando edge-to-edge (barras, cutouts) y teclado sin double-padding
        val density = LocalDensity.current
        val imeVisible = WindowInsets.ime.getBottom(density) > 0
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
                .windowInsetsPadding(
                    WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)
                )
        ) {
            // Navegación superior fiel al HTML (compacta cuando el teclado está abierto)
            TopGlassNav(
                soundOn = state.fx.sound,
                apiReady = state.providerKeyReady,
                compact = imeVisible,
                onLogoClick = { vm.selectTab(PiTab.TERMINAL) },
                onOpenApi = { vm.setProviderDialogOpen(true) },
                onToggleSound = vm::toggleSound,
                onExport = vm::exportThemeJson
            )

            // Barra de pestañas
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.bg0.copy(alpha = 0.72f))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PiTab.entries.forEach { tab ->
                    val active = state.activeTab == tab
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { vm.selectTab(tab) }
                            .testTag("nav_tab_${tab.key}")
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = tab.label,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) palette.pri else palette.dim,
                            maxLines = 1,
                            softWrap = false
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .height(2.dp)
                                .width(if (active) 28.dp else 0.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(palette.pri)
                        )
                    }
                }
            }
            HorizontalDivider(color = palette.pri.copy(alpha = 0.14f))

            // Cuerpo adaptable (móvil vs tablet/Expanded)
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val isWide = maxWidth >= 860.dp

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = if (isWide) 16.dp else 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        when (state.activeTab) {
                            PiTab.TERMINAL -> TerminalScreen(
                                state = state,
                                onPromptChange = vm::setPromptText,
                                onSubmit = vm::submit,
                                onInterrupt = vm::interrupt,
                                onClear = vm::clearSession,
                                onToggleTool = vm::toggleToolOpen,
                                onPermissionDecision = vm::resolvePermission,
                                onCopy = vm::copyToClipboard,
                                onToggleMode = vm::toggleMode,
                                onOpenModePicker = { vm.setModePickerOpen(true) },
                                onCycleModel = vm::cycleModel,
                                onOpenModelPicker = { vm.setModelPickerOpen(true) },
                                onCycleThinking = vm::cycleThinking,
                                onOpenProvider = { vm.setProviderDialogOpen(true) },
                                onOpenPalette = { vm.setPaletteOpen(true) },
                                onOpenConsole = { vm.setConsoleSheetOpen(true) },
                                onOpenSessions = { vm.setSessionsDialogOpen(true) },
                                onOpenProjects = { vm.setProjectsDialogOpen(true) },
                                onOpenMcp = { vm.setMcpDialogOpen(true) },
                                onPickImage = {
                                    imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                },
                                onPickDocument = {
                                    docPicker.launch(arrayOf("text/*", "application/json", "application/xml", "application/octet-stream"))
                                },
                                onRemoveAttachment = vm::removeAttachment,
                                onHistoryUp = vm::historyUp,
                                onHistoryDown = vm::historyDown,
                                onForkFromEntry = vm::forkSessionFromEntry,
                                onRegenerateLast = vm::regenerateLastTurn,
                                onRevertLastEdit = vm::revertLastCheckpoint,
                                onEditUserMessage = vm::editUserMessage,
                                onAnswerQuestion = vm::answerQuestion,
                                onExtensionAction = vm::submit,
                                onExtensionToolbarClick = vm::onExtensionToolbarButtonClick,
                                onDismissExtensionWidget = vm::dismissExtensionWidget,
                                onToggleShowAllEntries = vm::toggleShowAllChatEntries,
                                showConsoleButton = !isWide
                            )
                            PiTab.PTY -> ShellScreen(
                                ptyState = ptyState,
                                terminalBuffer = vm.terminalBuffer,
                                diag = state.envDiagnostics,
                                onStart = vm::startPty,
                                onStop = vm::stopPty,
                                onSendLine = vm::sendPtyLine,
                                onSendRaw = vm::sendPtyRaw,
                                onSendArrow = vm::sendPtyArrow,
                                onResize = vm::resizePty,
                                onClear = vm::clearPtyOutput,
                                onCopy = vm::copyToClipboard,
                                ptyTabs = ptyTabs,
                                activeTabId = activePtyTabId,
                                onSelectTab = vm::switchPtyTab,
                                onNewTab = vm::createPtyTab,
                                onCloseTab = vm::closePtyTab
                            )
                            PiTab.ENTORNO -> LinuxEnvScreen(
                                state = state,
                                onSelectBackend = vm::selectBackend,
                                onSelectDistro = vm::selectDistro,
                                onToggleBind = vm::toggleBind,
                                onToggleLink2Symlink = vm::toggleLink2Symlink,
                                onToggleKillOnExit = vm::toggleKillOnExit,
                                onRefresh = vm::refreshDiagnostics,
                                onTestInTerminal = vm::testLaunchPlanInTerminal,
                                onInstallDistro = vm::installDistroRootfs,
                                onInstallFromUri = vm::installRootfsFromUri,
                                onDeleteRootfs = vm::deleteInstalledRootfs,
                                onBootstrapPackages = vm::bootstrapRootfsPackages,
                                onSelfCheckProot = vm::runProotSelfCheck,
                                onOpenOllamaManager = { vm.setOllamaDialogOpen(true) },
                                onInstallOllama = vm::installOllama,
                                onCancelOllamaInstall = vm::cancelOllamaInstall,
                                onInstallLocalCpu = vm::installLocalCpuEngine,
                                onCancelLocalCpuInstall = vm::cancelLocalCpuInstall,
                                onCopy = vm::copyToClipboard
                            )
                            PiTab.TOKENS -> TokensScreen(onCopyHex = vm::copyToClipboard)
                            PiTab.COMPONENTES -> ComponentsScreen(
                                state = state,
                                onToggleMode = vm::toggleMode,
                                onToggleTask = vm::toggleDemoTask,
                                onToast = { msg, ic -> vm.showToast(msg, ic) },
                                onCopy = vm::copyToClipboard
                            )
                            PiTab.ATAJOS -> ShortcutsScreen()
                        }
                    }

                    if (isWide) {
                        DesignConsolePanel(
                            themeId = state.themeId,
                            fx = state.fx,
                            onSelectTheme = vm::applyTheme,
                            onUpdateFx = vm::updateFx,
                            onToggleSound = vm::toggleSound,
                            onReset = vm::resetDesign,
                            onRandomize = vm::randomizeDesign,
                            onExportJson = vm::exportThemeJson,
                            onCopyCss = vm::copyCssVars,
                            modifier = Modifier.width(320.dp).fillMaxHeight()
                        )
                    }
                }
            }
        }

        // BottomSheet de Consola de Diseño en pantallas compactas
        if (state.consoleSheetOpen) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { vm.setConsoleSheetOpen(false) },
                sheetState = sheetState,
                containerColor = palette.surface,
                contentColor = palette.text
            ) {
                DesignConsolePanel(
                    themeId = state.themeId,
                    fx = state.fx,
                    onSelectTheme = vm::applyTheme,
                    onUpdateFx = vm::updateFx,
                    onToggleSound = vm::toggleSound,
                    onReset = vm::resetDesign,
                    onRandomize = vm::randomizeDesign,
                    onExportJson = vm::exportThemeJson,
                    onCopyCss = vm::copyCssVars,
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)
                        )
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        // Diálogo seguro de configuración del proveedor LLM (BYOK + Android Keystore)
        if (state.providerDialogOpen) {
            ProviderSettingsDialog(
                initialConfig = state.providerConfig,
                hasStoredKeyFor = vm::hasStoredKeyFor,
                ollamaInstalled = state.ollamaInstalled || state.localCpuInstalled,
                ollamaServerAlive = state.ollamaServerAlive || state.localCpuServerAlive,
                ollamaLocalCount = state.ollamaLocalModels.size + state.localCpuGgufModels.size,
                onOpenOllamaManager = { hintUrl ->
                    vm.setProviderDialogOpen(false)
                    vm.setOllamaDialogOpen(true, initialHostUrl = hintUrl)
                },
                onSave = vm::saveProviderConfig,
                onTestConnection = vm::testProviderConnection,
                onDismiss = { vm.setProviderDialogOpen(false) }
            )
        }

        // Diálogo multi-sesión + importación de carpeta SAF + reglas de permisos
        if (state.sessionsDialogOpen) {
            val projectNames = state.workspaceProjects.associate { it.id to it.name }
            SessionsDialog(
                activeSessionId = state.activeSessionId,
                sessions = state.savedSessions,
                alwaysAllowedCount = state.alwaysAllowedCommands.size,
                checkpointCount = state.checkpointCount,
                activeProjectId = state.activeProjectId,
                activeProjectName = state.activeProjectName,
                projectNamesById = projectNames,
                onNewSession = vm::createNewSession,
                onSelectSession = vm::switchSession,
                onRenameSession = vm::renameSession,
                onExportSession = vm::exportSessionMarkdown,
                onDeleteSession = vm::deleteSession,
                onClearAlwaysAllowed = vm::clearAlwaysAllowed,
                onUndoEdit = vm::revertLastCheckpoint,
                onImportFolder = { folderPicker.launch(null) },
                onExportFolder = { exportFolderPicker.launch(null) },
                onDismiss = { vm.setSessionsDialogOpen(false) }
            )
        }

        // Diálogo de servidores MCP, Extensiones Pi y Skills locales
        if (state.mcpDialogOpen) {
            McpAndSkillsDialog(
                initialTab = state.mcpDialogInitialTab,
                servers = state.mcpServers,
                discoveredTools = state.mcpTools,
                extensions = state.extensions,
                skills = state.skills,
                rootfsInstalled = state.envDiagnostics?.rootfsInstalled == true,
                distroLabel = state.distro.label,
                bansosInstallBusy = state.bansosInstallBusy,
                bansosInstallStatus = state.bansosInstallStatus,
                onOpenLinuxEnv = {
                    vm.setMcpDialogOpen(false)
                    vm.selectTab(PiTab.ENTORNO)
                },
                onAddServer = vm::addMcpServer,
                onToggleServer = vm::toggleMcpServer,
                onDeleteServer = vm::deleteMcpServer,
                onRefreshMcpTools = { vm.refreshMcpTools(silent = false) },
                onImportExtension = {
                    extPicker.launch(arrayOf("application/json", "text/*", "application/javascript", "application/octet-stream"))
                },
                onAddQuickExtension = vm::addQuickExtension,
                onInstallPiBansos = vm::installPiBansosExtension,
                onInstallSampleExtension = vm::installSampleExtension,
                onInstallAgentTeamTemplate = vm::installAgentTeamTemplate,
                onToggleExtension = vm::toggleExtension,
                onDeleteExtension = vm::deleteExtension,
                onReloadExtensions = vm::reloadExtensionsAndContext,
                onAddSkill = vm::addSkill,
                onToggleSkill = vm::toggleSkill,
                onDeleteSkill = vm::deleteSkill,
                onDismiss = { vm.setMcpDialogOpen(false) }
            )
        }

        // Gestor de proyectos del Workspace
        if (state.projectsDialogOpen) {
            val sessionsByProject = state.savedSessions.groupingBy { it.projectId }.eachCount()
            ProjectsDialog(
                activeProjectId = state.activeProjectId,
                projects = state.workspaceProjects,
                sessionsByProject = sessionsByProject,
                onSelectProject = vm::selectWorkspaceProject,
                onCreateProject = vm::createWorkspaceProject,
                onUpdateProject = vm::updateWorkspaceProject,
                onDeleteProject = vm::deleteWorkspaceProject,
                onImportFolder = {
                    vm.setProjectsDialogOpen(false)
                    folderPicker.launch(null)
                },
                onDismiss = { vm.setProjectsDialogOpen(false) }
            )
        }

        // Selector cómodo de modelos (con soporte pi-bansos y Ollama local)
        if (state.modelPickerOpen) {
            val isOllamaActive = state.providerConfig.provider == PiProvider.OLLAMA
            val bansosEnabled = !isOllamaActive && state.extensions.any {
                it.id == PiBansosExtension.EXTENSION_ID && it.enabled
            }
            val modelsToShow = when {
                isOllamaActive -> {
                    val local = state.ollamaLocalModels.map { it.name } + state.localCpuGgufModels.map { it.filename }
                    (local + listOf(state.activeModel)).filter { it.isNotBlank() }.distinct()
                }
                bansosEnabled -> state.extProviderModels
                else -> (listOf(state.providerConfig.provider.defaultModel) + PI_MODELS).distinct()
            }
            ModelPickerDialog(
                activeModel = state.activeModel,
                models = modelsToShow,
                bansosEnabled = bansosEnabled,
                bansosDaemonAlive = state.bansosDaemonAlive,
                bansosBusy = state.bansosPickerBusy,
                isOllamaActive = isOllamaActive,
                ollamaInstalled = state.ollamaInstalled || state.localCpuInstalled,
                ollamaServerAlive = state.ollamaServerAlive || state.localCpuServerAlive,
                providerLabel = state.providerConfig.provider.label,
                onSelectModel = vm::selectModelFromPicker,
                onRefreshModels = vm::refreshBansosModelsForPicker,
                onStartDaemon = vm::startBansosDaemonForPicker,
                onOpenLogs = {
                    vm.setModelPickerOpen(false)
                    vm.submit("/bansos logs")
                },
                onOpenOllamaManager = {
                    vm.setModelPickerOpen(false)
                    vm.setOllamaDialogOpen(true)
                },
                onDismiss = { vm.setModelPickerOpen(false) }
            )
        }

        // Gestor completo de IA local (motor CPU ligero ~35 MB + Ollama sin CUDA)
        if (state.ollamaDialogOpen) {
            OllamaManagerDialog(
                state = state,
                onInstallOllama = vm::installOllama,
                onCancelInstallOllama = vm::cancelOllamaInstall,
                onStartServer = vm::startOllamaServer,
                onStopServer = vm::stopOllamaServer,
                onRefresh = { vm.refreshOllamaStatus(silent = false) },
                onUpdateHostUrl = vm::setOllamaHostUrl,
                onSearchCatalog = vm::searchOllamaCatalog,
                onPullModel = vm::pullOllamaModel,
                onCancelPull = vm::cancelOllamaPull,
                onDeleteModel = vm::deleteOllamaModel,
                onUseModel = { tag -> vm.useOllamaModel(tag, closeDialogs = true) },
                onSelectEngineMode = vm::setLocalEngineMode,
                onInstallLocalCpu = vm::installLocalCpuEngine,
                onCancelInstallLocalCpu = vm::cancelLocalCpuInstall,
                onStopLocalCpuServer = vm::stopLocalCpuServer,
                onSearchLocalCpuCatalog = vm::searchLocalCpuCatalog,
                onDownloadGguf = vm::downloadGgufModel,
                onCancelGgufDownload = vm::cancelGgufDownload,
                onDeleteGguf = vm::deleteGgufModel,
                onUseGguf = { fname -> vm.useLocalCpuGgufModel(fname, closeDialogs = true) },
                onOpenLinuxEnv = { vm.selectTab(PiTab.ENTORNO) },
                onDismiss = { vm.setOllamaDialogOpen(false) }
            )
        }

        // Panel gráfico de gestión de relay para pi-bansos
        if (state.bansosRelayDialogOpen) {
            BansosRelayDialog(
                relayState = state.bansosRelayState,
                busy = state.bansosRelayBusy,
                onRefresh = vm::refreshBansosRelay,
                onToggleEnabled = vm::toggleBansosRelay,
                onAddUrl = vm::addBansosRelayUrl,
                onUseUrl = vm::useBansosRelayUrl,
                onRemoveUrl = vm::removeBansosRelayUrl,
                onDismiss = { vm.setBansosRelayDialogOpen(false) }
            )
        }

        // Selector de agente / modo (build, plan + modos declarativos de extensiones)
        if (state.modePickerOpen) {
            ModePickerDialog(
                builtinMode = state.mode,
                activeExtModeId = state.activeExtModeId,
                extModes = state.extModes,
                onSelectBuiltin = vm::selectBuiltinMode,
                onSelectExtMode = vm::selectExtensionMode,
                onOpenExtensions = { vm.setMcpDialogOpen(true, initialTab = 1) },
                onDismiss = { vm.setModePickerOpen(false) }
            )
        }

        // Panel/formulario declarativo abierto por una extensión
        state.activeExtPanel?.let { panel ->
            ExtensionPanelDialog(
                panel = panel,
                onExecuteAction = vm::executeExtensionPanelAction,
                onDismiss = vm::dismissExtensionPanel
            )
        }

        // Paleta de comandos ⌃K
        CommandPaletteOverlay(
            open = state.paletteOpen,
            actions = vm.buildPaletteActions(),
            onDismiss = { vm.setPaletteOpen(false) }
        )

        // Toasts flotantes (por encima de botones de navegación y teclado)
        ToastHostOverlay(
            toasts = state.toasts,
            onDismiss = vm::dismissToast,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(
                    WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)
                )
                .padding(bottom = 52.dp)
        )
    }
}

@Composable
private fun TopGlassNav(
    soundOn: Boolean,
    apiReady: Boolean,
    compact: Boolean,
    onLogoClick: () -> Unit,
    onOpenApi: () -> Unit,
    onToggleSound: () -> Unit,
    onExport: () -> Unit
) {
    val palette = PiTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.bg0.copy(alpha = 0.85f))
            .padding(horizontal = 10.dp, vertical = if (compact) 2.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Logo π
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .clickable(onClick = onLogoClick)
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 26.dp else 30.dp)
                    .shadow(10.dp, RoundedCornerShape(8.dp), ambientColor = palette.pri, spotColor = palette.pri)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Brush.linearGradient(listOf(palette.priBright, palette.pri))),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "π",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 15.sp else 18.sp,
                    color = palette.bg0,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Column {
                Text(
                    text = "pi/ui",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 12.5.sp else 13.5.sp,
                    color = palette.text,
                    maxLines = 1,
                    softWrap = false
                )
                if (!compact) {
                    Text(
                        text = "fósforo · android 15",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.sp,
                        letterSpacing = 0.6.sp,
                        color = palette.dim,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Controles compactos en línea sin saltos verticales
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Botón proveedor / API Key
            Box(
                modifier = Modifier
                    .wrapContentWidth()
                    .minimumInteractiveComponentSize()
                    .clickable(onClick = onOpenApi)
                    .testTag("nav_api_button"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.surface)
                        .border(
                            1.dp,
                            if (apiReady) palette.accents.green.copy(alpha = 0.55f) else palette.accents.amber.copy(alpha = 0.55f),
                            RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (apiReady) palette.accents.green else palette.accents.amber)
                    )
                    Text(
                        text = "API",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = if (apiReady) palette.accents.green else palette.accents.amber,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // Botón sonido (compacto)
            Box(
                modifier = Modifier
                    .wrapContentWidth()
                    .minimumInteractiveComponentSize()
                    .clickable(onClick = onToggleSound)
                    .testTag("nav_sound_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.surface)
                        .border(1.dp, if (soundOn) palette.priDim else palette.border, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (soundOn) "♪" else "∅",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = if (soundOn) palette.pri else palette.dim,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // Botón exportar tema (compacto, nunca se apila verticalmente)
            Box(
                modifier = Modifier
                    .wrapContentWidth()
                    .minimumInteractiveComponentSize()
                    .clickable(onClick = onExport)
                    .testTag("nav_export_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Brush.linearGradient(listOf(palette.priBright, palette.pri)))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "↓",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.bg0,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}
