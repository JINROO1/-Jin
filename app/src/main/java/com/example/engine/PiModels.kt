package com.example.engine

import androidx.compose.runtime.Immutable

enum class PiThemeId(val key: String, val label: String) {
    PHOSPHOR("phosphor", "Fósforo"),
    AMBAR("ambar", "Ámbar"),
    HIELO("hielo", "Hielo"),
    MAGENTA("magenta", "Magenta"),
    UV("uv", "Ultravioleta");

    companion object {
        fun fromQuery(raw: String): PiThemeId? {
            val q = normalizeText(raw.trim())
            return entries.firstOrNull {
                normalizeText(it.key) == q || normalizeText(it.label) == q
            }
        }
    }
}

enum class PiTab(val key: String, val label: String) {
    TERMINAL("terminal", "terminal"),
    PTY("pty", "pty"),
    ENTORNO("entorno", "entorno"),
    TOKENS("tokens", "tokens"),
    COMPONENTES("componentes", "componentes"),
    ATAJOS("atajos", "atajos")
}

enum class PiMode(val label: String) {
    BUILD("build"),
    PLAN("plan")
}

enum class LinuxBackend(val key: String, val label: String) {
    PROOT("proot", "PRoot (sin root)"),
    CHROOT("chroot", "CHRoot (root)")
}

enum class LinuxDistro(
    val key: String,
    val label: String,
    val shell: String,
    val archiveHint: String,
    val sizeEstimate: String
) {
    DEBIAN_BOOKWORM(
        key = "ubuntu",
        label = "Ubuntu Base 24.04 LTS (ARM64/x86_64)",
        shell = "/bin/bash",
        archiveHint = "ubuntu-base-24.04.5-base-arm64.tar.gz",
        sizeEstimate = "~30 MB"
    ),
    DEBIAN_12(
        key = "debian",
        label = "Debian 12 Bookworm (ARM64/x86_64)",
        shell = "/bin/bash",
        archiveHint = "debian-aarch64-pd-v4.5.0.tar.xz",
        sizeEstimate = "~42 MB"
    ),
    ALPINE_321(
        key = "alpine",
        label = "Alpine Linux 3.21 (ARM64/x86_64)",
        shell = "/bin/sh",
        archiveHint = "alpine-minirootfs-3.21.3-aarch64.tar.gz",
        sizeEstimate = "~3.6 MB"
    )
}

@Immutable
data class PiFxSettings(
    val glow: Float = 0.55f,
    val bloom: Float = 0.50f,
    val scanlines: Float = 0.18f,
    val curvatureDp: Float = 14f,
    val fontSizeSp: Float = 13.5f,
    val lineHeight: Float = 1.60f,
    val typingSpeed: Float = 1.0f,
    val flicker: Boolean = true,
    val particles: Boolean = true,
    val sound: Boolean = true
)

@Immutable
data class LinuxEnvDiagnostics(
    val sdkInt: Int,
    val androidRelease: String,
    val primaryAbi: String,
    val supportedAbis: List<String>,
    val pageSizeBytes: Long,
    val is16KbReady: Boolean,
    val nativeLibDir: String,
    val workspaceDir: String,
    val rootfsDir: String,
    val tmpDir: String,
    val hasRoot: Boolean,
    val rootMethod: String,
    val rustSoLoaded: Boolean,
    val prootBinaryPresent: Boolean,
    val loaderBinaryPresent: Boolean,
    val rootfsInstalled: Boolean,
    val suPath: String? = null
)

@Immutable
data class LaunchPlan(
    val executable: String,
    val args: List<String>,
    val env: List<Pair<String, String>>,
    val warnings: List<String>,
    val usedNativeRust: Boolean
) {
    fun renderShellLine(): String {
        val envPrefix = env.joinToString(" ") { (k, v) -> "$k=$v" }
        val escapedArgs = args.joinToString(" ") { arg ->
            if (arg.contains(" ") || arg.contains("&&")) "'$arg'" else arg
        }
        return "$envPrefix $executable $escapedArgs"
    }
}

enum class ToolKind { READ, EDIT, BASH, ERR }
enum class BadgeKind { OK, RUN, ERR, DIFF, INFO }
enum class DiffLineKind { HUNK, ADD, DEL, CTX }
enum class PermDecision { PENDING, ALLOW, ALWAYS, DENY }

@Immutable
data class DiffLine(
    val kind: DiffLineKind,
    val gutter: String,
    val text: String
)

@Immutable
data class CodeLine(
    val lineNo: Int,
    val content: String
)

@Immutable
data class CostRow(
    val concept: String,
    val tokens: String,
    val cost: String,
    val isTotal: Boolean = false
)

@Immutable
sealed interface TermEntry {
    val id: String

