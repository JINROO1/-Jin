package com.example.engine

import android.content.Context
import android.os.Build
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

object AndroidLinuxEnv {

    private val suPaths = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/system/sd/xbin/su",
        "/data/local/xbin/su",
        "/data/local/bin/su"
    )

    fun inspect(
        context: Context,
        distro: LinuxDistro,
        workspaceDirOverride: String? = null
    ): LinuxEnvDiagnostics {
        val nativeLibDir = context.applicationInfo.nativeLibraryDir ?: "/data/app/lib/arm64"
        val workspaceDir = workspaceDirOverride
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?.apply { mkdirs() }
            ?: File(context.filesDir, "workspace").apply { mkdirs() }
        val rootfsDir = File(context.filesDir, "rootfs/${distro.key}")
        val tmpDir = File(context.cacheDir, "proot_tmp").apply { mkdirs() }

        val pageSize = runCatching { Os.sysconf(OsConstants._SC_PAGE_SIZE) }.getOrDefault(4096L)
        val rootDetection = detectRoot()
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()

        return LinuxEnvDiagnostics(
            sdkInt = Build.VERSION.SDK_INT,
            androidRelease = Build.VERSION.RELEASE ?: "?",
            primaryAbi = abis.firstOrNull() ?: "desconocida",
            supportedAbis = abis,
            pageSizeBytes = pageSize,
            is16KbReady = pageSize >= 16384L || Build.VERSION.SDK_INT >= 35,
            nativeLibDir = nativeLibDir,
            workspaceDir = workspaceDir.absolutePath,
            rootfsDir = rootfsDir.absolutePath,
            tmpDir = tmpDir.absolutePath,
            hasRoot = rootDetection.first,
            rootMethod = rootDetection.second,
            rustSoLoaded = PiNativeBridge.isNativeLoaded,
            prootBinaryPresent = File(nativeLibDir, "libproot.so").exists(),
            loaderBinaryPresent = File(nativeLibDir, "libproot_loader.so").exists(),
            rootfsInstalled = File(rootfsDir, "bin/sh").exists() || File(rootfsDir, "usr/bin/sh").exists(),
            suPath = rootDetection.third
        )
    }

    private fun detectRoot(): Triple<Boolean, String, String?> {
        val su = suPaths.firstOrNull { File(it).exists() }
        val magisk = listOf("/data/adb/magisk", "/sbin/.magisk").any { File(it).exists() }
        if (magisk) return Triple(true, "Magisk", su ?: "/system/bin/su")
        val ksu = File("/data/adb/ksu").exists()
        if (ksu) return Triple(true, "KernelSU", su ?: "/system/bin/su")
        val apatch = File("/data/adb/ap").exists()
        if (apatch) return Triple(true, "APatch", su ?: "/system/bin/su")
        if (su != null) return Triple(true, "su ($su)", su)
        return Triple(false, "no detectado", null)
    }

    fun buildLaunchPlanFallback(
        backend: LinuxBackend,
        distro: LinuxDistro,
        diag: LinuxEnvDiagnostics,
        binds: List<String>,
        link2Symlink: Boolean,
        killOnExit: Boolean
    ): LaunchPlan {
        val warnings = mutableListOf<String>()
        val env = mutableListOf(
            "HOME" to "/root",
            "TERM" to "xterm-256color",
            "COLORTERM" to "truecolor",
            "LANG" to "C.UTF-8",
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
        )

        val effectiveBackend = if (backend == LinuxBackend.CHROOT && !diag.hasRoot) {
            warnings += "chroot requiere root; fallback automático a proot"
            LinuxBackend.PROOT
        } else {
            backend
        }

        return if (effectiveBackend == LinuxBackend.PROOT) {
            env += "PROOT_TMP_DIR" to diag.tmpDir
            env += "PROOT_LOADER" to "${diag.nativeLibDir}/libproot_loader.so"
            if (diag.sdkInt >= 35) {
                env += "PROOT_NO_SECCOMP" to "1"
            }
            if (!diag.prootBinaryPresent) {
                warnings += "libproot.so aún no empaquetado en jniLibs/${diag.primaryAbi}"
            }
            if (!diag.rootfsInstalled) {
                warnings += "rootfs ${distro.label} no extraído todavía en files/rootfs/${distro.key}"
            }
            val args = mutableListOf("-0")
            if (link2Symlink) args += "--link2symlink"
            if (killOnExit) args += "--kill-on-exit"
            args += listOf("-r", diag.rootfsDir, "-w", "/root")
            binds.forEach { bind ->
                if (bind == "/sdcard" && diag.sdkInt >= 34) {
                    args += "--bind=/storage/self/primary=/sdcard"
                } else {
                    args += "--bind=$bind=$bind"
                }
            }
            val effectiveShell = if (File(diag.rootfsDir, distro.shell.removePrefix("/")).exists()) {
                distro.shell
            } else {
                "/bin/sh"
            }
            args += listOf(effectiveShell, "-l")
            LaunchPlan(
                executable = "${diag.nativeLibDir}/libproot.so",
                args = args,
                env = env,
                warnings = warnings,
                usedNativeRust = false
            )
        } else {
            val scriptParts = mutableListOf(
                "ROOTFS='${diag.rootfsDir}'",
                "mkdir -p \"\$ROOTFS/dev\" \"\$ROOTFS/proc\" \"\$ROOTFS/sys\" \"\$ROOTFS/tmp\"",
                "mount --bind /dev \"\$ROOTFS/dev\" 2>/dev/null || true",
                "mount -t proc proc \"\$ROOTFS/proc\" 2>/dev/null || true",
                "mount -t sysfs sys \"\$ROOTFS/sys\" 2>/dev/null || true"
            )
            binds.filterNot { it in listOf("/dev", "/proc", "/sys", "/tmp") }.forEach { bind ->
                val src = if (bind == "/sdcard" && diag.sdkInt >= 34) "/storage/self/primary" else bind
                scriptParts += "mkdir -p \"\$ROOTFS$bind\" && mount --bind '$src' \"\$ROOTFS$bind\" 2>/dev/null || true"
            }
            val effectiveShell = if (File(diag.rootfsDir, distro.shell.removePrefix("/")).exists()) {
                distro.shell
            } else {
                "/bin/sh"
            }
            scriptParts += "exec chroot \"\$ROOTFS\" /usr/bin/env -i HOME=/root TERM=xterm-256color PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin $effectiveShell -l"
            val suExe = diag.suPath ?: "/system/bin/su"
            LaunchPlan(
                executable = suExe,
                args = listOf("-c", scriptParts.joinToString(" && ")),
                env = env,
                warnings = warnings,
                usedNativeRust = false
            )
        }
    }

    data class ShellResult(
        val exitCode: Int,
        val output: String,
        val durationMs: Long
    )

    suspend fun executeShell(command: String, workDir: String): ShellResult =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            try {
                val pb = ProcessBuilder("sh", "-c", command)
                    .directory(File(workDir).apply { mkdirs() })
                    .redirectErrorStream(true)
                val proc = pb.start()
                val finished = proc.waitFor(8, TimeUnit.SECONDS)
                val out = proc.inputStream.bufferedReader().use { it.readText() }
                    .trimEnd()
                    .take(6000)
                if (!finished) {
                    proc.destroyForcibly()
                    ShellResult(
                        exitCode = 124,
                        output = "$out\n[timeout 8s alcanzado]".trim(),
                        durationMs = System.currentTimeMillis() - start
                    )
                } else {
                    ShellResult(
                        exitCode = proc.exitValue(),
                        output = out.ifBlank { "(sin salida · código ${proc.exitValue()})" },
                        durationMs = System.currentTimeMillis() - start
                    )
                }
            } catch (e: Exception) {
                ShellResult(
                    exitCode = -1,
                    output = "error ejecutando sh: ${e.message}",
                    durationMs = System.currentTimeMillis() - start
                )
            }
        }

    suspend fun executeProotSelfCheck(diag: LinuxEnvDiagnostics): ShellResult =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            val prootFile = File(diag.nativeLibDir, "libproot.so")
            val loaderFile = File(diag.nativeLibDir, "libproot_loader.so")
            if (!prootFile.exists()) {
                return@withContext ShellResult(
                    exitCode = 127,
                    output = "libproot.so no encontrado en ${diag.nativeLibDir}",
                    durationMs = System.currentTimeMillis() - start
                )
            }
            try {
                val pb = ProcessBuilder(prootFile.absolutePath, "--version")
                    .redirectErrorStream(true)
                val env = pb.environment()
                env["PROOT_TMP_DIR"] = diag.tmpDir
                env["PROOT_LOADER"] = loaderFile.absolutePath
                if (diag.sdkInt >= 35) env["PROOT_NO_SECCOMP"] = "1"
                val proc = pb.start()
                val finished = proc.waitFor(6, TimeUnit.SECONDS)
                val out = proc.inputStream.bufferedReader().use { it.readText() }.trimEnd().take(4000)
                if (!finished) {
                    proc.destroyForcibly()
                    ShellResult(124, "$out\n[timeout 6s]".trim(), System.currentTimeMillis() - start)
                } else {
                    ShellResult(proc.exitValue(), out.ifBlank { "(sin salida · código ${proc.exitValue()})" }, System.currentTimeMillis() - start)
                }
            } catch (e: Exception) {
                ShellResult(-1, "error ejecutando libproot.so: ${e.message}", System.currentTimeMillis() - start)
            }
        }

    fun buildRootfsProcessBuilder(
        plan: LaunchPlan,
        command: String
    ): ProcessBuilder {
        val cmdArgs = mutableListOf(plan.executable)
        if (plan.executable.endsWith("libproot.so")) {
            val baseArgs = plan.args.dropLast(1) // quita "-l" o "--login"
            cmdArgs.addAll(baseArgs)
            cmdArgs.add("-c")
            cmdArgs.add(command)
        } else {
            // chroot vía su -c
            val escaped = command.replace("'", "'\"'\"'")
            if (plan.args.size >= 2 && plan.args[0] == "-c") {
                val script = plan.args[1]
                val subCmd = when {
                    script.endsWith("-l") -> script.removeSuffix("-l") + "-c '$escaped'"
                    script.endsWith("--login") -> script.removeSuffix("--login") + "-c '$escaped'"
                    else -> "$script -c '$escaped'"
                }
                cmdArgs.add("-c")
                cmdArgs.add(subCmd)
            } else {
                cmdArgs.addAll(plan.args)
            }
        }
        val pb = ProcessBuilder(cmdArgs).redirectErrorStream(true)
        val env = pb.environment()
        plan.env.forEach { (k, v) -> env[k] = v }
        return pb
    }

    suspend fun executeInRootfs(
        plan: LaunchPlan,
        command: String,
        timeoutSeconds: Long = 15L,
        maxOutputChars: Int = 6000,
        onOutputLine: ((String) -> Unit)? = null
    ): ShellResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
            val proc = buildRootfsProcessBuilder(plan, command).start()
            val buf = StringBuilder()
            val readerThread = Thread {
                runCatching {
                    proc.inputStream.bufferedReader().use { br ->
                        while (true) {
                            val line = br.readLine() ?: break
                            synchronized(buf) {
                                if (buf.isNotEmpty()) buf.append('\n')
                                buf.append(line)
                                if (buf.length > maxOutputChars * 2) {
                                    buf.delete(0, buf.length - maxOutputChars)
                                }
                            }
                            onOutputLine?.invoke(line)
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
            val finished = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroy()
                proc.waitFor(250, TimeUnit.MILLISECONDS)
                proc.destroyForcibly()
            }
            readerThread.join(1000)
            val out = synchronized(buf) {
                val raw = buf.toString().trimEnd()
                if (raw.length > maxOutputChars) raw.takeLast(maxOutputChars) else raw
            }
            if (!finished) {
                ShellResult(124, "$out\n[timeout ${timeoutSeconds}s]".trim(), System.currentTimeMillis() - start)
            } else {
                ShellResult(proc.exitValue(), out.ifBlank { "(sin salida · código ${proc.exitValue()})" }, System.currentTimeMillis() - start)
            }
        } catch (e: Exception) {
            ShellResult(-1, "error lanzando entorno Linux: ${e.message}", System.currentTimeMillis() - start)
        }
    }
}
