package com.example.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

    suspend fun testConnection(config: PiProviderConfig, apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        val url = config.baseUrl.trim().ifBlank { config.provider.defaultBaseUrl }
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return@withContext Result.failure(IllegalArgumentException("URL inválida (debe iniciar con http:// o https://)"))
        }
        if (config.provider.requiresKey && apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Falta la API key de ${config.provider.label}"))
        }
        val started = System.currentTimeMillis()
        val req = if (config.provider.wireFormat == "anthropic") {
            val body = JSONObject()
                .put("model", config.model.trim().ifBlank { config.provider.defaultModel })
                .put("max_tokens", 8)
                .put("stream", false)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ok")))
            Request.Builder()
                .url(url)
                .addHeader("x-api-key", apiKey)
                .addHeader("anthropic-version", "2023-06-01")
                .addHeader("content-type", "application/json")
                .post(body.toString().toRequestBody(jsonMedia))
                .build()
        } else {
            val body = JSONObject()
                .put("model", config.model.trim().ifBlank { config.provider.defaultModel })
                .put("max_tokens", 8)
                .put("stream", false)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ok")))
            Request.Builder()
                .url(url)
                .addHeader("content-type", "application/json")
                .apply {
                    if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey")
                }
                .post(body.toString().toRequestBody(jsonMedia))
                .build()
        }
        runCatching {
            okHttp.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = runCatching {
                        val j = JSONObject(raw)
                        j.optJSONObject("error")?.optString("message") ?: j.optString("message", raw.take(220))
                    }.getOrElse { raw.take(220) }
                    throw IllegalStateException(friendlyHttpError(resp.code, detail))
                }
                val elapsed = System.currentTimeMillis() - started
                "✔ conectado (${config.provider.label} · ${elapsed} ms)"
            }
        }
    }

    companion object {
        fun friendlyHttpError(code: Int, detail: String): String {
            val clean = detail.trim().take(240)
            val hint = when (code) {
                401 -> "revisa tu API key en /provider"
                403 -> "acceso denegado — verifica permisos o saldo de tu clave"
                404 -> "endpoint o modelo no encontrado — revisa URL/modelo"
                429 -> "límite de tasa alcanzado (rate limit)"
                529 -> "proveedor temporalmente saturado"
                else -> ""
            }
            return if (hint.isNotEmpty()) {
                if (clean.isNotEmpty()) "HTTP $code: $hint ($clean)" else "HTTP $code: $hint"
            } else {
                "HTTP $code: $clean"
            }
        }
    }

    private fun buildSystemPrompt(
        config: PiProviderConfig,
        diag: LinuxEnvDiagnostics,
        backend: LinuxBackend,
        distro: LinuxDistro,
        activeSkills: List<PiSkillItem>,
        mcpTools: List<McpToolDef>,
        extensionTools: List<PiExtensionToolDef>,
        activeExtensions: List<PiExtensionItem>,
        projectName: String = "",
        projectRules: String = "",
        activeMode: PiExtModeDef? = null,
        readOnlyMode: Boolean = false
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
            "Herramientas: list_files, find_files, read_file, edit_file, multi_edit, write_file, delete_file, move_file, grep_search, web_search, web_fetch, download_file, run_shell, env_info, todo_write, ask_user, git_status, git_diff, git_log, git_commit, git_branch, spawn_subagent, spawn_subagent_batch, create_extension, reload_extensions" +
                if (extraSummary.isNotEmpty()) ", más ${extraSummary.joinToString("; ")}" else "."
        )
        appendLine("Para descargar archivos o binarios usa `download_file(url, dest_path)` (reanudable con HTTP Range y reintentos automáticos); si usas `curl` o `wget` en `run_shell`, añade siempre `-C - --retry 5` o `-c --tries=5`.")
        appendLine()
        appendLine("Extensiones UI declarativas (sin recompilar la app):")
        appendLine("Puedes crear o actualizar extensiones que modifiquen la interfaz usando `create_extension(slug, manifest_json)` (se guardan en `.pi/extensions/<slug>.json` y se recargan al instante).")
        appendLine("Bloques UI soportados dentro de `\"ui\"`: `modes` (nuevos agentes en el selector build/plan con `id,label,icon,accent,description,permission_policy[allow|ask|readonly],orchestration[single|delegated|sequential|parallel],system_prompt,subagents[{id,name,role,focus,model,permission_policy,execution,system_prompt}]`), `toolbar_buttons` (`id,icon,label,accent,action,placement[status_bar|header]`), `panels` (formularios con `fields[text|textarea|toggle|select|number]` y `actions[prompt|command|mode|shell|script|http|close]` usando `{{field_id}}`), `status_pills`, `widgets`. Accents válidos: `pri,green,amber,cyan,violet,red,dim`.")
        if (activeMode != null) {
            appendLine()
            appendLine("Modo activo de extensión: ${activeMode.icon} ${activeMode.label} (id=${activeMode.id}, orquestación=${activeMode.orchestration}, permisos=${activeMode.permissionPolicy})")
            if (activeMode.description.isNotBlank()) appendLine("Descripción: ${activeMode.description}")
            if (activeMode.systemPrompt.isNotBlank()) appendLine("Instrucciones del modo:\n${activeMode.systemPrompt}")
            if (activeMode.subagents.isNotEmpty()) {
                appendLine("Equipo de sub-agentes disponible para este modo:")
                activeMode.subagents.forEach { s ->
                    val modelHint = if (s.model.isNotBlank()) ", modelo=${s.model}" else ""
                    val focusHint = if (s.focus.isNotBlank()) ", foco=${s.focus}" else ""
                    appendLine("- profile=\"${s.id}\" (${s.name} · ${s.role}; ejecución=${s.execution}, permisos=${s.permissionPolicy}$modelHint$focusHint): ${s.systemPrompt.take(180)}")
                }
                appendLine("Usa `spawn_subagent(profile, task, focus)` para delegar a un perfil específico o `spawn_subagent_batch(tasks)` para lanzar hasta 4 sub-agentes en paralelo.")
            }
        }
        if (readOnlyMode) {
            appendLine()
            appendLine("Restricción de seguridad: estás en modo SOLO LECTURA. No intentes modificar, crear ni eliminar archivos.")
        }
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
        if (projectRules.isNotBlank()) {
            appendLine()
            val label = projectName.trim().ifBlank { "activo" }
            appendLine("Reglas del proyecto ($label):")
            appendLine(projectRules.trim())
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
        put(
            fnTool(
                "multi_edit",
                "Aplica múltiples reemplazos secuenciales de forma atómica sobre un mismo archivo (con checkpoint previo).",
                JSONObject()
                    .put("path", strProp("Ruta relativa del archivo"))
                    .put(
                        "edits",
                        JSONObject()
                            .put("type", "array")
                            .put("description", "Lista ordenada de reemplazos {old_str, new_str}")
                            .put(
                                "items",
                                JSONObject()
                                    .put("type", "object")
                                    .put(
                                        "properties",
                                        JSONObject()
                                            .put("old_str", strProp("Texto exacto a reemplazar"))
                                            .put("new_str", strProp("Nuevo texto"))
                                    )
                                    .put("required", JSONArray(listOf("old_str", "new_str")))
                            )
                    ),
                listOf("path", "edits")
            )
        )
        put(fnTool("delete_file", "Elimina un archivo o directorio dentro del workspace (con checkpoint previo si es archivo).", JSONObject().put("path", strProp("Ruta relativa")), listOf("path")))
        put(fnTool("move_file", "Mueve o renombra un archivo/directorio dentro del workspace.", JSONObject().put("from_path", strProp("Ruta origen relativa")).put("to_path", strProp("Ruta destino relativa")), listOf("from_path", "to_path")))
        put(fnTool("grep_search", "Busca texto (insensible a mayúsculas) en archivos del workspace.", JSONObject().put("query", strProp("Texto a buscar")), listOf("query")))
        put(fnTool("web_search", "Busca información actualizada en internet por palabras clave y devuelve títulos, URLs y extractos (sin API key).", JSONObject().put("query", strProp("Consulta de búsqueda")).put("max_results", intProp("Máximo de resultados (1-10, por defecto 6)")), listOf("query")))
        put(fnTool("web_fetch", "Descarga y extrae texto legible de una URL pública http(s) para consultar documentación (protección SSRF integrada).", JSONObject().put("url", strProp("URL pública http:// o https://")), listOf("url")))
        put(
            fnTool(
                "download_file",
                "Descarga un archivo binario o de texto desde una URL pública http(s) al workspace con soporte HTTP Range reanudable (.part) y reintentos automáticos ante cortes de red (protección SSRF integrada).",
                JSONObject()
                    .put("url", strProp("URL pública http:// o https://"))
                    .put("dest_path", strProp("Ruta destino relativa dentro del workspace (ej: assets/model.bin)")),
                listOf("url", "dest_path")
            )
        )
        put(fnTool("run_shell", "Ejecuta un comando shell en Android o dentro del rootfs Linux (proot/chroot) si está instalado.", JSONObject().put("command", strProp("Comando a ejecutar")).put("in_linux_rootfs", boolProp("Si true y el rootfs está instalado, ejecuta dentro de proot/chroot")), listOf("command")))
        put(fnTool("env_info", "Inspecciona el entorno Android/Linux (ABI, almacenamiento libre, rootfs, herramientas CLI disponibles, MCP y extensiones).", JSONObject()))
        put(
            fnTool(
                "todo_write",
                "Actualiza la lista visible de tareas/pasos del plan actual en el terminal del usuario.",
                JSONObject().put(
                    "todos",
                    JSONObject()
                        .put("type", "array")
                        .put("description", "Lista de tareas con estado pending, in_progress o completed")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put("id", strProp("Identificador breve"))
                                        .put("content", strProp("Descripción de la tarea"))
                                        .put("status", strProp("pending | in_progress | completed"))
                                )
                                .put("required", JSONArray(listOf("content", "status")))
                        )
                ),
                listOf("todos")
            )
        )
        put(
            fnTool(
                "ask_user",
                "Hace una pregunta interactiva al usuario con botones de opción opcionales y espera su respuesta antes de continuar.",
                JSONObject()
                    .put("question", strProp("Pregunta clara para el usuario"))
                    .put(
                        "options",
                        JSONObject()
                            .put("type", "array")
                            .put("items", strProp("Opción seleccionable"))
                            .put("description", "Opciones sugeridas opcionales")
                    ),
                listOf("question")
            )
        )
        put(fnTool("git_status", "Muestra el estado Git (branch y archivos modificados) en el workspace.", JSONObject()))
        put(fnTool("git_diff", "Muestra el diff Git actual del workspace.", JSONObject().put("staged", boolProp("Si true, muestra cambios en stage (--cached)"))))
        put(fnTool("git_log", "Muestra los últimos commits Git del workspace.", JSONObject().put("count", intProp("Número de commits (1-30)"))))
        put(fnTool("git_commit", "Hace git add -A && git commit -m en el workspace.", JSONObject().put("message", strProp("Mensaje del commit")), listOf("message")))
        put(fnTool("git_branch", "Lista ramas Git o crea/cambia a una rama en el workspace.", JSONObject().put("action", strProp("list | create | checkout")).put("name", strProp("Nombre de rama para create/checkout"))))
        if (allowSubagent) {
            put(
                fnTool(
                    "spawn_subagent",
                    "Lanza un sub-agente aislado (profundidad máx. 1) para investigar archivos, implementar o revisar una subtarea. Opcionalmente indica 'profile' para usar un sub-agente declarado por el modo activo.",
                    JSONObject()
                        .put("task", strProp("Objetivo concreto del sub-agente"))
                        .put("focus", strProp("Ruta o foco opcional"))
                        .put("profile", strProp("ID o nombre del perfil de sub-agente del modo activo (opcional)")),
                    listOf("task")
                )
            )
            put(
                fnTool(
                    "spawn_subagent_batch",
                    "Lanza entre 1 y 4 sub-agentes aislados EN PARALELO (profundidad máx. 1) para coordinar análisis, revisión o tareas independientes y recibir todos sus resultados juntos.",
                    JSONObject().put(
                        "tasks",
                        JSONObject()
                            .put("type", "array")
                            .put("description", "Lista de subtareas (máx. 4)")
                            .put(
                                "items",
                                JSONObject()
                                    .put("type", "object")
                                    .put(
                                        "properties",
                                        JSONObject()
                                            .put("profile", strProp("ID o nombre del perfil de sub-agente opcional"))
                                            .put("task", strProp("Objetivo concreto"))
                                            .put("focus", strProp("Ruta o foco opcional"))
                                    )
                                    .put("required", JSONArray(listOf("task")))
                            )
                    ),
                    listOf("tasks")
                )
            )
        }
        put(
            fnTool(
                "create_extension",
                "Crea o actualiza una extensión declarativa en `.pi/extensions/<slug>.json`, la valida y recarga la interfaz al instante (nuevos modos en el selector build/plan, sub-agentes, botones de barra, paneles con formularios, widgets, comandos y herramientas).",
                JSONObject()
                    .put("slug", strProp("Identificador de archivo sin extensión (ej: equipo_qa)"))
                    .put("manifest_json", strProp("JSON completo del manifiesto de extensión Pi")),
                listOf("slug", "manifest_json")
            )
        )
        put(
            fnTool(
                "reload_extensions",
                "Re-escanea `<workspace>/.pi/extensions/` y recarga inmediatamente los modos, botones, paneles y comandos en la interfaz.",
                JSONObject()
            )
        )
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
        projectName: String = "",
        projectRules: String = "",
        activeMode: PiExtModeDef? = null,
        readOnlyMode: Boolean = false,
        onEvent: suspend (AgentLoopEvent) -> Unit,
        requestPermission: suspend (command: String, isRealShell: Boolean) -> PermDecision,
        requestQuestion: suspend (question: String, options: List<String>) -> String = { _, _ -> "" }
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

        val effectiveReadOnly = readOnlyMode || activeMode?.permissionPolicy == "readonly"
        val extTools = activeExtensions.flatMap { it.tools }
        val systemPrompt = buildSystemPrompt(
            config, diag, backend, distro, activeSkills, mcpTools, extTools, activeExtensions,
            projectName = projectName,
            projectRules = projectRules,
            activeMode = activeMode,
            readOnlyMode = effectiveReadOnly
        )
        val mcpMap = mcpTools.associateBy { it.exposedName }
        val extToolMap = extTools.associateBy { it.exposedName }
        val serverMap = mcpServers.associateBy { it.id }

        return if (config.provider.wireFormat == "anthropic") {
            runAnthropicStreamingLoop(
                config, apiKey, url, systemPrompt, history, attachments, activeSkills, mcpTools, mcpMap,
                extTools, extToolMap, activeExtensions, extensionStore, serverMap, mcpClient,
                diag, backend, distro, launchPlan, checkpointStore, allowSubagent,
                activeMode, effectiveReadOnly, onEvent, requestPermission, requestQuestion
            )
        } else {
            runOpenAiStreamingLoop(
                config, apiKey, url, systemPrompt, history, attachments, activeSkills, mcpTools, mcpMap,
                extTools, extToolMap, activeExtensions, extensionStore, serverMap, mcpClient,
                diag, backend, distro, launchPlan, checkpointStore, allowSubagent,
                activeMode, effectiveReadOnly, onEvent, requestPermission, requestQuestion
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
        activeMode: PiExtModeDef?,
        readOnlyMode: Boolean,
        onEvent: suspend (AgentLoopEvent) -> Unit,
        requestPermission: suspend (String, Boolean) -> PermDecision,
        requestQuestion: suspend (String, List<String>) -> String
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

        var allowThinking = true
        repeat(12) { iter ->
            onEvent(AgentLoopEvent.Status(if (iter == 0) "transmitiendo desde ${config.model}…" else "paso ${iter + 1} (${config.model})…"))
            val budget = if (!allowThinking) 0 else when (config.thinkingLevel.lowercase()) {
                "low" -> 1024
                "medium" -> 4096
                "high" -> 8192
                else -> 0
            }
            fun buildAnthropicReq(thinkBudget: Int): Request {
                val body = JSONObject()
                    .put("model", config.model.trim())
                    .put("max_tokens", if (thinkBudget > 0) thinkBudget + 2048 else 2048)
                    .put("stream", true)
                    .put("system", systemBlocks)
                    .put("tools", tools)
                    .put("messages", messages)
                if (thinkBudget > 0) {
                    body.put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", thinkBudget))
                }
                return Request.Builder()
                    .url(url)
                    .addHeader("x-api-key", apiKey)
                    .addHeader("anthropic-version", "2023-06-01")
                    .addHeader("accept", "text/event-stream")
                    .addHeader("content-type", "application/json")
                    .post(body.toString().toRequestBody(jsonMedia))
                    .build()
            }

            var streamResult = streamAnthropicSse(buildAnthropicReq(budget), onEvent)
            if (budget > 0 && streamResult.error?.startsWith("HTTP 400") == true &&
                streamResult.error!!.contains("thinking", ignoreCase = true)
            ) {
                allowThinking = false
                onEvent(AgentLoopEvent.Status("reintentando turno sin bloque thinking previo…"))
                streamResult = streamAnthropicSse(buildAnthropicReq(0), onEvent)
            }
            var attempt = 0
            while (isRetryableError(streamResult.error) && attempt < 3) {
                val backoffMs = 700L * (1 shl attempt)
                attempt++
                onEvent(AgentLoopEvent.Status("reintentando ($attempt/3) en ${backoffMs}ms…"))
                delay(backoffMs)
                streamResult = streamAnthropicSse(buildAnthropicReq(if (allowThinking) budget else 0), onEvent)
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
                    checkpointStore, allowSubagent, activeMode, readOnlyMode, onEvent, requestPermission, requestQuestion
                )
                toolExchanges += AgentToolExchange(call.name, call.argumentsJson.take(180), resultStr.take(360), call.id)
                resultsArr.put(JSONObject().put("type", "tool_result").put("tool_use_id", call.id).put("content", resultStr))
            }
            messages.put(JSONObject().put("role", "user").put("content", resultsArr))
        }

        onEvent(AgentLoopEvent.Error("se alcanzó el límite de 12 pasos de herramientas"))
        return AgentConversationMessage("assistant", collectedText.toString(), toolExchanges.toList(), collectedThinking.toString())
    }

    internal fun isRetryableError(err: String?): Boolean {
        if (err == null) return false
        val lower = err.lowercase()
        if (lower.contains("cancelada")) return false
        if (err.startsWith("HTTP 408") || err.startsWith("HTTP 425") || err.startsWith("HTTP 429") ||
            err.startsWith("HTTP 500") || err.startsWith("HTTP 502") || err.startsWith("HTTP 503") || err.startsWith("HTTP 504")
        ) return true
        return listOf(
            "error de red",
            "error de conexión",
            "timeout",
            "timed out",
            "reset",
            "eof",
            "broken pipe",
            "failed to connect",
            "unable to resolve",
            "connection",
            "unexpected end"
        ).any { lower.contains(it) }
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
                    return@withContext AnthropicStreamOut(error = friendlyHttpError(resp.code, detail))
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
                val textByIdx = mutableMapOf<Int, StringBuilder>()
                val thinkingByIdx = mutableMapOf<Int, StringBuilder>()
                val thinkingSigByIdx = mutableMapOf<Int, StringBuilder>()
                val textBuf = StringBuilder()
                val thinkingBuf = StringBuilder()
                val streamId = UUID.randomUUID().toString().take(8)
                var streamStarted = false
                var inTok = 0
                var outTok = 0
                var lastEmit = 0L
                var lastThinkEmit = 0L
                val pendingThink = StringBuilder()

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
                            when (cb.optString("type")) {
                                "tool_use" -> toolJsonBuf[idx] = StringBuilder()
                                "thinking" -> {
                                    thinkingByIdx[idx] = StringBuilder(cb.optString("thinking"))
                                    thinkingSigByIdx[idx] = StringBuilder(cb.optString("signature"))
                                }
                                "text" -> {
                                    textByIdx[idx] = StringBuilder(cb.optString("text"))
                                    if (!streamStarted) {
                                        streamStarted = true
                                        onEvent(AgentLoopEvent.AssistantStreamStart(streamId))
                                    }
                                }
                            }
                        }
                        "content_block_delta" -> {
                            val idx = ev.optInt("index", 0)
                            val delta = ev.optJSONObject("delta") ?: continue
                            when (delta.optString("type")) {
                                "thinking_delta" -> {
                                    val chunk = delta.optString("thinking")
                                    if (chunk.isNotEmpty()) {
                                        val byIdx = thinkingByIdx.getOrPut(idx) { StringBuilder() }
                                        if (byIdx.length < 16_000) byIdx.append(chunk)
                                        if (thinkingBuf.length < 16_000) thinkingBuf.append(chunk)
                                        pendingThink.append(chunk)
                                        if (pendingThink.length > 400) {
                                            pendingThink.delete(0, pendingThink.length - 400)
                                        }
                                        val now = System.currentTimeMillis()
                                        if (now - lastThinkEmit >= 100L) {
                                            lastThinkEmit = now
                                            onEvent(AgentLoopEvent.ThinkingDelta(pendingThink.toString()))
                                            pendingThink.setLength(0)
                                        }
                                    }
                                }
                                "signature_delta" -> {
                                    val sig = delta.optString("signature")
                                    if (sig.isNotEmpty()) {
                                        thinkingSigByIdx.getOrPut(idx) { StringBuilder() }.append(sig)
                                    }
                                }
                                "text_delta" -> {
                                    val chunk = delta.optString("text")
                                    if (chunk.isNotEmpty()) {
                                        if (!streamStarted) {
                                            streamStarted = true
                                            onEvent(AgentLoopEvent.AssistantStreamStart(streamId))
                                        }
                                        textByIdx.getOrPut(idx) { StringBuilder() }.append(chunk)
                                        textBuf.append(chunk)
                                        val now = System.currentTimeMillis()
                                        if (now - lastEmit >= 75L) {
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
                    when (b.optString("type")) {
                        "thinking" -> {
                            val tText = thinkingByIdx[idx]?.toString().orEmpty()
                            val sig = thinkingSigByIdx[idx]?.toString().orEmpty()
                            if (sig.isNotBlank()) {
                                contentArr.put(
                                    JSONObject()
                                        .put("type", "thinking")
                                        .put("thinking", tText)
                                        .put("signature", sig)
                                )
                            }
                        }
                        "redacted_thinking" -> {
                            contentArr.put(b)
                        }
                        "text" -> {
                            val blockText = textByIdx[idx]?.toString().orEmpty()
                            if (blockText.isNotEmpty()) {
                                contentArr.put(JSONObject().put("type", "text").put("text", blockText))
                            }
                        }
                        "tool_use" -> {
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
        activeMode: PiExtModeDef?,
        readOnlyMode: Boolean,
        onEvent: suspend (AgentLoopEvent) -> Unit,
        requestPermission: suspend (String, Boolean) -> PermDecision,
        requestQuestion: suspend (String, List<String>) -> String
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
                    checkpointStore, allowSubagent, activeMode, readOnlyMode, onEvent, requestPermission, requestQuestion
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
                    return@withContext OpenAiStreamOut(error = friendlyHttpError(resp.code, detail))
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
                var lastThinkEmit = 0L
                val pendingThink = StringBuilder()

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
                        if (thinkingBuf.length < 16_000) thinkingBuf.append(rChunk)
                        pendingThink.append(rChunk)
                        if (pendingThink.length > 400) {
                            pendingThink.delete(0, pendingThink.length - 400)
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastThinkEmit >= 100L) {
                            lastThinkEmit = now
                            onEvent(AgentLoopEvent.ThinkingDelta(pendingThink.toString()))
                            pendingThink.setLength(0)
                        }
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
                            if (now - lastEmit >= 75L) {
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
        activeMode: PiExtModeDef?,
        readOnlyMode: Boolean,
        onEvent: suspend (AgentLoopEvent) -> Unit,
        requestPermission: suspend (String, Boolean) -> PermDecision,
        requestQuestion: suspend (String, List<String>) -> String
    ): String {
        val args = runCatching { JSONObject(call.argumentsJson) }.getOrElse { JSONObject() }
        val start = System.currentTimeMillis()
        val mcpDef = mcpMap[call.name]
        val extTool = extToolMap[call.name]

        // En modo solo lectura bloquear herramientas que modifican el workspace o ejecutan cambios
        if (readOnlyMode && call.name in setOf("write_file", "edit_file", "multi_edit", "delete_file", "move_file", "download_file", "git_commit", "create_extension")) {
            return JSONObject().put("ok", false).put("error", "readonly_mode_active: ${call.name} bloqueado").toString()
        }

        // Hooks before_tool_call de extensiones activas
        if (extensionStore != null) {
            val preHooks = activeExtensions.flatMap { it.hooks }.filter { it.event == "before_tool_call" }
            for (h in preHooks) {
                val hookPayload = JSONObject().put("event", "before_tool_call").put("tool", call.name).put("args", args)
                extensionStore.executeTarget(h.executor, h.target, hookPayload, diag, launchPlan)
            }
        }

        // Autoría directa de extensiones UI declarativas
        if (call.name == "create_extension") {
            if (extensionStore == null) {
                return JSONObject().put("ok", false).put("error", "extension_store_unavailable").toString()
            }
            val slug = args.optString("slug").trim()
            val manifestJson = args.optString("manifest_json").trim()
            if (slug.isEmpty() || manifestJson.isEmpty()) {
                return JSONObject().put("ok", false).put("error", "slug y manifest_json son requeridos").toString()
            }
            onEvent(AgentLoopEvent.ToolStarted(call.id, "create_extension", slug, ToolKind.EDIT))
            val saved = extensionStore.saveWorkspaceExtensionManifest(diag.workspaceDir, slug, manifestJson)
            val ok = saved.isSuccess
            val summary = if (ok) {
                val (file, ext) = saved.getOrThrow()
                onEvent(
                    AgentLoopEvent.ExtensionUiOpsEvent(
                        ext.id,
                        ext.name,
                        ExtUiOps(
                            notify = ExtUiNotify("extensión «${ext.name}» creada y recargada", "⚡"),
                            reloadExtensions = true
                        )
                    )
                )
                "Guardada en ${file.relativeTo(java.io.File(diag.workspaceDir)).path}\n" +
                    "modos=${ext.ui.modes.size}, botones=${ext.ui.toolbarButtons.size}, paneles=${ext.ui.panels.size}, comandos=${ext.commands.size}, tools=${ext.tools.size}"
            } else {
                saved.exceptionOrNull()?.message ?: "error validando manifiesto"
            }
            onEvent(AgentLoopEvent.ToolFinished(call.id, "create_extension", ok, if (ok) "✔ ext UI" else "✖ inválida", summary, durationMs = System.currentTimeMillis() - start))
            return JSONObject().put("ok", ok).put(if (ok) "result" else "error", summary).toString()
        }

        if (call.name == "reload_extensions") {
            onEvent(AgentLoopEvent.ToolStarted(call.id, "reload_extensions", ".pi/extensions", ToolKind.READ))
            onEvent(
                AgentLoopEvent.ExtensionUiOpsEvent(
                    "system",
                    "extensiones",
                    ExtUiOps(notify = ExtUiNotify("extensiones recargadas", "↻"), reloadExtensions = true)
                )
            )
            onEvent(AgentLoopEvent.ToolFinished(call.id, "reload_extensions", true, "✔ reload", "Recarga de extensiones solicitada.", durationMs = System.currentTimeMillis() - start))
            return JSONObject().put("ok", true).put("result", "Extensiones recargadas desde .pi/extensions/").toString()
        }

        // Helper interno para ejecutar un sub-agente aislado respetando perfil declarado por el modo activo
        suspend fun runProfiledSubagent(task: String, focusArg: String, profileQuery: String, labelPrefix: String): Pair<Boolean, String> {
            val profile = if (profileQuery.isNotBlank() && activeMode != null) {
                activeMode.subagents.firstOrNull {
                    it.id.equals(profileQuery, ignoreCase = true) || it.name.equals(profileQuery, ignoreCase = true)
                }
            } else null
            val effectiveFocus = focusArg.ifBlank { profile?.focus.orEmpty() }
            val subModel = profile?.model?.takeIf { it.isNotBlank() } ?: config.model
            val subPromptExtra = buildString {
                if (profile != null) {
                    appendLine("Perfil de sub-agente: ${profile.name} (${profile.role}).")
                    if (profile.systemPrompt.isNotBlank()) appendLine(profile.systemPrompt)
                }
                if (config.customSystemPrompt.isNotBlank()) appendLine(config.customSystemPrompt)
            }.trim()
            val subConfig = config.copy(model = subModel, customSystemPrompt = subPromptExtra)
            val subReadOnly = when (profile?.permissionPolicy) {
                "readonly" -> true
                "allow", "ask" -> false
                else -> readOnlyMode
            }
            val subPerm: suspend (String, Boolean) -> PermDecision = { cmd, isRealShell ->
                when (profile?.permissionPolicy) {
                    "readonly" -> PermDecision.DENY
                    "allow" -> if (!isRealShell) PermDecision.ALLOW else requestPermission(cmd, true)
                    else -> requestPermission(cmd, isRealShell)
                }
            }
            val subPrompt = if (effectiveFocus.isNotEmpty()) "$task\nFoco: $effectiveFocus" else task
            val subReply = PiAgentClient(okHttp).runAgentTurn(
                config = subConfig,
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
                readOnlyMode = subReadOnly,
                onEvent = { ev ->
                    when (ev) {
                        is AgentLoopEvent.Usage -> onEvent(ev)
                        is AgentLoopEvent.Status -> onEvent(AgentLoopEvent.Status("$labelPrefix · ${ev.label}"))
                        else -> Unit
                    }
                },
                requestPermission = subPerm
            )
            return (subReply != null) to (subReply?.content ?: "(sub-agente sin respuesta)")
        }

        // Sub-agente aislado (profundidad máxima 1)
        if (call.name == "spawn_subagent") {
            if (!allowSubagent) {
                return JSONObject().put("ok", false).put("error", "subagent_depth_limit_reached").toString()
            }
            val task = args.optString("task").trim()
            val focus = args.optString("focus").trim()
            val profileQuery = args.optString("profile").trim()
            if (task.isEmpty()) return JSONObject().put("ok", false).put("error", "task requerida").toString()
            val tag = if (profileQuery.isNotBlank()) "sub:$profileQuery" else "subagent"
            onEvent(AgentLoopEvent.ToolStarted(call.id, tag, task.take(80), ToolKind.READ))
            val (ok, out) = runProfiledSubagent(task, focus, profileQuery, tag)
            onEvent(AgentLoopEvent.ToolFinished(call.id, tag, ok, if (ok) "✔ $tag" else "✖ err", out, durationMs = System.currentTimeMillis() - start))
            return JSONObject().put("ok", ok).put("profile", profileQuery).put("result", out.take(4000)).toString()
        }

        // Lote paralelo de sub-agentes (profundidad máxima 1, máx. 4 simultáneos)
        if (call.name == "spawn_subagent_batch") {
            if (!allowSubagent) {
                return JSONObject().put("ok", false).put("error", "subagent_depth_limit_reached").toString()
            }
            val tasksArr = args.optJSONArray("tasks")
            if (tasksArr == null || tasksArr.length() == 0) {
                return JSONObject().put("ok", false).put("error", "tasks requerido").toString()
            }
            val specs = buildList {
                for (i in 0 until minOf(tasksArr.length(), 4)) {
                    val obj = tasksArr.optJSONObject(i) ?: continue
                    val t = obj.optString("task").trim()
                    if (t.isNotEmpty()) {
                        add(Triple(obj.optString("profile").trim(), t, obj.optString("focus").trim()))
                    }
                }
            }
            if (specs.isEmpty()) return JSONObject().put("ok", false).put("error", "ninguna tarea válida").toString()
            onEvent(AgentLoopEvent.ToolStarted(call.id, "subagents×${specs.size}", specs.joinToString { it.first.ifBlank { it.second.take(18) } }, ToolKind.READ))
            val results = coroutineScope {
                specs.mapIndexed { idx, (prof, task, focus) ->
                    async {
                        val lbl = prof.ifBlank { "sub${idx + 1}" }
                        val (ok, out) = runProfiledSubagent(task, focus, prof, "sub:$lbl")
                        Triple(lbl, ok, out)
                    }
                }.awaitAll()
            }
            val allOk = results.all { it.second }
            val combined = results.joinToString("\n\n") { (lbl, ok, out) ->
                "### [$lbl] ${if (ok) "✔" else "✖"}\n${out.take(2500)}"
            }
            val jsonArr = JSONArray().apply {
                results.forEach { (lbl, ok, out) ->
                    put(JSONObject().put("profile", lbl).put("ok", ok).put("result", out.take(2500)))
                }
            }
            onEvent(AgentLoopEvent.ToolFinished(call.id, "subagents×${specs.size}", allOk, if (allOk) "✔ ${results.size} subs" else "⚠ parcial", combined, durationMs = System.currentTimeMillis() - start))
            return JSONObject().put("ok", allOk).put("results", jsonArr).toString()
        }

        // Herramienta registrada por una Extensión Pi
        if (extTool != null && extensionStore != null) {
            val isBuiltin = extTool.executor.equals("builtin", ignoreCase = true)
            if (!isBuiltin) {
                val label = "EXT ${extTool.extensionName}: ${extTool.rawName} (${extTool.executor}) ${args.toString().take(120)}"
                val decision = requestPermission(label, extTool.executor != "http")
                if (decision == PermDecision.DENY) {
                    return JSONObject().put("ok", false).put("error", "permission_denied_by_user").toString()
                }
            }
            onEvent(AgentLoopEvent.ToolStarted(call.id, "ext:${extTool.rawName}", extTool.extensionName, ToolKind.BASH))
            val res = extensionStore.executeTarget(extTool.executor, extTool.target, args, diag, launchPlan)
            val ok = res.isSuccess
            val rawOut = res.getOrElse { it.message ?: "error en extensión" }
            val uiOps = if (ok) extensionStore.parseUiOpsFromOutput(extTool.extensionId, extTool.extensionName, rawOut) else null
            if (uiOps != null) {
                onEvent(AgentLoopEvent.ExtensionUiOpsEvent(extTool.extensionId, extTool.extensionName, uiOps))
            }
            val displayOut = uiOps?.textOutput ?: rawOut
            onEvent(
                AgentLoopEvent.ToolFinished(
                    callId = call.id,
                    name = "ext:${extTool.rawName}",
                    ok = ok,
                    summaryBadge = if (ok) "✔ ext" else "✖ ext",
                    output = displayOut,
                    durationMs = System.currentTimeMillis() - start
                )
            )
            return JSONObject().put("ok", ok).put("output", displayOut).toString()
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
        if (call.name in setOf("git_status", "git_diff", "git_log", "git_commit", "git_branch")) {
            var mutating = false
            val gitCmd = when (call.name) {
                "git_status" -> "git status -sb"
                "git_diff" -> if (args.optBoolean("staged", false)) "git diff --cached" else "git diff"
                "git_log" -> "git log --oneline -n ${args.optInt("count", 10).coerceIn(1, 30)}"
                "git_branch" -> {
                    val action = args.optString("action", "list").lowercase()
                    val branchName = args.optString("name").trim()
                    when (action) {
                        "create" -> {
                            if (branchName.isEmpty() || branchName.contains(Regex("[\\s;|&$`'\"]"))) {
                                return JSONObject().put("ok", false).put("error", "nombre de rama inválido").toString()
                            }
                            mutating = true
                            "git checkout -b '$branchName'"
                        }
                        "checkout" -> {
                            if (branchName.isEmpty() || branchName.contains(Regex("[\\s;|&$`'\"]"))) {
                                return JSONObject().put("ok", false).put("error", "nombre de rama inválido").toString()
                            }
                            mutating = true
                            "git checkout '$branchName'"
                        }
                        else -> "git branch -a"
                    }
                }
                else -> {
                    mutating = true
                    val msg = args.optString("message", "update").replace("'", "'\"'\"'")
                    "git add -A && git commit -m '$msg'"
                }
            }
            if (mutating) {
                val decision = requestPermission(gitCmd, true)
                if (decision == PermDecision.DENY) {
                    return JSONObject().put("ok", false).put("error", "permission_denied_by_user").toString()
                }
            }
            onEvent(AgentLoopEvent.ToolStarted(call.id, call.name, gitCmd, if (mutating) ToolKind.EDIT else ToolKind.READ))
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

        // Búsqueda web real (DuckDuckGo HTML + fallback JSON)
        if (call.name == "web_search") {
            val query = args.optString("query").trim()
            val maxResults = args.optInt("max_results", 6).coerceIn(1, 10)
            onEvent(AgentLoopEvent.ToolStarted(call.id, "web_search", query, ToolKind.READ))
            val searchRes = PiWebFetcher.search(query, maxResults)
            val formattedOut = if (searchRes.ok) {
                searchRes.hits.mapIndexed { idx, hit ->
                    "${idx + 1}. ${hit.title}\n   ${hit.url}\n   ${hit.snippet}"
                }.joinToString("\n\n")
            } else {
                searchRes.error ?: "sin resultados"
            }
            onEvent(
                AgentLoopEvent.ToolFinished(
                    callId = call.id,
                    name = "web_search",
                    ok = searchRes.ok,
                    summaryBadge = if (searchRes.ok) "✔ ${searchRes.hits.size}" else "✖ err",
                    output = formattedOut,
                    durationMs = System.currentTimeMillis() - start
                )
            )
            val arr = JSONArray()
            searchRes.hits.forEach { h ->
                arr.put(JSONObject().put("title", h.title).put("url", h.url).put("snippet", h.snippet))
            }
            return JSONObject()
                .put("ok", searchRes.ok)
                .put("engine", searchRes.engine)
                .put("count", searchRes.hits.size)
                .put("results", arr)
                .put("error", searchRes.error ?: "")
                .toString()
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

        // Herramienta download_file reanudable con HTTP Range, backoff y protección SSRF
        if (call.name == "download_file") {
            val targetUrl = args.optString("url").trim()
            val relDest = args.optString("dest_path").trim().trimStart('/')
            if (targetUrl.isEmpty() || relDest.isEmpty()) {
                return JSONObject().put("ok", false).put("error", "url y dest_path requeridos").toString()
            }
            if (relDest.contains("..")) {
                return JSONObject().put("ok", false).put("error", "dest_path no puede salir del workspace").toString()
            }
            val ssrfErr = PiWebFetcher.validatePublicUrlAndResolve(targetUrl)
            if (ssrfErr != null) {
                return JSONObject().put("ok", false).put("error", ssrfErr).toString()
            }
            val baseDir = java.io.File(diag.workspaceDir).canonicalFile
            val destFile = java.io.File(baseDir, relDest).canonicalFile
            if (!destFile.path.startsWith(baseDir.path + java.io.File.separator)) {
                return JSONObject().put("ok", false).put("error", "ruta destino fuera del workspace").toString()
            }
            val decision = requestPermission("download_file $targetUrl -> $relDest", false)
            if (decision == PermDecision.DENY) {
                onEvent(AgentLoopEvent.ToolFinished(call.id, "download_file", false, "denegado", "acción rechazada por el usuario", durationMs = System.currentTimeMillis() - start))
                return JSONObject().put("ok", false).put("error", "permission_denied_by_user").toString()
            }
            onEvent(AgentLoopEvent.ToolStarted(call.id, "download_file", "$relDest ← $targetUrl", ToolKind.EDIT))
            val dl = ResumableDownloader.downloadFileResumable(
                url = targetUrl,
                destFile = destFile,
                maxRetries = 5,
                activeCallRef = activeCall,
                urlValidator = PiWebFetcher::validatePublicUrlAndResolve,
                onProgress = { prog ->
                    onEvent(AgentLoopEvent.Status("descargando ${prog.statusText}"))
                }
            )
            val summary = if (dl.ok) {
                buildString {
                    append("✔ guardado en $relDest (${ResumableDownloader.formatBytes(dl.bytesDownloaded)})")
                    if (dl.resumedFromBytes > 0L) append(" · reanudado desde ${ResumableDownloader.formatBytes(dl.resumedFromBytes)}")
                    if (dl.attempts > 1) append(" · ${dl.attempts} intentos")
                }
            } else {
                dl.error ?: "error descargando $relDest"
            }
            onEvent(
                AgentLoopEvent.ToolFinished(
                    callId = call.id,
                    name = "download_file",
                    ok = dl.ok,
                    summaryBadge = if (dl.ok) "✔ ${ResumableDownloader.formatBytes(dl.bytesDownloaded)}" else "✖ err",
                    output = summary,
                    durationMs = System.currentTimeMillis() - start
                )
            )
            return JSONObject()
                .put("ok", dl.ok)
                .put("path", relDest)
                .put("bytes", dl.bytesDownloaded)
                .put("resumed_from_bytes", dl.resumedFromBytes)
                .put("attempts", dl.attempts)
                .put("error", dl.error ?: "")
                .toString()
        }

        // Plan / checklist interactivo del agente
        if (call.name == "todo_write") {
            val arr = args.optJSONArray("todos") ?: JSONArray()
            val items = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val content = o.optString("content").trim()
                if (content.isEmpty()) return@mapNotNull null
                val status = o.optString("status", "pending").lowercase().let {
                    if (it in setOf("pending", "in_progress", "completed")) it else "pending"
                }
                TodoItem(id = o.optString("id", "t_${i + 1}").ifBlank { "t_${i + 1}" }, content = content, status = status)
            }
            onEvent(AgentLoopEvent.TodoUpdated(items))
            return JSONObject()
                .put("ok", true)
                .put("total", items.size)
                .put("completed", items.count { it.status == "completed" })
                .toString()
        }

        // Pregunta interactiva al usuario
        if (call.name == "ask_user") {
            val q = args.optString("question").trim()
            if (q.isEmpty()) return JSONObject().put("ok", false).put("error", "question requerida").toString()
            val optsArr = args.optJSONArray("options") ?: JSONArray()
            val opts = (0 until optsArr.length()).map { i -> optsArr.optString(i).trim() }.filter { it.isNotEmpty() }.take(6)
            val answer = requestQuestion(q, opts)
            return JSONObject().put("ok", answer.isNotBlank()).put("answer", answer).toString()
        }

        // Diagnóstico rápido del entorno Android / Linux / Workspace
        if (call.name == "env_info") {
            onEvent(AgentLoopEvent.ToolStarted(call.id, "env_info", "${backend.key} · ${distro.key}", ToolKind.READ))
            val wsFile = java.io.File(diag.workspaceDir)
            val freeMb = runCatching { wsFile.usableSpace / (1024L * 1024L) }.getOrDefault(0L)
            val rootfsMb = RootfsInstaller.calculateDirSizeBytes(java.io.File(diag.rootfsDir)) / (1024L * 1024L)
            val probeCmd = "for c in sh git python3 node cargo rustc gcc clang curl; do command -v \$c >/dev/null 2>&1 && echo \$c; done"
            val binsRes = withContext(Dispatchers.IO) {
                if (diag.rootfsInstalled && launchPlan != null && (diag.prootBinaryPresent || diag.hasRoot)) {
                    AndroidLinuxEnv.executeInRootfs(launchPlan, probeCmd)
                } else {
                    AndroidLinuxEnv.executeShell(probeCmd, diag.workspaceDir)
                }
            }
            val bins = binsRes.output.lines().map { it.trim() }.filter { it.isNotBlank() && !it.contains("not found") }
            val info = JSONObject()
                .put("ok", true)
                .put("android_release", diag.androidRelease)
                .put("sdk_int", diag.sdkInt)
                .put("abi", diag.primaryAbi)
                .put("page_size_bytes", diag.pageSizeBytes)
                .put("page_16kb_ready", diag.is16KbReady)
                .put("backend", backend.key)
                .put("distro", distro.key)
                .put("rootfs_installed", diag.rootfsInstalled)
                .put("rootfs_size_mb", rootfsMb)
                .put("proot_present", diag.prootBinaryPresent)
                .put("has_root", diag.hasRoot)
                .put("workspace_dir", diag.workspaceDir)
                .put("workspace_free_mb", freeMb)
                .put("available_tools_cli", JSONArray(bins))
                .put("mcp_tools_count", mcpTools.size)
                .put("extensions_count", activeExtensions.size)
                .put("skills_count", activeSkills.size)
            val summaryText = info.toString(2)
            onEvent(AgentLoopEvent.ToolFinished(call.id, "env_info", true, "✔ ${bins.size} cli", summaryText, durationMs = System.currentTimeMillis() - start))
            return summaryText
        }

        // Multi-edición atómica en un archivo
        if (call.name == "multi_edit") {
            val relPath = args.optString("path").trim()
            val editsArr = args.optJSONArray("edits") ?: JSONArray()
            if (relPath.isEmpty() || editsArr.length() == 0) {
                return JSONObject().put("ok", false).put("error", "path y edits requeridos").toString()
            }
            val decision = requestPermission("multi_edit $relPath (${editsArr.length()} cambios)", false)
            if (decision == PermDecision.DENY) {
                onEvent(AgentLoopEvent.ToolFinished(call.id, "multi_edit", false, "denegado", "acción rechazada por el usuario", durationMs = System.currentTimeMillis() - start))
                return JSONObject().put("ok", false).put("error", "permission_denied_by_user").toString()
            }
            onEvent(AgentLoopEvent.ToolStarted(call.id, "multi_edit", "$relPath (${editsArr.length()})", ToolKind.EDIT))
            val cpId = withContext(Dispatchers.IO) {
                checkpointStore?.recordBeforeMutation(diag.workspaceDir, relPath, "multi_edit")
            }
            var totalAdded = 0
            var totalRemoved = 0
            val diffBuilder = StringBuilder()
            var errorMsg: String? = null
            for (i in 0 until editsArr.length()) {
                val ed = editsArr.optJSONObject(i) ?: continue
                val req = JSONObject()
                    .put("tool", "edit_file")
                    .put("base_dir", diag.workspaceDir)
                    .put("path", relPath)
                    .put("old_str", ed.optString("old_str"))
                    .put("new_str", ed.optString("new_str"))
                val res = withContext(Dispatchers.IO) { PiNativeBridge.executeWorkspaceTool(req) }
                if (!res.optBoolean("ok", false)) {
                    errorMsg = "edit[$i]: ${res.optString("error", "falló")}"
                    break
                }
                totalAdded += res.optInt("added", 0)
                totalRemoved += res.optInt("removed", 0)
                val d = res.optString("diff", "")
                if (d.isNotBlank()) diffBuilder.appendLine(d)
            }
            if (errorMsg != null) {
                if (cpId != null) {
                    withContext(Dispatchers.IO) { checkpointStore?.revertLast(diag.workspaceDir) }
                }
                onEvent(AgentLoopEvent.ToolFinished(call.id, "multi_edit", false, "✖ error", errorMsg, durationMs = System.currentTimeMillis() - start))
                return JSONObject().put("ok", false).put("error", errorMsg).toString()
            }
            val diffOut = diffBuilder.toString().trim()
            onEvent(AgentLoopEvent.ToolFinished(call.id, "multi_edit", true, "+$totalAdded −$totalRemoved", diffOut, diffOut, System.currentTimeMillis() - start))
            return JSONObject().put("ok", true).put("edits_applied", editsArr.length()).put("added", totalAdded).put("removed", totalRemoved).toString()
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
