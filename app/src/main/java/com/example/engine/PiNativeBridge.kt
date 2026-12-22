package com.example.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Puente JNI hacia libpi_engine.so (crate Rust en /rust/pi_engine).
 * Si la librería nativa ARM64 aún no se ha compilado en jniLibs/,
 * cae automáticamente al motor espejo en Kotlin sin romper la app.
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

    fun getEngineMetaSummary(): String {
        if (isNativeLoaded) {
            return runCatching {
                val obj = JSONObject(nativeEngineVersion())
                "pi ${obj.optString("version")} · ${obj.optString("edition")} · ${obj.optString("target_arch")} (${obj.optInt("page_size_aligned_kb")}KB align)"
            }.getOrElse { "pi v0.9.4 · rust-jni" }
        }
        return "pi v0.9.4 · kotlin-mirror (listo para libpi_engine.so)"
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
}
