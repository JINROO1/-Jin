package com.example.engine

import android.content.Context
import android.net.Uri
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    suspend fun installAlpineFromOfficialCdn(
        context: Context,
        primaryAbi: String,
        targetDir: File,
        onProgress: (String) -> Unit
    ): InstallResult = withContext(Dispatchers.IO) {
        val (arch, url) = alpineMiniRootfsUrlForAbi(primaryAbi)
        onProgress("conectando a dl-cdn.alpinelinux.org ($arch)…")
        val tempFile = File(context.cacheDir, "alpine_minirootfs_$arch.tar.gz")
        try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 45_000
                instanceFollowRedirects = true
            }
            if (conn.responseCode !in 200..299) {
                return@withContext InstallResult(
                    ok = false,
                    message = "HTTP ${conn.responseCode} descargando Alpine ($arch)"
                )
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                FileOutputStream(tempFile).use { out ->
                    val buf = ByteArray(16 * 1024)
                    var readTotal = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readTotal += n
                        if (total > 0) {
                            val pct = ((readTotal * 100) / total).toInt().coerceIn(0, 100)
                            onProgress("descargando alpine-$arch ($pct%)…")
                        } else {
                            onProgress("descargando alpine-$arch (${readTotal / 1024} KB)…")
                        }
                    }
                }
            }
            conn.disconnect()
            onProgress("extrayendo rootfs en ${targetDir.name}…")
            tempFile.inputStream().use { fis ->
                extractTarStream(fis, isGzip = true, targetDir = targetDir, onProgress = onProgress)
            }
        } catch (e: Exception) {
            InstallResult(ok = false, message = "error instalando Alpine: ${e.message}")
        } finally {
            tempFile.delete()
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
            val lower = displayName.lowercase()
            if (lower.endsWith(".zst") || lower.endsWith(".tar.xz") || lower.endsWith(".txz")) {
                return@withContext InstallResult(
                    ok = false,
                    message = "usa un archivo .tar.gz o .tar (ej: alpine-minirootfs.tar.gz o debian.tar.gz)"
                )
            }
            val stream = context.contentResolver.openInputStream(uri)
                ?: return@withContext InstallResult(ok = false, message = "no se pudo abrir el archivo seleccionado")
            stream.use { raw ->
                val buffered = BufferedInputStream(raw, 32 * 1024)
                val isGzip = detectGzip(buffered) || lower.endsWith(".gz") || lower.endsWith(".tgz")
                onProgress("extrayendo $displayName…")
                extractTarStream(buffered, isGzip = isGzip, targetDir = targetDir, onProgress = onProgress)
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

    private fun extractTarStream(
        rawStream: InputStream,
        isGzip: Boolean,
        targetDir: File,
        onProgress: (String) -> Unit
    ): InstallResult {
        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        targetDir.mkdirs()
        val canonicalRoot = targetDir.canonicalPath
        val input: InputStream = if (isGzip) {
            GZIPInputStream(BufferedInputStream(rawStream, 32 * 1024), 32 * 1024)
        } else {
            BufferedInputStream(rawStream, 32 * 1024)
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

        ensureRootfsRuntimeFiles(targetDir)
        val hasShell = File(targetDir, "bin/sh").exists() || File(targetDir, "usr/bin/sh").exists()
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

    /**
     * Prepara archivos esenciales para evitar los fallos más frecuentes dentro de proot/chroot:
     * DNS (/etc/resolv.conf), /etc/hosts, /tmp, /root y puntos de montaje.
     */
    fun ensureRootfsRuntimeFiles(rootfsDir: File) {
        val etcDir = File(rootfsDir, "etc").apply { mkdirs() }
        val resolv = File(etcDir, "resolv.conf")
        if (!resolv.exists() || resolv.length() == 0L) {
            resolv.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        }
        val hosts = File(etcDir, "hosts")
        if (!hosts.exists() || hosts.length() == 0L) {
            hosts.writeText("127.0.0.1 localhost\n::1 localhost\n")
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
