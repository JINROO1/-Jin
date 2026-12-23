package com.example.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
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

    suspend fun fetch(rawUrl: String): FetchResult = withContext(Dispatchers.IO) {
        var currentUrl = rawUrl.trim()
        repeat(4) {
            val validationError = validatePublicUrl(currentUrl)
            if (validationError != null) {
                return@withContext FetchResult(ok = false, url = currentUrl, error = validationError)
            }
            val uri = URI(currentUrl)
            val resolved = runCatching { InetAddress.getAllByName(uri.host) }.getOrNull()
                ?: return@withContext FetchResult(ok = false, url = currentUrl, error = "no se pudo resolver DNS para ${uri.host}")
            if (resolved.any { isBlockedAddress(it) }) {
                return@withContext FetchResult(ok = false, url = currentUrl, error = "la IP resuelta pertenece a una red privada/local (SSRF bloqueado)")
            }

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
            } catch (e: Exception) {
                return@withContext FetchResult(ok = false, url = currentUrl, error = e.message ?: "error de red")
            }
        }
        FetchResult(ok = false, url = currentUrl, error = "demasiadas redirecciones")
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
}
