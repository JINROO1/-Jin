package com.example.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Puente JNI completo hacia libpi_engine.so (crate Rust en /rust/pi_engine).
 * Expone el planificador proot/chroot, PTY POSIX nativo, herramientas de archivos
 * confinadas al workspace, estimación de tokens y compactación de sesiones.
 */
object PiNativeBridge {
    val isNativeLoaded: Boolean = try {
        System.loadLibrary("pi_engine")
        true
    } catch (_: Throwable) {
        false
    }

    val engineLabel: String
        get() = if (isNativeLoaded) "Rust JNI (libpi_engine.so)" else "Kotlin Mirror (sin .so)"

    @JvmStatic
    private external fun nativeEngineVersion(): String

    @JvmStatic
    private external fun nativeBuildLaunchPlan(configJson: String): String

    @JvmStatic
    private external fun nativePtySpawn(configJson: String): String

    @JvmStatic
    private external fun nativePtyRead(masterFd: Int, maxBytes: Int, timeoutMs: Int): String

    @JvmStatic
    private external fun nativePtyWrite(masterFd: Int, data: String): Int

    @JvmStatic
    private external fun nativePtyResize(masterFd: Int, rows: Int, cols: Int): Boolean

    @JvmStatic
    private external fun nativePtyClose(masterFd: Int, pid: Int): Int

    @JvmStatic
    private external fun nativeExecuteTool(requestJson: String): String

    @JvmStatic
    private external fun nativeEstimateTokens(text: String): Int

    @JvmStatic
    private external fun nativeCompactSession(messagesJson: String): String

    fun getEngineMetaSummary(): String {
        if (isNativeLoaded) {
            return runCatching {
                val obj = JSONObject(nativeEngineVersion())
                "pi ${obj.optString("version")} · ${obj.optString("edition")} · ${obj.optString("target_arch")} (${obj.optInt("page_size_aligned_kb")}KB align)"
            }.getOrElse { "pi v0.9.4 · rust-jni" }
        }
        return "pi v0.9.4 · kotlin-mirror"
    }

