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
    private const val GITHUB_RELEASES_URL = "https://api.github.com/repos/ggml-org/llama.cpp/releases?per_page=20"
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
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val managedDaemon = AtomicReference<Process?>(null)
    private val activeGgufCall = AtomicReference<Call?>(null)
    private val activeInstallCall = AtomicReference<Call?>(null)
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

    fun extractCpuAssetUrlFromReleaseJson(
        releaseJson: String,
        primaryAbi: String,
        allowVulkanFallback: Boolean = false
    ): Pair<String, String>? {
        if (releaseJson.isBlank()) return null
        val isArm64 = primaryAbi.contains("arm64", ignoreCase = true) ||
            primaryAbi.contains("aarch64", ignoreCase = true)
        val isX64 = primaryAbi.contains("x86_64", ignoreCase = true) ||
            primaryAbi.contains("amd64", ignoreCase = true)
        if (!isArm64 && !isX64) return null

        return runCatching {
            val assets = JSONObject(releaseJson).optJSONArray("assets") ?: return null
            val excludedOs = listOf("macos", "darwin", "-win-", "-win.", "win32", "win64", "windows", "freebsd")
            val excludedGpu = buildList {
                addAll(listOf("cuda", "cudart", "rocm", "sycl", "-hip-", "kompute", "opencl", "metal"))
                if (!allowVulkanFallback) add("vulkan")
            }

            var bestPair: Pair<String, String>? = null
            var bestScore = Int.MIN_VALUE

            for (i in 0 until assets.length()) {
                val obj = assets.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim()
                val lower = name.lowercase()
                val url = obj.optString("browser_download_url", "").trim()
                if (url.isEmpty()) continue
                val isSupportedArchive = lower.endsWith(".tar.gz") ||
                    lower.endsWith(".tgz") ||
                    lower.endsWith(".tar.zst") ||
                    lower.endsWith(".tar.xz") ||
                    lower.endsWith(".zip")
                if (!isSupportedArchive) continue
                if (excludedOs.any { lower.contains(it) }) continue
                if (excludedGpu.any { lower.contains(it) }) continue
                if (lower.startsWith("cudart-")) continue

                val isLinuxOs = lower.contains("ubuntu") || lower.contains("linux") || lower.contains("debian")
                if (!isLinuxOs) continue

                val archMatches = if (isArm64) {
                    lower.contains("arm64") || lower.contains("aarch64")
                } else {
                    lower.contains("x64") || lower.contains("x86_64") || lower.contains("amd64")
                }
                if (!archMatches) continue

                var score = 0
                if (lower.contains("ubuntu")) score += 40
                if (!lower.contains("vulkan")) score += 30
                if (!lower.contains("snapdragon")) score += 15
                if (lower.contains("cpu")) score += 10
                if (lower.endsWith(".tar.gz") || lower.endsWith(".tgz") || lower.endsWith(".tar.zst")) score += 8

                val sizeBytes = obj.optLong("size", 0L)
                val sizeLabel = if (sizeBytes > 0L) PiOllamaManager.formatSizeBytes(sizeBytes) else "~35 MB"
                if (score > bestScore) {
                    bestScore = score
                    bestPair = url to sizeLabel
                }
            }
            bestPair
        }.getOrNull()
    }

    internal fun extractCpuAssetFromReleasesArrayJson(
        releasesArrayJson: String,
        primaryAbi: String
    ): Triple<String, String, Boolean>? {
        if (releasesArrayJson.isBlank()) return null
        return runCatching {
            val arr = JSONArray(releasesArrayJson)
            for (i in 0 until arr.length()) {
                val rel = arr.optJSONObject(i) ?: continue
                val hit = extractCpuAssetUrlFromReleaseJson(rel.toString(), primaryAbi, allowVulkanFallback = false)
                if (hit != null) return@runCatching Triple(hit.first, hit.second, false)
            }
            for (i in 0 until arr.length()) {
                val rel = arr.optJSONObject(i) ?: continue
                val hit = extractCpuAssetUrlFromReleaseJson(rel.toString(), primaryAbi, allowVulkanFallback = true)
                if (hit != null) return@runCatching Triple(hit.first, hit.second, true)
            }
            null
        }.getOrNull()
    }

    private fun extractAssetUrlFromExpandedHtml(html: String, primaryAbi: String): Triple<String, String, Boolean>? {
        if (html.isBlank()) return null
        val isArm64 = primaryAbi.contains("arm64", ignoreCase = true) || primaryAbi.contains("aarch64", ignoreCase = true)
        val isX64 = primaryAbi.contains("x86_64", ignoreCase = true) || primaryAbi.contains("amd64", ignoreCase = true)
        if (!isArm64 && !isX64) return null
        val hrefRegex = Regex("""href=["'](/ggml-org/llama\.cpp/releases/download/[^"']+)["']""", RegexOption.IGNORE_CASE)
        val fakeAssets = JSONArray()
        hrefRegex.findAll(html).forEach { m ->
            val path = m.groupValues[1]
            val name = path.substringAfterLast('/')
            fakeAssets.put(
                JSONObject()
                    .put("name", name)
                    .put("browser_download_url", "https://github.com$path")
                    .put("size", 0L)
            )
        }
        val wrapper = JSONObject().put("assets", fakeAssets).toString()
        extractCpuAssetUrlFromReleaseJson(wrapper, primaryAbi, allowVulkanFallback = false)?.let {
            return Triple(it.first, it.second, false)
        }
        extractCpuAssetUrlFromReleaseJson(wrapper, primaryAbi, allowVulkanFallback = true)?.let {
            return Triple(it.first, it.second, true)
        }
        return null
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

    fun cancelActiveInstall(): Boolean {
        val call = activeInstallCall.getAndSet(null) ?: return false
        runCatching { call.cancel() }
        return true
    }

    suspend fun installLlamaCppCpu(
        context: Context,
        distro: LinuxDistro,
        diag: LinuxEnvDiagnostics?,
        launchPlan: LaunchPlan?,
        onPercent: ((Int?) -> Unit)? = null,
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
            onPercent?.invoke(null)
            onProgress("consultando última versión ligera CPU de llama.cpp…")
            val relReq = Request.Builder()
                .url(GITHUB_LATEST_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "PiTerminal/1.0")
                .get()
                .build()
            val relRes = ResumableDownloader.executeWithRetry(relReq, client = apiClient, maxRetries = 2) { resp ->
                resp.body?.string().orEmpty()
            }
            var resolved: Triple<String, String, Boolean>? = relRes.getOrNull()?.let { relJson ->
                extractCpuAssetUrlFromReleaseJson(relJson, diag.primaryAbi, allowVulkanFallback = false)?.let {
                    Triple(it.first, it.second, false)
                }
            }

            if (resolved == null) {
                onProgress("buscando compilación ${diag.primaryAbi} en releases recientes de llama.cpp…")
                val listReq = Request.Builder()
                    .url(GITHUB_RELEASES_URL)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "PiTerminal/1.0")
                    .get()
                    .build()
                val listRes = ResumableDownloader.executeWithRetry(listReq, client = apiClient, maxRetries = 2) { resp ->
                    resp.body?.string().orEmpty()
                }
                resolved = listRes.getOrNull()?.let { arrJson ->
                    extractCpuAssetFromReleasesArrayJson(arrJson, diag.primaryAbi)
                }
            }

            if (resolved == null) {
                onProgress("consultando assets web de llama.cpp…")
                val htmlLatestReq = Request.Builder()
                    .url("https://github.com/ggml-org/llama.cpp/releases/latest")
                    .header("User-Agent", "PiTerminal/1.0")
                    .get()
                    .build()
                val finalTagUrl = ResumableDownloader.executeWithRetry(htmlLatestReq, client = apiClient, maxRetries = 1) { resp ->
                    resp.request.url.toString()
                }.getOrNull().orEmpty()
                val tag = finalTagUrl.substringAfter("/releases/tag/", "").substringBefore('?').trim()
                if (tag.isNotEmpty()) {
                    val expandedReq = Request.Builder()
                        .url("https://github.com/ggml-org/llama.cpp/releases/expanded_assets/$tag")
                        .header("User-Agent", "PiTerminal/1.0")
                        .get()
                        .build()
                    val expandedHtml = ResumableDownloader.executeWithRetry(expandedReq, client = apiClient, maxRetries = 1) { resp ->
                        resp.body?.string().orEmpty()
                    }.getOrNull().orEmpty()
                    resolved = extractAssetUrlFromExpandedHtml(expandedHtml, diag.primaryAbi)
                }
            }

            val (assetUrl, sizeLabel, isVulkanFallback) = resolved
                ?: return@withContext Result.failure(
                    IllegalStateException(
                        "llama.cpp no publicó paquete Linux precompilado para ${diag.primaryAbi} en los últimos 20 releases; usa «ollama (sin CUDA)» en la misma tarjeta."
                    )
                )

            onProgress("descargando motor ligero CPU ($sizeLabel)…")
            val urlHash = (assetUrl.hashCode() and 0x7FFFFFFF).toString(16)
            val pkgFile = File(context.cacheDir, "llama_cpp_$urlHash.pkg")
            val dl = ResumableDownloader.downloadFileResumable(
                url = assetUrl,
                destFile = pkgFile,
                client = downloadClient,
                maxRetries = 5,
                minExpectedBytes = 512 * 1024L,
                activeCallRef = activeInstallCall,
                onProgress = { prog ->
                    onPercent?.invoke(prog.percent)
                    onProgress("motor CPU ($sizeLabel) · ${prog.statusText}")
                }
            )
            if (!dl.ok) {
                return@withContext Result.failure(
                    IllegalStateException("Error descargando llama.cpp: ${dl.error ?: "fallo de red"}")
                )
            }

            onPercent?.invoke(null)
            onProgress("extrayendo motor CPU en /usr/local/llama_cpp…")
            val extractDir = File(diag.rootfsDir, "usr/local/llama_cpp").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            val res = if (assetUrl.lowercase().endsWith(".zip")) {
                RootfsInstaller.extractOverlayZipFile(
                    zipFile = pkgFile,
                    targetDir = extractDir,
                    entryFilter = ::shouldIncludeLlamaCpuEntry,
                    onProgress = onProgress
                )
            } else {
                BufferedInputStream(pkgFile.inputStream(), 64 * 1024).use { bis ->
                    val compression = RootfsInstaller.detectCompression(bis, assetUrl)
                    RootfsInstaller.extractOverlayTarStream(
                        rawStream = bis,
                        compression = compression,
                        targetDir = extractDir,
                        entryFilter = ::shouldIncludeLlamaCpuEntry,
                        onProgress = onProgress
                    )
                }
            }
            if (!res.ok) {
                pkgFile.delete()
                return@withContext Result.failure(IllegalStateException("Error extrayendo llama.cpp: ${res.message}"))
            }
            pkgFile.delete()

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
                buildString {
                    appendLine("#!/bin/sh")
                    appendLine("export LD_LIBRARY_PATH=\"${libDirs}${if (libDirs.isNotEmpty()) ":" else ""}${'$'}{LD_LIBRARY_PATH:-}\"")
                    if (isVulkanFallback) {
                        appendLine("export GGML_VK_VISIBLE_DEVICES=\"\"")
                    }
                    appendLine("exec \"$serverRootfsPath\" \"${'$'}@\"")
                }
            )
            runCatching { Os.chmod(wrapperFile.absolutePath, 0b111_101_101) }
            modelsDirInRootfs(diag)

            onProgress("preparando librerías CPU en ${distro.key}…")
            val prepCmd = when (distro) {
                LinuxDistro.ALPINE_321 -> """
                    rm -f /lib/apk/db/lock /var/cache/apk/*.lock 2>/dev/null || true
                    apk update >/dev/null 2>&1 || true
                    apk add --no-cache gcompat libstdc++ libgcc libgomp ca-certificates ${if (isVulkanFallback) "vulkan-loader" else ""} >/dev/null 2>&1 || true
                """.trimIndent()
                LinuxDistro.DEBIAN_BOOKWORM, LinuxDistro.DEBIAN_12 -> """
                    if [ ! -f /usr/lib/aarch64-linux-gnu/libgomp.so.1 ] && [ ! -f /usr/lib/x86_64-linux-gnu/libgomp.so.1 ] ${if (isVulkanFallback) "|| [ ! -f /usr/lib/aarch64-linux-gnu/libvulkan.so.1 ]" else ""}; then
                      export DEBIAN_FRONTEND=noninteractive
                      mkdir -p /etc/apt/apt.conf.d /var/lib/apt/lists/partial /var/cache/apt/archives/partial /tmp
                      printf 'APT::Sandbox::User "root";\nDPkg::Lock::Timeout "60";\n' > /etc/apt/apt.conf.d/99pi-proot
                      rm -f /var/lib/dpkg/lock-frontend /var/lib/dpkg/lock /var/lib/apt/lists/lock /var/cache/apt/archives/lock
                      apt-get -o APT::Sandbox::User=root update >/dev/null 2>&1 || true
                      apt-get -o APT::Sandbox::User=root install -y --no-install-recommends libgomp1 ca-certificates ${if (isVulkanFallback) "libvulkan1" else ""} >/dev/null 2>&1 || true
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

            val hits = ResumableDownloader.executeWithRetry(
                Request.Builder()
                    .url("https://huggingface.co/api/models?search=${URLEncoder.encode(q, "UTF-8")}&filter=gguf&sort=downloads&direction=-1&limit=10")
                    .header("User-Agent", "PiTerminal/1.0")
                    .get()
                    .build(),
                client = apiClient,
                maxRetries = 2
            ) { resp ->
                parseHfSearchModelsJson(resp.body?.string().orEmpty())
            }.getOrDefault(emptyList())

            if (hits.isEmpty()) return@withContext local
            val merged = linkedMapOf<String, LlamaCpuCatalogItem>()
            local.forEach { merged[it.repoId.lowercase()] = it }

            for ((repoId, downloads) in hits.take(6)) {
                val key = repoId.lowercase()
                if (key in merged) continue
                val fileInfo = ResumableDownloader.executeWithRetry(
                    Request.Builder()
                        .url("https://huggingface.co/api/models/$repoId/tree/main")
                        .header("User-Agent", "PiTerminal/1.0")
                        .get()
                        .build(),
                    client = apiClient,
                    maxRetries = 2
                ) { resp ->
                    pickBestGgufFilenameFromTreeJson(resp.body?.string().orEmpty())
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

        val dl = ResumableDownloader.downloadFileResumable(
            url = cleanUrl,
            destFile = finalFile,
            client = downloadClient,
            maxRetries = 5,
            minExpectedBytes = 1024L,
            activeCallRef = activeGgufCall,
            onProgress = { prog ->
                onProgress(prog.statusText, prog.percent)
            }
        )

        if (dl.ok) {
            Result.success(
                LocalGgufModel(
                    filename = cleanFilename,
                    sizeBytes = dl.file.length(),
                    rootfsPath = "/root/.llama/models/$cleanFilename"
                )
            )
        } else {
            Result.failure(IllegalStateException(dl.error ?: "Error descargando $cleanFilename"))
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
