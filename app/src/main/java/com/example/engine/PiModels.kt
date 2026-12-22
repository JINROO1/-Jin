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
        key = "debian",
        label = "Debian 12 Bookworm (ARM64)",
        shell = "/bin/bash",
        archiveHint = "debian-bookworm-arm64.tar.zst",
        sizeEstimate = "~88 MB"
    ),
    ALPINE_321(
        key = "alpine",
        label = "Alpine Linux 3.21 (ARM64)",
        shell = "/bin/sh",
        archiveHint = "alpine-minirootfs-3.21-aarch64.tar.gz",
        sizeEstimate = "~4.2 MB"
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
    val rootfsInstalled: Boolean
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
}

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
    val paletteOpen: Boolean = false,
    val consoleSheetOpen: Boolean = false,
    val toasts: List<ToastMessage> = emptyList(),
    val demoTasks: List<DemoTaskItem> = defaultDemoTasks,
    val alwaysAllowedCommands: Set<String> = emptySet(),
    val unreadMessages: Boolean = false
) {
    val activeModel: String get() = PI_MODELS[modelIndex % PI_MODELS.size]
    val contextPercent: Int
        get() = (58 + exchanges * 3 - if (compacted) 34 else 0).coerceIn(12, 96)
}

val PI_MODELS = listOf("sonnet-4.5", "opus-4.1", "gpt-5.2", "gemini-3-pro")

val PI_COMMANDS = listOf(
    SlashCommand("/theme", "cambia el tema (phosphor · ámbar · hielo · magenta · uv)", true),
    SlashCommand("/model", "alterna el modelo activo"),
    SlashCommand("/backend", "cambia entre proot y chroot (si hay root)", true),
    SlashCommand("/env", "diagnostica Android 15, ABI, página 16KB y root"),
    SlashCommand("/sh", "ejecuta un comando real en sh del dispositivo", true),
    SlashCommand("/compact", "compacta el contexto de la sesión"),
    SlashCommand("/cost", "desglose de tokens y coste"),
    SlashCommand("/diff", "muestra el último diff aplicado"),
    SlashCommand("/clear", "limpia la sesión (deshacer disponible)"),
    SlashCommand("/help", "lista de comandos")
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
