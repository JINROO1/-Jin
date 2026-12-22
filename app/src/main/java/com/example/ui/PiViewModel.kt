package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.engine.AndroidLinuxEnv
import com.example.engine.BadgeKind
import com.example.engine.CodeLine
import com.example.engine.CostRow
import com.example.engine.DiffLine
import com.example.engine.DiffLineKind
import com.example.engine.LinuxBackend
import com.example.engine.LinuxDistro
import com.example.engine.PI_COMMANDS
import com.example.engine.PI_MODELS
import com.example.engine.PaletteAction
import com.example.engine.PermDecision
import com.example.engine.PiExportUtils
import com.example.engine.PiFxSettings
import com.example.engine.PiMode
import com.example.engine.PiNativeBridge
import com.example.engine.PiPreferences
import com.example.engine.PiSoundSynth
import com.example.engine.PiTab
import com.example.engine.PiThemeId
import com.example.engine.PiUiState
import com.example.engine.TermEntry
import com.example.engine.ToastMessage
import com.example.engine.ToolKind
import com.example.engine.normalizeText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.random.Random

class PiViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = PiPreferences(application)
    private val _state = MutableStateFlow(PiUiState())
    val state: StateFlow<PiUiState> = _state.asStateFlow()

    private var activeJob: Job? = null
    private var pendingPermId: String? = null
    private var pendingPermDeferred: CompletableDeferred<PermDecision>? = null
    private var toastSeq = 0L
    private var historyIndex = -1

    init {
        val savedTheme = prefs.loadTheme()
        val savedFx = prefs.loadFx()
        val savedBackend = prefs.loadBackend()
        val savedDistro = prefs.loadDistro()
        PiSoundSynth.enabled = prefs.loadFx().sound

        val diag = AndroidLinuxEnv.inspect(application, savedDistro)
        val effectiveBackend = if (savedBackend == LinuxBackend.CHROOT && !diag.hasRoot) {
            LinuxBackend.PROOT
        } else {
            savedBackend
        }
        val plan = PiNativeBridge.buildLaunchPlan(
            backend = effectiveBackend,
            distro = savedDistro,
            diag = diag,
            binds = listOf("/sdcard", "/dev", "/proc", "/sys", "/tmp"),
            link2Symlink = true,
            killOnExit = true
        )

        _state.update {
            it.copy(
                themeId = savedTheme,
                fx = savedFx,
                backend = effectiveBackend,
                distro = savedDistro,
                envDiagnostics = diag,
                launchPlan = plan,
                entries = buildSeedEntries(diag.rustSoLoaded)
            )
        }
        PiSoundSynth.enabled = savedFx.sound

        viewModelScope.launch {
            while (true) {
                delay(1000L)
                _state.update { it.copy(elapsedSecs = it.elapsedSecs + 1) }
            }
        }
    }

    private fun uid(): String = UUID.randomUUID().toString().take(8)
    private fun nowTime(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    // ---------------------------------------------------------
    // Navegación, tema, consola y utilidades
    // ---------------------------------------------------------

    fun selectTab(tab: PiTab) {
        _state.update { it.copy(activeTab = tab) }
        PiSoundSynth.tick()
    }

    fun setPaletteOpen(open: Boolean) {
        _state.update { it.copy(paletteOpen = open) }
        if (open) PiSoundSynth.tick()
    }

    fun setConsoleSheetOpen(open: Boolean) {
        _state.update { it.copy(consoleSheetOpen = open) }
        if (open) PiSoundSynth.tick()
    }

    fun setPromptText(text: String) {
        if (text.length > _state.value.promptText.length) {
            PiSoundSynth.key()
        }
        _state.update { it.copy(promptText = text) }
    }

    fun applyTheme(themeId: PiThemeId, silent: Boolean = false) {
        prefs.saveTheme(themeId)
        _state.update { it.copy(themeId = themeId) }
        if (!silent) {
            PiSoundSynth.sweep()
            showToast("tema «${themeId.label.lowercase()}» aplicado a toda la interfaz", "✔")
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
        showToast(
            text = if (next) "sonido activado — teclas y eventos" else "todo silenciado",
            icon = if (next) "♪" else "∅"
        )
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
        val themes = PiThemeId.entries
        val pick = themes[Random.nextInt(themes.size)]
        val nextFx = PiFxSettings(
            glow = (0.25f + Random.nextFloat() * 0.65f),
            bloom = (0.20f + Random.nextFloat() * 0.70f),
            scanlines = (0.04f + Random.nextFloat() * 0.30f),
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
        showToast("diseño aleatorizado — tema «${pick.label.lowercase()}»", "⚄")
    }

    fun toggleMode() {
        val next = if (_state.value.mode == PiMode.BUILD) PiMode.PLAN else PiMode.BUILD
        _state.update { it.copy(mode = next) }
        PiSoundSynth.tick()
        val note = if (next == PiMode.PLAN) {
            "nada se ejecuta sin aprobación"
        } else {
            "ejecución permitida"
        }
        showToast("modo ${next.label} — $note", "●")
    }

    fun cycleModel() {
        _state.update { it.copy(modelIndex = (it.modelIndex + 1) % PI_MODELS.size) }
        PiSoundSynth.ok()
        showToast("modelo activo: ${_state.value.activeModel}", "◉")
    }

    fun toggleDemoTask(taskId: String) {
        _state.update { st ->
            st.copy(
                demoTasks = st.demoTasks.map { t ->
                    if (t.id == taskId) t.copy(done = !t.done) else t
                }
            )
        }
        PiSoundSynth.tick()
    }

    fun toggleToolOpen(entryId: String) {
        _state.update { st ->
            st.copy(
                entries = st.entries.map { entry ->
                    if (entry is TermEntry.ToolBlock && entry.id == entryId) {
                        entry.copy(isOpen = !entry.isOpen)
                    } else entry
                }
            )
        }
        PiSoundSynth.tick()
    }

    fun copyToClipboard(label: String, text: String) {
        PiExportUtils.copyToClipboard(getApplication(), label, text)
        PiSoundSynth.ok()
        showToast("$label copiado al portapapeles", "⧉")
    }

    fun exportThemeJson() {
        val st = _state.value
        val json = PiExportUtils.buildThemeJson(st.themeId, st.fx)
        PiExportUtils.copyToClipboard(getApplication(), "pi-theme-${st.themeId.key}.json", json)
        runCatching {
            PiExportUtils.shareText(
                getApplication(),
                "pi-theme-${st.themeId.key}.json",
                json
            )
        }
        PiSoundSynth.chime()
        showToast("pi-theme-${st.themeId.key}.json listo y copiado", "↓")
    }

    fun copyCssVars() {
        val st = _state.value
        val css = PiExportUtils.buildCssVars(st.themeId, st.fx)
        copyToClipboard("variables css", css)
    }

    fun copyAnsi16() {
        val st = _state.value
        val json = PiExportUtils.buildAnsiJson(st.themeId)
        copyToClipboard("paleta ansi-16", json)
    }

    fun showToast(
        text: String,
        icon: String = "✔",
        isWarning: Boolean = false,
        isError: Boolean = false,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null
    ) {
        val id = ++toastSeq
        val toast = ToastMessage(
            id = id,
            icon = icon,
            text = text,
            isWarning = isWarning,
            isError = isError,
            actionLabel = actionLabel,
            onAction = onAction
        )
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
    // Entorno Linux / proot / chroot (Android 15 ARM64)
    // ---------------------------------------------------------

    fun selectBackend(backend: LinuxBackend) {
        val diag = _state.value.envDiagnostics ?: return
        if (backend == LinuxBackend.CHROOT && !diag.hasRoot) {
            PiSoundSynth.err()
            showToast(
                text = "chroot requiere root — dispositivo sin su/Magisk/KernelSU",
                icon = "⚠",
                isWarning = true
            )
            return
        }
        prefs.saveBackend(backend)
        rebuildLaunchPlan(backend = backend)
        PiSoundSynth.ok()
        showToast("backend cambiado a ${backend.label}", "✔")
    }

    fun selectDistro(distro: LinuxDistro) {
        prefs.saveDistro(distro)
        val diag = AndroidLinuxEnv.inspect(getApplication(), distro)
        rebuildLaunchPlan(distro = distro, diag = diag)
        PiSoundSynth.tick()
        showToast("distro seleccionada: ${distro.label}", "◉")
    }

    fun toggleBind(bindPath: String) {
        val current = _state.value.binds
        val next = if (bindPath in current) current - bindPath else current + bindPath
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
        val diag = AndroidLinuxEnv.inspect(getApplication(), _state.value.distro)
        rebuildLaunchPlan(diag = diag)
        PiSoundSynth.ok()
        showToast("diagnóstico Android 15 actualizado", "↺")
    }

    private fun rebuildLaunchPlan(
        backend: LinuxBackend = _state.value.backend,
        distro: LinuxDistro = _state.value.distro,
        diag: com.example.engine.LinuxEnvDiagnostics = _state.value.envDiagnostics
            ?: AndroidLinuxEnv.inspect(getApplication(), distro),
        binds: List<String> = _state.value.binds,
        link2Symlink: Boolean = _state.value.link2Symlink,
        killOnExit: Boolean = _state.value.killOnExit
    ) {
        val plan = PiNativeBridge.buildLaunchPlan(
            backend = backend,
            distro = distro,
            diag = diag,
            binds = binds,
            link2Symlink = link2Symlink,
            killOnExit = killOnExit
        )
        _state.update {
            it.copy(
                backend = backend,
                distro = distro,
                envDiagnostics = diag,
                launchPlan = plan
            )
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
                duration = "0.02s",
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
        showToast("plan de arranque generado en terminal", "▶")
    }

    fun installAlpineRootfs() {
        if (_state.value.rootfsBusy) return
        val diag = _state.value.envDiagnostics ?: AndroidLinuxEnv.inspect(getApplication(), LinuxDistro.ALPINE_321)
        val targetDistro = LinuxDistro.ALPINE_321
        val targetDir = java.io.File(getApplication<Application>().filesDir, "rootfs/${targetDistro.key}")
        prefs.saveDistro(targetDistro)
        _state.update { it.copy(distro = targetDistro, rootfsBusy = true, rootfsStatus = "iniciando descarga de Alpine 3.21…") }
        viewModelScope.launch {
            val result = com.example.engine.RootfsInstaller.installAlpineFromOfficialCdn(
                context = getApplication(),
                primaryAbi = diag.primaryAbi,
                targetDir = targetDir
            ) { msg ->
                _state.update { it.copy(rootfsStatus = msg) }
            }
            val nextDiag = AndroidLinuxEnv.inspect(getApplication(), targetDistro)
            rebuildLaunchPlan(distro = targetDistro, diag = nextDiag)
            _state.update { it.copy(rootfsBusy = false, rootfsStatus = result.message) }
            if (result.ok) {
                PiSoundSynth.chime()
                showToast("Alpine 3.21 listo (${result.filesExtracted} entradas)", "✔")
            } else {
                PiSoundSynth.err()
                showToast(result.message, "✖", isError = true)
            }
        }
    }

    fun installRootfsFromUri(uri: android.net.Uri, displayName: String) {
        if (_state.value.rootfsBusy) return
        val targetDistro = _state.value.distro
        val targetDir = java.io.File(getApplication<Application>().filesDir, "rootfs/${targetDistro.key}")
        _state.update { it.copy(rootfsBusy = true, rootfsStatus = "leyendo $displayName…") }
        viewModelScope.launch {
            val result = com.example.engine.RootfsInstaller.installFromUri(
                context = getApplication(),
                uri = uri,
                displayName = displayName,
                targetDir = targetDir
            ) { msg ->
                _state.update { it.copy(rootfsStatus = msg) }
            }
            val nextDiag = AndroidLinuxEnv.inspect(getApplication(), targetDistro)
            rebuildLaunchPlan(distro = targetDistro, diag = nextDiag)
            _state.update { it.copy(rootfsBusy = false, rootfsStatus = result.message) }
            if (result.ok) {
                PiSoundSynth.chime()
                showToast("rootfs ${targetDistro.key} instalado (${result.filesExtracted})", "✔")
            } else {
                PiSoundSynth.err()
                showToast(result.message, "✖", isError = true)
            }
        }
    }

    fun runProotSelfCheck() {
        val diag = _state.value.envDiagnostics ?: return
        selectTab(PiTab.TERMINAL)
        viewModelScope.launch {
            val toolId = uid()
            appendEntry(
                TermEntry.ToolBlock(
                    id = toolId,
                    kind = ToolKind.BASH,
                    icon = "$",
                    name = "proot",
                    detail = "libproot.so --version (W^X · API ${diag.sdkInt})",
                    badgeText = "running",
                    badgeKind = BadgeKind.RUN,
                    rawOutput = "verificando binario en nativeLibraryDir…",
                    isOpen = true
                )
            )
            val res = AndroidLinuxEnv.executeProotSelfCheck(diag)
            _state.update { st ->
                st.copy(
                    entries = st.entries.map { entry ->
                        if (entry is TermEntry.ToolBlock && entry.id == toolId) {
                            entry.copy(
                                badgeText = if (res.exitCode == 0) "✔ ok" else "✖ ${res.exitCode}",
                                badgeKind = if (res.exitCode == 0) BadgeKind.OK else BadgeKind.ERR,
                                duration = "${"%.2f".format(res.durationMs / 1000.0)}s",
                                rawOutput = res.output,
                                copyPayload = res.output
                            )
                        } else entry
                    }
                )
            }
            if (res.exitCode == 0) {
                PiSoundSynth.chime()
                showToast("libproot.so respondió correctamente bajo W^X", "✔")
            } else {
                PiSoundSynth.err()
                showToast("libproot.so salió con código ${res.exitCode}", "⚠", isWarning = true)
            }
        }
    }

    // ---------------------------------------------------------
    // Historial & Permisos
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
        _state.update {
            it.copy(promptText = if (historyIndex == hist.size) "" else hist[historyIndex])
        }
    }

    fun resolvePermission(entryId: String, decision: PermDecision) {
        val entry = _state.value.entries
            .filterIsInstance<TermEntry.PermissionPrompt>()
            .firstOrNull { it.id == entryId }
        _state.update { st ->
            st.copy(
                entries = st.entries.map {
                    if (it is TermEntry.PermissionPrompt && it.id == entryId) {
                        it.copy(decision = decision)
                    } else it
                },
                alwaysAllowedCommands = if (decision == PermDecision.ALWAYS && entry != null) {
                    st.alwaysAllowedCommands + entry.command
                } else st.alwaysAllowedCommands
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

    // ---------------------------------------------------------
    // Envío, comandos slash y streaming
    // ---------------------------------------------------------

    fun submit(rawOverride: String? = null) {
        val text = (rawOverride ?: _state.value.promptText).trim()
        if (text.isEmpty()) return
        if (_state.value.busy) {
            showToast("pi está trabajando — esc para interrumpir", "⚠", isWarning = true)
            return
        }

        _state.update { st ->
            val nextHist = st.history + text
            historyIndex = nextHist.size
            st.copy(
                promptText = "",
                history = nextHist,
                busy = true,
                activeTab = PiTab.TERMINAL
            )
        }
        appendEntry(TermEntry.UserMsg(id = uid(), text = text, time = nowTime()))
        PiSoundSynth.send()

        activeJob = viewModelScope.launch {
            try {
                if (text.startsWith("/")) {
                    handleSlashCommand(text)
                } else {
                    handleFreePrompt(text)
                }
            } finally {
                pendingPermId = null
                pendingPermDeferred = null
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun interrupt() {
        if (!_state.value.busy) return
        activeJob?.cancel()
        activeJob = null
        pendingPermId = null
        pendingPermDeferred = null
        appendEntry(
            TermEntry.SysMsg(
                id = uid(),
                text = "⏹ generación interrumpida — el contexto se conserva",
                isError = true
            )
        )
        _state.update { it.copy(busy = false) }
        PiSoundSynth.err()
    }

    fun clearSession() {
        if (_state.value.busy) {
            showToast("espera a que pi termine (esc interrumpe)", "⚠", isWarning = true)
            return
        }
        val prevEntries = _state.value.entries
        val prevIn = _state.value.tokIn
        val prevOut = _state.value.tokOut
        val prevCost = _state.value.costUsd
        val prevEx = _state.value.exchanges
        val prevComp = _state.value.compacted
        val rustLoaded = _state.value.envDiagnostics?.rustSoLoaded == true

        _state.update {
            it.copy(
                entries = listOf(
                    TermEntry.Banner(
                        engineStatus = if (rustLoaded) "Rust JNI" else "Kotlin Mirror"
                    )
                )
            )
        }
        PiSoundSynth.tick()
        showToast(
            text = "sesión limpiada",
            icon = "✦",
            actionLabel = "deshacer",
            onAction = {
                _state.update {
                    it.copy(
                        entries = prevEntries,
                        tokIn = prevIn,
                        tokOut = prevOut,
                        costUsd = prevCost,
                        exchanges = prevEx,
                        compacted = prevComp
                    )
                }
                showToast("sesión restaurada", "↺")
            }
        )
    }

    fun compactSession() {
        if (_state.value.busy) {
            showToast("espera a que pi termine (esc interrumpe)", "⚠", isWarning = true)
            return
        }
        val banner = _state.value.entries.firstOrNull { it is TermEntry.Banner }
            ?: TermEntry.Banner()
        val prevPct = _state.value.contextPercent
        _state.update {
            it.copy(
                compacted = true,
                entries = listOf(
                    banner,
                    TermEntry.CompactNote(
                        id = uid(),
                        summary = "⧉ sesión compactada — mensajes previos → resumen: fix proot /sdcard android 14/15 · diff aplicado (+9 −2, +34) · 7/7 tests ✔ · contexto liberado al 24%"
                    )
                )
            )
        }
        PiSoundSynth.ok()
        showToast("contexto compactado — $prevPct% → ${_state.value.contextPercent}%", "⧉")
    }

    private suspend fun handleSlashCommand(raw: String) {
        val parts = raw.trim().split(Regex("\\s+"))
        val cmd = parts[0].lowercase()
        val arg = parts.drop(1).joinToString(" ")

        when (cmd) {
            "/help" -> {
                appendEntry(TermEntry.HelpCard(id = uid(), commands = PI_COMMANDS))
                PiSoundSynth.ok()
            }

            "/theme" -> {
                if (arg.isBlank()) {
                    val names = PiThemeId.entries.joinToString(" · ") { it.label.lowercase() }
                    appendEntry(
                        TermEntry.SysMsg(
                            id = uid(),
                            text = "temas: $names — uso: /theme ámbar"
                        )
                    )
                } else {
                    val target = PiThemeId.fromQuery(arg)
                    if (target != null) {
                        applyTheme(target)
                        streamAgentMarkdown(
                            "Tema **${target.label.lowercase()}** aplicado a toda la TUI — tokens, ANSI-16 y efectos actualizados. Exportable desde la consola de diseño."
                        )
                    } else {
                        appendEntry(
                            TermEntry.SysMsg(
                                id = uid(),
                                text = "tema «$arg» no existe — prueba /theme sin argumentos",
                                isError = true
                            )
                        )
                        PiSoundSynth.err()
                    }
                }
            }

            "/model" -> {
                cycleModel()
                streamAgentMarkdown(
                    "Modelo activo: **${_state.value.activeModel}** — el cambio se refleja en la barra de estado."
                )
            }

            "/backend" -> {
                if (arg.isBlank()) {
                    val diag = _state.value.envDiagnostics
                    val rootNote = if (diag?.hasRoot == true) "root: ${diag.rootMethod}" else "root: no detectado"
                    appendEntry(
                        TermEntry.SysMsg(
                            id = uid(),
                            text = "backend actual: ${_state.value.backend.label} · $rootNote — uso: /backend proot | /backend chroot"
                        )
                    )
                } else when (arg.lowercase()) {
                    "proot" -> {
                        selectBackend(LinuxBackend.PROOT)
                        streamAgentMarkdown("Backend fijado en **PRoot (sin root)**. Listo para Android 15 con `PROOT_NO_SECCOMP=1` y bind resuelto a `/storage/self/primary`.")
                    }
                    "chroot" -> {
                        if (_state.value.envDiagnostics?.hasRoot == true) {
                            selectBackend(LinuxBackend.CHROOT)
                            streamAgentMarkdown("Backend fijado en **CHRoot (root)**. Montará `/dev`, `/proc` y `/sys` nativamente sin overhead de ptrace.")
                        } else {
                            appendEntry(
                                TermEntry.SysMsg(
                                    id = uid(),
                                    text = "chroot bloqueado: no se detectó su/Magisk/KernelSU en este dispositivo. Se mantiene proot.",
                                    isError = true
                                )
                            )
                            PiSoundSynth.err()
                        }
                    }
                    else -> {
                        appendEntry(TermEntry.SysMsg(uid(), "backend inválido: usa proot o chroot", isError = true))
                        PiSoundSynth.err()
                    }
                }
            }

            "/env" -> {
                val diag = AndroidLinuxEnv.inspect(getApplication(), _state.value.distro)
                rebuildLaunchPlan(diag = diag)
                val body = buildString {
                    appendLine("Android: ${diag.androidRelease} (API ${diag.sdkInt})")
                    appendLine("ABI primaria: ${diag.primaryAbi} · [${diag.supportedAbis.joinToString(", ")}]")
                    appendLine("Tamaño de página: ${diag.pageSizeBytes} bytes (16KB ready: ${if (diag.is16KbReady) "sí" else "no"})")
                    appendLine("Motor nativo: ${PiNativeBridge.engineLabel}")
                    appendLine("Root: ${if (diag.hasRoot) "✔ ${diag.rootMethod}" else "✖ no detectado"}")
                    appendLine("libproot.so: ${if (diag.prootBinaryPresent) "presente" else "pendiente en jniLibs"}")
                    appendLine("rootfs ${_state.value.distro.key}: ${if (diag.rootfsInstalled) "instalado" else "pendiente de extracción"}")
                    appendLine("nativeLibraryDir: ${diag.nativeLibDir}")
                }
                appendEntry(
                    TermEntry.ToolBlock(
                        id = uid(),
                        kind = ToolKind.READ,
                        icon = "◫",
                        name = "env",
                        detail = "diagnóstico android 15 arm64",
                        badgeText = if (diag.hasRoot) "✔ root" else "ℹ sin root",
                        badgeKind = if (diag.hasRoot) BadgeKind.OK else BadgeKind.INFO,
                        duration = "0.01s",
                        rawOutput = body.trimEnd(),
                        copyPayload = body.trimEnd(),
                        isOpen = true
                    )
                )
                PiSoundSynth.ok()
            }

            "/sh" -> {
                if (arg.isBlank()) {
                    appendEntry(TermEntry.SysMsg(uid(), "uso: /sh <comando> — ej: /sh uname -a", isError = true))
                    PiSoundSynth.err()
                    return
                }
                runRealShellFlow(arg)
            }

            "/compact" -> compactSession()

            "/clear" -> clearSession()

            "/cost" -> {
                val st = _state.value
                val inCost = st.tokIn * 0.00001
                val outCost = st.tokOut * 0.0000076
                appendEntry(
                    TermEntry.CostCard(
                        id = uid(),
                        rows = listOf(
                            CostRow("lectura de contexto", "↑ ${"%.1f".format(st.tokIn / 1000.0)}k", "$${"%.3f".format(inCost)}"),
                            CostRow("generación", "↓ ${"%.1f".format(st.tokOut / 1000.0)}k", "$${"%.3f".format(outCost)}"),
                            CostRow("total sesión", "${"%.1f".format((st.tokIn + st.tokOut) / 1000.0)}k", "$${"%.3f".format(st.costUsd)}", isTotal = true)
                        ),
                        footer = "contexto: ${st.contextPercent}% de 128k · modelo ${st.activeModel}"
                    )
                )
                PiSoundSynth.ok()
            }

            "/diff" -> {
                val lastDiff = _state.value.entries
                    .filterIsInstance<TermEntry.ToolBlock>()
                    .lastOrNull { it.kind == ToolKind.EDIT }
                if (lastDiff != null) {
                    _state.update { st ->
                        st.copy(entries = st.entries.map {
                            if (it is TermEntry.ToolBlock && it.id == lastDiff.id) it.copy(isOpen = true) else it
                        })
                    }
                    PiSoundSynth.ok()
                    showToast("diff expandido: ${lastDiff.detail}", "⧉")
                } else {
                    appendEntry(TermEntry.SysMsg(uid(), "no hay diffs en esta sesión todavía", isError = true))
                    PiSoundSynth.err()
                }
            }

            else -> {
                appendEntry(
                    TermEntry.SysMsg(
                        id = uid(),
                        text = "comando desconocido: $cmd — escribe /help para ver la lista",
                        isError = true
                    )
                )
                PiSoundSynth.err()
            }
        }
    }

    private suspend fun runRealShellFlow(command: String) {
        val verdict = awaitPermission(command, isRealShell = true)
        if (verdict == PermDecision.DENY) {
            streamAgentMarkdown("Entendido, no ejecuto `$command`.")
            PiSoundSynth.err()
            return
        }
        val toolId = uid()
        appendEntry(
            TermEntry.ToolBlock(
                id = toolId,
                kind = ToolKind.BASH,
                icon = "$",
                name = "sh",
                detail = command,
                badgeText = "running",
                badgeKind = BadgeKind.RUN,
                rawOutput = "ejecutando en workspace…",
                isOpen = true
            )
        )
        val workDir = _state.value.envDiagnostics?.workspaceDir ?: getApplication<Application>().filesDir.absolutePath
        val result = AndroidLinuxEnv.executeShell(command, workDir)
        _state.update { st ->
            st.copy(
                entries = st.entries.map { entry ->
                    if (entry is TermEntry.ToolBlock && entry.id == toolId) {
                        entry.copy(
                            badgeText = if (result.exitCode == 0) "✔ ok" else "✖ ${result.exitCode}",
                            badgeKind = if (result.exitCode == 0) BadgeKind.OK else BadgeKind.ERR,
                            duration = "${"%.2f".format(result.durationMs / 1000.0)}s",
                            rawOutput = result.output,
                            copyPayload = result.output
                        )
                    } else entry
                }
            )
        }
        if (result.exitCode == 0) PiSoundSynth.chime() else PiSoundSynth.err()
    }

    private suspend fun handleFreePrompt(text: String) {
        val q = normalizeText(text)
        when {
            Regex("(diff|explica|cambio|que hiciste)").containsMatchIn(q) -> {
                val thinkId = appendThink("releyendo el diff aplicado…")
                delay((650 / _state.value.fx.typingSpeed).toLong())
                finishThink(thinkId, "diff analizado · 2 archivos · 0.6s")
                streamAgentMarkdown(
                    markdown = "El diff hace tres cosas, en este orden:\n" +
                        "- **Resuelve la ruta real** — `resolve_android_path()` sigue el symlink antes de montar, así SELinux ve el destino verdadero y no un enlace.\n" +
                        "- **Fallback Android 14/15** — con SDK ≥ 34 añade `--bind=/storage/self/primary=/sdcard`, la ruta que el sistema sí expone.\n" +
                        "- **Fallo suave** — un bind sin permisos emite `warn!` y se omite; el arranque de la distro nunca se rompe por un montaje.\n" +
                        "El comportamiento en Debian/proot clásico **no cambia**: las rutas que no son symlinks pasan tal cual.",
                    meta = "⏱ 1.8s · ↑0.3k ↓1.1k · $0.009"
                )
                addUsage(300, 1100, 0.009)
                PiSoundSynth.ok()
            }

            Regex("(test|ejecuta|corre|pasa la suite)").containsMatchIn(q) -> {
                runTestFlow()
            }

            q.contains("chroot") -> {
                _state.update { it.copy(mode = PiMode.PLAN) }
                val thinkId = appendThink("diseñando el modo chroot…")
                delay((750 / _state.value.fx.typingSpeed).toLong())
                finishThink(thinkId, "plan listo · 4 pasos · modo plan activado")
                streamAgentMarkdown(
                    markdown = "## plan: modo chroot (root requerido)\n" +
                        "1. Añadir `enum Backend { Proot, Chroot }` a `launcher.rs` con detección automática de root.\n" +
                        "2. En chroot, montar `/dev`, `/proc` y `/sys` con `mount --bind` real — sin traducción de syscalls.\n" +
                        "3. Reutilizar `resolve_android_path()` para `/sdcard`; en chroot el bind es directo y más rápido.\n" +
                        "4. Tests: `chroot_without_root_falls_back_to_proot` y `bind_sdcard_android14_and_15`.\n" +
                        "He cambiado a **modo plan** — abre la pestaña `entorno` para elegir `proot` o `chroot`.",
                    meta = "⏱ 2.4s · ↑0.5k ↓1.4k · $0.012"
                )
                addUsage(500, 1400, 0.012)
                PiSoundSynth.ok()
            }

            q.contains("commit") -> {
                val verdict = awaitPermission("git add -A && git commit -m \"fix(launcher): resolver binds de /sdcard en Android 14/15\"")
                if (verdict == PermDecision.DENY) {
                    streamAgentMarkdown("De acuerdo — dejo los cambios **sin commitear** en el working tree. Puedes revisarlos con `/diff`.")
                    PiSoundSynth.err()
                    return
                }
                val toolId = uid()
                appendEntry(
                    TermEntry.ToolBlock(
                        id = toolId,
                        kind = ToolKind.BASH,
                        icon = "$",
                        name = "bash",
                        detail = "git commit",
                        badgeText = "running",
                        badgeKind = BadgeKind.RUN,
                        rawOutput = "staging…",
                        isOpen = true
                    )
                )
                delay((950 / _state.value.fx.typingSpeed).toLong())
                _state.update { st ->
                    st.copy(entries = st.entries.map {
                        if (it is TermEntry.ToolBlock && it.id == toolId) {
                            it.copy(
                                badgeText = "✔ ok",
                                badgeKind = BadgeKind.OK,
                                duration = "0.28s",
                                rawOutput = "[main 4f2a9c1] fix(launcher): resolver binds de /sdcard en Android 14/15\n 2 files changed, 43 insertions(+), 2 deletions(-)"
                            )
                        } else it
                    })
                }
                streamAgentMarkdown("Commit **4f2a9c1** creado ✔ — working tree limpio. ¿Lo empujo a `origin/main`?")
                addUsage(200, 400, 0.004)
                PiSoundSynth.chime()
            }

            Regex("(hola|buenas|hey|hi)\\b").containsMatchIn(q) -> {
                streamAgentMarkdown(
                    "Hola. Estoy sobre `~/browknow/core` con el crate Rust `pi_engine` listo para compilar a `libpi_engine.so` (16KB ARM64). Prueba `/env`, `/sh uname -a`, «explica el diff» o `/help`."
                )
                addUsage(100, 300, 0.002)
                PiSoundSynth.ok()
            }

            else -> {
                val thinkId = appendThink("buscando contexto relevante…")
                delay((580 / _state.value.fx.typingSpeed).toLong())
                finishThink(thinkId, "contexto: rust/pi_engine · launcher · tests · 0.5s")
                streamAgentMarkdown(
                    markdown = "Sobre «**${text.take(80)}**»: tengo contexto del motor Rust (`rust/pi_engine/src/launcher.rs`), el puente JNI y la config Android 15.\n" +
                        "Prueba con «explica el diff», «ejecuta los tests», «añade modo chroot», `/env` o `/sh uname -a`.",
                    meta = "⏱ 1.1s · ↑0.2k ↓0.5k · $0.004"
                )
                addUsage(200, 500, 0.004)
                PiSoundSynth.ok()
            }
        }
    }

    private suspend fun runTestFlow() {
        val thinkId = appendThink("preparando la suite de tests…")
        delay((600 / _state.value.fx.typingSpeed).toLong())
        finishThink(thinkId, "listo para ejecutar · requiere permiso")
        val verdict = awaitPermission("cargo test -p pi_engine --all-features")
        if (verdict == PermDecision.DENY) {
            streamAgentMarkdown("Entendido, no ejecuto nada. Puedo **revisar el código en seco** o explicarte cada test — tú decides.")
            PiSoundSynth.err()
            return
        }
        val toolId = uid()
        appendEntry(
            TermEntry.ToolBlock(
                id = toolId,
                kind = ToolKind.BASH,
                icon = "$",
                name = "bash",
                detail = "cargo test -p pi_engine --all-features",
                badgeText = "running",
                badgeKind = BadgeKind.RUN,
                rawOutput = "compiling pi_engine v0.9.4…",
                isOpen = true
            )
        )
        delay((1200 / _state.value.fx.typingSpeed).toLong())
        _state.update { st ->
            st.copy(entries = st.entries.map {
                if (it is TermEntry.ToolBlock && it.id == toolId) {
                    it.copy(
                        badgeText = "✔ 7/7",
                        badgeKind = BadgeKind.OK,
                        duration = "0.42s",
                        rawOutput = TEST_OUTPUT_TEXT
                    )
                } else it
            })
        }
        PiSoundSynth.chime()
        streamAgentMarkdown(
            markdown = "**7/7 tests en verde** ✔ — el bind de `/sdcard` queda cubierto en Android 14/15 y el arranque clásico no cambia.\n" +
                "- `PROOT_NO_SECCOMP=1` activo en SDK ≥ 35\n" +
                "- fallback seguro a proot cuando chroot no tiene root",
            meta = "⏱ 2.1s · ↑0.4k ↓0.9k · $0.008"
        )
        addUsage(400, 900, 0.008)
    }

    private suspend fun awaitPermission(command: String, isRealShell: Boolean = false): PermDecision {
        if (command in _state.value.alwaysAllowedCommands) {
            appendEntry(
                TermEntry.PermissionPrompt(
                    id = uid(),
                    command = command,
                    decision = PermDecision.ALWAYS,
                    isRealShell = isRealShell
                )
            )
            return PermDecision.ALWAYS
        }
        val id = uid()
        val deferred = CompletableDeferred<PermDecision>()
        pendingPermId = id
        pendingPermDeferred = deferred
        appendEntry(
            TermEntry.PermissionPrompt(
                id = id,
                command = command,
                decision = PermDecision.PENDING,
                isRealShell = isRealShell
            )
        )
        return deferred.await()
    }

    private fun appendThink(label: String): String {
        val id = uid()
        appendEntry(TermEntry.ThinkLine(id = id, label = label, done = false))
        return id
    }

    private fun finishThink(id: String, doneLabel: String) {
        _state.update { st ->
            st.copy(entries = st.entries.map {
                if (it is TermEntry.ThinkLine && it.id == id) it.copy(label = doneLabel, done = true)
                else it
            })
        }
    }

    private suspend fun streamAgentMarkdown(markdown: String, meta: String? = null) {
        val id = uid()
        appendEntry(TermEntry.AgentMsg(id = id, markdown = "", isStreaming = true))
        val step = 3
        val speed = _state.value.fx.typingSpeed.coerceIn(0.5f, 3.0f)
        val delayMs = (16f / speed).toLong().coerceAtLeast(6L)
        var i = 0
        while (i < markdown.length) {
            i = (i + step).coerceAtMost(markdown.length)
            val slice = markdown.substring(0, i)
            _state.update { st ->
                st.copy(entries = st.entries.map {
                    if (it is TermEntry.AgentMsg && it.id == id) it.copy(markdown = slice) else it
                })
            }
            delay(delayMs)
        }
        _state.update { st ->
            st.copy(entries = st.entries.map {
                if (it is TermEntry.AgentMsg && it.id == id) {
                    it.copy(markdown = markdown, meta = meta, isStreaming = false)
                } else it
            })
        }
    }

    private fun addUsage(deltaIn: Int, deltaOut: Int, deltaCost: Double) {
        _state.update {
            it.copy(
                tokIn = it.tokIn + deltaIn,
                tokOut = it.tokOut + deltaOut,
                costUsd = it.costUsd + deltaCost,
                exchanges = it.exchanges + 1
            )
        }
    }

    private fun appendEntry(entry: TermEntry) {
        _state.update { it.copy(entries = it.entries + entry) }
    }

    fun buildPaletteActions(): List<PaletteAction> {
        val themeActions = PiThemeId.entries.map { id ->
            PaletteAction(
                id = "theme_${id.key}",
                icon = "◉",
                label = "Tema: ${id.label}",
                hint = "tema",
                onExecute = { applyTheme(id) }
            )
        }
        return themeActions + listOf(
            PaletteAction("export_json", "↓", "Exportar tema (JSON)", "compartir") { exportThemeJson() },
            PaletteAction("copy_css", "⧉", "Copiar variables CSS", "portapapeles") { copyCssVars() },
            PaletteAction("copy_ansi", "▦", "Copiar paleta ANSI-16", "portapapeles") { copyAnsi16() },
            PaletteAction("open_env", "◫", "Abrir Entorno Linux (proot/chroot)", "android 15") { selectTab(PiTab.ENTORNO) },
            PaletteAction("open_console", "⚙", "Abrir Consola de Diseño", "crt/fx") { setConsoleSheetOpen(true) },
            PaletteAction("random", "⚄", "Aleatorizar diseño", "diseño") { randomizeDesign() },
            PaletteAction("reset", "↺", "Restablecer diseño", "diseño") { resetDesign() },
            PaletteAction("clear", "✦", "Limpiar sesión", "⌃L") { clearSession() },
            PaletteAction("compact", "⧉", "Compactar contexto", "/compact") { compactSession() },
            PaletteAction("mode", "●", "Alternar modo plan / build", "modo") { toggleMode() },
            PaletteAction(
                "sound",
                "♪",
                if (_state.value.fx.sound) "Silenciar todo" else "Activar sonido",
                "audio"
            ) { toggleSound() },
            PaletteAction("help", "ℹ", "Ayuda de comandos", "/help") { submit("/help") },
            PaletteAction("interrupt", "⏹", "Interrumpir generación", "esc") { interrupt() }
        )
    }

    private fun buildSeedEntries(rustLoaded: Boolean): List<TermEntry> = listOf(
        TermEntry.Banner(
            engineStatus = if (rustLoaded) "Rust JNI (libpi_engine.so)" else "Kotlin Mirror · listo para .so"
        ),
        TermEntry.UserMsg(
            id = "seed_u1",
            text = "el lanzador proot falla al montar /sdcard en Android 14/15. arréglalo y añade tests",
            time = "14:02"
        ),
        TermEntry.ThinkLine(
            id = "seed_th1",
            label = "rastreó el launcher · 3 archivos relevantes · 1.2s",
            done = true
        ),
        TermEntry.ToolBlock(
            id = "seed_read",
            kind = ToolKind.READ,
            icon = "◫",
            name = "read",
            detail = "rust/pi_engine/src/launcher.rs",
            badgeText = "✔ 214 líneas",
            badgeKind = BadgeKind.OK,
            duration = "0.3s",
            codeLines = listOf(
                CodeLine(41, "fn build_args(cfg: &Config) -> Vec<String> {"),
                CodeLine(42, "    let mut args = vec![\"-r\".into(), cfg.rootfs.clone()];"),
                CodeLine(43, "    for path in &cfg.binds {"),
                CodeLine(44, "        args.push(format!(\"--bind={}\", path));"),
                CodeLine(45, "    }"),
                CodeLine(46, "    args.push(\"--kill-on-exit\".into());"),
                CodeLine(47, "    args"),
                CodeLine(48, "}")
            ),
            isOpen = false
        ),
        TermEntry.ToolBlock(
            id = "seed_rg",
            kind = ToolKind.BASH,
            icon = "$",
            name = "bash",
            detail = "rg -n \"bind|sdcard\" src/launcher tests",
            badgeText = "✔ 6 matches",
            badgeKind = BadgeKind.OK,
            duration = "0.1s",
            rawOutput = "src/launcher/proot.rs\n  43: for path in &cfg.binds {\n  44: args.push(format!(\"--bind={}\", path));\nsrc/launcher/config.rs\n  18: pub binds: Vec<String>,\n  52: binds: vec![\"/sdcard\".into(), \"/dev\".into(), \"/proc\".into()],\ntests/proot_mount.rs\n   9: fn bind_sdcard() { /* sin cobertura android 14/15 */ }",
            isOpen = false
        ),
        TermEntry.AgentMsg(
            id = "seed_a1",
            markdown = "Encontré el fallo: `build_args` monta `/sdcard` tal cual, pero en Android 14/15 ese path es un **symlink** y SELinux rechaza el bind sin resolver. Voy a resolver la ruta real, añadir el fallback a `/storage/self/primary` y cubrirlo con tests."
        ),
        TermEntry.ToolBlock(
            id = "seed_edit1",
            kind = ToolKind.EDIT,
            icon = "✎",
            name = "edit",
            detail = "rust/pi_engine/src/launcher.rs",
            badgeText = "+9 −2",
            badgeKind = BadgeKind.DIFF,
            duration = "aplicado",
            diffLines = listOf(
                DiffLine(DiffLineKind.HUNK, "@@", "@@ -41,8 +41,15 @@ fn build_args(cfg: &Config)"),
                DiffLine(DiffLineKind.CTX, " ", "let mut args = vec![\"-r\".into(), cfg.rootfs.clone()];"),
                DiffLine(DiffLineKind.DEL, "−", "for path in &cfg.binds {"),
                DiffLine(DiffLineKind.DEL, "−", "    args.push(format!(\"--bind={}\", path));"),
                DiffLine(DiffLineKind.DEL, "−", "}"),
                DiffLine(DiffLineKind.ADD, "+", "for path in &cfg.binds {"),
                DiffLine(DiffLineKind.ADD, "+", "    let real = resolve_android_path(path, cfg.sdk_int);"),
                DiffLine(DiffLineKind.ADD, "+", "    args.push(format!(\"--bind={}={}\", real.display(), path));"),
                DiffLine(DiffLineKind.ADD, "+", "}"),
                DiffLine(DiffLineKind.ADD, "+", "if cfg.sdk_int >= 34 {"),
                DiffLine(DiffLineKind.ADD, "+", "    args.push(\"--bind=/storage/self/primary=/sdcard\".into());"),
                DiffLine(DiffLineKind.ADD, "+", "}"),
                DiffLine(DiffLineKind.CTX, " ", "args.push(\"--kill-on-exit\".into());")
            ),
            copyPayload = "@@ -41,8 +41,15 @@ fn build_args\n- args.push(format!(\"--bind={}\", path));\n+ let real = resolve_android_path(path, cfg.sdk_int);\n+ args.push(format!(\"--bind={}={}\", real.display(), path));\n+ args.push(\"--bind=/storage/self/primary=/sdcard\".into());",
            isOpen = true
        ),
        TermEntry.ToolBlock(
            id = "seed_edit2",
            kind = ToolKind.EDIT,
            icon = "✎",
            name = "edit",
            detail = "tests/proot_mount.rs",
            badgeText = "+34 −0",
            badgeKind = BadgeKind.DIFF,
            duration = "aplicado",
            codeLines = listOf(
                CodeLine(12, "#[test]"),
                CodeLine(13, "fn bind_sdcard_android14_and_15() {"),
                CodeLine(14, "    let cfg = Config::android(35);"),
                CodeLine(15, "    let args = build_args(&cfg);"),
                CodeLine(16, "    assert!(args.contains(&\"--bind=/storage/self/primary=/sdcard\".into()));"),
                CodeLine(17, "}")
            ),
            isOpen = false
        ),
        TermEntry.PermissionPrompt(
            id = "seed_perm",
            command = "cargo test -p pi_engine",
            decision = PermDecision.ALLOW
        ),
        TermEntry.ToolBlock(
            id = "seed_test",
            kind = ToolKind.BASH,
            icon = "$",
            name = "bash",
            detail = "cargo test -p pi_engine",
            badgeText = "✔ 7/7",
            badgeKind = BadgeKind.OK,
            duration = "0.42s",
            rawOutput = TEST_OUTPUT_TEXT,
            isOpen = true
        ),
        TermEntry.AgentMsg(
            id = "seed_a2",
            markdown = "Listo. `/sdcard` ya monta en Android 14/15 ✔\n- `resolve_android_path()` resuelve symlinks antes del bind\n- fallback a `/storage/self/primary` cuando SDK ≥ 34\n- `PROOT_NO_SECCOMP=1` automático en Android 15 (API 35+)\n- **7/7 tests** en verde · sin regresiones\n¿Preparo el commit? `fix(launcher): resolver binds de /sdcard en Android 14/15`",
            meta = "⏱ 12.4s · ↑1.2k ↓3.8k tokens · $0.041"
        )
    )

    companion object {
        private const val TEST_OUTPUT_TEXT =
            "   compiling pi_engine v0.9.4\n" +
                "   running 7 tests\n" +
                "test launcher::bind_sdcard_android14_and_15 ... ok\n" +
                "test launcher::chroot_without_root_falls_back . ok\n" +
                "test mounts::bind_dev_proc .................... ok\n" +
                "test mounts::rootfs_debian_arm64 .............. ok\n" +
                "test mounts::kill_on_exit ..................... ok\n" +
                "test config::defaults_android15 ............... ok\n" +
                "test config::page_size_16kb_elf ............... ok\n\n" +
                "test result: ok. 7 passed; 0 failed · finished in 0.42s"
    }
}
