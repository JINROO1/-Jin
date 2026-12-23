package com.example.engine

import android.content.Context
import android.system.Os
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@Immutable
data class LlamaCpuCatalogItem(
    val id: String,
    val name: String,
    val repoId: String,
    val filename: String,
    val downloadUrl: String,
    val sizeLabel: String,
    val category: String,
    val description: String,
    val isRemoteHit: Boolean = false
)

@Immutable
data class LocalGgufModel(
    val filename: String,
    val sizeBytes: Long = 0L,
    val rootfsPath: String = ""
)

@Immutable
data class LocalCpuProbeSnapshot(
    val installed: Boolean = false,
    val cliVersion: String = "",
    val serverAlive: Boolean = false,
    val hostUrl: String = PiLocalCpuEngine.DEFAULT_HOST_URL,
    val activeModel: String = "",
    val ggufModels: List<LocalGgufModel> = emptyList()
)

/**
 * Motor local ligero solo-CPU basado en `llama.cpp` (`llama-server`):
 *  - Descarga ~25–45 MB (en lugar de 1.7 GB de Ollama + CUDA).
 *  - Descarga archivos `.gguf` directo desde Hugging Face con barra de progreso y cancelación.
 *  - Levanta un servidor OpenAI-compatible (`/v1/chat/completions`) en `127.0.0.1:11435` con `--jinja`.
 */
object PiLocalCpuEngine {

    const val DEFAULT_HOST_URL = "http://127.0.0.1:11435"
    private const val GITHUB_LATEST_URL = "https://api.github.com/repos/ggml-org/llama.cpp/releases/latest"
    private const val PATH_EXPORT =
        "export HOME=/root PATH=\"/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:\$PATH\""

    private val SAFE_GGUF_FILENAME = Regex("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,160}\\.gguf$", RegexOption.IGNORE_CASE)

    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(3500, TimeUnit.MILLISECONDS)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val managedDaemon = AtomicReference<Process?>(null)
    private val activeGgufCall = AtomicReference<Call?>(null)
    private val daemonLogs = ArrayDeque<String>(100)

    val CURATED_GGUF_MODELS: List<LlamaCpuCatalogItem> = listOf(
        LlamaCpuCatalogItem(
            id = "smollm2-360m",
            name = "SmolLM2 360M (Q8_0)",
            repoId = "HuggingFaceTB/SmolLM2-360M-Instruct-GGUF",
            filename = "smollm2-360m-instruct-q8_0.gguf",
            downloadUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-360M-Instruct-GGUF/resolve/main/smollm2-360m-instruct-q8_0.gguf",
            sizeLabel = "~386 MB",
            category = "ligero",
            description = "Ultra rápido en cualquier móvil (2-3 GB RAM) para probar al instante."
        ),
        LlamaCpuCatalogItem(
            id = "qwen2.5-coder-1.5b",
            name = "Qwen2.5-Coder 1.5B (Q4_K_M)",
            repoId = "Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF",
            filename = "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            sizeLabel = "~986 MB",
            category = "código",
            description = "Excelente para código, bash y edición rápida con bajo consumo de RAM."
        ),
        LlamaCpuCatalogItem(
            id = "gemma-3-1b",
            name = "Gemma 3 1B IT (Q4_K_M)",
            repoId = "ggml-org/gemma-3-1b-it-GGUF",
            filename = "gemma-3-1b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/ggml-org/gemma-3-1b-it-GGUF/resolve/main/gemma-3-1b-it-Q4_K_M.gguf",
            sizeLabel = "~760 MB",
            category = "ligero",
            description = "Modelo compacto de Google con gran fluidez en ARM64 CPU."
        ),
        LlamaCpuCatalogItem(
            id = "llama-3.2-1b",
            name = "Llama 3.2 1B (Q4_K_M)",
            repoId = "bartowski/Llama-3.2-1B-Instruct-GGUF",
            filename = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            sizeLabel = "~808 MB",
            category = "ligero",
            description = "Meta Llama 3.2 optimizado para dispositivos móviles y respuestas ágiles."
        ),
        LlamaCpuCatalogItem(
            id = "deepseek-r1-1.5b",
            name = "DeepSeek-R1 Qwen 1.5B (Q4_K_M)",
            repoId = "bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF",
            filename = "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            sizeLabel = "~1.12 GB",
            category = "razonamiento",
            description = "Cadena de pensamiento destilada en formato compacto solo-CPU."
        ),
        LlamaCpuCatalogItem(
            id = "qwen2.5-coder-3b",
            name = "Qwen2.5-Coder 3B (Q4_K_M)",
            repoId = "Qwen/Qwen2.5-Coder-3B-Instruct-GGUF",
            filename = "qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            sizeLabel = "~1.93 GB",
            category = "código",
            description = "Gran equilibrio para programación y tool calling en teléfonos con 6 GB+ RAM."
        ),
        LlamaCpuCatalogItem(
            id = "llama-3.2-3b",
            name = "Llama 3.2 3B (Q4_K_M)",
            repoId = "bartowski/Llama-3.2-3B-Instruct-GGUF",
            filename = "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            sizeLabel = "~2.02 GB",
            category = "chat",
            description = "Conversación general y seguimiento de instrucciones sólido."
        )
    )