    data class Banner(
        override val id: String = "banner",
        val version: String = "v0.9.4",
        val edition: String = "phosphor edition",
        val model: String = "claude-sonnet-4.5",
        val cwd: String = "~/browknow/core",
        val branch: String = "main*",
        val engineStatus: String = "Kotlin Mirror"
    ) : TermEntry

    data class UserMsg(
        override val id: String,
        val text: String,
        val time: String
    ) : TermEntry

    data class AgentMsg(
        override val id: String,
        val markdown: String,
        val meta: String? = null,
        val isStreaming: Boolean = false
    ) : TermEntry

    data class SysMsg(
        override val id: String,
        val text: String,
        val isError: Boolean = false
    ) : TermEntry

    data class ThinkLine(
        override val id: String,
        val label: String,
        val done: Boolean = false
    ) : TermEntry

    data class ToolBlock(
        override val id: String,
        val kind: ToolKind,
        val icon: String,
        val name: String,
        val detail: String,
        val badgeText: String,
        val badgeKind: BadgeKind,
        val duration: String = "",
        val codeLines: List<CodeLine> = emptyList(),
        val diffLines: List<DiffLine> = emptyList(),
        val rawOutput: String = "",
        val copyPayload: String? = null,
        val isOpen: Boolean = false
    ) : TermEntry

    data class PermissionPrompt(
        override val id: String,
        val command: String,
        val decision: PermDecision = PermDecision.PENDING,
        val isRealShell: Boolean = false
    ) : TermEntry

    data class HelpCard(
        override val id: String,
        val commands: List<SlashCommand>
    ) : TermEntry

    data class CostCard(
        override val id: String,
        val rows: List<CostRow>,
        val footer: String
    ) : TermEntry

    data class CompactNote(
        override val id: String,
        val summary: String
    ) : TermEntry

    data class TodoCard(
        override val id: String,
        val items: List<TodoItem>
    ) : TermEntry

    data class QuestionPrompt(
        override val id: String,
        val question: String,
        val options: List<String> = emptyList(),
        val answer: String? = null
    ) : TermEntry

    data class ExtensionUiCard(
        override val id: String,
        val extensionId: String,
        val extensionName: String,
        val title: String,
        val subtitle: String = "",
        val badge: String = "",
        val accent: String = "pri",
        val body: String = "",
        val rows: List<PiExtWidgetRow> = emptyList(),
        val actions: List<PiExtWidgetAction> = emptyList()
    ) : TermEntry
}

@Immutable
data class TodoItem(
    val id: String,
    val content: String,
    val status: String = "pending" // "pending" | "in_progress" | "completed"
)

@Immutable
data class SlashCommand(
    val cmd: String,
    val description: String,
    val takesArgs: Boolean = false
)

@Immutable
data class PaletteAction(
    val id: String,
    val icon: String,
    val label: String,
    val hint: String,
    val onExecute: () -> Unit
)

@Immutable
data class ToastMessage(
    val id: Long,
    val icon: String,
    val text: String,
    val isWarning: Boolean = false,
    val isError: Boolean = false,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null
)

@Immutable
data class DemoTaskItem(
    val id: String,
    val label: String,
    val done: Boolean
)

@Immutable
data class FileTableRow(
    val path: String,
    val delta: String,
    val isRunning: Boolean
)

