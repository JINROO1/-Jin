package com.example.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class PtyMode(val key: String, val label: String) {
    ANDROID_SH("sh", "Android sh"),
    PROOT_LINUX("proot", "PRoot Linux"),
    CHROOT_ROOT("chroot", "CHRoot (root)")
}

data class PtyUiState(
    val running: Boolean = false,
    val mode: PtyMode = PtyMode.ANDROID_SH,
    val pid: Int = -1,
    val renderTick: Long = 0L,
    val altScreenActive: Boolean = false,
    val appCursorKeys: Boolean = false,
    val mouseTrackingEnabled: Boolean = false,
    val lastHyperlinkUrl: String = "",
    val title: String = "",
    val statusLine: String = "sin sesión activa",
    val rows: Int = 28,
    val cols: Int = 64
)

/**
 * Controlador de sesión PTY interactiva respaldado por el motor POSIX en Rust
 * (libpi_engine.so) + emulador real VT100/xterm-256color (Vt100TerminalBuffer).
 */
class PtySessionController(private val scope: CoroutineScope) {

    val terminalBuffer = Vt100TerminalBuffer(initialRows = 28, initialCols = 64)

    private val _state = MutableStateFlow(PtyUiState())
    val state: StateFlow<PtyUiState> = _state.asStateFlow()

    private var masterFd: Int = -1
    private var childPid: Int = -1
    private var readerJob: Job? = null
    private var onRunningChanged: ((Boolean, String) -> Unit)? = null

    fun setRunningListener(listener: (Boolean, String) -> Unit) {
        onRunningChanged = listener
    }

    fun start(
        mode: PtyMode,
        diag: LinuxEnvDiagnostics,
        launchPlan: LaunchPlan?,
        distro: LinuxDistro
    ): Boolean {
        stop()
        val rows = _state.value.rows
        val cols = _state.value.cols

        val spawnReq = when (mode) {
            PtyMode.ANDROID_SH -> {
                Triple(
                    "/system/bin/sh",
                    listOf("-i"),
                    listOf(
                        "HOME" to diag.workspaceDir,
                        "TERM" to "xterm-256color",
                        "COLORTERM" to "truecolor",
                        "LANG" to "C.UTF-8",
                        "PS1" to "\u001B[1;32mandroid\u001B[0m\$ ",
                        "PATH" to "/system/bin:/system/xbin:/vendor/bin"
                    )
                )
            }
            PtyMode.PROOT_LINUX -> {
                if (!diag.prootBinaryPresent || !diag.loaderBinaryPresent) {
                    emitLocalError("libproot.so o libproot_loader.so no están en nativeLibraryDir")
                    return false
                }
                if (!diag.rootfsInstalled) {
                    emitLocalError("rootfs ${distro.key} aún no instalado — ve a «entorno» e instala Alpine/Ubuntu/Debian")
                    return false
                }
                val plan = if (launchPlan != null && launchPlan.executable.endsWith("libproot.so")) {
                    launchPlan
                } else {
                    PiNativeBridge.buildLaunchPlan(
                        backend = LinuxBackend.PROOT,
                        distro = distro,
                        diag = diag,
                        binds = listOf("/sdcard", "/dev", "/proc", "/sys", "/tmp"),
                        link2Symlink = true,
                        killOnExit = true
                    )
                }
                Triple(plan.executable, plan.args, plan.env)
            }
            PtyMode.CHROOT_ROOT -> {
                if (!diag.hasRoot) {
                    emitLocalError("chroot requiere acceso root (su/Magisk/KernelSU no detectado)")
                    return false
                }
                if (!diag.rootfsInstalled) {
                    emitLocalError("rootfs ${distro.key} aún no instalado — ve a «entorno» e instala Alpine/Ubuntu/Debian")
                    return false
                }
                val plan = if (launchPlan != null && !launchPlan.executable.endsWith("libproot.so")) {
                    launchPlan
                } else {
                    PiNativeBridge.buildLaunchPlan(
                        backend = LinuxBackend.CHROOT,
                        distro = distro,
                        diag = diag,
                        binds = listOf("/sdcard", "/dev", "/proc", "/sys", "/tmp"),
                        link2Symlink = true,
                        killOnExit = true
                    )
                }
                Triple(plan.executable, plan.args, plan.env)
            }
        }

        val (program, args, env) = spawnReq
        val spawned = PiNativeBridge.ptySpawn(program, args, env, diag.workspaceDir, rows, cols)
        if (!spawned.ok) {
            emitLocalError("error iniciando PTY (${mode.label}): ${spawned.error}")
            return false
        }

        masterFd = spawned.masterFd
        childPid = spawned.pid
        terminalBuffer.resize(rows, cols)
        terminalBuffer.reset()
        terminalBuffer.feed("\u001B[32m[PTY VT100/xterm-256color · ${mode.label} · pid=${spawned.pid} · ${cols}x${rows}]\u001B[0m\r\n")
        bumpRender(
            running = true,
            mode = mode,
            pid = spawned.pid,
            statusLine = "conectado · ${mode.label} (pid ${spawned.pid})"
        )
        onRunningChanged?.invoke(true, "PTY ${mode.label} (pid ${spawned.pid})")

        readerJob = scope.launch(Dispatchers.IO) {
            while (isActive && masterFd >= 0) {
                val chunk = PiNativeBridge.ptyRead(masterFd, 8192, 50)
                if (chunk.data.isNotEmpty()) {
                    terminalBuffer.feed(chunk.data)
                    bumpRender()
                }
                if (chunk.eof) {
                    val code = PiNativeBridge.ptyClose(masterFd, childPid)
                    masterFd = -1
                    childPid = -1
                    terminalBuffer.feed("\r\n\u001B[33m[sesión cerrada · código $code]\u001B[0m\r\n")
                    bumpRender(running = false, pid = -1, statusLine = "cerrada (código $code)")
                    onRunningChanged?.invoke(false, "")
                    break
                }
                if (chunk.data.isEmpty()) {
                    delay(10L)
                }
            }
        }
        return true
    }

