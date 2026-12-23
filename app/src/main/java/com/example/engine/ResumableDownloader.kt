package com.example.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

data class ResumableDownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val percent: Int?,
    val resumedFromBytes: Long,
    val attempt: Int,
    val maxAttempts: Int,
    val statusText: String,
    val bytesPerSec: Long = 0L,
    val speedLabel: String = ""
)

data class ResumableDownloadResult(
    val ok: Boolean,
    val file: File,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long? = null,
    val resumedFromBytes: Long = 0L,
    val attempts: Int = 0,
    val canceled: Boolean = false,
    val error: String? = null
)

/**
 * Motor unificado de descargas HTTP reanudables (HTTP Range + If-Range + .part + .meta)
 * con reintentos automáticos y backoff exponencial ante cortes o errores transitorios de red.
 *
 * Nunca borra el archivo `.part` en errores de red ni timeouts, de modo que tanto los reintentos
 * automáticos como un reintento manual posterior reanudan exactamente desde el último byte guardado.
 */
object ResumableDownloader {

    val defaultClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    internal val apiRetryClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    internal data class PartMetadata(
        val url: String = "",
        val etag: String = "",
        val lastModified: String = "",
        val totalBytes: Long = -1L
    ) {
        fun validator(): String? = etag.takeIf { it.isNotBlank() } ?: lastModified.takeIf { it.isNotBlank() }

        fun toJson(): String = JSONObject()
            .put("url", url)
            .put("etag", etag)
            .put("last_modified", lastModified)
            .put("total_bytes", totalBytes)
            .toString()

        companion object {
            fun fromJson(raw: String): PartMetadata? = runCatching {
                val obj = JSONObject(raw)
                PartMetadata(
                    url = obj.optString("url", ""),
                    etag = obj.optString("etag", ""),
                    lastModified = obj.optString("last_modified", ""),
                    totalBytes = obj.optLong("total_bytes", -1L)
                )
            }.getOrNull()
        }
    }

    internal fun parseContentRange(headerValue: String?): Pair<Long, Long?>? {
        if (headerValue.isNullOrBlank()) return null
        val trimmed = headerValue.trim()
        val bytesMatch = Regex("""(?i)^bytes\s+(\d+)-(\d+)/(\d+|\*)$""").matchEntire(trimmed)
        if (bytesMatch != null) {
            val start = bytesMatch.groupValues[1].toLongOrNull() ?: return null
            val total = bytesMatch.groupValues[3].toLongOrNull()
            return start to total
        }
        val unsatisfiedMatch = Regex("""(?i)^bytes\s+\*/(\d+)$""").matchEntire(trimmed)
        if (unsatisfiedMatch != null) {
            val total = unsatisfiedMatch.groupValues[1].toLongOrNull() ?: return null
            return -1L to total
        }
        return null
    }

    internal fun isRetryableHttpCode(code: Int): Boolean =
        code == 408 || code == 425 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504

    internal fun computeRetryDelayMs(attemptIndex: Int, retryAfterHeader: String? = null): Long {
        val retryAfterSecs = retryAfterHeader?.trim()?.toLongOrNull()?.coerceIn(1L, 30L)
        if (retryAfterSecs != null) return retryAfterSecs * 1000L
        val exp = 1200L * (1 shl attemptIndex.coerceIn(0, 4))
        return exp.coerceAtMost(12_000L)
    }