@Immutable
data class PiUiState(
    val activeTab: PiTab = PiTab.TERMINAL,
    val themeId: PiThemeId = PiThemeId.PHOSPHOR,
    val fx: PiFxSettings = PiFxSettings(),
    val mode: PiMode = PiMode.BUILD,
    val modelIndex: Int = 0,
    val tokIn: Int = 1200,
    val tokOut: Int = 3800,
    val costUsd: Double = 0.041,
    val exchanges: Int = 0,
    val compacted: Boolean = false,
    val elapsedSecs: Int = 0,
    val busy: Boolean = false,
    val entries: List<TermEntry> = emptyList(),
    val history: List<String> = emptyList(),
    val promptText: String = "",
    val backend: LinuxBackend = LinuxBackend.PROOT,
    val distro: LinuxDistro = LinuxDistro.DEBIAN_BOOKWORM,
    val binds: List<String> = listOf("/sdcard", "/dev", "/proc", "/sys", "/tmp"),
    val link2Symlink: Boolean = true,
    val killOnExit: Boolean = true,
    val envDiagnostics: LinuxEnvDiagnostics? = null,
    val launchPlan: LaunchPlan? = null,
    val rootfsBusy: Boolean = false,
    val rootfsStatus: String = "",
    val rootfsPercent: Int? = null,
    val rootfsSizeMb: Long = 0L,
    val checkpointCount: Int = 0,
    val providerConfig: PiProviderConfig = PiProviderConfig(),
    val providerKeyReady: Boolean = false,
    val providerDialogOpen: Boolean = false,
    val extProviderModels: List<String> = emptyList(),
    val activeSessionId: String = "default",
    val savedSessions: List<SavedSessionInfo> = emptyList(),
    val sessionsDialogOpen: Boolean = false,
    val mcpDialogOpen: Boolean = false,
    val mcpDialogInitialTab: Int = 0, // 0=MCP, 1=Extensions, 2=Skills
    val mcpServers: List<PiMcpServerConfig> = emptyList(),
    val mcpTools: List<McpToolDef> = emptyList(),
    val extensions: List<PiExtensionItem> = emptyList(),
    val extStatusPills: List<PiExtStatusPill> = emptyList(),
    val extWidgets: List<PiExtWidget> = emptyList(),
    val extModes: List<PiExtModeDef> = emptyList(),
    val extToolbarButtons: List<PiExtToolbarButton> = emptyList(),
    val extPanels: List<PiExtPanelDef> = emptyList(),
    val activeExtModeId: String? = null,
    val modePickerOpen: Boolean = false,
    val activeExtPanelId: String? = null,
    val bansosInstallBusy: Boolean = false,
    val bansosInstallStatus: String = "",
    val modelPickerOpen: Boolean = false,
    val bansosDaemonAlive: Boolean = false,
    val bansosPickerBusy: Boolean = false,
    val bansosRelayDialogOpen: Boolean = false,
    val bansosRelayBusy: Boolean = false,
    val bansosRelayState: BansosRelayState = BansosRelayState(),
    val ollamaDialogOpen: Boolean = false,
    val ollamaBusy: Boolean = false,
    val ollamaInstallBusy: Boolean = false,
    val ollamaInstallPercent: Int? = null,
    val ollamaStatusText: String = "",
    val ollamaInstalled: Boolean = false,
    val ollamaCliVersion: String = "",
    val ollamaServerAlive: Boolean = false,
    val ollamaHostUrl: String = PiOllamaManager.DEFAULT_HOST_URL,
    val ollamaLocalModels: List<OllamaLocalModel> = emptyList(),
    val ollamaRunningModels: List<String> = emptyList(),
    val ollamaCatalogModels: List<OllamaCatalogModel> = PiOllamaManager.CURATED_CATALOG,
    val ollamaSearchQuery: String = "",
    val ollamaCategory: String = "todos",
    val ollamaSearching: Boolean = false,
    val ollamaPullingModel: String? = null,
    val ollamaPullStatus: String = "",
    val ollamaPullPercent: Int? = null,
    val ollamaLogs: String = "",
    val localEngineMode: String = "cpu_lite",
    val localCpuInstalled: Boolean = false,
    val localCpuInstallBusy: Boolean = false,
    val localCpuInstallPercent: Int? = null,
    val localCpuServerAlive: Boolean = false,
    val localCpuActiveModel: String = "",
    val localCpuStatusText: String = "",
    val localCpuGgufModels: List<LocalGgufModel> = emptyList(),
    val localCpuCatalogModels: List<LlamaCpuCatalogItem> = PiLocalCpuEngine.CURATED_GGUF_MODELS,
    val localCpuSearchQuery: String = "",
    val localCpuCategory: String = "todos",
    val localCpuSearching: Boolean = false,
    val localCpuDownloadingName: String? = null,
    val localCpuDownloadStatus: String = "",
    val localCpuDownloadPercent: Int? = null,
    val localCpuLogs: String = "",
    val workspaceProjects: List<WorkspaceProject> = emptyList(),
    val activeProjectId: String = WorkspaceProjectStore.DEFAULT_PROJECT_ID,
    val projectsDialogOpen: Boolean = false,
    val showAllChatEntries: Boolean = false,
    val skills: List<PiSkillItem> = emptyList(),
    val attachments: List<PiAttachment> = emptyList(),
    val paletteOpen: Boolean = false,
    val consoleSheetOpen: Boolean = false,
    val toasts: List<ToastMessage> = emptyList(),
    val demoTasks: List<DemoTaskItem> = defaultDemoTasks,
    val alwaysAllowedCommands: Set<String> = emptySet(),
    val unreadMessages: Boolean = false
) {
    val activeExtMode: PiExtModeDef?
        get() = activeExtModeId?.let { id -> extModes.firstOrNull { it.fullId == id || it.id == id } }
    val activeModeLabel: String
        get() = activeExtMode?.label ?: mode.label
    val activeModeAccent: String
        get() = activeExtMode?.accent ?: if (mode == PiMode.BUILD) "green" else "amber"
    val activeExtPanel: PiExtPanelDef?
        get() = activeExtPanelId?.let { id -> extPanels.firstOrNull { it.fullId == id || it.id == id } }
    val activeProject: WorkspaceProject?
        get() = workspaceProjects.firstOrNull { it.id == activeProjectId }
    val activeProjectName: String
        get() = activeProject?.name ?: "workspace"
    val activeModel: String
        get() {
            val pool = extProviderModels.ifEmpty { PI_MODELS }
            return providerConfig.model.ifBlank { pool[modelIndex % pool.size] }
        }
    val contextPercent: Int
        get() = PiPricing.contextPercent(
            providerConfig.provider,
            activeModel,
            (tokIn + tokOut - if (compacted) 4000 else 0).coerceAtLeast(0)
        )
}