    fun extractCpuAssetUrlFromReleaseJson(releaseJson: String, primaryAbi: String): Pair<String, String>? {
        if (releaseJson.isBlank()) return null
        val isArm64 = primaryAbi.contains("arm64", ignoreCase = true) ||
            primaryAbi.contains("aarch64", ignoreCase = true)
        val isX64 = primaryAbi.contains("x86_64", ignoreCase = true) ||
            primaryAbi.contains("amd64", ignoreCase = true)
        if (!isArm64 && !isX64) return null

        return runCatching {
            val assets = JSONObject(releaseJson).optJSONArray("assets") ?: return null
            val excluded = listOf("cuda", "vulkan", "rocm", "sycl", "hip", "kompute", "cudart", "win", "macos")
            var fallback: Pair<String, String>? = null

            for (i in 0 until assets.length()) {
                val obj = assets.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim()
                val lower = name.lowercase()
                val url = obj.optString("browser_download_url", "").trim()
                if (url.isEmpty()) continue
                if (!(lower.endsWith(".tar.gz") || lower.endsWith(".tgz") || lower.endsWith(".tar.zst"))) continue
                if (excluded.any { lower.contains(it) }) continue

                val archMatches = if (isArm64) {
                    lower.contains("ubuntu-arm64") || lower.contains("linux-arm64")
                } else {
                    lower.contains("ubuntu-x64") || lower.contains("ubuntu-x86_64") || lower.contains("linux-x64")
                }
                if (!archMatches) continue

                val sizeBytes = obj.optLong("size", 0L)
                val sizeLabel = if (sizeBytes > 0L) PiOllamaManager.formatSizeBytes(sizeBytes) else "~35 MB"
                val pair = url to sizeLabel
                if (lower.contains("ubuntu-arm64") || lower.contains("ubuntu-x64")) {
                    if (!lower.contains("snapdragon")) return pair
                    fallback = pair
                } else if (fallback == null) {
                    fallback = pair
                }
            }
            fallback
        }.getOrNull()
    }

    fun shouldIncludeLlamaCpuEntry(entryPath: String): Boolean {
        val norm = entryPath.lowercase().removePrefix("./").trimStart('/')
        if (norm.isEmpty()) return false
        val base = norm.substringAfterLast('/')
        if (norm.endsWith("/")) return true
        if (base.contains(".so")) return true
        if (base == "llama-server" || base == "llama-cli") return true
        return false
    }

    fun sanitizeGgufFilename(rawName: String): String? {
        val base = rawName.trim().substringAfterLast('/').substringBefore('?')
        val withExt = if (base.endsWith(".gguf", ignoreCase = true)) base else "$base.gguf"
        val cleaned = withExt.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (!SAFE_GGUF_FILENAME.matches(cleaned) || cleaned.contains("..")) return null
        return cleaned
    }

    fun filterCuratedGguf(query: String, category: String = "todos"): List<LlamaCpuCatalogItem> {
        val q = query.trim().lowercase()
        val cat = category.trim().lowercase()
        return CURATED_GGUF_MODELS.filter { item ->
            val catOk = cat.isEmpty() || cat == "todos" || item.category.equals(cat, ignoreCase = true)
            val qOk = q.isEmpty() ||
                item.name.lowercase().contains(q) ||
                item.repoId.lowercase().contains(q) ||
                item.filename.lowercase().contains(q) ||
                item.description.lowercase().contains(q)
            catOk && qOk
        }
    }

