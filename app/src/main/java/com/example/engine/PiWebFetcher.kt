package com.example.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Cliente HTTP seguro para la herramienta `web_fetch` del agente Pi.
 * Protege contra SSRF bloqueando localhost, loopback, redes privadas RFC1918,
 * link-local y esquemas no HTTP/HTTPS. Limita el tamaño de respuesta y limpia HTML básico.
 */
object PiWebFetcher {
    private const val MAX_BYTES = 256 * 1024
    private const val MAX_OUTPUT_CHARS = 12_000

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    data class FetchResult(
        val ok: Boolean,
        val url: String,
        val statusCode: Int = 0,
        val contentType: String = "",
        val body: String = "",
        val error: String? = null
    )

    data class SearchHit(
        val title: String,
        val url: String,
        val snippet: String
    )

    data class SearchResult(
        val ok: Boolean,
        val query: String,
        val engine: String,
        val hits: List<SearchHit> = emptyList(),
        val error: String? = null
    )

    fun validatePublicUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return "URL inválida"
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "https" && scheme != "http") {
            return "solo se permiten URLs http:// o https://"
        }
        val host = uri.host?.lowercase()?.trim().orEmpty()
        if (host.isEmpty()) return "URL sin host"
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".internal") || host == "0.0.0.0") {
            return "host local bloqueado por seguridad (SSRF)"
        }
        if (isPrivateOrLoopbackLiteral(host)) {
            return "dirección IP privada/loopback bloqueada por seguridad (SSRF)"
        }
        return null
    }

    private fun isPrivateOrLoopbackLiteral(host: String): Boolean {
        val unbracketed = host.removePrefix("[").removeSuffix("]")
        val ipv4Match = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(unbracketed)
        if (ipv4Match != null) {
            val (a, b) = ipv4Match.destructured.let { it.component1().toInt() to it.component2().toInt() }
            return a == 127 || a == 10 || a == 0 ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                (a == 169 && b == 254) ||
                (a == 100 && b in 64..127)
        }
        return unbracketed == "::1" ||
            unbracketed.startsWith("fe80:") ||
            unbracketed.startsWith("fc") ||
            unbracketed.startsWith("fd")
    }

    private fun isBlockedAddress(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isAnyLocalAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress) {
            return true
        }
        if (addr is Inet4Address) {
            val b = addr.address
            val a = b[0].toInt() and 0xFF
            val c = b[1].toInt() and 0xFF
            if (a == 100 && c in 64..127) return true
        }
        if (addr is Inet6Address) {
            val b0 = addr.address[0].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return true // ULA fc00::/7
        }
        return false
    }

    fun validatePublicUrlAndResolve(rawUrl: String): String? {
        validatePublicUrl(rawUrl)?.let { return it }
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return "URL inválida"
        val resolved = runCatching { InetAddress.getAllByName(uri.host) }.getOrNull()
            ?: return "no se pudo resolver DNS para ${uri.host}"
        if (resolved.any { isBlockedAddress(it) }) {
            return "la IP resuelta pertenece a una red privada/local (SSRF bloqueado)"
        }
        return null
    }

    suspend fun fetch(rawUrl: String): FetchResult = withContext(Dispatchers.IO) {
        var currentUrl = rawUrl.trim()
        var redirects = 0
        var lastError = "error de red"

        for (attempt in 1..3) {
            var shouldRetry = false
            while (redirects < 4) {
                val ssrfError = validatePublicUrlAndResolve(currentUrl)
                if (ssrfError != null) {
                    return@withContext FetchResult(ok = false, url = currentUrl, error = ssrfError)
                }
                val uri = URI(currentUrl)
                val req = Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", "PiTerminal-Android/1.0")
                    .header("Accept", "text/html,application/json,text/plain,text/markdown;q=0.9,*/*;q=0.5")
                    .build()

                try {
                    client.newCall(req).execute().use { resp ->
                        if (resp.code in 301..308) {
                            val loc = resp.header("Location") ?: return@withContext FetchResult(
                                ok = false, url = currentUrl, statusCode = resp.code, error = "redirección sin cabecera Location"
                            )
                            currentUrl = runCatching { uri.resolve(loc).toString() }.getOrElse { loc }
                            redirects++
                            return@use
                        }
                        if (ResumableDownloader.isRetryableHttpCode(resp.code) && attempt < 3) {
                            lastError = "HTTP ${resp.code}"
                            shouldRetry = true
                            return@use
                        }
                        val ct = resp.header("Content-Type").orEmpty()
                        val stream = resp.body?.byteStream() ?: return@withContext FetchResult(
                            ok = resp.isSuccessful, url = currentUrl, statusCode = resp.code, contentType = ct, body = ""
                        )
                        val buf = ByteArray(8192)
                        val out = java.io.ByteArrayOutputStream()
                        var total = 0
                        while (total < MAX_BYTES) {
                            val n = stream.read(buf, 0, minOf(buf.size, MAX_BYTES - total))
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            total += n
                        }
                        val rawText = out.toString(Charsets.UTF_8.name())
                        val cleaned = if (ct.contains("html", ignoreCase = true)) stripHtml(rawText) else rawText
                        val clipped = if (cleaned.length > MAX_OUTPUT_CHARS) {
                            cleaned.take(MAX_OUTPUT_CHARS) + "\n…[contenido truncado a $MAX_OUTPUT_CHARS caracteres]"
                        } else cleaned
                        return@withContext FetchResult(
                            ok = resp.isSuccessful,
                            url = currentUrl,
                            statusCode = resp.code,
                            contentType = ct,
                            body = clipped,
                            error = if (resp.isSuccessful) null else "HTTP ${resp.code}"
                        )
                    }
                    if (shouldRetry) break
                } catch (e: Exception) {
                    lastError = e.message ?: "error de red"
                    if (attempt < 3) {
                        shouldRetry = true
                        break
                    }
                    return@withContext FetchResult(ok = false, url = currentUrl, error = lastError)
                }
            }
            if (!shouldRetry) break
            delay(ResumableDownloader.computeRetryDelayMs(attempt - 1))
        }
        if (redirects >= 4) FetchResult(ok = false, url = currentUrl, error = "demasiadas redirecciones")
        else FetchResult(ok = false, url = currentUrl, error = lastError)
    }

    internal fun stripHtml(html: String): String {
        return html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?is)<noscript[^>]*>.*?</noscript>"), " ")
            .replace(Regex("(?i)<(br|p|div|li|tr|h[1-6])[^>]*>"), "\n")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    suspend fun search(rawQuery: String, maxResults: Int = 6): SearchResult = withContext(Dispatchers.IO) {
        val query = rawQuery.trim()
        if (query.isEmpty()) {
            return@withContext SearchResult(ok = false, query = "", engine = "none", error = "consulta vacía")
        }
        val limit = maxResults.coerceIn(1, 12)
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())

        // 1) Búsqueda web directa vía DuckDuckGo HTML (sin API key)
        val ddgHits = runCatching {
            val req = Request.Builder()
                .url("https://html.duckduckgo.com/html/?q=$encoded")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Mobile Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml")
                .header("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) emptyList()
                else {
                    val html = resp.body?.string().orEmpty().take(512 * 1024)
                    parseDuckDuckGoHtml(html, limit)
                }
            }
        }.getOrDefault(emptyList())

        if (ddgHits.isNotEmpty()) {
            return@withContext SearchResult(ok = true, query = query, engine = "duckduckgo", hits = ddgHits)
        }

        // 2) Fallback: DuckDuckGo Instant Answer JSON + Wikipedia OpenSearch API
        val combinedFallback = mutableListOf<SearchHit>()
        runCatching {
            val ddgApiReq = Request.Builder()
                .url("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
                .header("User-Agent", "PiTerminal-Android/1.0")
                .build()
            client.newCall(ddgApiReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val j = JSONObject(resp.body?.string().orEmpty())
                    val abs = j.optString("AbstractText").trim()
                    val absUrl = j.optString("AbstractURL").trim()
                    val heading = j.optString("Heading").trim()
                    if (abs.isNotEmpty() && absUrl.isNotEmpty() && validatePublicUrl(absUrl) == null) {
                        combinedFallback += SearchHit(heading.ifBlank { query }, absUrl, abs.take(280))
                    }
                    val topics = j.optJSONArray("RelatedTopics") ?: JSONArray()
                    for (i in 0 until topics.length()) {
                        if (combinedFallback.size >= limit) break
                        val item = topics.optJSONObject(i) ?: continue
                        val text = item.optString("Text").trim()
                        val firstUrl = item.optString("FirstURL").trim()
                        if (text.isNotEmpty() && firstUrl.isNotEmpty() && validatePublicUrl(firstUrl) == null) {
                            combinedFallback += SearchHit(text.substringBefore(" - ").take(90), firstUrl, text.take(240))
                        }
                    }
                }
            }
        }
        if (combinedFallback.size < limit) {
            runCatching {
                val wikiReq = Request.Builder()
                    .url("https://es.wikipedia.org/w/api.php?action=opensearch&limit=$limit&namespace=0&format=json&search=$encoded")
                    .header("User-Agent", "PiTerminal-Android/1.0")
                    .build()
                client.newCall(wikiReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONArray(resp.body?.string().orEmpty())
                        val titles = arr.optJSONArray(1) ?: JSONArray()
                        val descs = arr.optJSONArray(2) ?: JSONArray()
                        val urls = arr.optJSONArray(3) ?: JSONArray()
                        for (i in 0 until titles.length()) {
                            if (combinedFallback.size >= limit) break
                            val u = urls.optString(i).trim()
                            if (u.isNotEmpty() && validatePublicUrl(u) == null && combinedFallback.none { it.url == u }) {
                                combinedFallback += SearchHit(
                                    title = titles.optString(i),
                                    url = u,
                                    snippet = descs.optString(i).ifBlank { "Artículo de Wikipedia" }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (combinedFallback.isNotEmpty()) {
            return@withContext SearchResult(ok = true, query = query, engine = "ddg-api/wikipedia", hits = combinedFallback)
        }
        SearchResult(ok = false, query = query, engine = "duckduckgo", error = "sin resultados o búsqueda bloqueada temporalmente")
    }

    internal fun parseDuckDuckGoHtml(html: String, limit: Int = 6): List<SearchHit> {
        if (html.isBlank()) return emptyList()
        val linkRegex = Regex(
            """(?is)<a[^>]*class=["'][^"']*result__a[^"']*["'][^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>"""
        )
        val snippetRegex = Regex(
            """(?is)<(?:a|div)[^>]*class=["'][^"']*result__snippet[^"']*["'][^>]*>(.*?)</(?:a|div)>"""
        )
        val linkMatches = linkRegex.findAll(html).toList()
        if (linkMatches.isEmpty()) return emptyList()

        val hits = mutableListOf<SearchHit>()
        for (idx in linkMatches.indices) {
            if (hits.size >= limit) break
            val m = linkMatches[idx]
            val rawHref = decodeHtmlEntities(m.groupValues[1].trim())
            val resolvedUrl = extractTargetUrl(rawHref) ?: continue
            if (validatePublicUrl(resolvedUrl) != null) continue
            val title = stripHtml(m.groupValues[2]).trim()
            if (title.isBlank()) continue

            val blockStart = m.range.last + 1
            val blockEnd = if (idx + 1 < linkMatches.size) linkMatches[idx + 1].range.first else minOf(html.length, blockStart + 2500)
            val slice = if (blockStart < blockEnd) html.substring(blockStart, blockEnd) else ""
            val snippet = snippetRegex.find(slice)?.let { stripHtml(it.groupValues[1]).trim() }.orEmpty()

            if (hits.none { it.url == resolvedUrl }) {
                hits += SearchHit(title = title.take(140), url = resolvedUrl, snippet = snippet.take(320))
            }
        }
        return hits
    }

    internal fun extractTargetUrl(rawHref: String): String? {
        if (rawHref.isBlank()) return null
        val normalized = when {
            rawHref.startsWith("//") -> "https:$rawHref"
            rawHref.startsWith("/") -> "https://duckduckgo.com$rawHref"
            else -> rawHref
        }
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
        val query = uri.rawQuery
        if (!query.isNullOrBlank()) {
            query.split("&").forEach { param ->
                val parts = param.split("=", limit = 2)
                if (parts.size == 2 && parts[0] == "uddg") {
                    val decoded = runCatching { URLDecoder.decode(parts[1], Charsets.UTF_8.name()) }.getOrNull()
                    if (!decoded.isNullOrBlank()) return decoded
                }
            }
        }
        return if (normalized.startsWith("http://") || normalized.startsWith("https://")) normalized else null
    }

    private fun decodeHtmlEntities(text: String): String =
        text.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
}