    fun sendLine(line: String) {
        sendRaw(line + "\r")
    }

    fun sendArrow(direction: Char) {
        val prefix = if (terminalBuffer.appCursorKeys) "\u001BO" else "\u001B["
        sendRaw("$prefix$direction")
    }

    fun sendRaw(data: String) {
        val fd = masterFd
        if (fd < 0) return
        scope.launch(Dispatchers.IO) {
            PiNativeBridge.ptyWrite(fd, data)
        }
    }

    fun resize(rows: Int, cols: Int) {
        val r = rows.coerceIn(10, 120)
        val c = cols.coerceIn(24, 200)
        terminalBuffer.resize(r, c)
        _state.update { it.copy(rows = r, cols = c, renderTick = it.renderTick + 1) }
        val fd = masterFd
        if (fd >= 0) {
            scope.launch(Dispatchers.IO) {
                PiNativeBridge.ptyResize(fd, r, c)
            }
        }
    }

    fun clearOutput() {
        terminalBuffer.clearAll()
        bumpRender()
    }

    fun getPlainText(): String = terminalBuffer.getPlainText()

    fun stop() {
        readerJob?.cancel()
        readerJob = null
        val wasRunning = masterFd >= 0 || childPid > 0
        if (wasRunning) {
            val fd = masterFd
            val pid = childPid
            masterFd = -1
            childPid = -1
            scope.launch(Dispatchers.IO) {
                PiNativeBridge.ptyClose(fd, pid)
            }
        }
        bumpRender(running = false, pid = -1, statusLine = "sin sesión activa")
        if (wasRunning) onRunningChanged?.invoke(false, "")
    }

    private fun emitLocalError(msg: String) {
        terminalBuffer.feed("\u001B[31m⚠ $msg\u001B[0m\r\n")
        bumpRender(running = false, statusLine = msg)
    }

    private fun bumpRender(
        running: Boolean? = null,
        mode: PtyMode? = null,
        pid: Int? = null,
        statusLine: String? = null
    ) {
        _state.update { cur ->
            cur.copy(
                running = running ?: cur.running,
                mode = mode ?: cur.mode,
                pid = pid ?: cur.pid,
                statusLine = statusLine ?: cur.statusLine,
                altScreenActive = terminalBuffer.isAltScreenActive(),
                appCursorKeys = terminalBuffer.appCursorKeys,
                mouseTrackingEnabled = terminalBuffer.mouseTrackingEnabled,
                lastHyperlinkUrl = terminalBuffer.lastHyperlinkUrl,
                title = terminalBuffer.windowTitle,
                renderTick = cur.renderTick + 1
            )
        }
    }
}