val PI_MODELS = listOf("claude-sonnet-4-5", "gpt-4.1", "gemini-2.5-flash", "qwen2.5-coder:7b")

val PI_COMMANDS = listOf(
    SlashCommand("/new", "crea una nueva sesión vacía"),
    SlashCommand("/resume", "abre y reanuda una sesión guardada"),
    SlashCommand("/sessions", "gestiona sesiones, exportar e importar carpeta SAF"),
    SlashCommand("/projects", "selecciona, crea, edita o elimina proyectos del workspace"),
    SlashCommand("/name", "renombra la sesión actual", true),
    SlashCommand("/model", "cambia o lista el modelo activo", true),
    SlashCommand("/ollama", "descarga ollama, busca/descarga modelos y activa el servidor local", true),
    SlashCommand("/mode", "selector de agente/modo (build, plan y extensiones)", true),
    SlashCommand("/thinking", "ajusta nivel de razonamiento (off · low · medium · high)", true),
    SlashCommand("/provider", "configura proveedor LLM y API key (BYOK)"),
    SlashCommand("/settings", "abre los ajustes del agente y proveedor"),
    SlashCommand("/tree", "muestra el árbol de turnos y puntos de fork de la sesión"),
    SlashCommand("/fork", "bifurca una nueva sesión desde el último turno"),
    SlashCommand("/copy", "copia la última respuesta del asistente"),
    SlashCommand("/export", "exporta la sesión actual (md o json)", true),
    SlashCommand("/share", "comparte la transcripción local de la sesión (.md)"),
    SlashCommand("/compact", "compacta el contexto real de la sesión usando Rust"),
    SlashCommand("/undo", "revierte la última modificación del agente (checkpoint)"),
    SlashCommand("/diff", "muestra o pliega el último diff aplicado"),
    SlashCommand("/cost", "desglose real de tokens y coste por modelo"),
    SlashCommand("/extensions", "gestiona extensiones Pi (.json, .sh, .js, .py, hooks)"),
    SlashCommand("/mcp", "servidores MCP (Streamable HTTP y stdio local)"),
    SlashCommand("/skills", "gestiona skills e instrucciones activas"),
    SlashCommand("/reload", "recarga extensiones (.pi/extensions), skills, MCP y entorno"),
    SlashCommand("/pty", "abre la terminal interactiva VT100/xterm-256color"),
    SlashCommand("/find", "busca archivos por nombre/patrón en el workspace", true),
    SlashCommand("/grep", "busca texto dentro de archivos del workspace", true),
    SlashCommand("/web", "busca en la web por palabras clave (sin API key)", true),
    SlashCommand("/ls", "lista archivos en el workspace del agente", true),
    SlashCommand("/read", "lee un archivo del workspace del agente", true),
    SlashCommand("/git", "ejecuta git en el workspace (status, diff, log, commit)", true),
    SlashCommand("/clone", "clona un repositorio git dentro del workspace", true),
    SlashCommand("/sh", "ejecuta un comando real en sh del dispositivo", true),
    SlashCommand("/linux", "ejecuta un comando dentro del rootfs Linux (proot/chroot)", true),
    SlashCommand("/backend", "cambia entre proot y chroot (si hay root)", true),
    SlashCommand("/env", "diagnostica Android 15, ABI, página 16KB, root y .so"),
    SlashCommand("/theme", "cambia el tema (phosphor · ámbar · hielo · magenta · uv)", true),
    SlashCommand("/hotkeys", "muestra los atajos de teclado activos"),
    SlashCommand("/changelog", "novedades de esta versión de Pi Terminal"),
    SlashCommand("/clear", "limpia la sesión (deshacer disponible)"),
    SlashCommand("/help", "lista completa de comandos y extensiones")
)

val defaultDemoTasks = listOf(
    DemoTaskItem("t1", "resolver symlink /sdcard", true),
    DemoTaskItem("t2", "fallback android 14/15", true),
    DemoTaskItem("t3", "modo chroot con detección root", false)
)

val defaultFileRows = listOf(
    FileTableRow("launcher/proot.rs", "+9 −2", false),
    FileTableRow("tests/proot_mount.rs", "+34", false),
    FileTableRow("launcher/config.rs", "±0", true)
)

fun normalizeText(input: String): String {
    val lower = input.lowercase()
    return java.text.Normalizer.normalize(lower, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
}
