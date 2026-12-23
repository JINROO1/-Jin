package com.example.engine

import android.content.Context
import android.system.Os
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@Immutable
data class OllamaLocalModel(
    val name: String,
    val sizeBytes: Long = 0L,
    val parameterSize: String = "",
    val quantization: String = "",
    val family: String = "",
    val modifiedAt: String = ""
)

@Immutable
data class OllamaCatalogModel(
    val name: String,
    val baseName: String,
    val description: String,
    val tags: List<String> = emptyList(),
    val pullsLabel: String = "",
    val category: String = "chat",
    val sizeHint: String = "",
    val isRemoteSearchHit: Boolean = false
)

@Immutable
data class OllamaProbeSnapshot(
    val installed: Boolean = false,
    val cliVersion: String = "",
    val serverAlive: Boolean = false,
    val hostUrl: String = PiOllamaManager.DEFAULT_HOST_URL,
    val localModels: List<OllamaLocalModel> = emptyList(),
    val runningModels: List<String> = emptyList(),
    val error: String? = null
)

data class OllamaPullProgress(
    val model: String,
    val status: String,
    val completed: Long = 0L,
    val total: Long = 0L,
    val percent: Int? = null,
    val error: String? = null
)

/**
 * Instalador y gestor completo de Ollama en rootfs Linux (PRoot/CHRoot) + API REST (/api/tags, /api/pull, /api/delete):
 *  - Descarga el binario oficial de Ollama (arm64 / amd64) directo a `/usr/local` dentro del rootfs con progreso real.
 *  - Arranca y detiene `ollama serve` en segundo plano con variables seguras para móvil/PRoot.
 *  - Lista modelos instalados localmente, elimina modelos, busca en ollama.com/search + catálogo curado y descarga modelos con progreso NDJSON en vivo.
 */
object PiOllamaManager {

