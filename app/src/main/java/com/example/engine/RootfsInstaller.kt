package com.example.engine

import android.content.Context
import android.net.Uri
import android.system.Os
import com.github.luben.zstd.ZstdInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * Instalador/extractor real de rootfs Linux (.tar.gz / .tar) en Kotlin puro.
 * No depende de flags de GNU tar ni requiere root:
 *   - Soporta USTAR, POSIX PAX y cabeceras largas GNU ('L' / 'K').
 *   - Convierte hardlinks a symlinks/copias para evitar errores EACCES/EXDEV en F2FS.
 *   - Omite nodos de dispositivo (c/b) que requieren privilegios root.
 *   - Aplica protección contra path-traversal (zip-slip).
 *   - Configura automáticamente /etc/resolv.conf, /etc/hosts, /tmp y /root.
 */
object RootfsInstaller {

    data class InstallResult(
        val ok: Boolean,
        val message: String,
        val filesExtracted: Int = 0
    )

    fun alpineMiniRootfsUrlForAbi(primaryAbi: String): Pair<String, String> {
        val arch = when {
            primaryAbi.contains("arm64") || primaryAbi.contains("aarch64") -> "aarch64"
            primaryAbi.contains("x86_64") -> "x86_64"
            primaryAbi.contains("armeabi") || primaryAbi.contains("arm") -> "armv7"
            else -> "aarch64"
        }
        val fileName = "alpine-minirootfs-3.21.3-$arch.tar.gz"
        return arch to "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/$arch/$fileName"
    }

    fun ubuntuBaseUrlForAbi(primaryAbi: String): Pair<String, String> {
        val arch = when {
            primaryAbi.contains("arm64") || primaryAbi.contains("aarch64") -> "arm64"
            primaryAbi.contains("x86_64") -> "amd64"
            else -> "arm64"
        }
        val fileName = "ubuntu-base-24.04.5-base-$arch.tar.gz"
        return arch to "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/$fileName"
    }

    fun debianBookwormUrlForAbi(primaryAbi: String): Pair<String, String> {
        val arch = when {
            primaryAbi.contains("arm64") || primaryAbi.contains("aarch64") -> "aarch64"
            primaryAbi.contains("x86_64") -> "x86_64"
            primaryAbi.contains("armeabi") || primaryAbi.contains("arm") -> "arm"
            else -> "aarch64"
        }
        val fileName = "debian-$arch-pd-v4.5.0.tar.xz"
        return arch to "https://github.com/termux/proot-distro/releases/download/v4.5.0/$fileName"
    }

    suspend fun installDistroFromOfficialCdn(
        context: Context,
        distro: LinuxDistro,
        primaryAbi: String,
        targetDir: File,
        onPercent: ((Int?) -> Unit)? = null,
        onProgress: (String) -> Unit
    ): InstallResult {
        val (label, pair) = when (distro) {
            LinuxDistro.ALPINE_321 -> "Alpine 3.21" to alpineMiniRootfsUrlForAbi(primaryAbi)
            LinuxDistro.DEBIAN_BOOKWORM -> "Ubuntu Base 24.04" to ubuntuBaseUrlForAbi(primaryAbi)
            LinuxDistro.DEBIAN_12 -> "Debian 12" to debianBookwormUrlForAbi(primaryAbi)
        }
        return installFromUrl(context, label, pair.first, pair.second, targetDir, onPercent, onProgress)
    }

    suspend fun installAlpineFromOfficialCdn(
        context: Context,
        primaryAbi: String,
        targetDir: File,
        onPercent: ((Int?) -> Unit)? = null,
        onProgress: (String) -> Unit
    ): InstallResult {
        val (arch, url) = alpineMiniRootfsUrlForAbi(primaryAbi)
        return installFromUrl(context, "Alpine 3.21", arch, url, targetDir, onPercent, onProgress)
    }