    fun parseHfSearchModelsJson(json: String): List<Pair<String, Int>> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").ifBlank { obj.optString("modelId", "") }.trim()
                    if (id.contains("/")) {
                        add(id to obj.optInt("downloads", 0))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun pickBestGgufFilenameFromTreeJson(treeJson: String): Pair<String, Long>? {
        if (treeJson.isBlank()) return null
        return runCatching {
            val arr = JSONArray(treeJson)
            val candidates = mutableListOf<Pair<String, Long>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("type") != "file") continue
                val path = obj.optString("path", "").trim()
                if (!path.endsWith(".gguf", ignoreCase = true)) continue
                // Evitar archivos multipart (00001-of-00002)
                if (path.contains("-of-00")) continue
                candidates += path to obj.optLong("size", 0L)
            }
            if (candidates.isEmpty()) return null
            val preferred = listOf("Q4_K_M", "Q4_K_S", "Q4_0", "Q5_K_M", "Q8_0")
            for (quant in preferred) {
                val hit = candidates.firstOrNull { it.first.contains(quant, ignoreCase = true) }
                if (hit != null) return hit
            }
            candidates.minByOrNull { if (it.second > 0L) it.second else Long.MAX_VALUE }
        }.getOrNull()
    }

    fun findServerBinaryInRootfs(diag: LinuxEnvDiagnostics?): File? {
        if (diag == null || !diag.rootfsInstalled) return null
        return listOf(
            "usr/local/bin/llama-server",
            "usr/bin/llama-server",
            "usr/local/llama_cpp/llama-server"
        ).map { File(diag.rootfsDir, it) }.firstOrNull { it.exists() && it.isFile }
    }

    fun modelsDirInRootfs(diag: LinuxEnvDiagnostics): File =
        File(diag.rootfsDir, "root/.llama/models").apply { mkdirs() }

    fun listLocalGgufModels(diag: LinuxEnvDiagnostics?): List<LocalGgufModel> {
        if (diag == null || !diag.rootfsInstalled) return emptyList()
        val dir = File(diag.rootfsDir, "root/.llama/models")
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && it.length() > 1024L }
            ?.sortedByDescending { it.lastModified() }
            ?.map { f ->
                LocalGgufModel(
                    filename = f.name,
                    sizeBytes = f.length(),
                    rootfsPath = "/root/.llama/models/${f.name}"
                )
            }
            .orEmpty()
    }

    fun deleteLocalGgufModel(diag: LinuxEnvDiagnostics?, filename: String): Result<String> {
        if (diag == null || !diag.rootfsInstalled) {
            return Result.failure(IllegalStateException("Rootfs no instalado"))
        }
        val clean = sanitizeGgufFilename(filename)
            ?: return Result.failure(IllegalArgumentException("Nombre GGUF inválido"))
        val file = File(File(diag.rootfsDir, "root/.llama/models"), clean)
        return if (!file.exists()) {
            Result.failure(IllegalStateException("No existe $clean"))
        } else if (file.delete()) {
            Result.success("Modelo $clean eliminado")
        } else {
            Result.failure(IllegalStateException("No se pudo eliminar $clean"))
        }
    }

    private fun appendLog(line: String) {
        val clean = line.trimEnd()
        if (clean.isEmpty()) return
        synchronized(daemonLogs) {
            if (daemonLogs.size >= 100) daemonLogs.removeFirst()
            daemonLogs.addLast(clean)
        }
    }

    fun recentLogs(): String = synchronized(daemonLogs) {
        daemonLogs.joinToString("\n").ifBlank { "(sin registros recientes de llama-server)" }
    }

    suspend fun probeSnapshot(
        diag: LinuxEnvDiagnostics?,
        hostUrl: String = DEFAULT_HOST_URL
    ): LocalCpuProbeSnapshot = withContext(Dispatchers.IO) {
        val cleanHost = PiOllamaManager.deriveHostUrl(hostUrl.ifBlank { DEFAULT_HOST_URL })
        val installed = findServerBinaryInRootfs(diag) != null
        val ggufs = listLocalGgufModels(diag)

        var alive = false
        var activeModel = ""
        runCatching {
            val req = Request.Builder().url("$cleanHost/v1/models").get().build()
            probeClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    alive = true
                    val body = resp.body?.string().orEmpty()
                    val arr = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull()
                    if (arr != null && arr.length() > 0) {
                        activeModel = arr.optJSONObject(0)?.optString("id", "").orEmpty().substringAfterLast('/')
                    }
                }
            }
        }
        if (!alive) {
            runCatching {
                val req = Request.Builder().url("$cleanHost/health").get().build()
                probeClient.newCall(req).execute().use { resp ->
                    if (resp.code in 200..299 || resp.code == 503) alive = true
                }
            }
        }

        LocalCpuProbeSnapshot(
            installed = installed,
            cliVersion = if (installed) "llama.cpp CPU" else "",
            serverAlive = alive,
            hostUrl = cleanHost,
            activeModel = activeModel,
            ggufModels = ggufs
        )
    }

    suspend fun installLlamaCppCpu(
        context: Context,
        distro: LinuxDistro,
        diag: LinuxEnvDiagnostics?,
        launchPlan: LaunchPlan?,
        onProgress: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        if (diag == null || !diag.rootfsInstalled || launchPlan == null) {
            return@withContext Result.failure(
                IllegalStateException("Instala primero Linux (${distro.label}) en «entorno».")
            )
        }
        val archOk = diag.primaryAbi.contains("arm64", ignoreCase = true) ||
            diag.primaryAbi.contains("aarch64", ignoreCase = true) ||
            diag.primaryAbi.contains("x86_64", ignoreCase = true) ||
            diag.primaryAbi.contains("amd64", ignoreCase = true)
        if (!archOk) {
            return@withContext Result.failure(
                IllegalStateException("Se requiere ABI arm64-v8a o x86_64 (detectada: ${diag.primaryAbi}).")
            )
        }

        try {
            onProgress("consultando última versión ligera CPU de llama.cpp…")
            val relReq = Request.Builder()
                .url(GITHUB_LATEST_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "PiTerminal/1.0")
                .get()
                .build()
            val relJson = apiClient.newCall(relReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("GitHub API HTTP ${resp.code}"))
                }
                resp.body?.string().orEmpty()
            }
            val (assetUrl, sizeLabel) = extractCpuAssetUrlFromReleaseJson(relJson, diag.primaryAbi)
                ?: return@withContext Result.failure(
                    IllegalStateException("No se encontró binario CPU para ${diag.primaryAbi} en llama.cpp.")
                )

            onProgress("descargando motor ligero CPU ($sizeLabel)…")
            val extractDir = File(diag.rootfsDir, "usr/local/llama_cpp").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }

            val conn = (URL(assetUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 90_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "PiTerminal/1.0")
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return@withContext Result.failure(IllegalStateException("HTTP ${conn.responseCode} descargando llama.cpp"))
            }
            val totalBytes = conn.contentLengthLong
            val res = conn.inputStream.use { raw ->
                var readTotal = 0L
                var lastReport = 0L
                val counting = object : java.io.FilterInputStream(raw) {
                    override fun read(): Int {
                        val b = super.read()
                        if (b >= 0) readTotal++
                        return b
                    }
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        val n = super.read(b, off, len)
                        if (n > 0) {
                            readTotal += n
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 300L || readTotal == totalBytes) {
                                lastReport = now
                                if (totalBytes > 0L) {
                                    val pct = ((readTotal * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                    onProgress("descargando motor CPU ($pct% · ${readTotal / (1024 * 1024)}/${totalBytes / (1024 * 1024)} MB)…")
                                } else {
                                    onProgress("descargando motor CPU (${readTotal / (1024 * 1024)} MB)…")
                                }
                            }
                        }
                        return n
                    }
                }
                val bis = BufferedInputStream(counting, 64 * 1024)
                val compression = RootfsInstaller.detectCompression(bis, assetUrl)
                RootfsInstaller.extractOverlayTarStream(
                    rawStream = bis,
                    compression = compression,
                    targetDir = extractDir,
                    entryFilter = ::shouldIncludeLlamaCpuEntry,
                    onProgress = onProgress
                )
            }
            conn.disconnect()
            if (!res.ok) {
                return@withContext Result.failure(IllegalStateException("Error extrayendo llama.cpp: ${res.message}"))
            }

            val serverFile = extractDir.walkTopDown()
                .firstOrNull { it.isFile && it.name == "llama-server" }
                ?: return@withContext Result.failure(IllegalStateException("No se encontró llama-server en el archivo descargado."))

            extractDir.walkTopDown().filter { it.isFile }.forEach { f ->
                if (f.name == "llama-server" || f.name == "llama-cli" || f.name.contains(".so")) {
                    runCatching { Os.chmod(f.absolutePath, 0b111_101_101) }
                }
            }

            val libDirs = extractDir.walkTopDown()
                .filter { it.isFile && it.name.contains(".so") }
                .mapNotNull { it.parentFile?.absolutePath }
                .map { path -> "/" + path.removePrefix(diag.rootfsDir).trimStart('/') }
                .distinct()
                .joinToString(":")

            val serverRootfsPath = "/" + serverFile.absolutePath.removePrefix(diag.rootfsDir).trimStart('/')
            val wrapperFile = File(File(diag.rootfsDir, "usr/local/bin").apply { mkdirs() }, "llama-server")
            wrapperFile.writeText(
                """#!/bin/sh
export LD_LIBRARY_PATH="${libDirs}${if (libDirs.isNotEmpty()) ":" else ""}${'$'}{LD_LIBRARY_PATH:-}"
exec "$serverRootfsPath" "${'$'}@"
"""
            )
            runCatching { Os.chmod(wrapperFile.absolutePath, 0b111_101_101) }
            modelsDirInRootfs(diag)

            onProgress("preparando librerías CPU en ${distro.key}…")
            val prepCmd = when (distro) {
                LinuxDistro.ALPINE_321 -> """
                    rm -f /lib/apk/db/lock /var/cache/apk/*.lock 2>/dev/null || true
                    apk update >/dev/null 2>&1 || true
                    apk add --no-cache gcompat libstdc++ libgcc libgomp ca-certificates >/dev/null 2>&1 || true
                """.trimIndent()
                LinuxDistro.DEBIAN_BOOKWORM, LinuxDistro.DEBIAN_12 -> """
                    if [ ! -f /usr/lib/aarch64-linux-gnu/libgomp.so.1 ] && [ ! -f /usr/lib/x86_64-linux-gnu/libgomp.so.1 ]; then
                      export DEBIAN_FRONTEND=noninteractive
                      mkdir -p /etc/apt/apt.conf.d /var/lib/apt/lists/partial /var/cache/apt/archives/partial /tmp
                      printf 'APT::Sandbox::User "root";\nDPkg::Lock::Timeout "60";\n' > /etc/apt/apt.conf.d/99pi-proot
                      rm -f /var/lib/dpkg/lock-frontend /var/lib/dpkg/lock /var/lib/apt/lists/lock /var/cache/apt/archives/lock
                      apt-get -o APT::Sandbox::User=root update >/dev/null 2>&1 || true
                      apt-get -o APT::Sandbox::User=root install -y --no-install-recommends libgomp1 ca-certificates >/dev/null 2>&1 || true
                    fi
                """.trimIndent()
            }
            AndroidLinuxEnv.executeInRootfs(launchPlan, prepCmd, timeoutSeconds = 90L)

            val checkRes = AndroidLinuxEnv.executeInRootfs(
                launchPlan,
                "$PATH_EXPORT; llama-server --version 2>&1 | head -n 2 || true",
                timeoutSeconds = 10L
            )
            appendLog("[llama-server] instalado ($sizeLabel): ${checkRes.output}")
            Result.success("Motor ligero CPU listo ($sizeLabel · sin CUDA). Descarga ahora cualquier modelo GGUF pequeño.")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun searchHuggingFaceGguf(query: String, category: String = "todos"): List<LlamaCpuCatalogItem> =
        withContext(Dispatchers.IO) {
            val local = filterCuratedGguf(query, category)
            val q = query.trim()
            if (q.length < 2) return@withContext local

            val hits = runCatching {
                val encoded = URLEncoder.encode(q, "UTF-8")
                val req = Request.Builder()
                    .url("https://huggingface.co/api/models?search=$encoded&filter=gguf&sort=downloads&direction=-1&limit=10")
                    .header("User-Agent", "PiTerminal/1.0")
                    .get()
                    .build()
                apiClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) parseHfSearchModelsJson(resp.body?.string().orEmpty())
                    else emptyList()
                }
            }.getOrDefault(emptyList())

            if (hits.isEmpty()) return@withContext local
            val merged = linkedMapOf<String, LlamaCpuCatalogItem>()
            local.forEach { merged[it.repoId.lowercase()] = it }

            for ((repoId, downloads) in hits.take(6)) {
                val key = repoId.lowercase()
                if (key in merged) continue
                val fileInfo = runCatching {
                    val treeReq = Request.Builder()
                        .url("https://huggingface.co/api/models/$repoId/tree/main")
                        .header("User-Agent", "PiTerminal/1.0")
                        .get()
                        .build()
                    apiClient.newCall(treeReq).execute().use { resp ->
                        if (resp.isSuccessful) pickBestGgufFilenameFromTreeJson(resp.body?.string().orEmpty())
                        else null
                    }
                }.getOrNull() ?: continue

                val (fname, sizeBytes) = fileInfo
                val dlUrl = "https://huggingface.co/$repoId/resolve/main/$fname"
                merged[key] = LlamaCpuCatalogItem(
                    id = "hf_${repoId.replace('/', '_')}",
                    name = repoId.substringAfter('/'),
                    repoId = repoId,
                    filename = fname,
                    downloadUrl = dlUrl,
                    sizeLabel = if (sizeBytes > 0L) PiOllamaManager.formatSizeBytes(sizeBytes) else "GGUF",
                    category = "huggingface",
                    description = "$fname · ${downloads} descargas en Hugging Face",
                    isRemoteHit = true
                )
            }
            merged.values.toList()
        }

    suspend fun downloadGgufModel(
        diag: LinuxEnvDiagnostics?,
        url: String,
        preferredFilename: String,
        onProgress: (status: String, percent: Int?) -> Unit
    ): Result<LocalGgufModel> = withContext(Dispatchers.IO) {
        if (diag == null || !diag.rootfsInstalled) {
            return@withContext Result.failure(IllegalStateException("Instala primero un entorno Linux en «entorno»."))
        }
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) {
            return@withContext Result.failure(IllegalArgumentException("URL de modelo GGUF inválida"))
        }
        val cleanFilename = sanitizeGgufFilename(preferredFilename.ifBlank { cleanUrl.substringAfterLast('/') })
            ?: return@withContext Result.failure(IllegalArgumentException("Nombre de archivo .gguf inválido"))

        val modelsDir = modelsDirInRootfs(diag)
        val finalFile = File(modelsDir, cleanFilename)
        val partFile = File(modelsDir, "$cleanFilename.part")

        val req = Request.Builder()
            .url(cleanUrl)
            .header("User-Agent", "PiTerminal/1.0")
            .get()
            .build()
        val call = downloadClient.newCall(req)
        activeGgufCall.set(call)

        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${resp.code} descargando $cleanFilename"))
                }
                val body = resp.body
                    ?: return@withContext Result.failure(IllegalStateException("Respuesta vacía descargando $cleanFilename"))
                val totalBytes = body.contentLength()
                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { out ->
                        val buf = ByteArray(32 * 1024)
                        var readTotal = 0L
                        var lastReport = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            readTotal += n
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 300L || (totalBytes > 0L && readTotal == totalBytes)) {
                                lastReport = now
                                val pct = if (totalBytes > 0L) ((readTotal * 100L) / totalBytes).toInt().coerceIn(0, 100) else null
                                val txt = buildString {
                                    append("descargando $cleanFilename")
                                    if (pct != null) append(" ($pct%)")
                                    append(" · ${PiOllamaManager.formatSizeBytes(readTotal)}")
                                    if (totalBytes > 0L) append("/${PiOllamaManager.formatSizeBytes(totalBytes)}")
                                }
                                onProgress(txt, pct)
                            }
                        }
                    }
                }
            }
            if (partFile.length() < 1024L) {
                partFile.delete()
                return@withContext Result.failure(IllegalStateException("Archivo GGUF descargado vacío o corrupto"))
            }
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            Result.success(
                LocalGgufModel(
                    filename = cleanFilename,
                    sizeBytes = finalFile.length(),
                    rootfsPath = "/root/.llama/models/$cleanFilename"
                )
            )
        } catch (e: Exception) {
            partFile.delete()
            val msg = if (call.isCanceled()) "Descarga de $cleanFilename cancelada" else (e.message ?: "Error de red")
            Result.failure(IllegalStateException(msg, e))
        } finally {
            activeGgufCall.compareAndSet(call, null)
        }
    }

    fun cancelActiveGgufDownload(): Boolean {
        val call = activeGgufCall.getAndSet(null) ?: return false
        runCatching { call.cancel() }
        return true
    }

    suspend fun startServerWithModel(
        diag: LinuxEnvDiagnostics?,
        launchPlan: LaunchPlan?,
        ggufFilename: String,
        hostUrl: String = DEFAULT_HOST_URL
    ): Boolean = withContext(Dispatchers.IO) {
        if (diag == null || !diag.rootfsInstalled || launchPlan == null) return@withContext false
        val cleanName = sanitizeGgufFilename(ggufFilename) ?: return@withContext false
        val modelFile = File(File(diag.rootfsDir, "root/.llama/models"), cleanName)
        if (!modelFile.exists()) {
            appendLog("[llama-server] modelo no encontrado: $cleanName")
            return@withContext false
        }

        // Detener instancia previa para cargar el modelo seleccionado limpio
        stopServer(launchPlan)

        val cleanHost = PiOllamaManager.deriveHostUrl(hostUrl)
        val hostPart = cleanHost.removePrefix("http://").removePrefix("https://").substringBefore(':').ifBlank { "127.0.0.1" }
        val portPart = cleanHost.substringAfterLast(':', "11435").substringBefore('/').toIntOrNull() ?: 11435
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val modelRootfsPath = "/root/.llama/models/$cleanName"

        val startCmd = "$PATH_EXPORT; mkdir -p /tmp; rm -f /tmp/llama_server.log 2>/dev/null || true; " +
            "(llama-server -m '$modelRootfsPath' --host '$hostPart' --port $portPart -c 4096 -t $threads --jinja --alias '$cleanName' >/tmp/llama_server.log 2>&1 </dev/null &) ; " +
            "sleep 1; tail -n 10 /tmp/llama_server.log 2>/dev/null || true"

        runCatching {
            appendLog("[llama-server] iniciando $cleanName en $cleanHost ($threads hilos CPU)…")
            val bgOut = AndroidLinuxEnv.executeInRootfs(launchPlan, startCmd, timeoutSeconds = 12L).output
            if (bgOut.isNotBlank() && !bgOut.startsWith("(sin salida")) {
                bgOut.lines().forEach { appendLog(it) }
            }
            for (attempt in 0 until 24) {
                if (probeSnapshot(diag, cleanHost).serverAlive) {
                    appendLog("[llama-server] listo en $cleanHost")
                    return@withContext true
                }
                delay(450L)
            }

            // Fallback como proceso gestionado
            val pb = AndroidLinuxEnv.buildRootfsProcessBuilder(
                launchPlan,
                "$PATH_EXPORT; exec llama-server -m '$modelRootfsPath' --host '$hostPart' --port $portPart -c 4096 -t $threads --jinja --alias '$cleanName' 2>&1"
            )
            val proc = pb.start()
            managedDaemon.set(proc)
            Thread {
                runCatching {
                    proc.inputStream.bufferedReader().use { br ->
                        while (true) {
                            val line = br.readLine() ?: break
                            appendLog(line)
                        }
                    }
                }
            }.apply { isDaemon = true; start() }

            for (attempt in 0 until 26) {
                delay(450L)
                if (probeSnapshot(diag, cleanHost).serverAlive) {
                    appendLog("[llama-server] activo en $cleanHost (proceso gestionado)")
                    return@withContext true
                }
                if (!proc.isAlive && attempt >= 4) break
            }
            val tail = AndroidLinuxEnv.executeInRootfs(launchPlan, "tail -n 25 /tmp/llama_server.log 2>/dev/null || true", timeoutSeconds = 6L).output
            if (tail.isNotBlank() && !tail.startsWith("(sin salida")) tail.lines().forEach { appendLog(it) }
            false
        }.getOrElse { e ->
            appendLog("[llama-server] error: ${e.message}")
            false
        }
    }

    suspend fun stopServer(launchPlan: LaunchPlan?): Boolean = withContext(Dispatchers.IO) {
        val had = managedDaemon.getAndSet(null)?.let { p -> runCatching { p.destroyForcibly() }; true } ?: false
        if (launchPlan != null) {
            AndroidLinuxEnv.executeInRootfs(launchPlan, "pkill -f 'llama-server' >/dev/null 2>&1 || true", timeoutSeconds = 6L)
        }
        appendLog("[llama-server] servidor detenido")
        had || launchPlan != null
    }
}