    const val DEFAULT_HOST_URL = "http://127.0.0.1:11434"
    private const val OLLAMA_PATH_EXPORT =
        "export HOME=/root PATH=\"/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/root/.local/bin:\$PATH\""

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val MODEL_TAG_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,127}$")

    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(4000, TimeUnit.MILLISECONDS)
        .build()

    private val pullClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val webSearchClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val managedDaemon = AtomicReference<Process?>(null)
    private val activePullCall = AtomicReference<Call?>(null)
    private val activeInstallCall = AtomicReference<Call?>(null)
    private val daemonLogRing = ArrayDeque<String>(120)

    val CURATED_CATALOG: List<OllamaCatalogModel> = listOf(
        OllamaCatalogModel(
            name = "qwen2.5-coder:1.5b",
            baseName = "qwen2.5-coder",
            description = "Especialista en código compacto, ideal para móviles ARM64 (4 GB+ RAM).",
            tags = listOf("0.5b", "1.5b", "3b", "7b", "14b"),
            pullsLabel = "código · ligero",
            category = "código",
            sizeHint = "~1.0 GB"
        ),
        OllamaCatalogModel(
            name = "qwen2.5-coder:3b",
            baseName = "qwen2.5-coder",
            description = "Equilibrio rápido para edición, refactoring y shell en dispositivo.",
            tags = listOf("1.5b", "3b", "7b"),
            pullsLabel = "recomendado",
            category = "código",
            sizeHint = "~1.9 GB"
        ),
        OllamaCatalogModel(
            name = "qwen2.5-coder:7b",
            baseName = "qwen2.5-coder",
            description = "Modelo de código de alta precisión para dispositivos con 8-12 GB RAM.",
            tags = listOf("3b", "7b", "14b"),
            pullsLabel = "código pro",
            category = "código",
            sizeHint = "~4.7 GB"
        ),
        OllamaCatalogModel(
            name = "smollm2:360m",
            baseName = "smollm2",
            description = "Ultra ligero (270 MB) para probar Ollama al instante con muy poca RAM.",
            tags = listOf("135m", "360m", "1.7b"),
            pullsLabel = "ultra rápido",
            category = "ligero",
            sizeHint = "~270 MB"
        ),
        OllamaCatalogModel(
            name = "gemma3:1b",
            baseName = "gemma3",
            description = "Gemma 3 compacto de Google con ventana amplia y baja latencia.",
            tags = listOf("270m", "1b", "4b", "12b"),
            pullsLabel = "google · ligero",
            category = "ligero",
            sizeHint = "~815 MB"
        ),
        OllamaCatalogModel(
            name = "gemma3:4b",
            baseName = "gemma3",
            description = "Gemma 3 multimodal/texto de propósito general con gran coherencia.",
            tags = listOf("1b", "4b", "12b"),
            pullsLabel = "google · 4b",
            category = "chat",
            sizeHint = "~3.3 GB"
        ),
        OllamaCatalogModel(
            name = "llama3.2:1b",
            baseName = "llama3.2",
            description = "Meta Llama 3.2 1B optimizado para edge/móvil y respuestas ágiles.",
            tags = listOf("1b", "3b"),
            pullsLabel = "meta · móvil",
            category = "ligero",
            sizeHint = "~1.3 GB"
        ),
        OllamaCatalogModel(
            name = "llama3.2:3b",
            baseName = "llama3.2",
            description = "Meta Llama 3.2 3B versátil para chat, resumen y seguimiento de instrucciones.",
            tags = listOf("1b", "3b"),
            pullsLabel = "meta · chat",
            category = "chat",
            sizeHint = "~2.0 GB"
        ),
        OllamaCatalogModel(
            name = "qwen3:1.7b",
            baseName = "qwen3",
            description = "Qwen 3 compacto con soporte de razonamiento híbrido.",
            tags = listOf("0.6b", "1.7b", "4b", "8b"),
            pullsLabel = "thinking",
            category = "razonamiento",
            sizeHint = "~1.4 GB"
        ),
        OllamaCatalogModel(
            name = "qwen3:4b",
            baseName = "qwen3",
            description = "Qwen 3 4B sólido para lógica paso a paso, análisis y programación.",
            tags = listOf("1.7b", "4b", "8b"),
            pullsLabel = "thinking",
            category = "razonamiento",
            sizeHint = "~2.6 GB"
        ),
        OllamaCatalogModel(
            name = "deepseek-r1:1.5b",
            baseName = "deepseek-r1",
            description = "DeepSeek-R1 destilado compacto con cadena de pensamiento.",
            tags = listOf("1.5b", "7b", "8b"),
            pullsLabel = "razonamiento",
            category = "razonamiento",
            sizeHint = "~1.1 GB"
        ),
        OllamaCatalogModel(
            name = "phi4-mini",
            baseName = "phi4-mini",
            description = "Microsoft Phi-4 Mini (3.8B) enfocado en lógica, matemáticas y texto.",
            tags = listOf("latest", "3.8b"),
            pullsLabel = "microsoft",
            category = "razonamiento",
            sizeHint = "~2.5 GB"
        ),
        OllamaCatalogModel(
            name = "mistral:7b",
            baseName = "mistral",
            description = "Modelo clásico de 7B equilibrado para conversación y redacción.",
            tags = listOf("7b", "latest"),
            pullsLabel = "clásico 7b",
            category = "chat",
            sizeHint = "~4.1 GB"
        ),
        OllamaCatalogModel(
            name = "codellama:7b",
            baseName = "codellama",
            description = "Meta Code Llama para generación y explicación de código.",
            tags = listOf("7b", "13b"),
            pullsLabel = "código",
            category = "código",
            sizeHint = "~3.8 GB"
        ),
        OllamaCatalogModel(
            name = "nomic-embed-text",
            baseName = "nomic-embed-text",
            description = "Embeddings locales rápidos para RAG y búsqueda semántica.",
            tags = listOf("latest"),
            pullsLabel = "embeddings",
            category = "embeddings",
            sizeHint = "~274 MB"
        )
    )

    fun deriveHostUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return DEFAULT_HOST_URL
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
        val clean = withScheme.trimEnd('/')
        val suffixes = listOf(
            "/v1/chat/completions",
            "/v1/completions",
            "/v1/models",
            "/api/tags",
            "/api/pull",
            "/api/chat",
            "/api/generate",
            "/v1"
        )
        for (suffix in suffixes) {
            if (clean.endsWith(suffix, ignoreCase = true)) {
                return clean.dropLast(suffix.length).trimEnd('/').ifBlank { DEFAULT_HOST_URL }
            }
        }
        return clean
    }

    fun chatCompletionsUrl(hostOrBaseUrl: String): String =
        "${deriveHostUrl(hostOrBaseUrl)}/v1/chat/completions"

    fun sanitizeModelTag(raw: String): String? {
        val trimmed = raw.trim().removePrefix("ollama/").trim()
        if (trimmed.isEmpty() || trimmed.length > 128) return null
        if (!MODEL_TAG_REGEX.matches(trimmed)) return null
        if (trimmed.contains("..")) return null
        return trimmed
    }

    fun formatSizeBytes(bytes: Long): String {
        if (bytes <= 0L) return "—"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.0f MB", bytes / mb)
            else -> String.format("%.0f KB", bytes / kb)
        }
    }

    fun ollamaArchiveArchForAbi(primaryAbi: String): String? = when {
        primaryAbi.contains("arm64", ignoreCase = true) ||
            primaryAbi.contains("aarch64", ignoreCase = true) -> "arm64"
        primaryAbi.contains("x86_64", ignoreCase = true) ||
            primaryAbi.contains("amd64", ignoreCase = true) -> "amd64"
        else -> null
    }

    fun ollamaDownloadUrlsForArch(arch: String): List<String> = listOf(
        "https://ollama.com/download/ollama-linux-$arch.tar.zst",
        "https://github.com/ollama/ollama/releases/latest/download/ollama-linux-$arch.tar.zst",
        "https://ollama.com/download/ollama-linux-$arch.tgz",
        "https://github.com/ollama/ollama/releases/latest/download/ollama-linux-$arch.tgz"
    )

    /**
     * Filtra los blobs pesados de GPU (CUDA, ROCm, Vulkan, JetPack) al extraer el tarball de Ollama,
     * dejando únicamente el binario `ollama` y las librerías de CPU para Android ARM64/x86_64.
     */
    fun shouldIncludeOllamaCpuEntry(entryPath: String): Boolean {
        val norm = entryPath.lowercase().removePrefix("./").trimStart('/')
        if (norm.isEmpty()) return false
        val gpuMarkers = listOf(
            "cuda_", "/cuda", "libcublas", "libcudnn", "libcudart",
            "libnccl", "libnvrtc", "libcusparse", "libcurand", "libcusolver",
            "rocm", "libhip", "libhsa", "amdgpu",
            "vulkan", "libggml-cuda", "libggml-hip", "libggml-sycl", "libggml-vulkan",
            "jetpack"
        )
        return gpuMarkers.none { marker -> norm.contains(marker) }
    }

    fun filterCatalog(
        query: String,
        category: String = "todos",
        catalog: List<OllamaCatalogModel> = CURATED_CATALOG
    ): List<OllamaCatalogModel> {
        val normCat = category.trim().lowercase()
        val normQ = query.trim().lowercase()
        return catalog.filter { item ->
            val catOk = normCat.isEmpty() || normCat == "todos" || item.category.equals(normCat, ignoreCase = true)
            val qOk = normQ.isEmpty() ||
                item.name.lowercase().contains(normQ) ||
                item.baseName.lowercase().contains(normQ) ||
                item.description.lowercase().contains(normQ) ||
                item.category.lowercase().contains(normQ) ||
                item.tags.any { it.lowercase().contains(normQ) }
            catOk && qOk
        }
    }

    fun parseTagsResponse(body: String): List<OllamaLocalModel> {
        if (body.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(body)
            val arr = root.optJSONArray("models") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name").ifBlank { obj.optString("model") }.trim()
                    if (name.isEmpty()) continue
                    val details = obj.optJSONObject("details")
                    add(
                        OllamaLocalModel(
                            name = name,
                            sizeBytes = obj.optLong("size", 0L),
                            parameterSize = details?.optString("parameter_size", "").orEmpty(),
                            quantization = details?.optString("quantization_level", "").orEmpty(),
                            family = details?.optString("family", "").orEmpty(),
                            modifiedAt = obj.optString("modified_at", "").take(10)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun parseRunningModelsResponse(body: String): List<String> {
        if (body.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONObject(body).optJSONArray("models") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name").ifBlank { obj.optString("model") }.trim()
                    if (name.isNotEmpty()) add(name)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun parseVersionResponse(body: String): String {
        if (body.isBlank()) return ""
        return runCatching {
            JSONObject(body).optString("version", "").trim()
        }.getOrDefault("")
    }

    fun parsePullProgressLine(model: String, jsonLine: String): OllamaPullProgress? {
        val trimmed = jsonLine.trim()
        if (!trimmed.startsWith("{")) return null
        return runCatching {
            val obj = JSONObject(trimmed)
            val err = obj.optString("error", "").trim()
            if (err.isNotEmpty()) {
                return OllamaPullProgress(model = model, status = "error", error = err)
            }
            val status = obj.optString("status", "").trim().ifBlank { "descargando…" }
            val completed = obj.optLong("completed", 0L)
            val total = obj.optLong("total", 0L)
            val pct = if (total > 0L) ((completed * 100L) / total).toInt().coerceIn(0, 100) else null
            OllamaPullProgress(
                model = model,
                status = status,
                completed = completed,
                total = total,
                percent = pct
            )
        }.getOrNull()
    }

    fun buildPullRequestBody(modelTag: String): String =
        JSONObject().put("model", modelTag).put("stream", true).toString()

    fun buildDeleteRequestBody(modelTag: String): String =
        JSONObject().put("model", modelTag).toString()

    /**
     * Extrae modelos desde `https://ollama.com/search?q=...` sin librerías externas.
     */
    fun parseOllamaLibraryHtml(html: String): List<OllamaCatalogModel> {
        if (html.isBlank()) return emptyList()
        val results = mutableListOf<OllamaCatalogModel>()
        val seen = mutableSetOf<String>()
        val anchorRegex = Regex(
            """<a\s+[^>]*href="/library/([a-zA-Z0-9._-]+)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        val stripTags = Regex("<[^>]+>")
        val wsRegex = Regex("\\s+")
        val pullsRegex = Regex("""([0-9.,]+[KMBkmb]?\s+Pulls?)""", RegexOption.IGNORE_CASE)
        val tagTokenRegex = Regex("""\b(\d+(?:\.\d+)?[bm]|latest|mini|small|medium|large)\b""", RegexOption.IGNORE_CASE)

        for (m in anchorRegex.findAll(html)) {
            val slug = m.groupValues[1].trim()
            if (slug.isEmpty() || !seen.add(slug)) continue
            val innerHtml = m.groupValues[2]
            val plain = innerHtml
                .replace(stripTags, " ")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace(wsRegex, " ")
                .trim()
            val pullsMatch = pullsRegex.find(plain)?.groupValues?.getOrNull(1).orEmpty()
            val sizes = tagTokenRegex.findAll(plain).map { it.value.lowercase() }.distinct().take(5).toList()
            val cleanedDesc = plain
                .removePrefix(slug)
                .replace(pullsRegex, "")
                .trim()
                .take(140)
                .ifBlank { "Modelo disponible en la biblioteca de Ollama ($slug)." }
            val defaultTag = sizes.firstOrNull { it != "latest" }?.let { "$slug:$it" } ?: slug
            val cat = when {
                slug.contains("coder") || slug.contains("code") -> "código"
                slug.contains("embed") -> "embeddings"
                slug.contains("r1") || slug.contains("qwen3") -> "razonamiento"
                else -> "chat"
            }
            results += OllamaCatalogModel(
                name = defaultTag,
                baseName = slug,
                description = cleanedDesc,
                tags = sizes.ifEmpty { listOf("latest") },
                pullsLabel = pullsMatch.ifBlank { "ollama.com" },
                category = cat,
                sizeHint = if (sizes.isNotEmpty()) sizes.joinToString("/") else "hub",
                isRemoteSearchHit = true
            )
            if (results.size >= 24) break
        }
        return results
    }

    private fun appendLog(line: String) {
        val clean = line.trimEnd()
        if (clean.isEmpty()) return
        synchronized(daemonLogRing) {
            if (daemonLogRing.size >= 120) daemonLogRing.removeFirst()
            daemonLogRing.addLast(clean)
        }
    }

    fun recentLogs(): String = synchronized(daemonLogRing) {
        daemonLogRing.joinToString("\n").ifBlank { "(sin registros recientes de ollama serve)" }
    }

    fun findBinaryInRootfs(diag: LinuxEnvDiagnostics?): File? {
        if (diag == null || !diag.rootfsInstalled) return null
        val candidates = listOf(
            "usr/local/bin/ollama",
            "usr/bin/ollama",
            "bin/ollama",
            "usr/local/ollama"
        )
        return candidates
            .map { File(diag.rootfsDir, it) }
            .firstOrNull { it.exists() && it.isFile && it.length() > 1024L }
    }

    suspend fun probeSnapshot(
        diag: LinuxEnvDiagnostics?,
        launchPlan: LaunchPlan?,
        hostUrl: String
    ): OllamaProbeSnapshot = withContext(Dispatchers.IO) {
        val cleanHost = deriveHostUrl(hostUrl)
        val localBin = findBinaryInRootfs(diag)
        var installed = localBin != null
        var cliVersion = ""

        val (serverAlive, apiVersion, models, running, apiErr) = probeHttpServer(cleanHost)
        if (apiVersion.isNotBlank()) {
            cliVersion = apiVersion
        }
        if (cliVersion.isBlank() && diag != null && diag.rootfsInstalled && launchPlan != null && localBin != null) {
            val verRes = AndroidLinuxEnv.executeInRootfs(
                plan = launchPlan,
                command = "$OLLAMA_PATH_EXPORT; ollama --version 2>/dev/null || true",
                timeoutSeconds = 6L,
                maxOutputChars = 400
            )
            val parsed = verRes.output
                .lines()
                .firstOrNull { it.contains("version", ignoreCase = true) || it.contains("ollama", ignoreCase = true) }
                ?.trim()
                .orEmpty()
            if (parsed.isNotBlank() && !parsed.startsWith("(sin salida")) {
                cliVersion = parsed.removePrefix("ollama version is").trim()
                installed = true
            }
        }

        OllamaProbeSnapshot(
            installed = installed,
            cliVersion = cliVersion,
            serverAlive = serverAlive,
            hostUrl = cleanHost,
            localModels = models,
            runningModels = running,
            error = apiErr
        )
    }

    private data class HttpProbe(
        val alive: Boolean,
        val version: String,
        val models: List<OllamaLocalModel>,
        val running: List<String>,
        val error: String?
    )

    private fun probeHttpServer(hostUrl: String): HttpProbe {
        var alive = false
        var models = emptyList<OllamaLocalModel>()
        var running = emptyList<String>()
        var version = ""
        var err: String? = null

        try {
            val req = Request.Builder().url("$hostUrl/api/tags").get().build()
            probeClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    alive = true
                    models = parseTagsResponse(resp.body?.string().orEmpty())
                } else {
                    err = "HTTP ${resp.code}"
                }
            }
        } catch (t: Throwable) {
            err = t.message ?: t.javaClass.simpleName
        }

        if (alive) {
            runCatching {
                val verReq = Request.Builder().url("$hostUrl/api/version").get().build()
                probeClient.newCall(verReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        version = parseVersionResponse(resp.body?.string().orEmpty())
                    }
                }
            }
            runCatching {
                val psReq = Request.Builder().url("$hostUrl/api/ps").get().build()
                probeClient.newCall(psReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        running = parseRunningModelsResponse(resp.body?.string().orEmpty())
                    }
                }
            }
        }

        return HttpProbe(alive = alive, version = version, models = models, running = running, error = err)
    }

    fun cancelActiveInstall(): Boolean {
        val call = activeInstallCall.getAndSet(null) ?: return false
        runCatching { call.cancel() }
        return true
    }

    suspend fun installOllamaInRootfs(
        context: Context,
        distro: LinuxDistro,
        diag: LinuxEnvDiagnostics?,
        launchPlan: LaunchPlan?,
        hostUrl: String = DEFAULT_HOST_URL,
        onPercent: ((Int?) -> Unit)? = null,
        onProgress: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        if (diag == null || !diag.rootfsInstalled || launchPlan == null) {
            return@withContext Result.failure(
                IllegalStateException("Instala primero un entorno Linux (${distro.label}) en la pestaña «entorno».")
            )
        }
        val arch = ollamaArchiveArchForAbi(diag.primaryAbi)
            ?: return@withContext Result.failure(
                IllegalStateException("Ollama local requiere ABI arm64-v8a o x86_64 (detectada: ${diag.primaryAbi}). Puedes conectar una URL remota en Endpoint.")
            )

        val usrLocal = File(diag.rootfsDir, "usr/local").apply { mkdirs() }

        try {
            val urls = ollamaDownloadUrlsForArch(arch)
            var extractOk = false
            var lastFailure = ""

            for (url in urls) {
                onPercent?.invoke(null)
                onProgress("conectando (${url.substringAfterLast('/')})…")
                val urlHash = (url.hashCode() and 0x7FFFFFFF).toString(16)
                val pkgFile = File(context.cacheDir, "ollama_${arch}_$urlHash.pkg")
                val dl = ResumableDownloader.downloadFileResumable(
                    url = url,
                    destFile = pkgFile,
                    maxRetries = 5,
                    minExpectedBytes = 1024L * 1024L,
                    activeCallRef = activeInstallCall,
                    onProgress = { prog ->
                        onPercent?.invoke(prog.percent)
                        onProgress("Ollama ($arch) · ${prog.statusText}")
                    }
                )
                if (!dl.ok) {
                    lastFailure = dl.error ?: "error descargando ${url.substringAfterLast('/')}"
                    if (dl.canceled) break
                    continue
                }
                onPercent?.invoke(null)
                onProgress("extrayendo CPU sin CUDA (${url.substringAfterLast('/')})…")
                val extractRes = BufferedInputStream(pkgFile.inputStream(), 64 * 1024).use { bis ->
                    val compression = RootfsInstaller.detectCompression(bis, url)
                    RootfsInstaller.extractOverlayTarStream(
                        rawStream = bis,
                        compression = compression,
                        targetDir = usrLocal,
                        entryFilter = ::shouldIncludeOllamaCpuEntry,
                        onProgress = onProgress
                    )
                }
                if (extractRes.ok) {
                    pkgFile.delete()
                    extractOk = true
                    break
                } else {
                    // Si el archivo extraído estaba corrupto, descartarlo antes de probar el mirror
                    pkgFile.delete()
                    lastFailure = extractRes.message
                }
            }

            if (!extractOk) {
                return@withContext Result.failure(
                    IllegalStateException("No se pudo instalar Ollama ($arch): $lastFailure")
                )
            }

            // Normalizar ruta del binario y permisos ejecutables
            val binDir = File(usrLocal, "bin").apply { mkdirs() }
            val targetBin = File(binDir, "ollama")
            val rootOllama = File(usrLocal, "ollama")
            if (!targetBin.exists() && rootOllama.exists() && rootOllama.isFile) {
                rootOllama.renameTo(targetBin)
            }
            if (!targetBin.exists()) {
                return@withContext Result.failure(
                    IllegalStateException("Paquete extraído, pero no se encontró bin/ollama en /usr/local.")
                )
            }
            runCatching { Os.chmod(targetBin.absolutePath, 0b111_101_101) }
            File(usrLocal, "lib/ollama").walkTopDown().filter { it.isFile }.forEach { f ->
                runCatching { Os.chmod(f.absolutePath, 0b111_101_101) }
            }

            onProgress("preparando certificados TLS y librerías en ${distro.key}…")
            val prepCmd = when (distro) {
                LinuxDistro.ALPINE_321 -> """
                    rm -f /lib/apk/db/lock /var/cache/apk/*.lock 2>/dev/null || true
                    apk update >/dev/null 2>&1 || true
                    apk add --no-cache ca-certificates libstdc++ gcompat >/dev/null 2>&1 || true
                    mkdir -p /root/.ollama/models /tmp
                """.trimIndent()
                LinuxDistro.DEBIAN_BOOKWORM, LinuxDistro.DEBIAN_12 -> """
                    if [ ! -f /etc/ssl/certs/ca-certificates.crt ]; then
                      export DEBIAN_FRONTEND=noninteractive
                      mkdir -p /etc/apt/apt.conf.d /var/lib/apt/lists/partial /var/cache/apt/archives/partial /tmp
                      printf 'APT::Sandbox::User "root";\nDPkg::Lock::Timeout "60";\n' > /etc/apt/apt.conf.d/99pi-proot
                      rm -f /var/lib/dpkg/lock-frontend /var/lib/dpkg/lock /var/lib/apt/lists/lock /var/cache/apt/archives/lock
                      apt-get -o APT::Sandbox::User=root update >/dev/null 2>&1 || true
                      apt-get -o APT::Sandbox::User=root install -y --no-install-recommends ca-certificates >/dev/null 2>&1 || true
                    fi
                    mkdir -p /root/.ollama/models /tmp
                """.trimIndent()
            }
            AndroidLinuxEnv.executeInRootfs(launchPlan, prepCmd, timeoutSeconds = 120L)

            val verCheck = AndroidLinuxEnv.executeInRootfs(
                plan = launchPlan,
                command = "$OLLAMA_PATH_EXPORT; ollama --version 2>&1 || true",
                timeoutSeconds = 10L
            )
            onProgress("iniciando servidor local ollama serve…")
            val started = startDaemon(launchPlan, hostUrl)
            val versionStr = verCheck.output.lines().firstOrNull { it.isNotBlank() }.orEmpty().ifBlank { "instalado" }
            Result.success(
                if (started) "Ollama listo ($versionStr) y servidor activo en ${deriveHostUrl(hostUrl)}"
                else "Ollama instalado ($versionStr). Pulsa «iniciar servidor» para activar ${deriveHostUrl(hostUrl)}."
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun startDaemon(
        launchPlan: LaunchPlan?,
        hostUrl: String = DEFAULT_HOST_URL
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanHost = deriveHostUrl(hostUrl)
        if (probeHttpServer(cleanHost).alive) return@withContext true
        if (launchPlan == null) return@withContext false

        val hostBind = cleanHost
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore('/')
            .ifBlank { "127.0.0.1:11434" }

        val prev = managedDaemon.get()
        if (prev != null && !prev.isAlive) {
            managedDaemon.compareAndSet(prev, null)
        }

        val checkPath = AndroidLinuxEnv.executeInRootfs(
            launchPlan,
            "$OLLAMA_PATH_EXPORT; command -v ollama || true",
            timeoutSeconds = 8L
        ).output.lines().firstOrNull { it.trim().startsWith("/") }?.trim()

        if (checkPath.isNullOrBlank()) {
            appendLog("[ollama] binario 'ollama' no encontrado en rootfs")
            return@withContext false
        }

        val envPrefix = "$OLLAMA_PATH_EXPORT " +
            "OLLAMA_HOST='$hostBind' " +
            "OLLAMA_ORIGINS='*' " +
            "OLLAMA_MODELS=/root/.ollama/models " +
            "OLLAMA_NUM_PARALLEL=1 " +
            "OLLAMA_MAX_LOADED_MODELS=1 " +
            "GIN_MODE=release"

        runCatching {
            appendLog("[ollama] iniciando $checkPath serve en $cleanHost…")
            val bgCmd = "$envPrefix; mkdir -p /root/.ollama/models /tmp; rm -f /tmp/ollama.log 2>/dev/null || true; " +
                "('$checkPath' serve >/tmp/ollama.log 2>&1 </dev/null &) ; sleep 1; tail -n 10 /tmp/ollama.log 2>/dev/null || true"
            val bgOut = AndroidLinuxEnv.executeInRootfs(launchPlan, bgCmd, timeoutSeconds = 12L).output
            if (bgOut.isNotBlank() && !bgOut.startsWith("(sin salida")) {
                bgOut.lines().forEach { appendLog(it) }
            }

            for (attempt in 0 until 20) {
                if (probeHttpServer(cleanHost).alive) {
                    appendLog("[ollama] servidor activo en $cleanHost")
                    return@withContext true
                }
                delay(450L)
            }

            // Fallback como proceso gestionado en primer plano
            val cur = managedDaemon.get()
            if (cur == null || !cur.isAlive) {
                appendLog("[ollama] reintentando con proceso gestionado…")
                val pb = AndroidLinuxEnv.buildRootfsProcessBuilder(
                    launchPlan,
                    "$envPrefix; mkdir -p /root/.ollama/models /tmp; exec '$checkPath' serve 2>&1"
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

                for (attempt in 0 until 24) {
                    delay(450L)
                    if (probeHttpServer(cleanHost).alive) {
                        appendLog("[ollama] servidor activo en $cleanHost (proceso gestionado)")
                        return@withContext true
                    }
                    if (!proc.isAlive && attempt >= 4) break
                }
            }

            val tail = AndroidLinuxEnv.executeInRootfs(
                launchPlan,
                "tail -n 30 /tmp/ollama.log 2>/dev/null || true",
                timeoutSeconds = 6L
            ).output
            if (tail.isNotBlank() && !tail.startsWith("(sin salida")) {
                tail.lines().forEach { appendLog(it) }
            }
            false
        }.getOrElse { e ->
            appendLog("[ollama] excepción iniciando daemon: ${e.message}")
            false
        }
    }

    suspend fun stopDaemon(launchPlan: LaunchPlan?): Boolean = withContext(Dispatchers.IO) {
        val hadManaged = managedDaemon.getAndSet(null)?.let { proc ->
            runCatching { proc.destroyForcibly() }
            true
        } ?: false
        if (launchPlan != null) {
            AndroidLinuxEnv.executeInRootfs(
                launchPlan,
                "pkill -f 'ollama serve' >/dev/null 2>&1 || true",
                timeoutSeconds = 6L
            )
        }
        appendLog("[ollama] servidor detenido")
        hadManaged || launchPlan != null
    }

    private val pullUserCanceled = AtomicBoolean(false)

    suspend fun pullModelStreaming(
        hostUrl: String,
        modelTag: String,
        onProgress: (OllamaPullProgress) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanTag = sanitizeModelTag(modelTag)
            ?: return@withContext Result.failure(IllegalArgumentException("Nombre de modelo inválido: $modelTag"))
        val cleanHost = deriveHostUrl(hostUrl)
        val reqBody = buildPullRequestBody(cleanTag)
        pullUserCanceled.set(false)

        val maxAttempts = 6
        var lastErrorMsg = "Error de red descargando $cleanTag"

        for (attempt in 1..maxAttempts) {
            if (pullUserCanceled.get()) {
                return@withContext Result.failure(IllegalStateException("Descarga de $cleanTag cancelada"))
            }
            val req = Request.Builder()
                .url("$cleanHost/api/pull")
                .post(reqBody.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val call = pullClient.newCall(req)
            activePullCall.set(call)

            var retryable = false
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val errText = resp.body?.string()?.take(400).orEmpty()
                        lastErrorMsg = "HTTP ${resp.code} descargando $cleanTag: $errText"
                        retryable = ResumableDownloader.isRetryableHttpCode(resp.code) && attempt < maxAttempts
                        if (!retryable) {
                            return@withContext Result.failure(IllegalStateException(lastErrorMsg))
                        }
                        return@use
                    }
                    val source = resp.body?.byteStream()
                    if (source == null) {
                        lastErrorMsg = "Respuesta vacía al descargar $cleanTag"
                        retryable = attempt < maxAttempts
                        return@use
                    }
                    var lastStatus = "preparando…"
                    var streamCompleted = false
                    source.bufferedReader().use { br ->
                        while (true) {
                            if (pullUserCanceled.get() || call.isCanceled()) {
                                return@withContext Result.failure(IllegalStateException("Descarga de $cleanTag cancelada"))
                            }
                            val line = br.readLine() ?: break
                            val parsed = parsePullProgressLine(cleanTag, line) ?: continue
                            if (!parsed.error.isNullOrBlank()) {
                                val errLower = parsed.error.lowercase()
                                val transientPullErr = listOf("timeout", "reset", "eof", "connection", "tls", "temporarily", "unavailable", "broken pipe", "i/o")
                                    .any { errLower.contains(it) }
                                lastErrorMsg = parsed.error
                                if (transientPullErr && attempt < maxAttempts) {
                                    retryable = true
                                    return@use
                                }
                                return@withContext Result.failure(IllegalStateException(parsed.error))
                            }
                            lastStatus = parsed.status
                            if (parsed.status.equals("success", ignoreCase = true)) {
                                streamCompleted = true
                            }
                            onProgress(parsed)
                        }
                    }
                    if (streamCompleted || lastStatus.isNotBlank()) {
                        return@withContext Result.success("Modelo $cleanTag listo ($lastStatus)")
                    }
                    lastErrorMsg = "Conexión cerrada antes de completar $cleanTag"
                    retryable = attempt < maxAttempts
                }
            } catch (e: IOException) {
                if (pullUserCanceled.get() || call.isCanceled()) {
                    return@withContext Result.failure(IllegalStateException("Descarga de $cleanTag cancelada", e))
                }
                lastErrorMsg = e.message ?: "Error de red"
                retryable = attempt < maxAttempts
            } catch (e: Exception) {
                if (pullUserCanceled.get() || call.isCanceled()) {
                    return@withContext Result.failure(IllegalStateException("Descarga de $cleanTag cancelada", e))
                }
                lastErrorMsg = e.message ?: "Error inesperado"
                retryable = attempt < maxAttempts
            } finally {
                activePullCall.compareAndSet(call, null)
            }

            if (!retryable) break
            val waitMs = ResumableDownloader.computeRetryDelayMs(attempt - 1)
            onProgress(
                OllamaPullProgress(
                    model = cleanTag,
                    status = "reconectando capa parcial ($attempt/${maxAttempts - 1}) en ${waitMs / 1000}s…"
                )
            )
            delay(waitMs)
        }
        Result.failure(IllegalStateException("$lastErrorMsg (capas parciales guardadas en Ollama para reanudar)"))
    }

    fun cancelActivePull(): Boolean {
        pullUserCanceled.set(true)
        val call = activePullCall.getAndSet(null) ?: return false
        runCatching { call.cancel() }
        return true
    }

    suspend fun deleteModel(hostUrl: String, modelTag: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanTag = sanitizeModelTag(modelTag)
            ?: return@withContext Result.failure(IllegalArgumentException("Nombre de modelo inválido"))
        val cleanHost = deriveHostUrl(hostUrl)
        val body = buildDeleteRequestBody(cleanTag).toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url("$cleanHost/api/delete")
            .method("DELETE", body)
            .build()
        runCatching {
            probeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val msg = resp.body?.string()?.take(240).orEmpty()
                    return@runCatching Result.failure(IllegalStateException("HTTP ${resp.code}: $msg"))
                }
                Result.success("Modelo $cleanTag eliminado")
            }
        }.getOrElse { Result.failure(it) }
    }

    suspend fun searchCatalog(
        query: String,
        category: String = "todos"
    ): List<OllamaCatalogModel> = withContext(Dispatchers.IO) {
        val localMatches = filterCatalog(query = query, category = category, catalog = CURATED_CATALOG)
        val q = query.trim()
        if (q.length < 2) return@withContext localMatches

        val encoded = URLEncoder.encode(q, "UTF-8")
        val remoteHits = ResumableDownloader.executeWithRetry(
            Request.Builder()
                .url("https://ollama.com/search?q=$encoded")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) PiTerminal/1.0")
                .get()
                .build(),
            client = webSearchClient,
            maxRetries = 2
        ) { resp ->
            parseOllamaLibraryHtml(resp.body?.string().orEmpty())
        }.getOrDefault(emptyList())

        if (remoteHits.isEmpty()) return@withContext localMatches

        val filteredRemote = if (category == "todos") remoteHits else remoteHits.filter {
            it.category.equals(category, ignoreCase = true)
        }
        val merged = linkedMapOf<String, OllamaCatalogModel>()
        localMatches.forEach { merged[it.baseName.lowercase()] = it }
        filteredRemote.forEach { hit ->
            val key = hit.baseName.lowercase()
            if (key !in merged) {
                merged[key] = hit
            }
        }
        merged.values.toList()
    }
}