    private suspend fun installFromUrl(
        context: Context,
        label: String,
        arch: String,
        url: String,
        targetDir: File,
        onPercent: ((Int?) -> Unit)? = null,
        onProgress: (String) -> Unit
    ): InstallResult = withContext(Dispatchers.IO) {
        onPercent?.invoke(null)
        onProgress("conectando ($label · $arch)…")
        val urlHash = (url.hashCode() and 0x7FFFFFFF).toString(16)
        val pkgFile = File(context.cacheDir, "rootfs_${arch}_$urlHash.pkg")
        try {
            val dl = ResumableDownloader.downloadFileResumable(
                url = url,
                destFile = pkgFile,
                maxRetries = 5,
                minExpectedBytes = 64 * 1024L,
                onProgress = { prog ->
                    onPercent?.invoke(prog.percent)
                    onProgress("descargando $label ($arch) · ${prog.statusText}")
                }
            )
            if (!dl.ok) {
                return@withContext InstallResult(
                    ok = false,
                    message = "error descargando $label ($arch): ${dl.error ?: "fallo de red"}"
                )
            }
            onPercent?.invoke(null)
            onProgress("extrayendo $label en ${targetDir.name}…")
            val extractRes = BufferedInputStream(pkgFile.inputStream(), 32 * 1024).use { bis ->
                val compression = detectCompression(bis, url)
                extractTarStream(bis, compression = compression, targetDir = targetDir, onProgress = onProgress)
            }
            if (extractRes.ok) {
                pkgFile.delete()
            }
            extractRes
        } catch (e: Exception) {
            InstallResult(ok = false, message = "error instalando $label: ${e.message}")
        }
    }

    enum class Compression { NONE, GZIP, ZSTD, XZ }

    fun calculateDirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    fun deleteRootfs(dir: File): Boolean {
        if (!dir.exists()) return true
        return runCatching { dir.deleteRecursively() }.getOrDefault(false)
    }

    fun bootstrapPackagesCommand(distro: LinuxDistro): String = when (distro) {
        LinuxDistro.ALPINE_321 -> """
            echo "[1/4] Verificando bloqueos de apk..."
            for p in /proc/[0-9]*/comm; do [ -r "${'$'}p" ] || continue; case "${'$'}(cat "${'$'}p" 2>/dev/null || true)" in apk) pid=${'$'}{p#/proc/}; kill -KILL "${'$'}{pid%/comm}" 2>/dev/null || true ;; esac; done
            rm -f /lib/apk/db/lock /var/cache/apk/*.lock 2>/dev/null || true
            echo "[2/4] Actualizando catálogos Alpine..."
            apk update && (apk fix 2>/dev/null || true)
            echo "[3/4] Instalando git, curl, bash, python3, nodejs, npm y herramientas de compilación..."
            apk add --no-cache git curl bash python3 py3-pip nodejs npm build-base
            echo "[4/4] Verificando herramientas instaladas..."
            echo "✔ git: ${'$'}(git --version 2>/dev/null || echo no) · node: ${'$'}(node -v 2>/dev/null || echo no) · python: ${'$'}(python3 --version 2>/dev/null || echo no)"
        """.trimIndent()
        LinuxDistro.DEBIAN_BOOKWORM, LinuxDistro.DEBIAN_12 -> """
            echo "[1/4] Configurando sandbox y limpiando bloqueos de apt/dpkg..."
            mkdir -p /etc/apt/apt.conf.d /var/lib/apt/lists/partial /var/cache/apt/archives/partial /tmp
            printf 'APT::Sandbox::User "root";\nDPkg::Lock::Timeout "60";\nAcquire::Retries "3";\n' > /etc/apt/apt.conf.d/99pi-proot
            for p in /proc/[0-9]*/comm; do [ -r "${'$'}p" ] || continue; case "${'$'}(cat "${'$'}p" 2>/dev/null || true)" in apt-get|apt|dpkg|dpkg-deb) pid=${'$'}{p#/proc/}; kill -KILL "${'$'}{pid%/comm}" 2>/dev/null || true ;; esac; done
            rm -f /var/lib/dpkg/lock-frontend /var/lib/dpkg/lock /var/lib/apt/lists/lock /var/cache/apt/archives/lock
            dpkg --configure -a --force-confdef --force-confold 2>/dev/null || true
            echo "[2/4] Actualizando listas de paquetes (${distro.key})..."
            export DEBIAN_FRONTEND=noninteractive
            apt-get -o APT::Sandbox::User=root -o DPkg::Lock::Timeout=60 update
            echo "[3/4] Instalando git, curl, ca-certificates, python3, nodejs, npm y build-essential..."
            apt-get -o APT::Sandbox::User=root -o DPkg::Lock::Timeout=60 install -y --no-install-recommends git curl ca-certificates python3 python3-pip nodejs npm build-essential
            echo "[4/4] Verificando herramientas instaladas..."
            echo "✔ git: ${'$'}(git --version 2>/dev/null || echo no) · node: ${'$'}(node -v 2>/dev/null || echo no) · python: ${'$'}(python3 --version 2>/dev/null || echo no)"
        """.trimIndent()
    }

