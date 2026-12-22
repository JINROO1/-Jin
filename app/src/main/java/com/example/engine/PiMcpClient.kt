package com.example.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Cliente real MCP (Model Context Protocol) con soporte dual:
 *  - Streamable HTTP / JSON-RPC 2.0 (JSON o text/event-stream) con Bearer token cifrado en Android Keystore
 *  - stdio local (ejecuta comandos MCP vía Android sh o dentro del rootfs proot/chroot instalado)
 */
class PiMcpClient(
    private val context: Context,
    private val keyStore: PiKeyStore,
    private val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()
) {
    private val prefs = context.getSharedPreferences("pi_mcp_prefs", Context.MODE_PRIVATE)
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val sessionIds = mutableMapOf<String, String>()

    fun loadServers(): List<PiMcpServerConfig> {
        val raw = prefs.getString("servers_json", "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id")
                    if (id.isNotBlank()) {
                        add(
                            PiMcpServerConfig(
                                id = id,
                                name = o.optString("name", "mcp"),
                                url = o.optString("url"),
                                transport = o.optString("transport", "http"),
                                enabled = o.optBoolean("enabled", true),
                                hasToken = keyStore.hasKey("mcp_$id")
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveServers(servers: List<PiMcpServerConfig>) {
        val arr = JSONArray()
        servers.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("url", s.url)
                    .put("transport", s.transport)
                    .put("enabled", s.enabled)
            )
        }
        prefs.edit().putString("servers_json", arr.toString()).apply()
    }

    fun addOrUpdateServer(
        name: String,
        urlOrCommand: String,
        bearerToken: String?,
        transport: String = "http",
        existingId: String? = null
    ): Result<PiMcpServerConfig> {
        val clean = urlOrCommand.trim()
        val normTransport = if (transport == "stdio") "stdio" else "http"
        if (normTransport == "http") {
            val urlCheck = validateMcpUrl(clean)
            if (urlCheck != null) return Result.failure(IllegalArgumentException(urlCheck))
        } else if (clean.isBlank()) {
            return Result.failure(IllegalArgumentException("especifica el comando MCP stdio"))
        }
        val id = existingId ?: UUID.randomUUID().toString().take(8)
        if (normTransport == "http" && !bearerToken.isNullOrBlank()) {
            keyStore.saveApiKey("mcp_$id", bearerToken.trim())
        }
        val list = loadServers().toMutableList()
        val cfg = PiMcpServerConfig(
            id = id,
            name = name.trim().ifBlank { "mcp-$id" }.take(28),
            url = clean,
            transport = normTransport,
            enabled = true,
            hasToken = keyStore.hasKey("mcp_$id")
        )
        val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) list[idx] = cfg else list.add(cfg)
        saveServers(list)
        return Result.success(cfg)
    }

    fun toggleServer(id: String, enabled: Boolean): List<PiMcpServerConfig> {
        val list = loadServers().map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveServers(list)
        return list
    }

    fun removeServer(id: String): List<PiMcpServerConfig> {
        val list = loadServers().filterNot { it.id == id }
        saveServers(list)
        keyStore.deleteApiKey("mcp_$id")
        sessionIds.remove(id)
        return list
    }

    private fun validateMcpUrl(raw: String): String? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return "URL MCP inválida"
        val scheme = uri.scheme?.lowercase() ?: return "la URL debe incluir https://"
        val host = uri.host?.lowercase() ?: return "host MCP inválido"
        if (scheme == "https") return null
        if (scheme == "http" && (host == "127.0.0.1" || host == "localhost" || host == "10.0.2.2")) return null
        return "usa https:// para servidores MCP remotos (http solo en localhost/127.0.0.1)"
    }

    suspend fun discoverTools(
        server: PiMcpServerConfig,
        diag: LinuxEnvDiagnostics? = null,
        launchPlan: LaunchPlan? = null
    ): Result<List<McpToolDef>> = withContext(Dispatchers.IO) {
        val listRes = if (server.transport == "stdio") {
            stdioExchange(
                server = server,
                diag = diag,
                launchPlan = launchPlan,
                method = "tools/list",
                params = JSONObject()
            )
        } else {
            val urlErr = validateMcpUrl(server.url)
            if (urlErr != null) return@withContext Result.failure(IllegalArgumentException(urlErr))
            val initRes = rpcCall(
                server = server,
                method = "initialize",
                params = JSONObject()
                    .put("protocolVersion", "2024-11-05")
                    .put("capabilities", JSONObject())
                    .put("clientInfo", JSONObject().put("name", "pi-android").put("version", "0.9.4")),
                reqId = 1
            )
            if (initRes.isFailure) return@withContext Result.failure(initRes.exceptionOrNull()!!)
            runCatching {
                val notifyReq = buildRequest(
                    server,
                    JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized").toString()
                )
                okHttp.newCall(notifyReq).execute().close()
            }
            rpcCall(server, "tools/list", JSONObject(), reqId = 2)
        }

        if (listRes.isFailure) return@withContext Result.failure(listRes.exceptionOrNull()!!)

        val toolsArr = listRes.getOrNull()?.optJSONObject("result")?.optJSONArray("tools") ?: JSONArray()
        val safeServerName = server.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "srv" }
        val discovered = buildList {
            for (i in 0 until toolsArr.length()) {
                val t = toolsArr.getJSONObject(i)
                val rawName = t.optString("name")
                if (rawName.isBlank()) continue
                val safeTool = rawName.lowercase().replace(Regex("[^a-z0-9_]+"), "_")
                val exposed = "mcp_${safeServerName}__$safeTool".take(64)
                val schema = t.optJSONObject("inputSchema") ?: JSONObject().put("type", "object").put("properties", JSONObject())
                add(
                    McpToolDef(
                        serverId = server.id,
                        serverName = server.name,
                        rawName = rawName,
                        exposedName = exposed,
                        description = "[MCP ${server.name}/${server.transport}] ${t.optString("description", rawName)}",
                        inputSchemaJson = schema.toString()
                    )
                )
            }
        }
        Result.success(discovered)
    }

    suspend fun callTool(
        server: PiMcpServerConfig,
        rawToolName: String,
        arguments: JSONObject,
        diag: LinuxEnvDiagnostics? = null,
        launchPlan: LaunchPlan? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val params = JSONObject().put("name", rawToolName).put("arguments", arguments)
        val res = if (server.transport == "stdio") {
            stdioExchange(server, diag, launchPlan, "tools/call", params)
        } else {
            rpcCall(server, "tools/call", params, reqId = 3)
        }
        if (res.isFailure) return@withContext Result.failure(res.exceptionOrNull()!!)
        val json = res.getOrNull() ?: return@withContext Result.failure(IllegalStateException("respuesta MCP vacía"))
        if (json.has("error")) {
            val errObj = json.optJSONObject("error")
            return@withContext Result.failure(IllegalStateException(errObj?.optString("message") ?: "error MCP"))
        }
        val resultObj = json.optJSONObject("result")
        val contentArr = resultObj?.optJSONArray("content")
        val text = if (contentArr != null && contentArr.length() > 0) {
            (0 until contentArr.length()).joinToString("\n") { idx ->
                val block = contentArr.getJSONObject(idx)
                when (block.optString("type")) {
                    "text" -> block.optString("text")
                    else -> block.toString()
                }
            }
        } else {
            resultObj?.toString() ?: "(sin salida)"
        }
        Result.success(text.take(8000))
    }

    private fun stdioExchange(
        server: PiMcpServerConfig,
        diag: LinuxEnvDiagnostics?,
        launchPlan: LaunchPlan?,
        method: String,
        params: JSONObject
    ): Result<JSONObject> = runCatching {
        val workDir = File(diag?.workspaceDir ?: File(context.filesDir, "workspace").absolutePath).apply { mkdirs() }
        val useRootfs = diag != null && diag.rootfsInstalled && launchPlan != null && (diag.prootBinaryPresent || diag.hasRoot)
        val pb = if (useRootfs && launchPlan != null) {
            val cmdArgs = mutableListOf(launchPlan.executable)
            if (launchPlan.executable.endsWith("libproot.so")) {
                cmdArgs.addAll(launchPlan.args.dropLast(1))
                cmdArgs.add("-c")
                cmdArgs.add(server.url)
            } else {
                val escaped = server.url.replace("'", "'\"'\"'")
                cmdArgs.add("-c")
                cmdArgs.add(launchPlan.args[1].removeSuffix("--login") + "-c '$escaped'")
            }
            ProcessBuilder(cmdArgs).apply {
                launchPlan.env.forEach { (k, v) -> environment()[k] = v }
            }
        } else {
            ProcessBuilder("sh", "-c", server.url).directory(workDir)
        }
        val proc = pb.start()
        try {
            val writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
            val reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))

            val initMsg = JSONObject()
                .put("jsonrpc", "2.0").put("id", 1).put("method", "initialize")
                .put(
                    "params",
                    JSONObject().put("protocolVersion", "2024-11-05")
                        .put("capabilities", JSONObject())
                        .put("clientInfo", JSONObject().put("name", "pi-android").put("version", "0.9.4"))
                )
            writer.write(initMsg.toString()); writer.newLine(); writer.flush()
            readJsonLineWithId(reader, 1)

            val notifyMsg = JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized")
            writer.write(notifyMsg.toString()); writer.newLine(); writer.flush()

            val callMsg = JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", method).put("params", params)
            writer.write(callMsg.toString()); writer.newLine(); writer.flush()
            readJsonLineWithId(reader, 2) ?: throw IllegalStateException("MCP stdio cerró sin responder $method")
        } finally {
            proc.destroyForcibly()
        }
    }

    private fun readJsonLineWithId(reader: BufferedReader, expectedId: Int): JSONObject? {
        repeat(60) {
            val line = reader.readLine() ?: return null
            val trimmed = line.trim()
            if (trimmed.startsWith("{")) {
                val obj = runCatching { JSONObject(trimmed) }.getOrNull()
                if (obj != null && obj.optInt("id", -1) == expectedId) return obj
            }
        }
        return null
    }

    private fun buildRequest(server: PiMcpServerConfig, bodyJson: String): Request {
        val builder = Request.Builder()
            .url(server.url)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json, text/event-stream")
            .post(bodyJson.toRequestBody(jsonMedia))
        val token = keyStore.loadApiKey("mcp_${server.id}")
        if (token.isNotBlank()) builder.addHeader("Authorization", "Bearer $token")
        sessionIds[server.id]?.let { sid -> builder.addHeader("Mcp-Session-Id", sid) }
        return builder.build()
    }

    private fun rpcCall(
        server: PiMcpServerConfig,
        method: String,
        params: JSONObject,
        reqId: Int
    ): Result<JSONObject> = runCatching {
        val payload = JSONObject().put("jsonrpc", "2.0").put("id", reqId).put("method", method).put("params", params)
        okHttp.newCall(buildRequest(server, payload.toString())).execute().use { resp ->
            resp.header("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { sid -> sessionIds[server.id] = sid }
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("MCP HTTP ${resp.code}: ${raw.take(200)}")
            val ct = resp.header("Content-Type").orEmpty()
            if (ct.contains("text/event-stream", ignoreCase = true)) {
                val dataLine = raw.lineSequence().map { it.trim() }
                    .filter { it.startsWith("data:") }.map { it.removePrefix("data:").trim() }
                    .lastOrNull { it.startsWith("{") } ?: throw IllegalStateException("stream MCP vacío")
                JSONObject(dataLine)
            } else JSONObject(raw)
        }
    }
}