    fun buildLaunchPlan(
        backend: LinuxBackend,
        distro: LinuxDistro,
        diag: LinuxEnvDiagnostics,
        binds: List<String>,
        link2Symlink: Boolean,
        killOnExit: Boolean
    ): LaunchPlan {
        if (isNativeLoaded) {
            val payload = JSONObject().apply {
                put("backend", backend.key)
                put("rootfs", diag.rootfsDir)
                put("native_lib_dir", diag.nativeLibDir)
                put("tmp_dir", diag.tmpDir)
                put("shell", distro.shell)
                put("sdk_int", diag.sdkInt)
                put("has_root", diag.hasRoot)
                put("binds", JSONArray(binds))
                put("kill_on_exit", killOnExit)
                put("link2symlink", link2Symlink)
                if (diag.suPath != null) put("su_path", diag.suPath)
            }.toString()
            val parsed = runCatching {
                val res = JSONObject(nativeBuildLaunchPlan(payload))
                if (res.has("error")) null
                else {
                    val argsArr = res.getJSONArray("args")
                    val args = (0 until argsArr.length()).map { argsArr.getString(it) }
                    val envArr = res.getJSONArray("env")
                    val env = (0 until envArr.length()).map { idx ->
                        val pair = envArr.getJSONArray(idx)
                        pair.getString(0) to pair.getString(1)
                    }
                    val warnArr = res.getJSONArray("warnings")
                    val warnings = (0 until warnArr.length()).map { warnArr.getString(it) }
                    LaunchPlan(
                        executable = res.getString("executable"),
                        args = args,
                        env = env,
                        warnings = warnings,
                        usedNativeRust = true
                    )
                }
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return AndroidLinuxEnv.buildLaunchPlanFallback(
            backend = backend,
            distro = distro,
            diag = diag,
            binds = binds,
            link2Symlink = link2Symlink,
            killOnExit = killOnExit
        )
    }

    // ---------- PTY POSIX ----------

    data class PtySpawnResult(val ok: Boolean, val pid: Int = -1, val masterFd: Int = -1, val error: String = "")
    data class PtyReadResult(val ok: Boolean, val eof: Boolean, val data: String)

    fun ptySpawn(
        program: String,
        args: List<String>,
        env: List<Pair<String, String>>,
        cwd: String,
        rows: Int,
        cols: Int
    ): PtySpawnResult {
        if (!isNativeLoaded) {
            return PtySpawnResult(ok = false, error = "libpi_engine.so no está cargado en este dispositivo")
        }
        val payload = JSONObject().apply {
            put("program", program)
            put("args", JSONArray(args))
            put("env", JSONArray(env.map { (k, v) -> JSONArray(listOf(k, v)) }))
            put("cwd", cwd)
            put("rows", rows)
            put("cols", cols)
        }.toString()
        return runCatching {
            val res = JSONObject(nativePtySpawn(payload))
            PtySpawnResult(
                ok = res.optBoolean("ok", false),
                pid = res.optInt("pid", -1),
                masterFd = res.optInt("master_fd", -1),
                error = res.optString("error", "")
            )
        }.getOrElse {
            PtySpawnResult(ok = false, error = it.message ?: "error en nativePtySpawn")
        }
    }

    fun ptyRead(masterFd: Int, maxBytes: Int = 8192, timeoutMs: Int = 60): PtyReadResult {
        if (!isNativeLoaded || masterFd < 0) return PtyReadResult(ok = false, eof = true, data = "")
        return runCatching {
            val res = JSONObject(nativePtyRead(masterFd, maxBytes, timeoutMs))
            PtyReadResult(
                ok = res.optBoolean("ok", false),
                eof = res.optBoolean("eof", false),
                data = res.optString("data", "")
            )
        }.getOrElse {
            PtyReadResult(ok = false, eof = true, data = "")
        }
    }

    fun ptyWrite(masterFd: Int, data: String): Int {
        if (!isNativeLoaded || masterFd < 0) return -1
        return runCatching { nativePtyWrite(masterFd, data) }.getOrDefault(-1)
    }

    fun ptyResize(masterFd: Int, rows: Int, cols: Int): Boolean {
        if (!isNativeLoaded || masterFd < 0) return false
        return runCatching { nativePtyResize(masterFd, rows, cols) }.getOrDefault(false)
    }

    fun ptyClose(masterFd: Int, pid: Int): Int {
        if (!isNativeLoaded) return -1
        return runCatching { nativePtyClose(masterFd, pid) }.getOrDefault(-1)
    }

    // ---------- Herramientas de workspace ----------

    fun executeWorkspaceTool(request: JSONObject): JSONObject {
        if (isNativeLoaded) {
            return runCatching {
                JSONObject(nativeExecuteTool(request.toString()))
            }.getOrElse {
                JSONObject().put("ok", false).put("error", it.message ?: "jni tool error")
            }
        }
        return executeWorkspaceToolFallback(request)
    }

    private fun executeWorkspaceToolFallback(req: JSONObject): JSONObject {
        val base = File(req.optString("base_dir")).canonicalFile
        val tool = req.optString("tool")
        val rel = req.optString("path", ".").trimStart('/')
        if (rel.contains("..")) {
            return JSONObject().put("ok", false).put("error", "ruta rechazada: '..' no permitido")
        }
        return when (tool) {
            "read_file" -> {
                val f = File(base, rel).canonicalFile
                if (!f.path.startsWith(base.path)) return JSONObject().put("ok", false).put("error", "fuera de workspace")
                if (!f.isFile) return JSONObject().put("ok", false).put("error", "archivo no encontrado")
                val text = f.readLines().take(250).mapIndexed { i, l -> "${i + 1}: $l" }.joinToString("\n")
                JSONObject().put("ok", true).put("path", rel).put("content", text)
            }
            "write_file" -> {
                val f = File(base, rel).canonicalFile
                if (!f.path.startsWith(base.path)) return JSONObject().put("ok", false).put("error", "fuera de workspace")
                f.parentFile?.mkdirs()
                f.writeText(req.optString("content"))
                JSONObject().put("ok", true).put("path", rel)
            }
            "list_files" -> {
                val list = base.walkTopDown().maxDepth(3).filter { it != base }.take(120)
                    .map { it.relativeTo(base).path }.toList()
                JSONObject().put("ok", true).put("count", list.size).put("entries", JSONArray(list))
            }
            else -> JSONObject().put("ok", false).put("error", "herramienta no disponible sin libpi_engine.so")
        }
    }

    fun estimateTokens(text: String): Int {
        if (isNativeLoaded) {
            return runCatching { nativeEstimateTokens(text) }.getOrDefault((text.length + 3) / 4)
        }
        return ((text.length + 3) / 4).coerceAtLeast(if (text.isBlank()) 0 else 1)
    }

    fun compactMessages(messages: List<Pair<String, String>>): JSONObject {
        val arr = JSONArray()
        messages.forEach { (role, content) ->
            arr.put(JSONObject().put("role", role).put("content", content))
        }
        if (isNativeLoaded) {
            return runCatching {
                JSONObject(nativeCompactSession(arr.toString()))
            }.getOrElse {
                JSONObject().put("ok", false).put("error", it.message ?: "error")
            }
        }
        val before = messages.sumOf { estimateTokens(it.second) }
        val summary = "Resumen compacto (${messages.size} mensajes, ~$before tok)"
        return JSONObject()
            .put("ok", true)
            .put("before_tokens", before)
            .put("after_tokens", estimateTokens(summary))
            .put("summary", summary)
    }
}