    internal fun detectCompression(buffered: BufferedInputStream, nameHint: String): Compression {
        val lower = nameHint.lowercase()
        return when {
            detectXz(buffered) || lower.endsWith(".tar.xz") || lower.endsWith(".txz") || lower.endsWith(".xz") -> Compression.XZ
            detectZstd(buffered) || lower.endsWith(".zst") -> Compression.ZSTD
            detectGzip(buffered) || lower.endsWith(".gz") || lower.endsWith(".tgz") -> Compression.GZIP
            else -> Compression.NONE
        }
    }

    suspend fun installFromUri(
        context: Context,
        uri: Uri,
        displayName: String,
        targetDir: File,
        onProgress: (String) -> Unit
    ): InstallResult = withContext(Dispatchers.IO) {
        try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: return@withContext InstallResult(ok = false, message = "no se pudo abrir el archivo seleccionado")
            stream.use { raw ->
                val buffered = BufferedInputStream(raw, 32 * 1024)
                val compression = detectCompression(buffered, displayName)
                val tag = when (compression) {
                    Compression.XZ -> "xz"
                    Compression.ZSTD -> "zstd"
                    Compression.GZIP -> "gzip"
                    Compression.NONE -> "tar"
                }
                onProgress("extrayendo $displayName ($tag)…")
                extractTarStream(buffered, compression = compression, targetDir = targetDir, onProgress = onProgress)
            }
        } catch (e: Exception) {
            InstallResult(ok = false, message = "error extrayendo $displayName: ${e.message}")
        }
    }

    private fun detectGzip(input: BufferedInputStream): Boolean {
        input.mark(4)
        val b0 = input.read()
        val b1 = input.read()
        input.reset()
        return b0 == 0x1F && b1 == 0x8B
    }

    private fun detectZstd(input: BufferedInputStream): Boolean {
        input.mark(6)
        val b0 = input.read()
        val b1 = input.read()
        val b2 = input.read()
        val b3 = input.read()
        input.reset()
        return b0 == 0x28 && b1 == 0xB5 && b2 == 0x2F && b3 == 0xFD
    }

    private fun detectXz(input: BufferedInputStream): Boolean {
        input.mark(8)
        val b0 = input.read()
        val b1 = input.read()
        val b2 = input.read()
        val b3 = input.read()
        val b4 = input.read()
        val b5 = input.read()
        input.reset()
        return b0 == 0xFD && b1 == 0x37 && b2 == 0x7A && b3 == 0x58 && b4 == 0x5A && b5 == 0x00
    }

    internal fun extractOverlayTarStream(
        rawStream: InputStream,
        compression: Compression,
        targetDir: File,
        entryFilter: ((String) -> Boolean)? = null,
        onProgress: (String) -> Unit
    ): InstallResult {
        targetDir.mkdirs()
        val extracted = extractTarLoop(rawStream, compression, targetDir, entryFilter, onProgress)
        return InstallResult(
            ok = extracted > 0,
            message = if (extracted > 0) "extraídos $extracted archivos en ${targetDir.name}" else "archivo vacío o sin entradas",
            filesExtracted = extracted
        )
    }

    internal fun extractOverlayZipFile(
        zipFile: File,
        targetDir: File,
        entryFilter: ((String) -> Boolean)? = null,
        onProgress: (String) -> Unit
    ): InstallResult {
        targetDir.mkdirs()
        val canonicalRoot = targetDir.canonicalPath
        var extracted = 0
        val copyBuf = ByteArray(32 * 1024)
        java.util.zip.ZipInputStream(BufferedInputStream(zipFile.inputStream(), 32 * 1024)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val norm = entry.name.removePrefix("./").trimStart('/')
                if (norm.isEmpty() || (entryFilter != null && !entryFilter(norm))) {
                    zis.closeEntry()
                    continue
                }
                val outFile = File(targetDir, norm)
                if (!outFile.canonicalPath.startsWith(canonicalRoot + File.separator)) {
                    zis.closeEntry()
                    continue
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { fos ->
                        while (true) {
                            val r = zis.read(copyBuf)
                            if (r <= 0) break
                            fos.write(copyBuf, 0, r)
                        }
                    }
                    extracted++
                    if (extracted % 25 == 0) {
                        onProgress("extrayendo… ($extracted archivos)")
                    }
                }
                zis.closeEntry()
            }
        }
        return InstallResult(
            ok = extracted > 0,
            message = if (extracted > 0) "extraídos $extracted archivos en ${targetDir.name}" else "archivo zip vacío o sin entradas",
            filesExtracted = extracted
        )
    }

    private fun extractTarStream(
        rawStream: InputStream,
        compression: Compression,
        targetDir: File,
        onProgress: (String) -> Unit
    ): InstallResult {
        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        targetDir.mkdirs()
        val extracted = extractTarLoop(rawStream, compression, targetDir, null, onProgress)
        unwrapSingleRootSubdirIfNeeded(targetDir)
        ensureRootfsRuntimeFiles(targetDir)
        val hasShell = hasShellInDir(targetDir)
        return if (hasShell) {
            InstallResult(
                ok = true,
                message = "rootfs listo ($extracted entradas) · DNS, /tmp y perfil configurados",
                filesExtracted = extracted
            )
        } else {
            InstallResult(
                ok = false,
                message = "archivo extraído ($extracted entradas), pero no se encontró bin/sh en el rootfs",
                filesExtracted = extracted
            )
        }
    }

    private fun extractTarLoop(
        rawStream: InputStream,
        compression: Compression,
        targetDir: File,
        entryFilter: ((String) -> Boolean)? = null,
        onProgress: (String) -> Unit
    ): Int {
        val canonicalRoot = targetDir.canonicalPath
        val input: InputStream = when (compression) {
            Compression.GZIP -> GZIPInputStream(BufferedInputStream(rawStream, 32 * 1024), 32 * 1024)
            Compression.ZSTD -> ZstdInputStream(BufferedInputStream(rawStream, 32 * 1024))
            Compression.XZ -> XZInputStream(BufferedInputStream(rawStream, 32 * 1024))
            Compression.NONE -> BufferedInputStream(rawStream, 32 * 1024)
        }

        val header = ByteArray(512)
        val copyBuf = ByteArray(32 * 1024)
        var longName: String? = null
        var longLink: String? = null
        var extracted = 0

        input.use { stream ->
            while (true) {
                val readHeader = readFully(stream, header)
                if (readHeader < 512) break
                if (header.all { it == 0.toByte() }) break

                val rawName = parseTarString(header, 0, 100)
                val prefix = parseTarString(header, 345, 155)
                val fullDefault = if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
                val mode = parseOctal(header, 100, 8).toInt()
                val size = parseOctal(header, 124, 12)
                val typeFlag = header[156].toInt().toChar()
                val rawLink = parseTarString(header, 157, 100)

                val entryName = (longName ?: fullDefault).removePrefix("./").trimStart('/')
                val linkTarget = longLink ?: rawLink
                longName = null
                longLink = null

                when (typeFlag) {
                    'L' -> {
                        val bytes = readEntryBytes(stream, size)
                        longName = String(bytes, Charsets.UTF_8).trimEnd('\u0000', '\n')
                        skipPadding(stream, size)
                        continue
                    }
                    'K' -> {
                        val bytes = readEntryBytes(stream, size)
                        longLink = String(bytes, Charsets.UTF_8).trimEnd('\u0000', '\n')
                        skipPadding(stream, size)
                        continue
                    }
                    'x', 'g' -> {
                        // Cabeceras PAX extendidas: saltar de forma segura
                        skipBytes(stream, size)
                        skipPadding(stream, size)
                        continue
                    }
                }

                if (entryName.isEmpty() || entryName == ".") {
                    skipBytes(stream, size)
                    skipPadding(stream, size)
                    continue
                }

                if (entryFilter != null && !entryFilter(entryName)) {
                    if (size > 0L) {
                        skipBytes(stream, size)
                        skipPadding(stream, size)
                    }
                    continue
                }

                val outFile = File(targetDir, entryName)
                val outCanonical = outFile.canonicalPath
                if (!outCanonical.startsWith("$canonicalRoot/") && outCanonical != canonicalRoot) {
                    skipBytes(stream, size)
                    skipPadding(stream, size)
                    continue
                }

                when (typeFlag) {
                    '5' -> {
                        outFile.mkdirs()
                        if (mode > 0) runCatching { Os.chmod(outFile.absolutePath, mode and 0x1FF) }
                        extracted++
                    }
                    '2' -> {
                        outFile.parentFile?.mkdirs()
                        outFile.delete()
                        runCatching { Os.symlink(linkTarget, outFile.absolutePath) }
                        extracted++
                    }
                    '1' -> {
                        // Hardlink: en Android F2FS sin root usamos copia si existe, o symlink relativo
                        val target = File(targetDir, linkTarget.removePrefix("./").trimStart('/'))
                        outFile.parentFile?.mkdirs()
                        outFile.delete()
                        if (target.exists() && target.isFile) {
                            runCatching { target.copyTo(outFile, overwrite = true) }
                                .onFailure { runCatching { Os.symlink(target.absolutePath, outFile.absolutePath) } }
                        } else {
                            val rel = linkTarget.removePrefix("./")
                            runCatching { Os.symlink(if (rel.startsWith("/")) rel else "/$rel", outFile.absolutePath) }
                        }
                        extracted++
                    }
                    '3', '4', '6' -> {
                        // Nodos de dispositivo (/dev/null, etc.) requieren root -> se omiten y proot usa bind /dev
                    }
                    else -> {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var remaining = size
                            while (remaining > 0) {
                                val toRead = minOf(remaining, copyBuf.size.toLong()).toInt()
                                val n = stream.read(copyBuf, 0, toRead)
                                if (n <= 0) break
                                fos.write(copyBuf, 0, n)
                                remaining -= n
                            }
                        }
                        if (mode > 0) runCatching { Os.chmod(outFile.absolutePath, mode and 0x1FF) }
                        extracted++
                    }
                }

                skipPadding(stream, size)
                if (extracted % 250 == 0) {
                    onProgress("extrayendo ($extracted entradas)…")
                }
            }
        }
        return extracted
    }

    private fun hasShellInDir(dir: File): Boolean =
        File(dir, "bin/sh").exists() ||
            File(dir, "usr/bin/sh").exists() ||
            File(dir, "bin/bash").exists() ||
            File(dir, "usr/bin/bash").exists()

    private fun unwrapSingleRootSubdirIfNeeded(targetDir: File) {
        if (hasShellInDir(targetDir)) return
        val topDirs = targetDir.listFiles()?.filter { it.isDirectory }.orEmpty()
        if (topDirs.size != 1) return
        val wrapper = topDirs[0]
        if (!hasShellInDir(wrapper)) return
        wrapper.listFiles()?.forEach { child ->
            val dest = File(targetDir, child.name)
            if (!dest.exists()) {
                child.renameTo(dest)
            }
        }
        runCatching { wrapper.deleteRecursively() }
    }

    /**
     * Prepara archivos esenciales para evitar los fallos más frecuentes dentro de proot/chroot:
     * DNS (/etc/resolv.conf), /etc/hosts, /tmp, /root, apt sandbox en PRoot y puntos de montaje.
     */
    fun ensureRootfsRuntimeFiles(rootfsDir: File) {
        val etcDir = File(rootfsDir, "etc").apply { mkdirs() }
        val resolv = File(etcDir, "resolv.conf")
        if (!resolv.exists() || resolv.length() == 0L) {
            runCatching { resolv.delete() }
            runCatching { resolv.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n") }
        }
        val hosts = File(etcDir, "hosts")
        if (!hosts.exists() || hosts.length() == 0L) {
            runCatching { hosts.delete() }
            runCatching { hosts.writeText("127.0.0.1 localhost\n::1 localhost\n") }
        }
        if (File(etcDir, "apt").exists() || File(rootfsDir, "usr/bin/apt-get").exists()) {
            val aptConfDir = File(etcDir, "apt/apt.conf.d").apply { mkdirs() }
            File(aptConfDir, "99pi-proot").writeText(
                "APT::Sandbox::User \"root\";\nDPkg::Lock::Timeout \"60\";\nAcquire::Retries \"3\";\n"
            )
            File(rootfsDir, "var/lib/apt/lists/partial").mkdirs()
            File(rootfsDir, "var/cache/apt/archives/partial").mkdirs()
        }
        listOf("dev", "proc", "sys", "sdcard", "root").forEach {
            File(rootfsDir, it).mkdirs()
        }
        val tmpDir = File(rootfsDir, "tmp").apply { mkdirs() }
        runCatching { Os.chmod(tmpDir.absolutePath, 0x1FF) }
        val rootDir = File(rootfsDir, "root").apply { mkdirs() }
        runCatching { Os.chmod(rootDir.absolutePath, 0x1C0) }
        val profileDir = File(etcDir, "profile.d").apply { mkdirs() }
        File(profileDir, "pi_env.sh").writeText(
            """export HOME=/root
export TERM=xterm-256color
export COLORTERM=truecolor
export LANG=C.UTF-8
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
"""
        )
    }

    private fun readFully(stream: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = stream.read(buf, total, buf.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun readEntryBytes(stream: InputStream, size: Long): ByteArray {
        val out = ByteArray(size.coerceAtMost(1024 * 1024).toInt())
        var off = 0
        while (off < out.size) {
            val n = stream.read(out, off, out.size - off)
            if (n <= 0) break
            off += n
        }
        return out
    }

    private fun skipBytes(stream: InputStream, size: Long) {
        var remaining = size
        val scratch = ByteArray(8192)
        while (remaining > 0) {
            val toRead = minOf(remaining, scratch.size.toLong()).toInt()
            val n = stream.read(scratch, 0, toRead)
            if (n <= 0) break
            remaining -= n
        }
    }

    private fun skipPadding(stream: InputStream, size: Long) {
        val rem = (size % 512L).toInt()
        if (rem != 0) skipBytes(stream, (512 - rem).toLong())
    }

    private fun parseTarString(buf: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val limit = (offset + length).coerceAtMost(buf.size)
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun parseOctal(buf: ByteArray, offset: Int, length: Int): Long {
        val raw = parseTarString(buf, offset, length)
        if (raw.isEmpty()) return 0L
        return raw.trimStart('0').ifEmpty { "0" }.toLongOrNull(8) ?: 0L
    }
}
