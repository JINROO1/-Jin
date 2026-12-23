package com.example.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Cliente real del agente de código pi con:
 *  - Streaming token a token (SSE) para Anthropic Messages y APIs OpenAI-compatibles
 *  - Cancelación inmediata del socket HTTP (cancelActiveCall)
 *  - Adjuntos multimodales (imágenes base64 vía Photo Picker y archivos de texto)
 *  - Herramientas de archivos en Rust (list_files, read_file, write_file, edit_file, grep_search)
 *  - Herramientas Git (git_status, git_diff, git_log, git_commit) y shell (Android sh / proot / chroot)
 *  - Herramientas MCP dinámicas (Streamable HTTP JSON-RPC 2.0) + Skills activas
 */
class PiAgentClient(
    private val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val activeCall = AtomicReference<Call?>(null)

    fun cancelActiveCall() {
        activeCall.getAndSet(null)?.cancel()
    }

    private fun buildSystemPrompt(
        config: PiProviderConfig,
        diag: LinuxEnvDiagnostics,
        backend: LinuxBackend,
        distro: LinuxDistro,
        activeSkills: List<PiSkillItem>,
        mcpTools: List<McpToolDef>,
        extensionTools: List<PiExtensionToolDef>,
        activeExtensions: List<PiExtensionItem>
    ): String = buildString {
        appendLine("Eres pi, un agente de ingeniería de software que opera dentro de Android.")
        appendLine("Responde en español salvo que el usuario pida otro idioma, de forma directa y concisa.")
        appendLine("Entorno actual:")
        appendLine("- Android ${diag.androidRelease} (API ${diag.sdkInt}), ABI ${diag.primaryAbi}, página ${diag.pageSizeBytes}B")
        appendLine("- Backend Linux: ${backend.label}, rootfs ${distro.label} (${if (diag.rootfsInstalled) "instalado" else "pendiente"})")
        appendLine("- libproot.so: ${if (diag.prootBinaryPresent) "presente" else "no presente"} | Motor nativo: ${PiNativeBridge.engineLabel}")
        appendLine("- Workspace confinado: ${diag.workspaceDir}")
        val extraSummary = buildList {
            if (mcpTools.isNotEmpty()) add("${mcpTools.size} MCP: ${mcpTools.joinToString { it.exposedName }}")
            if (extensionTools.isNotEmpty()) add("${extensionTools.size} extensiones: ${extensionTools.joinToString { it.exposedName }}")
        }
        appendLine(
            "Herramientas: list_files, find_files, read_file, edit_file, write_file, delete_file, move_file, grep_search, web_fetch, run_shell, git_status, git_diff, git_log, git_commit, spawn_subagent" +
                if (extraSummary.isNotEmpty()) ", más ${extraSummary.joinToString("; ")}" else "."
        )
        if (activeSkills.isNotEmpty()) {
            appendLine()
            appendLine("Skills activas:")
            activeSkills.forEach { sk ->
                appendLine("- [${sk.name}]: ${sk.promptContent}")
            }
        }
        val extPrompts = activeExtensions.filter { it.systemPrompt.isNotBlank() }
        if (extPrompts.isNotEmpty()) {
            appendLine()
            appendLine("Extensiones Pi activas:")
            extPrompts.forEach { ext ->
                appendLine("- [${ext.name}]: ${ext.systemPrompt}")
            }
        }
        if (config.customSystemPrompt.isNotBlank()) {
            appendLine()
            appendLine("Instrucciones adicionales del usuario:")
            appendLine(config.customSystemPrompt.trim())
        }
    }

    private fun openAiToolsSchema(
        mcpTools: List<McpToolDef>,
        extensionTools: List<PiExtensionToolDef>,
        allowSubagent: Boolean
    ): JSONArray = JSONArray().apply {
        put(fnTool("list_files", "Lista archivos y directorios dentro del workspace.", JSONObject().put("path", strProp("Ruta relativa (por defecto '.')")).put("max_depth", intProp("Profundidad máxima (1-6)"))))
        put(fnTool("find_files", "Busca archivos por nombre o patrón glob (* y ?) dentro del workspace.", JSONObject().put("pattern", strProp("Patrón o subcadena (ej: *.kt, main, Cargo.toml)")).put("path", strProp("Subcarpeta inicial opcional (por defecto '.')")).put("max_results", intProp("Máximo de resultados (1-200)")), listOf("pattern")))
        put(fnTool("read_file", "Lee un archivo del workspace con números de línea.", JSONObject().put("path", strProp("Ruta relativa")).put("start_line", intProp("Línea inicial (1-based)")).put("end_line", intProp("Línea final")), listOf("path")))
        put(fnTool("write_file", "Crea o sobrescribe un archivo dentro del workspace.", JSONObject().put("path", strProp("Ruta relativa")).put("content", strProp("Contenido completo del archivo")), listOf("path", "content")))
        put(fnTool("edit_file", "Reemplaza exactamente una coincidencia única en un archivo.", JSONObject().put("path", strProp("Ruta relativa")).put("old_str", strProp("Texto exacto a reemplazar")).put("new_str", strProp("Nuevo texto")), listOf("path", "old_str", "new_str")))
        put(fnTool("delete_file", "Elimina un archivo o directorio dentro del workspace (con checkpoint previo si es archivo).", JSONObject().put("path", strProp("Ruta relativa")), listOf("path")))
        put(fnTool("move_file", "Mueve o renombra un archivo/directorio dentro del workspace.", JSONObject().put("from_path", strProp("Ruta origen relativa")).put("to_path", strProp("Ruta destino relativa")), listOf("from_path", "to_path")))
        put(fnTool("grep_search", "Busca texto (insensible a mayúsculas) en archivos del workspace.", JSONObject().put("query", strProp("Texto a buscar")), listOf("query")))
        put(fnTool("web_fetch", "Descarga y extrae texto legible de una URL pública http(s) para consultar documentación (protección SSRF integrada).", JSONObject().put("url", strProp("URL pública http:// o https://")), listOf("url")))
        put(fnTool("run_shell", "Ejecuta un comando shell en Android o dentro del rootfs Linux (proot/chroot) si está instalado.", JSONObject().put("command", strProp("Comando a ejecutar")).put("in_linux_rootfs", boolProp("Si true y el rootfs está instalado, ejecuta dentro de proot/chroot")), listOf("command")))
        put(fnTool("git_status", "Muestra el estado Git (branch y archivos modificados) en el workspace.", JSONObject()))
        put(fnTool("git_diff", "Muestra el diff Git actual del workspace.", JSONObject().put("staged", boolProp("Si true, muestra cambios en stage (--cached)"))))
        put(fnTool("git_log", "Muestra los últimos commits Git del workspace.", JSONObject().put("count", intProp("Número de commits (1-30)"))))
        put(fnTool("git_commit", "Hace git add -A && git commit -m en el workspace.", JSONObject().put("message", strProp("Mensaje del commit")), listOf("message")))
        if (allowSubagent) {
            put(fnTool("spawn_subagent", "Lanza un sub-agente aislado (profundidad máx. 1) para investigar archivos, ejecutar búsquedas o resumir una subtarea antes de responder.", JSONObject().put("task", strProp("Objetivo concreto del sub-agente")).put("focus", strProp("Ruta o foco opcional")), listOf("task")))
        }
        mcpTools.forEach { t ->
            val params = runCatching { JSONObject(t.inputSchemaJson) }.getOrElse {
                JSONObject().put("type", "object").put("properties", JSONObject())
            }
            put(JSONObject().put("type", "function").put("function", JSONObject().put("name", t.exposedName).put("description", t.description).put("parameters", params)))
        }
        extensionTools.forEach { t ->
            val params = runCatching { JSONObject(t.inputSchemaJson) }.getOrElse {
                JSONObject().put("type", "object").put("properties", JSONObject())
            }
            put(JSONObject().put("type", "function").put("function", JSONObject().put("name", t.exposedName).put("description", "[ext:${t.extensionName}] ${t.description}").put("parameters", params)))
        }
    }

    private fun anthropicToolsSchema(
        mcpTools: List<McpToolDef>,
        extensionTools: List<PiExtensionToolDef>,
        allowSubagent: Boolean
    ): JSONArray {
        val out = JSONArray()
        val oa = openAiToolsSchema(mcpTools, extensionTools, allowSubagent)
        for (i in 0 until oa.length()) {
            val fn = oa.getJSONObject(i).getJSONObject("function")
            out.put(
                JSONObject()
                    .put("name", fn.getString("name"))
                    .put("description", fn.getString("description"))
                    .put("input_schema", fn.getJSONObject("parameters"))
            )
        }
        return out
    }

    private fun strProp(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun intProp(desc: String) = JSONObject().put("type", "integer").put("description", desc)
    private fun boolProp(desc: String) = JSONObject().put("type", "boolean").put("description", desc)

    private fun fnTool(name: String, desc: String, props: JSONObject, required: List<String> = emptyList()): JSONObject =
        JSONObject()
            .put("type", "function")
            .put(
                "function",
                JSONObject()
                    .put("name", name)
                    .put("description", desc)
                    .put("parameters", JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(required)))
            )

    suspend fun runAgentTurn(
        config: PiProviderConfig,
        apiKey: String,
        history: List<AgentConversationMessage>,
        attachments: List<PiAttachment>,
        activeSkills: List<PiSkillItem>,
        mcpTools: List<McpToolDef>,
        mcpServers: List<PiMcpServerConfig>,
        mcpClient: PiMcpClient,
        diag: LinuxEnvDiagnostics,
        backend: LinuxBackend,
        distro: LinuxDistro,
        launchPlan: LaunchPlan?,
        checkpointStore: PiCheckpointStore? = null,
        activeExtensions: List<PiExtensionItem> = emptyList(),
        extensionStore: PiExtensionStore? = null,
        allowSubagent: Boolean = true,
        onEvent: suspend (AgentLoopEvent) -> Unit,
        requestPermission: suspend (command: String, isRealShell: Boolean) -> PermDecision
    ): AgentConversationMessage? {
        val url = config.baseUrl.trim().ifBlank { config.provider.defaultBaseUrl }
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            onEvent(AgentLoopEvent.Error("URL base inválida: debe iniciar con http:// o https://"))
            return null
        }
        if (config.provider.requiresKey && apiKey.isBlank()) {
            onEvent(AgentLoopEvent.Error("Falta la API key de ${config.provider.label}. Configúrala en «API» o elige Ollama local."))
            return null
        }

        val extTools = activeExtensions.flatMap { it.tools }
        val systemPrompt = buildSystemPrompt(config, diag, backend, distro, activeSkills, mcpTools, extTools, activeExtensions)
        val mcpMap = mcpTools.associateBy { it.exposedName }
        val extToolMap = extTools.associateBy { it.exposedName }
        val serverMap = mcpServers.associateBy { it.id }

        return if (config.provider.wireFormat == "anthropic") {
            runAnthropicStreamingLoop(
                config, apiKey, url, systemPrompt, history, attachments, activeSkills, mcpTools, mcpMap,
                extTools, extToolMap, activeExtensions, extensionStore, serverMap, mcpClient,
                diag, backend, distro, launchPlan, checkpointStore, allowSubagent, onEvent, requestPermission
            )
        } else {
            runOpenAiStreamingLoop(
                config, apiKey, url, systemPrompt, history, attachments, activeSkills, mcpTools, mcpMap,
                extTools, extToolMap, activeExtensions, extensionStore, serverMap, mcpClient,
                diag, backend, distro, launchPlan, checkpointStore, allowSubagent, onEvent, requestPermission
            )
        }
    }

    private fun buildAnthropicUserContent(text: String, attachments: List<PiAttachment>): Any {
        if (attachments.isEmpty()) return text
        return JSONArray().apply {
            attachments.forEach { att ->
                if (att.isImage && att.base64Data.isNotBlank()) {
                    put(
                        JSONObject()
                            .put("type", "image")
                            .put("source", JSONObject().put("type", "base64").put("media_type", att.mimeType).put("data", att.base64Data))
                    )
                } else if (att.textContent.isNotBlank()) {
                    put(JSONObject().put("type", "text").put("text", "Archivo adjunto `${att.displayName}`:\n```\n${att.textContent}\n```"))
                }
            }
            put(JSONObject().put("type", "text").put("text", text.ifBlank { "Analiza los adjuntos." }))
        }
    }

    private fun buildOpenAiUserContent(text: String, attachments: List<PiAttachment>): Any {
        if (attachments.isEmpty()) return text
        return JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", text.ifBlank { "Analiza los adjuntos." }))
            attachments.forEach { att ->
                if (att.isImage && att.base64Data.isNotBlank()) {
                    put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:${att.mimeType};base64,${att.base64Data}"))
                    )
                } else if (att.textContent.isNotBlank()) {
                    put(JSONObject().put("type", "text").put("text", "Archivo adjunto `${att.displayName}`:\n```\n${att.textContent}\n```"))
                }
            }
        }
    }

    private suspend fun runAnthropicStreamingLoop(
        config: PiProviderConfig,
        apiKey: String,
        url: String,
        systemPrompt: String,
        history: List<AgentConversationMessage>,
        attachments: List<PiAttachment>,
        activeSkills: List<PiSkillItem>,
        mcpTools: List<McpToolDef>,
        mcpMap: Map<String, McpToolDef>,
        extTools: List<PiExtensionToolDef>,
        extToolMap: Map<String, PiExtensionToolDef>,
        activeExtensions: List<PiExtensionItem>,
        extensionStore: PiExtensionStore?,
        serverMap: Map<String, PiMcpServerConfig>,
        mcpClient: PiMcpClient,
        diag: LinuxEnvDiagnostics,
        backend: LinuxBackend,
        distro: LinuxDistro,
        launchPlan: LaunchPlan?,
        checkpointStore: PiCheckpointStore?,
        allowSubagent: Boolean,
        onEvent: suspend (AgentLoopEvent) -> Unit,
        requestPermission: suspend (String, Boolean) -> PermDecision
    ): AgentConversationMessage? {
        val recent = history.takeLast(24)
        val messages = JSONArray()
        recent.forEachIndexed { idx, msg ->
            val isLastUser = idx == recent.lastIndex && msg.role == "user"
            if (isLastUser) {
                messages.put(JSONObject().put("role", "user").put("content", buildAnthropicUserContent(msg.content, attachments)))
            } else if (msg.role == "assistant" && msg.toolExchanges.isNotEmpty() && msg.toolExchanges.all { it.callId.isNotBlank() }) {
                val assistantBlocks = JSONArray()
                msg.toolExchanges.forEach { ex ->
                    val parsedInput = runCatching { JSONObject(ex.argsSummary) }.getOrElse { JSONObject().put("raw", ex.argsSummary) }
                    assistantBlocks.put(
                        JSONObject()
                            .put("type", "tool_use")
                            .put("id", ex.callId)
                            .put("name", ex.name)
                            .put("input", parsedInput)
                    )
                }
                if (msg.content.isNotBlank()) {
                    assistantBlocks.put(JSONObject().put("type", "text").put("text", msg.content))
                }
                val resultBlocks = JSONArray()
                msg.toolExchanges.forEach { ex ->
                    resultBlocks.put(
                        JSONObject()
                            .put("type", "tool_result")
                            .put("tool_use_id", ex.callId)
                            .put("content", ex.resultSummary)
                    )
                }
                messages.put(JSONObject().put("role", "assistant").put("content", assistantBlocks))
                messages.put(JSONObject().put("role", "user").put("content", resultBlocks))
            } else {
                messages.put(JSONObject().put("role", msg.role).put("content", msg.toModelText()))
            }
        }
        val tools = anthropicToolsSchema(mcpTools, extTools, allowSubagent)
        if (tools.length() > 0) {
            tools.getJSONObject(tools.length() - 1).put("cache_control", JSONObject().put("type", "ephemeral"))
        }
        val systemBlocks = JSONArray().put(
            JSONObject()
                .put("type", "text")
                .put("text", systemPrompt)
                .put("cache_control", JSONObject().put("type", "ephemeral"))
        )
        val collectedText = StringBuilder()
        val collectedThinking = StringBuilder()
        val toolExchanges = mutableListOf<AgentToolExchange>()

        repeat(12) { iter ->
            onEvent(AgentLoopEvent.Status(if (iter == 0) "transmitiendo desde ${config.model}…" else "paso ${iter + 1} (${config.model})…"))
            val budget = when (config.thinkingLevel.lowercase()) {
                "low" -> 1024
                "medium" -> 4096
                "high" -> 8192
                else -> 0
            }
            val body = JSONObject()
                .put("model", config.model.trim())
                .put("max_tokens", if (budget > 0) budget + 2048 else 2048)
                .put("stream", true)
                .put("system", systemBlocks)
                .put("tools", tools)
                .put("messages", messages)
            if (budget > 0) {
                body.put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", budget))
            }

            val req = Request.Builder()
                .url(url)
                .addHeader("x-api-key", apiKey)
                .addHeader("anthropic-version", "2023-06-01")
                .addHeader("accept", "text/event-stream")
                .addHeader("content-type", "application/json")
                .post(body.toString().toRequestBody(jsonMedia))
                .build()

            var streamResult = streamAnthropicSse(req, onEvent)
            var attempt = 0
            while (isRetryableError(streamResult.error) && attempt < 3) {
                val backoffMs = 700L * (1 shl attempt)
                attempt++
                onEvent(AgentLoopEvent.Status("reintentando ($attempt/3) en ${backoffMs}ms…"))
                delay(backoffMs)
                streamResult = streamAnthropicSse(req, onEvent)
            }
            if (streamResult.error != null) {
                onEvent(AgentLoopEvent.Error(streamResult.error))
                return null
            }

            if (streamResult.inputTokens > 0 || streamResult.outputTokens > 0) {
                onEvent(AgentLoopEvent.Usage(streamResult.inputTokens, streamResult.outputTokens))
            }
            if (streamResult.thinkingText.isNotEmpty()) {
                if (collectedThinking.isNotEmpty()) collectedThinking.append("\n")
                collectedThinking.append(streamResult.thinkingText)
            }
            if (streamResult.turnText.isNotEmpty()) {
                if (collectedText.isNotEmpty()) collectedText.append("\n\n")
                collectedText.append(streamResult.turnText)
            }

            messages.put(JSONObject().put("role", "assistant").put("content", streamResult.contentBlocks))

            if (streamResult.toolCalls.isEmpty()) {
                return AgentConversationMessage(
                    role = "assistant",
                    content = collectedText.toString().ifBlank { "(respuesta vacía)" },
                    toolExchanges = toolExchanges.toList(),
                    thinkingText = collectedThinking.toString()
                )
            }

            val resultsArr = JSONArray()
            for (call in streamResult.toolCalls) {
                val resultStr = executeToolCall(
                    call, config, apiKey, activeSkills, mcpTools, diag, backend, distro, launchPlan,
                    mcpMap, extToolMap, activeExtensions, extensionStore, serverMap, mcpClient,
                    checkpointStore, allowSubagent, onEvent, requestPermission
                )
                toolExchanges += AgentToolExchange(call.name, call.argumentsJson.take(180), resultStr.take(360), call.id)
                resultsArr.put(JSONObject().put("type", "tool_result").put("tool_use_id", call.id).put("content", resultStr))
            }
            messages.put(JSONObject().put("role", "user").put("content", resultsArr))
        }

        onEvent(AgentLoopEvent.Error("se alcanzó el límite de 12 pasos de herramientas"))
        return AgentConversationMessage("assistant", collectedText.toString(), toolExchanges.toList(), collectedThinking.toString())
    }

    private fun isRetryableError(err: String?): Boolean {
        if (err == null) return false
        return err.startsWith("HTTP 429") || err.startsWith("HTTP 500") ||
            err.startsWith("HTTP 502") || err.startsWith("HTTP 503") || err.startsWith("HTTP 504")
    }

    private data class AnthropicStreamOut(
        val contentBlocks: JSONArray = JSONArray(),
        val turnText: String = "",
        val thinkingText: String = "",
        val toolCalls: List<AgentToolCall> = emptyList(),
        val inputTokens: Int = 0,
        val outputTokens: Int = 0,
        val error: String? = null
    )

    private suspend fun streamAnthropicSse(
        request: Request,
        onEvent: suspend (AgentLoopEvent) -> Unit
    ): AnthropicStreamOut = withContext(Dispatchers.IO) {
        val call = okHttp.newCall(request)
        activeCall.set(call)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    val detail = runCatching {
                        val j = JSONObject(raw)
                        j.optJSONObject("error")?.optString("message") ?: j.optString("message", raw.take(260))
                    }.getOrElse { raw.take(260) }
                    return@withContext AnthropicStreamOut(error = "HTTP ${resp.code}: $detail")
                }
                val source = resp.body?.source() ?: return@withContext AnthropicStreamOut(error = "cuerpo de respuesta vacío")
                val ct = resp.header("Content-Type").orEmpty()
                if (!ct.contains("text/event-stream", ignoreCase = true)) {
                    // Fallback si el proxy/endpoint responde JSON normal
                    val obj = JSONObject(source.readUtf8())
                    val arr = obj.optJSONArray("content") ?: JSONArray()
                    val text = StringBuilder()
                    val calls = mutableListOf<AgentToolCall>()
                    for (i in 0 until arr.length()) {
                        val b = arr.getJSONObject(i)
                        if (b.optString("type") == "text") text.append(b.optString("text"))
                        else if (b.optString("type") == "tool_use") {
                            calls += AgentToolCall(b.optString("id"), b.optString("name"), b.optJSONObject("input")?.toString() ?: "{}")
                        }
                    }
                    if (text.isNotEmpty()) {
                        val sid = UUID.randomUUID().toString().take(8)
                        onEvent(AgentLoopEvent.AssistantStreamStart(sid))
                        onEvent(AgentLoopEvent.AssistantStreamEnd(sid, text.toString()))
                    }
                    val u = obj.optJSONObject("usage")
                    return@withContext AnthropicStreamOut(arr, text.toString(), "", calls, u?.optInt("input_tokens") ?: 0, u?.optInt("output_tokens") ?: 0)
                }

                val blocks = mutableMapOf<Int, JSONObject>()
                val toolJsonBuf = mutableMapOf<Int, StringBuilder>()
                val textBuf = StringBuilder()
                val thinkingBuf = StringBuilder()
                val streamId = UUID.randomUUID().toString().take(8)
                var streamStarted = false
                var inTok = 0
                var outTok = 0
                var lastEmit = 0L

                while (!source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val ev = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    when (ev.optString("type")) {
                        "message_start" -> {
                            ev.optJSONObject("message")?.optJSONObject("usage")?.let { u ->
                                inTok = maxOf(inTok, u.optInt("input_tokens", 0))
                            }
                        }
                        "content_block_start" -> {
                            val idx = ev.optInt("index", 0)
                            val cb = ev.optJSONObject("content_block") ?: continue
                            blocks[idx] = cb
                            if (cb.optString("type") == "tool_use") {
                                toolJsonBuf[idx] = StringBuilder()
                            } else if (cb.optString("type") == "text" && !streamStarted) {
                                streamStarted = true
                                onEvent(AgentLoopEvent.AssistantStreamStart(streamId))
                            }
                        }
                        "content_block_delta" -> {
                            val idx = ev.optInt("index", 0)
                            val delta = ev.optJSONObject("delta") ?: continue
                            when (delta.optString("type")) {
                                "thinking_delta" -> {
                                    val chunk = delta.optString("thinking")
                                    if (chunk.isNotEmpty()) {
                                        thinkingBuf.append(chunk)
                                        onEvent(AgentLoopEvent.ThinkingDelta(thinkingBuf.toString()))
                                    }
                                }
                                "text_delta" -> {
                                    val chunk = delta.optString("text")
                                    if (chunk.isNotEmpty()) {
                                        if (!streamStarted) {
                                            streamStarted = true
                                            onEvent(AgentLoopEvent.AssistantStreamStart(streamId))
                                        }
                                        textBuf.append(chunk)
                                        val now = System.currentTimeMillis()
                                        if (now - lastEmit >= 38L) {
                                            lastEmit = now
                                            onEvent(AgentLoopEvent.AssistantStreamUpdate(streamId, textBuf.toString()))
                                        }
                                    }
                                }
                                "input_json_delta" -> {
                                    toolJsonBuf.getOrPut(idx) { StringBuilder() }.append(delta.optString("partial_json"))
                                }
                            }
                        }
                        "message_delta" -> {
                            ev.optJSONObject("usage")?.let { u ->
                                outTok = maxOf(outTok, u.optInt("output_tokens", 0))
                            }
                        }
                        "error" -> {
                            val msg = ev.optJSONObject("error")?.optString("message") ?: "error en stream Anthropic"
                            return@withContext AnthropicStreamOut(error = msg)
                        }
                    }
                }

                if (streamStarted) {
                    onEvent(AgentLoopEvent.AssistantStreamEnd(streamId, textBuf.toString()))
                }
                val sortedKeys = blocks.keys.sorted()
                val contentArr = JSONArray()
                val calls = mutableListOf<AgentToolCall>()
                sortedKeys.forEach { idx ->
                    val b = blocks[idx] ?: return@forEach
                    if (b.optString("type") == "text") {
                        contentArr.put(JSONObject().put("type", "text").put("text", textBuf.toString()))
                    } else if (b.optString("type") == "tool_use") {
                        val rawArgs = toolJsonBuf[idx]?.toString().orEmpty().ifBlank { "{}" }
                        val parsedArgs = runCatching { JSONObject(rawArgs) }.getOrElse { JSONObject() }
                        contentArr.put(
                            JSONObject()
                                .put("type", "tool_use")
                                .put("id", b.optString("id"))
                                .put("name", b.optString("name"))
                                .put("input", parsedArgs)
                        )
                        calls += AgentToolCall(b.optString("id"), b.optString("name"), parsedArgs.toString())
                    }
                }
                AnthropicStreamOut(contentArr, textBuf.toString(), thinkingBuf.toString(), calls, inTok, outTok)
            }
        } catch (e: IOException) {
            if (call.isCanceled()) AnthropicStreamOut(error = "generación cancelada")
            else AnthropicStreamOut(error = e.message ?: "error de red")
        } catch (e: Exception) {
            AnthropicStreamOut(error = e.message ?: "error de conexión")
        } finally {
            activeCall.compareAndSet(call, null)
        }
    }

    private suspend fun runOpenAiStreamingLoop(
        config: PiProviderConfig,
        apiKey: String,
        url: String,
        systemPrompt: String,
        history: List<AgentConversationMessage>,
        attachments: List<PiAttachment>,
        activeSkills: List<PiSkillItem>,
        mcpTools: List<McpToolDef>,
        mcpMap: Map<String, McpToolDef>,
        extTools: List<PiExtensionToolDef>,
        extToolMap: Map<String, PiExtensionToolDef>,
        activeExtensions: List<PiExtensionItem>,
        extensionStore: PiExtensionStore?,
        serverMap: Map<String, PiMcpServerConfig>,
        mcpClient: PiMcpClient,
        diag: LinuxEnvDiagnostics,
        backend: LinuxBackend,
        distro: LinuxDistro,
        launchPlan: LaunchPlan?,
        checkpointStore: PiCheckpointStore?,
        allowSubagent: Boolean,
        onEvent: suspend (AgentLoopEvent) -> Unit,
        requestPermission: suspend (String, Boolean) -> PermDecision
    ): AgentConversationMessage? {
        val recent = history.takeLast(24)
        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt))
            recent.forEachIndexed { idx, msg ->
                val isLastUser = idx == recent.lastIndex && msg.role == "user"
                if (isLastUser) {
                    put(JSONObject().put("role", "user").put("content", buildOpenAiUserContent(msg.content, attachments)))
                } else if (msg.role == "assistant" && msg.toolExchanges.isNotEmpty() && msg.toolExchanges.all { it.callId.isNotBlank() }) {
                    val tcArr = JSONArray()
                    msg.toolExchanges.forEach { ex ->
                        tcArr.put(
                            JSONObject()
                                .put("id", ex.callId)
                                .put("type", "function")
                                .put("function", JSONObject().put("name", ex.name).put("arguments", ex.argsSummary))
                        )
                    }
                    put(
                        JSONObject()
                            .put("role", "assistant")
                            .put("content", if (msg.content.isNotBlank()) msg.content else JSONObject.NULL)
                            .put("tool_calls", tcArr)
                    )
                    msg.toolExchanges.forEach { ex ->
                        put(JSONObject().put("role", "tool").put("tool_call_id", ex.callId).put("content", ex.resultSummary))
                    }
                } else {
                    put(JSONObject().put("role", msg.role).put("content", msg.toModelText()))
                }
            }
        }
        val tools = openAiToolsSchema(mcpTools, extTools, allowSubagent)
        val collectedText = StringBuilder()
        val collectedThinking = StringBuilder()
        val toolExchanges = mutableListOf<AgentToolExchange>()

        repeat(12) { iter ->
            onEvent(AgentLoopEvent.Status(if (iter == 0) "transmitiendo desde ${config.model}…" else "paso ${iter + 1} (${config.model})…"))
            val body = JSONObject()
                .put("model", config.model.trim())
                .put("messages", messages)
                .put("tools", tools)
                .put("tool_choice", "auto")
                .put("stream", true)
            val effort = config.thinkingLevel.lowercase()
            if (effort in setOf("low", "medium", "high") && config.provider != PiProvider.OLLAMA) {
                body.put("reasoning_effort", effort)
            }
            if (config.provider != PiProvider.OLLAMA && config.provider != PiProvider.CUSTOM) {
                body.put("stream_options", JSONObject().put("include_usage", true))
            }

            fun makeReq(b: JSONObject): Request {
                val rb = Request.Builder()
                    .url(url)
                    .addHeader("accept", "text/event-stream")
                    .addHeader("content-type", "application/json")
                if (apiKey.isNotBlank()) rb.addHeader("Authorization", "Bearer $apiKey")
                return rb.post(b.toString().toRequestBody(jsonMedia)).build()
            }

            var out = streamOpenAiSse(makeReq(body), onEvent)
            if (out.error != null && out.error.contains("stream_options", ignoreCase = true)) {
                body.remove("stream_options")
                out = streamOpenAiSse(makeReq(body), onEvent)
            }
            var attempt = 0
            while (isRetryableError(out.error) && attempt < 3) {
                val backoffMs = 700L * (1 shl attempt)
                attempt++
                onEvent(AgentLoopEvent.Status("reintentando ($attempt/3) en ${backoffMs}ms…"))
                delay(backoffMs)
                out = streamOpenAiSse(makeReq(body), onEvent)
            }
            if (out.error != null) {
                onEvent(AgentLoopEvent.Error(out.error))
                return null
            }

            if (out.inputTokens > 0 || out.outputTokens > 0) {
                onEvent(AgentLoopEvent.Usage(out.inputTokens, out.outputTokens))
            } else {
                val estIn = PiNativeBridge.estimateTokens(systemPrompt) / 4
                val estOut = PiNativeBridge.estimateTokens(out.turnText)
                if (estOut > 0) onEvent(AgentLoopEvent.Usage(estIn, estOut))
            }
            if (out.thinkingText.isNotEmpty()) {
                if (collectedThinking.isNotEmpty()) collectedThinking.append("\n")
                collectedThinking.append(out.thinkingText)
            }
            if (out.turnText.isNotEmpty()) {
                if (collectedText.isNotEmpty()) collectedText.append("\n\n")
                collectedText.append(out.turnText)
            }

            val assistantMsg = JSONObject().put("role", "assistant")
            if (out.turnText.isNotEmpty()) assistantMsg.put("content", out.turnText)
            else assistantMsg.put("content", JSONObject.NULL)
            if (out.toolCalls.isNotEmpty()) {
                val tcArr = JSONArray()
                out.toolCalls.forEach { tc ->
                    tcArr.put(
                        JSONObject()
                            .put("id", tc.id)
                            .put("type", "function")
                            .put("function", JSONObject().put("name", tc.name).put("arguments", tc.argumentsJson))
                    )
                }
                assistantMsg.put("tool_calls", tcArr)
            }
            messages.put(assistantMsg)

            if (out.toolCalls.isEmpty()) {
                return AgentConversationMessage(
                    role = "assistant",
                    content = collectedText.toString().ifBlank { "(respuesta vacía)" },
                    toolExchanges = toolExchanges.toList(),
                    thinkingText = collectedThinking.toString()
                )
            }

            for (call in out.toolCalls) {
                val resultStr = executeToolCall(
                    call, config, apiKey, activeSkills, mcpTools, diag, backend, distro, launchPlan,
                    mcpMap, extToolMap, activeExtensions, extensionStore, serverMap, mcpClient,
                    checkpointStore, allowSubagent, onEvent, requestPermission
                )
                toolExchanges += AgentToolExchange(call.name, call.argumentsJson.take(180), resultStr.take(360), call.id)
                messages.put(JSONObject().put("role", "tool").put("tool_call_id", call.id).put("content", resultStr))
            }
        }

        onEvent(AgentLoopEvent.Error("se alcanzó el límite de 12 pasos de herramientas"))
        return AgentConversationMessage("assistant", collectedText.toString(), toolExchanges.toList(), collectedThinking.toString())
    }

    private data class OpenAiStreamOut(
        val turnText: String = "",
        val thinkingText: String = "",
        val toolCalls: List<AgentToolCall> = emptyList(),
        val inputTokens: Int = 0,
        val outputTokens: Int = 0,
        val error: String? = null
    )

    private suspend fun streamOpenAiSse(
        request: Request,
        onEvent: suspend (AgentLoopEvent) -> Unit
    ): OpenAiStreamOut = withContext(Dispatchers.IO) {
        val call = okHttp.newCall(request)
        activeCall.set(call)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    val detail = runCatching {
                        val j = JSONObject(raw)
                        j.optJSONObject("error")?.optString("message") ?: j.optString("message", raw.take(260))
                    }.getOrElse { raw.take(260) }
                    return@withContext OpenAiStreamOut(error = "HTTP ${resp.code}: $detail")
                }
                val source = resp.body?.source() ?: return@withContext OpenAiStreamOut(error = "respuesta vacía")
                val ct = resp.header("Content-Type").orEmpty()
                if (!ct.contains("text/event-stream", ignoreCase = true)) {
                    val obj = JSONObject(source.readUtf8())
                    val msg = obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                        ?: return@withContext OpenAiStreamOut(error = "respuesta inválida del proveedor")
                    val text = if (!msg.isNull("content")) msg.optString("content", "") else ""
                    if (text.isNotBlank()) {
                        val sid = UUID.randomUUID().toString().take(8)
                        onEvent(AgentLoopEvent.AssistantStreamStart(sid))
                        onEvent(AgentLoopEvent.AssistantStreamEnd(sid, text))
                    }
                    val callsArr = msg.optJSONArray("tool_calls") ?: JSONArray()
                    val calls = (0 until callsArr.length()).map { i ->
                        val tc = callsArr.getJSONObject(i)
                        val fn = tc.getJSONObject("function")
                        AgentToolCall(tc.optString("id", "call_$i"), fn.optString("name"), fn.optString("arguments", "{}"))
                    }
                    val u = obj.optJSONObject("usage")
                    return@withContext OpenAiStreamOut(text, "", calls, u?.optInt("prompt_tokens") ?: 0, u?.optInt("completion_tokens") ?: 0)
                }

                val textBuf = StringBuilder()
                val thinkingBuf = StringBuilder()
                val tcId = mutableMapOf<Int, String>()
                val tcName = mutableMapOf<Int, StringBuilder>()
                val tcArgs = mutableMapOf<Int, StringBuilder>()
                val streamId = UUID.randomUUID().toString().take(8)
                var streamStarted = false
                var inTok = 0
                var outTok = 0
                var lastEmit = 0L

                while (!source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") break
                    val ev = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    ev.optJSONObject("usage")?.let { u ->
                        inTok = maxOf(inTok, u.optInt("prompt_tokens", 0))
                        outTok = maxOf(outTok, u.optInt("completion_tokens", 0))
                    }
                    val choice = ev.optJSONArray("choices")?.optJSONObject(0) ?: continue
                    val delta = choice.optJSONObject("delta") ?: continue
                    val rChunk = when {
                        delta.has("reasoning_content") && !delta.isNull("reasoning_content") -> delta.optString("reasoning_content", "")
                        delta.has("reasoning") && !delta.isNull("reasoning") -> delta.optString("reasoning", "")
                        else -> ""
                    }
                    if (rChunk.isNotEmpty()) {
                        thinkingBuf.append(rChunk)
                        onEvent(AgentLoopEvent.ThinkingDelta(thinkingBuf.toString()))
                    }
                    if (delta.has("content") && !delta.isNull("content")) {
                        val chunk = delta.optString("content", "")
                        if (chunk.isNotEmpty()) {
                            if (!streamStarted) {
                                streamStarted = true
                                onEvent(AgentLoopEvent.AssistantStreamStart(streamId))
                            }
                            textBuf.append(chunk)
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 38L) {
                                lastEmit = now
                                onEvent(AgentLoopEvent.AssistantStreamUpdate(streamId, textBuf.toString()))
                            }
                        }
                    }
                    delta.optJSONArray("tool_calls")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val tc = arr.getJSONObject(i)
                            val idx = tc.optInt("index", i)
                            tc.optString("id").takeIf { it.isNotBlank() }?.let { tcId[idx] = it }
                            tc.optJSONObject("function")?.let { fn ->
                                fn.optString("name").takeIf { it.isNotEmpty() }?.let {
                                    tcName.getOrPut(idx) { StringBuilder() }.append(it)
                                }
                                fn.optString("arguments").takeIf { it.isNotEmpty() }?.let {
                                    tcArgs.getOrPut(idx) { StringBuilder() }.append(it)
                                }
                            }
                        }
                    }
                }

                if (streamStarted) {
                    onEvent(AgentLoopEvent.AssistantStreamEnd(streamId, textBuf.toString()))
                }
                val calls = tcName.keys.sorted().map { idx ->
                    AgentToolCall(
                        id = tcId[idx] ?: "call_$idx",
                        name = tcName[idx]?.toString().orEmpty(),
                        argumentsJson = tcArgs[idx]?.toString().orEmpty().ifBlank { "{}" }
                    )
                }.filter { it.name.isNotBlank() }
                OpenAiStreamOut(textBuf.toString(), thinkingBuf.toString(), calls, inTok, outTok)
            }
        } catch (e: IOException) {
            if (call.isCanceled()) OpenAiStreamOut(error = "generación cancelada")
            else OpenAiStreamOut(error = e.message ?: "error de red")
        } catch (e: Exception) {
            OpenAiStreamOut(error = e.message ?: "error de conexión")
        } finally {
            activeCall.compareAndSet(call, null)
        }
    }

    private suspend fun executeToolCall(
        call: AgentToolCall,
        config: PiProviderConfig,
        apiKey: String,
        activeSkills: List<PiSkillItem>,
        mcpTools: List<McpToolDef>,
        diag: LinuxEnvDiagnostics,
        backend: LinuxBackend,
        distro: LinuxDistro,
        launchPlan: LaunchPlan?,
        mcpMap: Map<String, McpToolDef>,
        extToolMap: Map<String, PiExtensionToolDef>,
        activeExtensions: List<PiExtensionItem>,
        extensionStore: PiExtensionStore?,
        serverMap: Map<String, PiMcpServerConfig>,
        mcpClient: PiMcpClient,
        checkpointStore: PiCheckpointStore?,
        allowSubagent: Boolean,
        onEvent: suspend (AgentLoopEvent) -> Unit,
        requestPermission: suspend (String, Boolean) -> PermDecision
    ): String {
        val args = runCatching { JSONObject(call.argumentsJson) }.getOrElse { JSONObject() }
        val start = System.currentTimeMillis()
        val mcpDef = mcpMap[call.name]
        val extTool = extToolMap[call.name]

        // Hooks before_tool_call de extensiones activas
        if (extensionStore != null) {
            val preHooks = activeExtensions.flatMap { it.hooks }.filter { it.event == "before_tool_call" }
            for (h in preHooks) {
                val hookPayload = JSONObject().put("event", "before_tool_call").put("tool", call.name).put("args", args)
                extensionStore.executeTarget(h.executor, h.target, hookPayload, diag, launchPlan)
            }
        }

        // Sub-agente aislado (profundidad máxima 1)
        if (call.name == "spawn_subagent") {
            if (!allowSubagent) {
                return JSONObject().put("ok", false).put("error", "subagent_depth_limit_reached").toString()
            }
            val task = args.optString("task").trim()
            val focus = args.optString("focus").trim()
            if (task.isEmpty()) return JSONObject().put("ok", false).put("error", "task requerida").toString()
            val subPrompt = if (focus.isNotEmpty()) "$task\nFoco: $focus" else task
            onEvent(AgentLoopEvent.ToolStarted(call.id, "subagent", task.take(80), ToolKind.READ))
            val subReply = PiAgentClient(okHttp).runAgentTurn(
                config = config,
                apiKey = apiKey,
                history = listOf(AgentConversationMessage("user", "Subtarea (responde de forma breve y factual):\n$subPrompt")),
                attachments = emptyList(),
                activeSkills = activeSkills,
                mcpTools = mcpTools,
                mcpServers = serverMap.values.toList(),
                mcpClient = mcpClient,
                diag = diag,
                backend = backend,
                distro = distro,
                launchPlan = launchPlan,
                checkpointStore = checkpointStore,
                activeExtensions = activeExtensions,
                extensionStore = extensionStore,
                allowSubagent = false,
                onEvent = { ev ->
                    when (ev) {
                        is AgentLoopEvent.Usage -> onEvent(ev)
                        is AgentLoopEvent.Status -> onEvent(AgentLoopEvent.Status("subagent · ${ev.label}"))
                        else -> Unit
                    }
                },
                requestPermission = requestPermission
            )
            val ok = subReply != null
            val out = subReply?.content ?: "(sub-agente sin respuesta)"
            onEvent(AgentLoopEvent.ToolFinished(call.id, "subagent", ok, if (ok) "✔ subagent" else "✖ err", out, durationMs = System.currentTimeMillis() - start))
            return JSONObject().put("ok", ok).put("result", out.take(4000)).toString()
        }

        // Herramienta registrada por una Extensión Pi
        if (extTool != null && extensionStore != null) {
            val label = "EXT ${extTool.extensionName}: ${extTool.rawName} (${extTool.executor}) ${args.toString().take(120)}"
            val decision = requestPermission(label, extTool.executor != "http")
            if (decision == PermDecision.DENY) {
                return JSONObject().put("ok", false).put("error", "permission_denied_by_user").toString()
            }
            onEvent(AgentLoopEvent.ToolStarted(call.id, "ext:${extTool.rawName}", extTool.extensionName, ToolKind.BASH))
            val res = extensionStore.executeTarget(extTool.executor, extTool.target, args, diag, launchPlan)
            val ok = res.isSuccess
            val output = res.getOrElse { it.message ?: "error en extensión" }
            onEvent(
                AgentLoopEvent.ToolFinished(
                    callId = call.id,
                    name = "ext:${extTool.rawName}",
                    ok = ok,
                    summaryBadge = if (ok) "✔ ext" else "✖ ext",
                    output = output,
                    durationMs = System.currentTimeMillis() - start
                )
            )
            return JSONObject().put("ok", ok).put("output", output).toString()
        }

        // Búsqueda rápida de archivos por patrón glob/subcadena (equivalente a `find` de Pi)
        if (call.name == "find_files") {
            val pattern = args.optString("pattern", "*").trim()
            val relStart = args.optString("path", ".").trim().ifBlank { "." }
            val maxResults = args.optInt("max_results", 80).coerceIn(1, 200)
            onEvent(AgentLoopEvent.ToolStarted(call.id, "find_files", pattern, ToolKind.READ))
            val found = findWorkspaceFiles(diag.workspaceDir, relStart, pattern, maxResults)
            val ok = found.isSuccess
            val output = found.getOrElse { it.message ?: "error find_files" }
            val count = if (ok && output.isNotBlank() && output != "(sin coincidencias)") output.lines().size else 0
            onEvent(AgentLoopEvent.ToolFinished(call.id, "find_files", ok, if (ok) "✔ $count" else "✖ err", output, durationMs = System.currentTimeMillis() - start))
            return JSONObject().put("ok", ok).put("count", count).put("files", output).toString()
        }

        // Ejecución de herramienta MCP (HTTP o stdio local)
        if (mcpDef != null) {
            val server = serverMap[mcpDef.serverId]
            if (server == null) {
                return JSONObject().put("ok", false).put("error", "servidor MCP no disponible").toString()
            }
            val decision = requestPermission("MCP ${server.name}: ${mcpDef.rawName} ${args.toString().take(120)}", true)
            if (decision == PermDecision.DENY) {
                return JSONObject().put("ok", false).put("error", "permission_denied_by_user").toString()
            }
            onEvent(AgentLoopEvent.ToolStarted(call.id, "mcp:${mcpDef.rawName}", server.name, ToolKind.BASH))
            val res = mcpClient.callTool(server, mcpDef.rawName, args, diag, launchPlan)
            val ok = res.isSuccess
            val output = res.getOrElse { it.message ?: "error MCP" }
            onEvent(
                AgentLoopEvent.ToolFinished(
                    callId = call.id,
                    name = "mcp:${mcpDef.rawName}",
                    ok = ok,
                    summaryBadge = if (ok) "✔ mcp" else "✖ mcp",
                    output = output,
                    durationMs = System.currentTimeMillis() - start
                )
            )
            return JSONObject().put("ok", ok).put("output", output).toString()
        }

        // Herramientas Git reales
        if (call.name in setOf("git_status", "git_diff", "git_log", "git_commit")) {
            val gitCmd = when (call.name) {
                "git_status" -> "git status -sb"
                "git_diff" -> if (args.optBoolean("staged", false)) "git diff --cached" else "git diff"
                "git_log" -> "git log --oneline -n ${args.optInt("count", 10).coerceIn(1, 30)}"
                else -> {
                    val msg = args.optString("message", "update").replace("'", "'\"'\"'")
                    "git add -A && git commit -m '$msg'"
                }
            }
            if (call.name == "git_commit") {
                val decision = requestPermission(gitCmd, true)
                if (decision == PermDecision.DENY) {
                    return JSONObject().put("ok", false).put("error", "permission_denied_by_user").toString()
                }
            }
            onEvent(AgentLoopEvent.ToolStarted(call.id, call.name, gitCmd, if (call.name == "git_commit") ToolKind.EDIT else ToolKind.READ))
            val useRootfs = diag.rootfsInstalled && launchPlan != null && (diag.prootBinaryPresent || diag.hasRoot)
            val res = if (useRootfs) {
                AndroidLinuxEnv.executeInRootfs(launchPlan!!, "cd '${diag.workspaceDir.replace("'", "'\"'\"'")}' 2>/dev/null || true; $gitCmd")
            } else {
                AndroidLinuxEnv.executeShell(gitCmd, diag.workspaceDir)
            }
            val ok = res.exitCode == 0
            val diff = if (call.name == "git_diff" && ok) res.output else ""
            onEvent(
                AgentLoopEvent.ToolFinished(
                    callId = call.id,
                    name = call.name,
                    ok = ok,
                    summaryBadge = if (ok) "✔ git" else "✖ ${res.exitCode}",
                    output = res.output,
                    diffText = diff,
                    durationMs = res.durationMs
                )
            )
            return JSONObject().put("ok", ok).put("exit_code", res.exitCode).put("output", res.output).toString()
        }

        // Herramienta web_fetch con protección SSRF
        if (call.name == "web_fetch") {
            val targetUrl = args.optString("url").trim()
            onEvent(AgentLoopEvent.ToolStarted(call.id, "web_fetch", targetUrl, ToolKind.READ))
            val fetchRes = PiWebFetcher.fetch(targetUrl)
            onEvent(
                AgentLoopEvent.ToolFinished(
                    callId = call.id,
                    name = "web_fetch",
                    ok = fetchRes.ok,
                    summaryBadge = if (fetchRes.ok) "✔ ${fetchRes.statusCode}" else "✖ err",
                    output = if (fetchRes.ok) fetchRes.body else (fetchRes.error ?: "error web_fetch"),
                    durationMs = System.currentTimeMillis() - start
                )
            )
            return JSONObject()
                .put("ok", fetchRes.ok)
                .put("url", fetchRes.url)
                .put("status", fetchRes.statusCode)
                .put("body", fetchRes.body.take(8000))
                .put("error", fetchRes.error ?: "")
                .toString()
        }

        val detail = when (call.name) {
            "read_file", "write_file", "edit_file", "delete_file" -> args.optString("path", ".")
            "move_file" -> "${args.optString("from_path")} → ${args.optString("to_path")}"
            "list_files" -> args.optString("path", ".")
            "grep_search" -> args.optString("query", "")
            "run_shell" -> args.optString("command", "")
            else -> call.name
        }
        val kind = when (call.name) {
            "write_file", "edit_file", "delete_file", "move_file" -> ToolKind.EDIT
            "run_shell" -> ToolKind.BASH
            else -> ToolKind.READ
        }

        if (call.name in setOf("write_file", "edit_file", "delete_file", "move_file", "run_shell")) {
            val label = when (call.name) {
                "run_shell" -> args.optString("command")
                "write_file" -> "write_file ${args.optString("path")} (${args.optString("content").length} bytes)"
                "delete_file" -> "delete_file ${args.optString("path")}"
                "move_file" -> "move_file ${args.optString("from_path")} → ${args.optString("to_path")}"
                else -> "edit_file ${args.optString("path")}"
            }
            val decision = requestPermission(label, call.name == "run_shell" || call.name == "delete_file")
            if (decision == PermDecision.DENY) {
                onEvent(AgentLoopEvent.ToolFinished(call.id, call.name, false, "denegado", "acción rechazada por el usuario", durationMs = System.currentTimeMillis() - start))
                return JSONObject().put("ok", false).put("error", "permission_denied_by_user").toString()
            }
        }

        onEvent(AgentLoopEvent.ToolStarted(call.id, call.name, detail, kind))

        if (call.name == "run_shell") {
            val command = args.optString("command")
            val useRootfs = args.optBoolean("in_linux_rootfs", config.executeShellInRootfs) &&
                diag.rootfsInstalled && launchPlan != null && (diag.prootBinaryPresent || diag.hasRoot)
            val shellResult = if (useRootfs) {
                AndroidLinuxEnv.executeInRootfs(launchPlan!!, command)
            } else {
                AndroidLinuxEnv.executeShell(command, diag.workspaceDir)
            }
            val ok = shellResult.exitCode == 0
            onEvent(AgentLoopEvent.ToolFinished(call.id, if (useRootfs) "linux" else "sh", ok, if (ok) "✔ ok" else "✖ ${shellResult.exitCode}", shellResult.output, durationMs = shellResult.durationMs))
            return JSONObject().put("ok", ok).put("exit_code", shellResult.exitCode).put("runtime", if (useRootfs) "linux_rootfs" else "android_sh").put("output", shellResult.output).toString()
        }

        // Snapshot binario/texto previo para permitir deshacer (/undo o botón ↶ revertir)
        if (call.name in setOf("write_file", "edit_file", "delete_file", "move_file")) {
            val targetPath = if (call.name == "move_file") args.optString("from_path") else args.optString("path")
            val movedTo = if (call.name == "move_file") args.optString("to_path") else ""
            if (targetPath.isNotBlank()) {
                withContext(Dispatchers.IO) {
                    checkpointStore?.recordBeforeMutation(diag.workspaceDir, targetPath, call.name, movedTo)
                }
            }
        }

        val req = JSONObject().put("tool", call.name).put("base_dir", diag.workspaceDir)
        val keys = args.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            req.put(k, args.get(k))
        }
        val res = withContext(Dispatchers.IO) { PiNativeBridge.executeWorkspaceTool(req) }
        val ok = res.optBoolean("ok", false)
        val diffText = res.optString("diff", "")
        val outText = when {
            !ok -> res.optString("error", "error")
            call.name == "read_file" -> res.optString("content")
            call.name == "edit_file" -> diffText
            call.name == "write_file" -> "archivo guardado (${res.optInt("lines")} líneas, ${res.optInt("bytes")} bytes)"
            call.name == "delete_file" -> "eliminado: ${res.optString("deleted")}"
            call.name == "move_file" -> "movido: ${res.optString("from")} → ${res.optString("to")}"
            call.name == "list_files" -> {
                val arr = res.optJSONArray("entries") ?: JSONArray()
                (0 until arr.length()).joinToString("\n") { arr.getString(it) }.ifBlank { "(workspace vacío)" }
            }
            call.name == "grep_search" -> {
                val arr = res.optJSONArray("hits") ?: JSONArray()
                (0 until arr.length()).joinToString("\n") { arr.getString(it) }.ifBlank { "(sin coincidencias)" }
            }
            else -> res.toString()
        }
        val badge = when {
            !ok -> "✖ error"
            call.name == "edit_file" -> "+${res.optInt("added")} −${res.optInt("removed")}"
            call.name == "read_file" -> "✔ ${res.optInt("total_lines")} lín."
            call.name == "delete_file" -> "⌫ borrado"
            call.name == "move_file" -> "⇄ movido"
            call.name == "list_files" -> "✔ ${res.optInt("count")}"
            call.name == "grep_search" -> "✔ ${res.optInt("count")} hits"
            else -> "✔ ok"
        }
        onEvent(AgentLoopEvent.ToolFinished(call.id, call.name, ok, badge, outText, diffText, System.currentTimeMillis() - start))

        if (extensionStore != null) {
            val postHooks = activeExtensions.flatMap { it.hooks }.filter { it.event == "after_tool_call" }
            for (h in postHooks) {
                val hookPayload = JSONObject().put("event", "after_tool_call").put("tool", call.name).put("ok", ok)
                extensionStore.executeTarget(h.executor, h.target, hookPayload, diag, launchPlan)
            }
        }
        return res.toString().take(8000)
    }

    internal suspend fun findWorkspaceFiles(
        workspaceDir: String,
        relStart: String,
        pattern: String,
        maxResults: Int = 80
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanStart = relStart.trimStart('/').ifBlank { "." }
            if (cleanStart.contains("..")) throw SecurityException("ruta fuera del workspace")
            val base = java.io.File(workspaceDir).canonicalFile
            val root = java.io.File(base, cleanStart).canonicalFile
            if (!root.path.startsWith(base.path)) throw SecurityException("ruta fuera del workspace")
            if (!root.exists()) return@runCatching "(directorio no encontrado: $cleanStart)"

            val regex = if (pattern.contains("*") || pattern.contains("?")) {
                val escaped = pattern
                    .replace(".", "\\.")
                    .replace("*", ".*")
                    .replace("?", ".")
                Regex(escaped, RegexOption.IGNORE_CASE)
            } else null
            val needle = pattern.lowercase()
            val hits = mutableListOf<String>()
            root.walkTopDown()
                .onEnter { dir -> dir.name !in setOf(".git", "node_modules", "build", ".gradle", "target") }
                .forEach { file ->
                    if (hits.size >= maxResults) return@forEach
                    if (!file.isFile) return@forEach
                    val rel = file.relativeTo(base).path
                    val matched = if (regex != null) {
                        regex.containsMatchIn(file.name) || regex.containsMatchIn(rel)
                    } else {
                        file.name.lowercase().contains(needle) || rel.lowercase().contains(needle)
                    }
                    if (matched) hits += rel
                }
            if (hits.isEmpty()) "(sin coincidencias)" else hits.sorted().joinToString("\n")
        }
    }
}