    suspend fun downloadFileResumable(
        url: String,
        destFile: File,
        client: OkHttpClient = defaultClient,
        headers: Map<String, String> = emptyMap(),
        maxRetries: Int = 5,
        minExpectedBytes: Long = 1L,
        activeCallRef: AtomicReference<Call?>? = null,
        urlValidator: ((String) -> String?)? = null,
        onProgress: (suspend (ResumableDownloadProgress) -> Unit)? = null
    ): ResumableDownloadResult = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) {
            return@withContext ResumableDownloadResult(
                ok = false,
                file = destFile,
                error = "URL inválida (debe iniciar con http:// o https://)"
            )
        }
        urlValidator?.invoke(cleanUrl)?.let { err ->
            return@withContext ResumableDownloadResult(ok = false, file = destFile, error = err)
        }

        destFile.parentFile?.mkdirs()
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        val metaFile = File(destFile.parentFile, "${destFile.name}.meta")

        var savedMeta = if (metaFile.exists()) PartMetadata.fromJson(runCatching { metaFile.readText() }.getOrDefault("")) else null
        if (savedMeta != null && savedMeta.url != cleanUrl) {
            // Otra URL distinta apuntando al mismo destino: reiniciar limpio
            partFile.delete()
            metaFile.delete()
            savedMeta = null
        }

        val initialOffset = if (partFile.exists()) partFile.length() else 0L
        var lastKnownTotal: Long? = savedMeta?.totalBytes?.takeIf { it > 0L }
        var lastError = "error desconocido"
        var wasCanceled = false
        val totalAttempts = maxRetries.coerceAtLeast(0) + 1

        for (attempt in 1..totalAttempts) {
            if (!coroutineContext.isActive) {
                wasCanceled = true
                lastError = "descarga cancelada"
                break
            }

            var currentOffset = if (partFile.exists()) partFile.length() else 0L
            if (currentOffset > 0L) {
                onProgress?.invoke(
                    ResumableDownloadProgress(
                        downloadedBytes = currentOffset,
                        totalBytes = lastKnownTotal,
                        percent = lastKnownTotal?.let { ((currentOffset * 100L) / it).toInt().coerceIn(0, 100) },
                        resumedFromBytes = currentOffset,
                        attempt = attempt,
                        maxAttempts = totalAttempts,
                        statusText = if (attempt > 1) {
                            "reintentando ($attempt/$totalAttempts) · reanudando desde ${formatBytes(currentOffset)}…"
                        } else {
                            "reanudando desde ${formatBytes(currentOffset)}…"
                        }
                    )
                )
            }

            val reqBuilder = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", "PiTerminal/1.0")
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            if (currentOffset > 0L) {
                reqBuilder.header("Range", "bytes=$currentOffset-")
                savedMeta?.validator()?.let { v ->
                    reqBuilder.header("If-Range", v)
                }
            }

            val call = client.newCall(reqBuilder.build())
            activeCallRef?.set(call)

            var shouldRetry = false
            var retryAfterHeader: String? = null

            try {
                call.execute().use { resp ->
                    val finalUrl = resp.request.url.toString()
                    urlValidator?.invoke(finalUrl)?.let { vErr ->
                        return@withContext ResumableDownloadResult(
                            ok = false,
                            file = destFile,
                            bytesDownloaded = currentOffset,
                            totalBytes = lastKnownTotal,
                            resumedFromBytes = initialOffset,
                            attempts = attempt,
                            error = vErr
                        )
                    }

                    val code = resp.code
                    retryAfterHeader = resp.header("Retry-After")

                    if (code == 416) {
                        val cr = parseContentRange(resp.header("Content-Range"))
                        val serverTotal = cr?.second
                        if (serverTotal != null && serverTotal > 0L && currentOffset == serverTotal) {
                            if (promotePartToDest(partFile, metaFile, destFile)) {
                                return@withContext ResumableDownloadResult(
                                    ok = true,
                                    file = destFile,
                                    bytesDownloaded = serverTotal,
                                    totalBytes = serverTotal,
                                    resumedFromBytes = initialOffset,
                                    attempts = attempt
                                )
                            }
                        }
                        // Offset local fuera de rango: reiniciar limpio en el siguiente intento
                        partFile.delete()
                        metaFile.delete()
                        savedMeta = null
                        lastError = "HTTP 416 (reiniciando desde 0)"
                        shouldRetry = attempt < totalAttempts
                        return@use
                    }

                    if (!resp.isSuccessful) {
                        lastError = "HTTP $code descargando ${destFile.name}"
                        if (isRetryableHttpCode(code) && attempt < totalAttempts) {
                            shouldRetry = true
                        } else if (code == 404 || code == 410) {
                            partFile.delete()
                            metaFile.delete()
                        }
                        return@use
                    }

                    val appendMode: Boolean
                    val expectedTotal: Long?

                    if (code == 206 && currentOffset > 0L) {
                        val cr = parseContentRange(resp.header("Content-Range"))
                        if (cr != null && cr.first == currentOffset) {
                            appendMode = true
                            expectedTotal = cr.second ?: resp.body?.contentLength()?.takeIf { it > 0L }?.let { currentOffset + it }
                        } else {
                            // Respuesta 206 inesperada: reescribir desde 0
                            currentOffset = 0L
                            appendMode = false
                            expectedTotal = resp.body?.contentLength()?.takeIf { it > 0L }
                        }
                    } else {
                        // HTTP 200 OK (servidor no soporta Range o archivo cambió): empezar desde 0
                        currentOffset = 0L
                        appendMode = false
                        expectedTotal = resp.body?.contentLength()?.takeIf { it > 0L }
                    }

                    if (expectedTotal != null && expectedTotal > 0L) {
                        lastKnownTotal = expectedTotal
                    }

                    val newMeta = PartMetadata(
                        url = cleanUrl,
                        etag = resp.header("ETag").orEmpty(),
                        lastModified = resp.header("Last-Modified").orEmpty(),
                        totalBytes = expectedTotal ?: -1L
                    )
                    savedMeta = newMeta
                    runCatching { metaFile.writeText(newMeta.toJson()) }

                    val body = resp.body ?: throw IOException("Respuesta vacía descargando ${destFile.name}")
                    val buf = ByteArray(32 * 1024)
                    var bytesSoFar = currentOffset
                    var lastReportMs = 0L
                    var speedWindowStartMs = System.currentTimeMillis()
                    var speedWindowBytes = 0L
                    var currentSpeedBps = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile, appendMode).use { out ->
                            while (true) {
                                if (!coroutineContext.isActive || call.isCanceled()) {
                                    wasCanceled = true
                                    throw CancellationException("Descarga cancelada")
                                }
                                val n = input.read(buf)
                                if (n < 0) break
                                if (n > 0) {
                                    out.write(buf, 0, n)
                                    bytesSoFar += n
                                    speedWindowBytes += n
                                    val now = System.currentTimeMillis()
                                    val windowMs = now - speedWindowStartMs
                                    if (windowMs >= 750L) {
                                        currentSpeedBps = ((speedWindowBytes * 1000L) / windowMs).coerceAtLeast(0L)
                                        speedWindowBytes = 0L
                                        speedWindowStartMs = now
                                    }
                                    if (lastReportMs == 0L || now - lastReportMs >= 250L || (expectedTotal != null && bytesSoFar >= expectedTotal)) {
                                        lastReportMs = now
                                        val speedText = if (currentSpeedBps > 0L) "${formatBytes(currentSpeedBps)}/s" else ""
                                        val pct = expectedTotal?.takeIf { it > 0L }?.let {
                                            ((bytesSoFar * 100L) / it).toInt().coerceIn(0, 100)
                                        }
                                        val label = buildString {
                                            append(destFile.name)
                                            if (pct != null) append(" ($pct%)")
                                            append(" · ${formatBytes(bytesSoFar)}")
                                            if (expectedTotal != null && expectedTotal > 0L) {
                                                append(" / ${formatBytes(expectedTotal)}")
                                            }
                                            if (speedText.isNotEmpty()) {
                                                append(" · $speedText")
                                            }
                                            if (initialOffset > 0L && appendMode) {
                                                append(" · reanudado")
                                            }
                                        }
                                        onProgress?.invoke(
                                            ResumableDownloadProgress(
                                                downloadedBytes = bytesSoFar,
                                                totalBytes = expectedTotal,
                                                percent = pct,
                                                resumedFromBytes = initialOffset,
                                                attempt = attempt,
                                                maxAttempts = totalAttempts,
                                                statusText = label,
                                                bytesPerSec = currentSpeedBps,
                                                speedLabel = speedText
                                            )
                                        )
                                    }
                                }
                            }
                            out.flush()
                            runCatching { out.fd.sync() }
                        }
                    }

                    val onDiskSize = partFile.length()
                    if (expectedTotal != null && expectedTotal > 0L && onDiskSize < expectedTotal) {
                        lastError = "descarga interrumpida en ${formatBytes(onDiskSize)}/${formatBytes(expectedTotal)}"
                        shouldRetry = attempt < totalAttempts
                        return@use
                    }
                    if (onDiskSize < minExpectedBytes) {
                        partFile.delete()
                        metaFile.delete()
                        return@withContext ResumableDownloadResult(
                            ok = false,
                            file = destFile,
                            bytesDownloaded = onDiskSize,
                            totalBytes = expectedTotal,
                            resumedFromBytes = initialOffset,
                            attempts = attempt,
                            error = "archivo descargado demasiado pequeño o vacío ($onDiskSize bytes)"
                        )
                    }

                    if (!promotePartToDest(partFile, metaFile, destFile)) {
                        return@withContext ResumableDownloadResult(
                            ok = false,
                            file = destFile,
                            bytesDownloaded = onDiskSize,
                            totalBytes = expectedTotal,
                            resumedFromBytes = initialOffset,
                            attempts = attempt,
                            error = "no se pudo guardar el archivo final ${destFile.name}"
                        )
                    }

                    return@withContext ResumableDownloadResult(
                        ok = true,
                        file = destFile,
                        bytesDownloaded = destFile.length(),
                        totalBytes = expectedTotal ?: destFile.length(),
                        resumedFromBytes = initialOffset,
                        attempts = attempt
                    )
                }
            } catch (ce: CancellationException) {
                wasCanceled = true
                lastError = "descarga cancelada (progreso guardado en .part)"
                break
            } catch (io: IOException) {
                if (call.isCanceled()) {
                    wasCanceled = true
                    lastError = "descarga cancelada (progreso guardado en .part)"
                    break
                }
                lastError = io.message ?: io.javaClass.simpleName
                shouldRetry = attempt < totalAttempts
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                shouldRetry = attempt < totalAttempts
            } finally {
                activeCallRef?.compareAndSet(call, null)
            }

            if (!shouldRetry) break

            val savedNow = if (partFile.exists()) partFile.length() else 0L
            val delayMs = computeRetryDelayMs(attempt - 1, retryAfterHeader)
            onProgress?.invoke(
                ResumableDownloadProgress(
                    downloadedBytes = savedNow,
                    totalBytes = lastKnownTotal,
                    percent = lastKnownTotal?.takeIf { it > 0L }?.let { ((savedNow * 100L) / it).toInt().coerceIn(0, 100) },
                    resumedFromBytes = savedNow,
                    attempt = attempt,
                    maxAttempts = totalAttempts,
                    statusText = "error de red ($lastError) · reanudando en ${delayMs / 1000}s (${formatBytes(savedNow)} guardados)…"
                )
            )
            delay(delayMs)
        }

        val finalOffset = if (partFile.exists()) partFile.length() else 0L
        val resumeHint = if (finalOffset > 0L) " (${formatBytes(finalOffset)} guardados para reanudar)" else ""
        ResumableDownloadResult(
            ok = false,
            file = destFile,
            bytesDownloaded = finalOffset,
            totalBytes = lastKnownTotal,
            resumedFromBytes = initialOffset,
            attempts = totalAttempts,
            canceled = wasCanceled,
            error = "$lastError$resumeHint"
        )
    }

    /**
     * Ejecuta una petición HTTP ligera (API JSON/HTML) con reintentos automáticos ante errores de red o 5xx/429.
     */
    suspend fun <T> executeWithRetry(
        request: Request,
        client: OkHttpClient = apiRetryClient,
        maxRetries: Int = 3,
        parse: (Response) -> T
    ): Result<T> = withContext(Dispatchers.IO) {
        var lastErr: Throwable = IOException("Error de red")
        val totalAttempts = maxRetries.coerceAtLeast(0) + 1
        for (attempt in 1..totalAttempts) {
            try {
                client.newCall(request).execute().use { resp ->
                    if (resp.isSuccessful) {
                        return@withContext Result.success(parse(resp))
                    }
                    lastErr = IllegalStateException("HTTP ${resp.code}")
                    if (!isRetryableHttpCode(resp.code) || attempt >= totalAttempts) {
                        return@withContext Result.failure(lastErr)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                lastErr = e
                if (attempt >= totalAttempts) {
                    return@withContext Result.failure(lastErr)
                }
            }
            delay(computeRetryDelayMs(attempt - 1))
        }
        Result.failure(lastErr)
    }

    private fun promotePartToDest(partFile: File, metaFile: File, destFile: File): Boolean {
        if (!partFile.exists()) return destFile.exists()
        if (destFile.exists()) destFile.delete()
        val ok = if (partFile.renameTo(destFile)) {
            true
        } else {
            runCatching {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }.getOrDefault(false)
        }
        if (ok) metaFile.delete()
        return ok
    }

    internal fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(java.util.Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(java.util.Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(java.util.Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
