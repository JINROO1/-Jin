package com.example.engine

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

@Immutable
data class PiExtStatusPill(
    val extensionId: String,
    val id: String,
    val icon: String = "⚡",
    val label: String,
    val accent: String = "cyan", // "pri" | "green" | "amber" | "cyan" | "violet" | "red"
    val onClickCmd: String? = null
)

@Immutable
data class PiExtWidgetRow(
    val label: String,
    val value: String,
    val accent: String = "pri"
)

@Immutable
data class PiExtWidgetAction(
    val label: String,
    val cmd: String,
    val accent: String = "pri"
)

@Immutable
data class PiExtWidget(
    val extensionId: String,
    val id: String,
    val title: String,
    val subtitle: String = "",
    val badge: String = "",
    val accent: String = "pri",
    val body: String = "",
    val rows: List<PiExtWidgetRow> = emptyList(),
    val actions: List<PiExtWidgetAction> = emptyList(),
    val collapsible: Boolean = true
)

@Immutable
data class PiExtSubagentDef(
    val id: String,
    val name: String,
    val role: String = "especialista",
    val systemPrompt: String = "",
    val focus: String = "",
    val model: String = "",
    val permissionPolicy: String = "inherit", // "inherit" | "allow" | "ask" | "readonly"
    val execution: String = "on_demand" // "sequential" | "parallel" | "on_demand"
)

@Immutable
data class PiExtModeDef(
    val extensionId: String,
    val extensionName: String,
    val id: String,
    val label: String,
    val description: String = "",
    val icon: String = "◈",
    val accent: String = "violet",
    val systemPrompt: String = "",
    val permissionPolicy: String = "ask", // "allow" | "ask" | "readonly"
    val preferredModel: String = "",
    val orchestration: String = "delegated", // "single" | "delegated" | "sequential" | "parallel"
    val subagents: List<PiExtSubagentDef> = emptyList()
) {
    val fullId: String get() = "${extensionId}::${id}"
}

@Immutable
data class PiExtToolbarButton(
    val extensionId: String,
    val id: String,
    val label: String,
    val icon: String = "⚡",
    val accent: String = "cyan",
    val action: String, // "/cmd" | "mode:<id>" | "panel:<id>" | prompt text
    val placement: String = "status_bar" // "status_bar" | "header"
)

@Immutable
data class PiExtPanelField(
    val id: String,
    val label: String,
    val type: String = "text", // "text" | "textarea" | "toggle" | "select" | "number"
    val defaultValue: String = "",
    val placeholder: String = "",
    val options: List<String> = emptyList(),
    val required: Boolean = false
)

@Immutable
data class PiExtPanelAction(
    val id: String,
    val label: String,
    val accent: String = "green",
    val actionType: String = "prompt", // "prompt" | "command" | "mode" | "shell" | "script" | "http" | "close"
    val target: String = "",
    val closeOnRun: Boolean = true
)

@Immutable
data class PiExtPanelDef(
    val extensionId: String,
    val extensionName: String,
    val id: String,
    val title: String,
    val subtitle: String = "",
    val badge: String = "",
    val accent: String = "pri",
    val body: String = "",
    val rows: List<PiExtWidgetRow> = emptyList(),
    val fields: List<PiExtPanelField> = emptyList(),
    val actions: List<PiExtPanelAction> = emptyList()
) {
    val fullId: String get() = "${extensionId}::${id}"
}

@Immutable
data class PiExtUiSpec(
    val statusPills: List<PiExtStatusPill> = emptyList(),
    val widgets: List<PiExtWidget> = emptyList(),
    val themeId: String? = null,
    val modes: List<PiExtModeDef> = emptyList(),
    val toolbarButtons: List<PiExtToolbarButton> = emptyList(),
    val panels: List<PiExtPanelDef> = emptyList()
)

data class ExtUiNotify(
    val message: String,
    val icon: String = "⚡",
    val isWarning: Boolean = false,
    val isError: Boolean = false
)

data class ExtUiProviderOverride(
    val providerKey: String,
    val model: String,
    val baseUrl: String,
    val models: List<String> = emptyList()
)

data class ExtUiCardSpec(
    val title: String,
    val subtitle: String = "",
    val badge: String = "",
    val accent: String = "pri",
    val body: String = "",
    val rows: List<PiExtWidgetRow> = emptyList(),
    val actions: List<PiExtWidgetAction> = emptyList()
)

data class ExtUiOps(
    val textOutput: String? = null,
    val notify: ExtUiNotify? = null,
    val theme: String? = null,
    val clearUi: Boolean = false,
    val statusPills: List<PiExtStatusPill>? = null,
    val widgets: List<PiExtWidget>? = null,
    val modes: List<PiExtModeDef>? = null,
    val toolbarButtons: List<PiExtToolbarButton>? = null,
    val panels: List<PiExtPanelDef>? = null,
    val card: ExtUiCardSpec? = null,
    val providerOverride: ExtUiProviderOverride? = null,
    val setMode: String? = null,
    val openPanel: String? = null,
    val reloadExtensions: Boolean = false
)

@Immutable
data class PiExtensionCommand(
    val cmd: String,            // ej. "/review"
    val description: String,
    val actionType: String = "prompt", // "prompt" | "shell" | "script" | "http" | "builtin"
    val payload: String = ""
)

@Immutable
data class PiExtensionToolDef(
    val extensionId: String,
    val extensionName: String,
    val rawName: String,
    val exposedName: String,    // ej. "ext_fmt_check"
    val description: String,
    val inputSchemaJson: String,
    val executor: String = "shell", // "shell" | "script" | "http" | "builtin"
    val target: String = ""
)

@Immutable
data class PiExtensionHook(
    val event: String,          // "before_agent_start" | "before_tool_call" | "after_tool_call" | "on_compact"
    val executor: String = "shell", // "shell" | "script" | "http" | "builtin"
    val target: String = ""
)

@Immutable
data class PiExtensionItem(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val description: String = "",
    val enabled: Boolean = true,
    val source: String = "local", // "local" | "workspace" | "script" | "builtin"
    val scriptPath: String = "",
    val systemPrompt: String = "",
    val commands: List<PiExtensionCommand> = emptyList(),
    val tools: List<PiExtensionToolDef> = emptyList(),
    val hooks: List<PiExtensionHook> = emptyList(),
    val ui: PiExtUiSpec = PiExtUiSpec()
)

/**
 * Almacén y ejecutor seguro de Extensiones Pi para Android.
 *
 * Cumple Google Play (sin Dynamic Code Loading de .dex/.jar/.so):
 *  - Manifiestos declarativos JSON (`pi-extension.json` o JSON en `.pi/extensions/`)
 *    con comandos `/slash`, herramientas LLM, hooks de ciclo de vida y prompt adicional.
 *  - Scripts ejecutables (`.sh`, `.js`, `.ts`, `.py`) bajo PRoot Linux o Android `sh`
 *    usando protocolo JSON por stdin/stdout y permiso explícito del usuario.
 *  - Webhooks HTTP con validación anti-SSRF (`PiWebFetcher.validatePublicUrl`).
 */
class PiExtensionStore(private val context: Context) {

    private val extDir = File(context.filesDir, "extensions").apply { mkdirs() }
    private val manifestFile = File(extDir, "registry.json")
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    fun loadExtensions(): List<PiExtensionItem> {
        if (!manifestFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(manifestFile.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    parseExtensionJson(arr.getJSONObject(i))?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveExtensions(items: List<PiExtensionItem>) {
        val arr = JSONArray()
        items.forEach { arr.put(toJson(it)) }
        runCatching { manifestFile.writeText(arr.toString(2)) }
    }

    fun addOrReplaceExtension(item: PiExtensionItem): List<PiExtensionItem> {
        val cur = loadExtensions().toMutableList()
        val idx = cur.indexOfFirst { it.id == item.id || it.name.equals(item.name, ignoreCase = true) }
        if (idx >= 0) cur[idx] = item else cur.add(item)
        saveExtensions(cur)
        return cur
    }

    fun addQuickExtension(
        name: String,
        description: String,
        slashCmd: String,
        actionType: String,
        payload: String,
        systemPrompt: String = ""
    ): List<PiExtensionItem> {
        val id = "ext_${UUID.randomUUID().toString().take(8)}"
        val cmds = if (slashCmd.isNotBlank()) {
            val norm = if (slashCmd.trim().startsWith("/")) slashCmd.trim() else "/${slashCmd.trim()}"
            listOf(PiExtensionCommand(norm, description.ifBlank { "comando de $name" }, actionType, payload.trim()))
        } else emptyList()
        val item = PiExtensionItem(
            id = id,
            name = name.trim(),
            description = description.trim(),
            enabled = true,
            source = "local",
            systemPrompt = systemPrompt.trim(),
            commands = cmds
        )
        return addOrReplaceExtension(item)
    }

    fun toggleExtension(id: String, enabled: Boolean): List<PiExtensionItem> {
        val next = loadExtensions().map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveExtensions(next)
        return next
    }

    fun deleteExtension(id: String): List<PiExtensionItem> {
        val cur = loadExtensions()
        val removed = cur.firstOrNull { it.id == id }
        if (removed != null && removed.scriptPath.startsWith(extDir.absolutePath)) {
            runCatching { File(removed.scriptPath).delete() }
        }
        val next = cur.filterNot { it.id == id }
        saveExtensions(next)
        return next
    }

    /**
     * Escanea `<workspace>/.pi/extensions/` para recargar (`/reload`) manifiestos JSON
     * y scripts (`.sh`, `.js`, `.ts`, `.py`) declarados en el proyecto.
     */
    fun scanWorkspaceExtensions(workspaceDir: String): Pair<List<PiExtensionItem>, Int> {
        val dir = File(workspaceDir, ".pi/extensions")
        val existing = loadExtensions().filterNot { it.source == "workspace" }.toMutableList()
        var discovered = 0
        if (dir.isDirectory) {
            dir.listFiles()?.sortedBy { it.name }?.forEach { file ->
                if (!file.isFile || file.length() > 256 * 1024) return@forEach
                when {
                    file.extension.equals("json", ignoreCase = true) -> {
                        val parsed = runCatching { parseExtensionJson(JSONObject(file.readText()), defaultSource = "workspace") }.getOrNull()
                        if (parsed != null) {
                            existing.removeAll { it.id == parsed.id }
                            existing.add(parsed)
                            discovered++
                        }
                    }
                    file.extension.lowercase() in setOf("sh", "js", "ts", "py") -> {
                        val base = file.nameWithoutExtension.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                        val id = "ws_$base"
                        val runner = scriptRunnerFor(file)
                        existing.removeAll { it.id == id }
                        existing.add(
                            PiExtensionItem(
                                id = id,
                                name = file.name,
                                description = "script en .pi/extensions/${file.name} ($runner)",
                                enabled = true,
                                source = "workspace",
                                scriptPath = file.absolutePath,
                                commands = listOf(
                                    PiExtensionCommand(
                                        cmd = "/$base",
                                        description = "ejecuta ${file.name}",
                                        actionType = "script",
                                        payload = file.absolutePath
                                    )
                                ),
                                tools = listOf(
                                    PiExtensionToolDef(
                                        extensionId = id,
                                        extensionName = file.name,
                                        rawName = base,
                                        exposedName = sanitizeToolName("ext_${base}"),
                                        description = "Ejecuta la extensión de workspace ${file.name} con argumento JSON.",
                                        inputSchemaJson = """{"type":"object","properties":{"input":{"type":"string","description":"Entrada o argumentos"}}}""",
                                        executor = "script",
                                        target = file.absolutePath
                                    )
                                )
                            )
                        )
                        discovered++
                    }
                }
            }
        }
        saveExtensions(existing)
        return existing to discovered
    }

    /** Importa un manifiesto JSON de extensión o un script (`.sh`/`.js`/`.py`/`.ts`) desde SAF. */
    suspend fun importFromUri(uri: Uri, displayName: String): Result<PiExtensionItem> = withContext(Dispatchers.IO) {
        runCatching {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("no se pudo leer el archivo")
            if (rawBytes.size > 512 * 1024) {
                throw IllegalArgumentException("el archivo de extensión excede 512 KB")
            }
            val lower = displayName.lowercase()
            val item = if (lower.endsWith(".json")) {
                val obj = JSONObject(rawBytes.toString(Charsets.UTF_8))
                parseExtensionJson(obj, defaultSource = "local")
                    ?: throw IllegalArgumentException("JSON de extensión inválido (requiere 'name')")
            } else {
                val ext = displayName.substringAfterLast('.', "sh").lowercase()
                if (ext !in setOf("sh", "js", "ts", "py")) {
                    throw IllegalArgumentException("formato no soportado — usa .json, .sh, .js, .ts o .py")
                }
                val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val dest = File(extDir, safeName)
                dest.writeBytes(rawBytes)
                dest.setReadable(true, true)
                val base = dest.nameWithoutExtension.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                val id = "ext_$base"
                PiExtensionItem(
                    id = id,
                    name = displayName,
                    description = "script importado (${scriptRunnerFor(dest)})",
                    enabled = true,
                    source = "script",
                    scriptPath = dest.absolutePath,
                    commands = listOf(
                        PiExtensionCommand(
                            cmd = "/$base",
                            description = "ejecuta $displayName",
                            actionType = "script",
                            payload = dest.absolutePath
                        )
                    ),
                    tools = listOf(
                        PiExtensionToolDef(
                            extensionId = id,
                            extensionName = displayName,
                            rawName = base,
                            exposedName = sanitizeToolName("ext_$base"),
                            description = "Ejecuta la extensión $displayName.",
                            inputSchemaJson = """{"type":"object","properties":{"input":{"type":"string","description":"Argumentos JSON o texto"}}}""",
                            executor = "script",
                            target = dest.absolutePath
                        )
                    )
                )
            }
            addOrReplaceExtension(item)
            item
        }
    }

    /** Ejecuta una herramienta o hook de extensión usando shell/PRoot, script o webhook HTTP anti-SSRF. */
    suspend fun executeTarget(
        executor: String,
        target: String,
        payloadJson: JSONObject,
        diag: LinuxEnvDiagnostics,
        launchPlan: LaunchPlan?
    ): Result<String> = withContext(Dispatchers.IO) {
        when (executor.lowercase()) {
            "http" -> {
                val urlErr = PiWebFetcher.validatePublicUrl(target)
                if (urlErr != null) return@withContext Result.failure(SecurityException(urlErr))
                runCatching {
                    val req = Request.Builder()
                        .url(target.trim())
                        .header("User-Agent", "PiTerminal-Ext/1.0")
                        .post(payloadJson.toString().toRequestBody(jsonMedia))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty().take(8000)
                        if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: $body")
                        body
                    }
                }
            }
            "script", "shell" -> {
                val cmd = if (executor.equals("script", ignoreCase = true)) {
                    val scriptFile = File(target)
                    val runner = scriptRunnerFor(scriptFile)
                    val safeScript = target.replace("'", "'\"'\"'")
                    val safePayload = payloadJson.toString().replace("'", "'\"'\"'")
                    "printf '%s' '$safePayload' | $runner '$safeScript'"
                } else {
                    val inputArg = payloadJson.optString("input", "").replace("'", "'\"'\"'")
                    target.replace("{{input}}", inputArg)
                }
                val useRootfs = diag.rootfsInstalled && launchPlan != null && (diag.prootBinaryPresent || diag.hasRoot)
                val res = if (useRootfs && launchPlan != null) {
                    AndroidLinuxEnv.executeInRootfs(launchPlan, "cd '${diag.workspaceDir.replace("'", "'\"'\"'")}' 2>/dev/null || true; $cmd")
                } else {
                    AndroidLinuxEnv.executeShell(cmd, diag.workspaceDir)
                }
                if (res.exitCode == 0) Result.success(res.output.take(8000))
                else Result.failure(IllegalStateException("exit ${res.exitCode}: ${res.output.take(2000)}"))
            }
            "builtin" -> {
                if (target.startsWith("bansos:")) {
                    PiBansosExtension.executeBuiltin(target, payloadJson, diag, launchPlan)
                } else {
                    Result.failure(IllegalArgumentException("extensión builtin desconocida: $target"))
                }
            }
            else -> Result.failure(IllegalArgumentException("executor desconocido: $executor"))
        }
    }

    internal fun parseUiOpsFromOutput(
        extensionId: String,
        extensionName: String,
        rawOutput: String
    ): ExtUiOps? {
        val trimmed = rawOutput.trim()
        if (!trimmed.startsWith("{")) return null
        val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
        val uiObj = root.optJSONObject("ui") ?: root.optJSONObject("ui_ops") ?: return null

        val notifyObj = uiObj.optJSONObject("notify")
        val notify = when {
            notifyObj != null -> ExtUiNotify(
                message = notifyObj.optString("message").trim(),
                icon = notifyObj.optString("icon", "⚡"),
                isWarning = notifyObj.optBoolean("warning", false),
                isError = notifyObj.optBoolean("error", false)
            ).takeIf { it.message.isNotEmpty() }
            uiObj.has("notify") && uiObj.optString("notify").isNotBlank() ->
                ExtUiNotify(message = uiObj.optString("notify").trim())
            else -> null
        }

        val theme = uiObj.optString("theme").trim().takeIf { it.isNotEmpty() }
        val clearUi = uiObj.optBoolean("clear_ui", false)

        val pills = if (uiObj.has("status_pills") || uiObj.has("set_status")) {
            val arr = uiObj.optJSONArray("status_pills") ?: uiObj.optJSONArray("set_status")
            if (arr != null) parseStatusPills(extensionId, arr)
            else uiObj.optJSONObject("set_status")?.let { listOfNotNull(parseSinglePill(extensionId, it)) } ?: emptyList()
        } else null

        val widgets = if (uiObj.has("widgets") || uiObj.has("set_widget")) {
            val arr = uiObj.optJSONArray("widgets") ?: uiObj.optJSONArray("set_widget")
            if (arr != null) parseWidgets(extensionId, arr)
            else uiObj.optJSONObject("set_widget")?.let { listOfNotNull(parseSingleWidget(extensionId, it)) } ?: emptyList()
        } else null

        val card = uiObj.optJSONObject("card")?.let { c ->
            val title = c.optString("title").trim()
            if (title.isEmpty()) null
            else ExtUiCardSpec(
                title = title,
                subtitle = c.optString("subtitle", "").trim(),
                badge = c.optString("badge", "").trim(),
                accent = c.optString("accent", "pri").trim(),
                body = c.optString("body", "").trim(),
                rows = parseWidgetRows(c.optJSONArray("rows")),
                actions = parseWidgetActions(c.optJSONArray("actions"))
            )
        }

        val provObj = uiObj.optJSONObject("set_provider")
        val provOverride = if (provObj != null && provObj.optString("provider").isNotBlank()) {
            val modelsArr = provObj.optJSONArray("models")
            val parsedModels = if (modelsArr != null) {
                (0 until modelsArr.length())
                    .mapNotNull { i -> modelsArr.optString(i).trim().takeIf { it.isNotEmpty() } }
                    .distinct()
            } else emptyList()
            ExtUiProviderOverride(
                providerKey = provObj.optString("provider").trim(),
                model = provObj.optString("model").trim(),
                baseUrl = provObj.optString("base_url").trim(),
                models = parsedModels
            )
        } else null

        val modes = uiObj.optJSONArray("modes")?.let { parseModes(extensionId, extensionName, it) }
        val toolbarButtons = (uiObj.optJSONArray("toolbar_buttons") ?: uiObj.optJSONArray("toolbarButtons"))
            ?.let { parseToolbarButtons(extensionId, it) }
        val panels = uiObj.optJSONArray("panels")?.let { parsePanels(extensionId, extensionName, it) }
        val setMode = uiObj.optString("set_mode", uiObj.optString("setMode", "")).trim().takeIf { it.isNotEmpty() }
        val openPanel = uiObj.optString("open_panel", uiObj.optString("openPanel", "")).trim().takeIf { it.isNotEmpty() }
        val reloadExts = uiObj.optBoolean("reload_extensions", uiObj.optBoolean("reloadExtensions", false))

        val textOut = root.optString("text").trim().takeIf { it.isNotEmpty() }
            ?: root.optString("output").trim().takeIf { it.isNotEmpty() }

        return ExtUiOps(
            textOutput = textOut,
            notify = notify,
            theme = theme,
            clearUi = clearUi,
            statusPills = pills,
            widgets = widgets,
            modes = modes,
            toolbarButtons = toolbarButtons,
            panels = panels,
            card = card,
            providerOverride = provOverride,
            setMode = setMode,
            openPanel = openPanel,
            reloadExtensions = reloadExts
        )
    }

    private fun scriptRunnerFor(file: File): String = when (file.extension.lowercase()) {
        "py" -> "python3"
        "js" -> "node"
        "ts" -> "npx --yes tsx"
        else -> "sh"
    }

    private fun sanitizeToolName(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(60)

    internal fun parseExtensionJson(obj: JSONObject, defaultSource: String = "local"): PiExtensionItem? {
        val name = obj.optString("name").trim()
        if (name.isEmpty()) return null
        val id = obj.optString("id").trim().ifBlank { "ext_${name.lowercase().replace(Regex("[^a-z0-9]+"), "_").take(24)}" }
        val cmds = buildList {
            obj.optJSONArray("commands")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    val rawCmd = c.optString("cmd").trim()
                    if (rawCmd.isEmpty()) continue
                    add(
                        PiExtensionCommand(
                            cmd = if (rawCmd.startsWith("/")) rawCmd else "/$rawCmd",
                            description = c.optString("description", "comando de $name"),
                            actionType = c.optString("action_type", c.optString("executor", "prompt")),
                            payload = c.optString("payload", c.optString("target", ""))
                        )
                    )
                }
            }
        }
        val tools = buildList {
            obj.optJSONArray("tools")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val t = arr.optJSONObject(i) ?: continue
                    val rawName = t.optString("name").trim()
                    if (rawName.isEmpty()) continue
                    val schema = t.optJSONObject("parameters")?.toString()
                        ?: """{"type":"object","properties":{"input":{"type":"string"}}}"""
                    add(
                        PiExtensionToolDef(
                            extensionId = id,
                            extensionName = name,
                            rawName = rawName,
                            exposedName = sanitizeToolName("ext_${id.removePrefix("ext_")}_$rawName"),
                            description = t.optString("description", "herramienta de $name"),
                            inputSchemaJson = schema,
                            executor = t.optString("executor", "shell"),
                            target = t.optString("target", "")
                        )
                    )
                }
            }
        }
        val hooks = buildList {
            obj.optJSONArray("hooks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val h = arr.optJSONObject(i) ?: continue
                    val ev = h.optString("event").trim()
                    val tgt = h.optString("target").trim()
                    if (ev.isNotEmpty() && tgt.isNotEmpty()) {
                        add(PiExtensionHook(ev, h.optString("executor", "shell"), tgt))
                    }
                }
            }
        }
        val uiObj = obj.optJSONObject("ui")
        val modesArr = uiObj?.optJSONArray("modes") ?: obj.optJSONArray("modes")
        val toolbarArr = uiObj?.optJSONArray("toolbar_buttons")
            ?: uiObj?.optJSONArray("toolbarButtons")
            ?: obj.optJSONArray("toolbar_buttons")
            ?: obj.optJSONArray("toolbarButtons")
        val panelsArr = uiObj?.optJSONArray("panels") ?: obj.optJSONArray("panels")
        val uiSpec = PiExtUiSpec(
            statusPills = parseStatusPills(id, uiObj?.optJSONArray("status_pills")),
            widgets = parseWidgets(id, uiObj?.optJSONArray("widgets")),
            themeId = uiObj?.optString("theme")?.trim()?.takeIf { it.isNotEmpty() },
            modes = parseModes(id, name, modesArr),
            toolbarButtons = parseToolbarButtons(id, toolbarArr),
            panels = parsePanels(id, name, panelsArr)
        )

        return PiExtensionItem(
            id = id,
            name = name,
            version = obj.optString("version", "1.0.0"),
            description = obj.optString("description", ""),
            enabled = obj.optBoolean("enabled", true),
            source = obj.optString("source", defaultSource),
            scriptPath = obj.optString("script_path", ""),
            systemPrompt = obj.optString("system_prompt", obj.optString("systemPrompt", "")),
            commands = cmds,
            tools = tools,
            hooks = hooks,
            ui = uiSpec
        )
    }

    private fun parseStatusPills(extensionId: String, arr: JSONArray?): List<PiExtStatusPill> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { p -> parseSinglePill(extensionId, p)?.let { add(it) } }
            }
        }
    }

    private fun parseSinglePill(extensionId: String, p: JSONObject): PiExtStatusPill? {
        val label = p.optString("label").trim()
        if (label.isEmpty()) return null
        return PiExtStatusPill(
            extensionId = extensionId,
            id = p.optString("id", "pill_${label.hashCode()}").trim(),
            icon = p.optString("icon", "⚡"),
            label = label,
            accent = p.optString("accent", "cyan").trim(),
            onClickCmd = p.optString("cmd", p.optString("on_click_cmd", "")).trim().takeIf { it.isNotEmpty() }
        )
    }

    private fun parseWidgets(extensionId: String, arr: JSONArray?): List<PiExtWidget> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { w -> parseSingleWidget(extensionId, w)?.let { add(it) } }
            }
        }
    }

    private fun parseSingleWidget(extensionId: String, w: JSONObject): PiExtWidget? {
        val title = w.optString("title").trim()
        if (title.isEmpty()) return null
        return PiExtWidget(
            extensionId = extensionId,
            id = w.optString("id", "w_${title.hashCode()}").trim(),
            title = title,
            subtitle = w.optString("subtitle", "").trim(),
            badge = w.optString("badge", "").trim(),
            accent = w.optString("accent", "pri").trim(),
            body = w.optString("body", "").trim(),
            rows = parseWidgetRows(w.optJSONArray("rows")),
            actions = parseWidgetActions(w.optJSONArray("actions")),
            collapsible = w.optBoolean("collapsible", true)
        )
    }

    private fun parseWidgetRows(arr: JSONArray?): List<PiExtWidgetRow> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val lbl = r.optString("label").trim()
                val v = r.optString("value").trim()
                if (lbl.isNotEmpty() || v.isNotEmpty()) {
                    add(PiExtWidgetRow(lbl, v, r.optString("accent", "pri")))
                }
            }
        }
    }

    private fun parseWidgetActions(arr: JSONArray?): List<PiExtWidgetAction> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val lbl = a.optString("label").trim()
                val cmd = a.optString("cmd").trim()
                if (lbl.isNotEmpty() && cmd.isNotEmpty()) {
                    add(PiExtWidgetAction(lbl, cmd, a.optString("accent", "pri")))
                }
            }
        }
    }

    private fun parseSubagents(arr: JSONArray?): List<PiExtSubagentDef> {
        if (arr == null) return emptyList()
        val limit = minOf(arr.length(), MAX_SUBAGENTS_PER_MODE)
        return buildList {
            for (i in 0 until limit) {
                val s = arr.optJSONObject(i) ?: continue
                val name = s.optString("name").trim()
                val rawId = s.optString("id").trim()
                if (name.isEmpty() && rawId.isEmpty()) continue
                val id = (rawId.ifBlank { name }).lowercase().replace(Regex("[^a-z0-9_-]+"), "_").trim('_').take(32)
                    .ifBlank { "sub_${i + 1}" }
                val policy = s.optString("permission_policy", s.optString("permissionPolicy", "inherit")).trim().lowercase()
                    .takeIf { it in VALID_SUBAGENT_POLICIES } ?: "inherit"
                val exec = s.optString("execution", "on_demand").trim().lowercase()
                    .takeIf { it in VALID_EXECUTION_MODES } ?: "on_demand"
                add(
                    PiExtSubagentDef(
                        id = id,
                        name = name.ifBlank { id },
                        role = s.optString("role", "especialista").trim().ifBlank { "especialista" },
                        systemPrompt = s.optString("system_prompt", s.optString("systemPrompt", "")).trim(),
                        focus = s.optString("focus", "").trim(),
                        model = s.optString("model", "").trim(),
                        permissionPolicy = policy,
                        execution = exec
                    )
                )
            }
        }
    }

    private fun parseModes(extensionId: String, extensionName: String, arr: JSONArray?): List<PiExtModeDef> {
        if (arr == null) return emptyList()
        val seenIds = mutableSetOf<String>()
        val limit = minOf(arr.length(), MAX_MODES_PER_EXTENSION)
        return buildList {
            for (i in 0 until limit) {
                val m = arr.optJSONObject(i) ?: continue
                val label = m.optString("label", m.optString("name", "")).trim()
                val rawId = m.optString("id").trim()
                if (label.isEmpty() && rawId.isEmpty()) continue
                val id = (rawId.ifBlank { label }).lowercase().replace(Regex("[^a-z0-9_-]+"), "_").trim('_').take(32)
                    .ifBlank { "mode_${i + 1}" }
                if (!seenIds.add(id)) continue
                val accent = m.optString("accent", "violet").trim().lowercase()
                    .takeIf { it in VALID_ACCENTS } ?: "violet"
                val policy = m.optString("permission_policy", m.optString("permissionPolicy", "ask")).trim().lowercase()
                    .takeIf { it in VALID_MODE_POLICIES } ?: "ask"
                val orch = m.optString("orchestration", "delegated").trim().lowercase()
                    .takeIf { it in VALID_ORCHESTRATIONS } ?: "delegated"
                add(
                    PiExtModeDef(
                        extensionId = extensionId,
                        extensionName = extensionName,
                        id = id,
                        label = label.ifBlank { id }.take(24),
                        description = m.optString("description", "").trim().take(240),
                        icon = m.optString("icon", "◈").trim().ifBlank { "◈" }.take(4),
                        accent = accent,
                        systemPrompt = m.optString("system_prompt", m.optString("systemPrompt", "")).trim(),
                        permissionPolicy = policy,
                        preferredModel = m.optString("preferred_model", m.optString("preferredModel", m.optString("model", ""))).trim(),
                        orchestration = orch,
                        subagents = parseSubagents(m.optJSONArray("subagents"))
                    )
                )
            }
        }
    }

    private fun parseToolbarButtons(extensionId: String, arr: JSONArray?): List<PiExtToolbarButton> {
        if (arr == null) return emptyList()
        val seenIds = mutableSetOf<String>()
        val limit = minOf(arr.length(), MAX_TOOLBAR_BUTTONS_PER_EXTENSION)
        return buildList {
            for (i in 0 until limit) {
                val b = arr.optJSONObject(i) ?: continue
                val label = b.optString("label").trim()
                val action = b.optString("action", b.optString("cmd", "")).trim()
                if ((label.isEmpty() && b.optString("icon").isBlank()) || action.isEmpty()) continue
                val id = b.optString("id").trim().ifBlank { "tb_${(label + action).hashCode().toUInt()}" }
                if (!seenIds.add(id)) continue
                val accent = b.optString("accent", "cyan").trim().lowercase()
                    .takeIf { it in VALID_ACCENTS } ?: "cyan"
                val placement = b.optString("placement", "status_bar").trim().lowercase()
                    .takeIf { it in setOf("status_bar", "header") } ?: "status_bar"
                add(
                    PiExtToolbarButton(
                        extensionId = extensionId,
                        id = id,
                        label = label.take(20),
                        icon = b.optString("icon", "⚡").trim().ifBlank { "⚡" }.take(4),
                        accent = accent,
                        action = action,
                        placement = placement
                    )
                )
            }
        }
    }

    private fun parsePanels(extensionId: String, extensionName: String, arr: JSONArray?): List<PiExtPanelDef> {
        if (arr == null) return emptyList()
        val seenIds = mutableSetOf<String>()
        val limit = minOf(arr.length(), MAX_PANELS_PER_EXTENSION)
        return buildList {
            for (i in 0 until limit) {
                val p = arr.optJSONObject(i) ?: continue
                val title = p.optString("title", p.optString("name", "")).trim()
                val rawId = p.optString("id").trim()
                if (title.isEmpty() && rawId.isEmpty()) continue
                val id = (rawId.ifBlank { title }).lowercase().replace(Regex("[^a-z0-9_-]+"), "_").trim('_').take(32)
                    .ifBlank { "panel_${i + 1}" }
                if (!seenIds.add(id)) continue
                val accent = p.optString("accent", "pri").trim().lowercase()
                    .takeIf { it in VALID_ACCENTS } ?: "pri"
                val fields = buildList {
                    val fa = p.optJSONArray("fields")
                    if (fa != null) {
                        for (j in 0 until minOf(fa.length(), MAX_FIELDS_PER_PANEL)) {
                            val f = fa.optJSONObject(j) ?: continue
                            val fid = f.optString("id").trim()
                            val flabel = f.optString("label", fid).trim()
                            if (fid.isEmpty()) continue
                            val ftype = f.optString("type", "text").trim().lowercase()
                                .takeIf { it in VALID_FIELD_TYPES } ?: "text"
                            val opts = buildList {
                                f.optJSONArray("options")?.let { oa ->
                                    for (k in 0 until oa.length()) {
                                        val v = oa.optString(k).trim()
                                        if (v.isNotEmpty()) add(v)
                                    }
                                }
                            }
                            add(
                                PiExtPanelField(
                                    id = fid,
                                    label = flabel.ifBlank { fid },
                                    type = ftype,
                                    defaultValue = f.optString("default", f.optString("default_value", f.optString("defaultValue", ""))),
                                    placeholder = f.optString("placeholder", ""),
                                    options = opts,
                                    required = f.optBoolean("required", false)
                                )
                            )
                        }
                    }
                }
                val actions = buildList {
                    val aa = p.optJSONArray("actions")
                    if (aa != null) {
                        for (j in 0 until minOf(aa.length(), 8)) {
                            val a = aa.optJSONObject(j) ?: continue
                            val alabel = a.optString("label").trim()
                            if (alabel.isEmpty()) continue
                            val aid = a.optString("id").trim().ifBlank { "act_${j + 1}" }
                            val atype = a.optString("action_type", a.optString("actionType", a.optString("type", "prompt")))
                                .trim().lowercase()
                                .takeIf { it in VALID_PANEL_ACTION_TYPES } ?: "prompt"
                            val target = a.optString("target", a.optString("payload", a.optString("cmd", ""))).trim()
                            val aAccent = a.optString("accent", "green").trim().lowercase()
                                .takeIf { it in VALID_ACCENTS } ?: "green"
                            add(
                                PiExtPanelAction(
                                    id = aid,
                                    label = alabel.take(28),
                                    accent = aAccent,
                                    actionType = atype,
                                    target = target,
                                    closeOnRun = a.optBoolean("close_on_run", a.optBoolean("closeOnRun", true))
                                )
                            )
                        }
                    }
                }
                add(
                    PiExtPanelDef(
                        extensionId = extensionId,
                        extensionName = extensionName,
                        id = id,
                        title = title.ifBlank { id },
                        subtitle = p.optString("subtitle", "").trim(),
                        badge = p.optString("badge", "").trim(),
                        accent = accent,
                        body = p.optString("body", "").trim(),
                        rows = parseWidgetRows(p.optJSONArray("rows")),
                        fields = fields,
                        actions = actions
                    )
                )
            }
        }
    }

    /** Valida estrictamente un manifiesto JSON de extensión antes de guardarlo o cargarlo. */
    fun validateManifestJson(rawJson: String, defaultSource: String = "workspace"): Result<PiExtensionItem> {
        val bytes = rawJson.toByteArray(Charsets.UTF_8)
        if (bytes.size > 512 * 1024) {
            return Result.failure(IllegalArgumentException("el manifiesto excede 512 KB"))
        }
        val obj = runCatching { JSONObject(rawJson) }.getOrElse {
            return Result.failure(IllegalArgumentException("JSON inválido: ${it.message}"))
        }
        val name = obj.optString("name").trim()
        if (name.isEmpty()) {
            return Result.failure(IllegalArgumentException("falta el campo obligatorio 'name'"))
        }
        val item = parseExtensionJson(obj, defaultSource = defaultSource)
            ?: return Result.failure(IllegalArgumentException("no se pudo parsear el manifiesto de extensión"))

        // Detectar ids duplicados o tipos mal declarados
        val uiObj = obj.optJSONObject("ui")
        val rawModes = uiObj?.optJSONArray("modes") ?: obj.optJSONArray("modes")
        if (rawModes != null && rawModes.length() > MAX_MODES_PER_EXTENSION) {
            return Result.failure(IllegalArgumentException("máximo $MAX_MODES_PER_EXTENSION modos por extensión"))
        }
        val rawButtons = uiObj?.optJSONArray("toolbar_buttons") ?: uiObj?.optJSONArray("toolbarButtons")
            ?: obj.optJSONArray("toolbar_buttons") ?: obj.optJSONArray("toolbarButtons")
        if (rawButtons != null && rawButtons.length() > MAX_TOOLBAR_BUTTONS_PER_EXTENSION) {
            return Result.failure(IllegalArgumentException("máximo $MAX_TOOLBAR_BUTTONS_PER_EXTENSION botones de barra por extensión"))
        }
        val rawPanels = uiObj?.optJSONArray("panels") ?: obj.optJSONArray("panels")
        if (rawPanels != null && rawPanels.length() > MAX_PANELS_PER_EXTENSION) {
            return Result.failure(IllegalArgumentException("máximo $MAX_PANELS_PER_EXTENSION paneles por extensión"))
        }
        return Result.success(item)
    }

    /** Valida y guarda atómicamente un manifiesto en `<workspace>/.pi/extensions/<slug>.json`. */
    fun saveWorkspaceExtensionManifest(
        workspaceDir: String,
        slug: String,
        rawJson: String
    ): Result<Pair<File, PiExtensionItem>> {
        val parsed = validateManifestJson(rawJson, defaultSource = "workspace")
            .getOrElse { return Result.failure(it) }
        val safeSlug = slug.lowercase().replace(Regex("[^a-z0-9_-]+"), "_").trim('_').take(40)
            .ifBlank { parsed.id.removePrefix("ext_").take(32) }
        if (safeSlug.isBlank()) {
            return Result.failure(IllegalArgumentException("slug de extensión inválido"))
        }
        return runCatching {
            val dir = File(workspaceDir, ".pi/extensions")
            if (!dir.exists() && !dir.mkdirs()) {
                throw IllegalStateException("no se pudo crear .pi/extensions")
            }
            val dest = File(dir, "$safeSlug.json")
            val tmp = File(dir, ".$safeSlug.json.tmp")
            val canonical = JSONObject(rawJson).toString(2)
            tmp.writeText(canonical, Charsets.UTF_8)
            if (!tmp.renameTo(dest)) {
                dest.writeText(canonical, Charsets.UTF_8)
                tmp.delete()
            }
            addOrReplaceExtension(parsed)
            dest to parsed
        }
    }

    private fun toJson(item: PiExtensionItem): JSONObject {
        val cmds = JSONArray()
        item.commands.forEach { c ->
            cmds.put(
                JSONObject()
                    .put("cmd", c.cmd)
                    .put("description", c.description)
                    .put("action_type", c.actionType)
                    .put("payload", c.payload)
            )
        }
        val tools = JSONArray()
        item.tools.forEach { t ->
            tools.put(
                JSONObject()
                    .put("name", t.rawName)
                    .put("description", t.description)
                    .put("executor", t.executor)
                    .put("target", t.target)
                    .put("parameters", runCatching { JSONObject(t.inputSchemaJson) }.getOrElse { JSONObject().put("type", "object") })
            )
        }
        val hooks = JSONArray()
        item.hooks.forEach { h ->
            hooks.put(JSONObject().put("event", h.event).put("executor", h.executor).put("target", h.target))
        }
        val pillsArr = JSONArray().apply {
            item.ui.statusPills.forEach { p ->
                put(
                    JSONObject()
                        .put("id", p.id)
                        .put("icon", p.icon)
                        .put("label", p.label)
                        .put("accent", p.accent)
                        .put("cmd", p.onClickCmd ?: "")
                )
            }
        }
        val widgetsArr = JSONArray().apply {
            item.ui.widgets.forEach { w ->
                val rowsArr = JSONArray().apply {
                    w.rows.forEach { r -> put(JSONObject().put("label", r.label).put("value", r.value).put("accent", r.accent)) }
                }
                val actsArr = JSONArray().apply {
                    w.actions.forEach { a -> put(JSONObject().put("label", a.label).put("cmd", a.cmd).put("accent", a.accent)) }
                }
                put(
                    JSONObject()
                        .put("id", w.id)
                        .put("title", w.title)
                        .put("subtitle", w.subtitle)
                        .put("badge", w.badge)
                        .put("accent", w.accent)
                        .put("body", w.body)
                        .put("rows", rowsArr)
                        .put("actions", actsArr)
                        .put("collapsible", w.collapsible)
                )
            }
        }
        val modesArr = JSONArray().apply {
            item.ui.modes.forEach { m ->
                val subsArr = JSONArray().apply {
                    m.subagents.forEach { s ->
                        put(
                            JSONObject()
                                .put("id", s.id)
                                .put("name", s.name)
                                .put("role", s.role)
                                .put("system_prompt", s.systemPrompt)
                                .put("focus", s.focus)
                                .put("model", s.model)
                                .put("permission_policy", s.permissionPolicy)
                                .put("execution", s.execution)
                        )
                    }
                }
                put(
                    JSONObject()
                        .put("id", m.id)
                        .put("label", m.label)
                        .put("description", m.description)
                        .put("icon", m.icon)
                        .put("accent", m.accent)
                        .put("system_prompt", m.systemPrompt)
                        .put("permission_policy", m.permissionPolicy)
                        .put("preferred_model", m.preferredModel)
                        .put("orchestration", m.orchestration)
                        .put("subagents", subsArr)
                )
            }
        }
        val toolbarArr = JSONArray().apply {
            item.ui.toolbarButtons.forEach { b ->
                put(
                    JSONObject()
                        .put("id", b.id)
                        .put("label", b.label)
                        .put("icon", b.icon)
                        .put("accent", b.accent)
                        .put("action", b.action)
                        .put("placement", b.placement)
                )
            }
        }
        val panelsArr = JSONArray().apply {
            item.ui.panels.forEach { p ->
                val rowsArr = JSONArray().apply {
                    p.rows.forEach { r -> put(JSONObject().put("label", r.label).put("value", r.value).put("accent", r.accent)) }
                }
                val fieldsArr = JSONArray().apply {
                    p.fields.forEach { f ->
                        put(
                            JSONObject()
                                .put("id", f.id)
                                .put("label", f.label)
                                .put("type", f.type)
                                .put("default", f.defaultValue)
                                .put("placeholder", f.placeholder)
                                .put("options", JSONArray(f.options))
                                .put("required", f.required)
                        )
                    }
                }
                val actsArr = JSONArray().apply {
                    p.actions.forEach { a ->
                        put(
                            JSONObject()
                                .put("id", a.id)
                                .put("label", a.label)
                                .put("accent", a.accent)
                                .put("action_type", a.actionType)
                                .put("target", a.target)
                                .put("close_on_run", a.closeOnRun)
                        )
                    }
                }
                put(
                    JSONObject()
                        .put("id", p.id)
                        .put("title", p.title)
                        .put("subtitle", p.subtitle)
                        .put("badge", p.badge)
                        .put("accent", p.accent)
                        .put("body", p.body)
                        .put("rows", rowsArr)
                        .put("fields", fieldsArr)
                        .put("actions", actsArr)
                )
            }
        }
        val uiJson = JSONObject()
            .put("status_pills", pillsArr)
            .put("widgets", widgetsArr)
            .put("modes", modesArr)
            .put("toolbar_buttons", toolbarArr)
            .put("panels", panelsArr)
            .apply { item.ui.themeId?.let { put("theme", it) } }

        return JSONObject()
            .put("id", item.id)
            .put("name", item.name)
            .put("version", item.version)
            .put("description", item.description)
            .put("enabled", item.enabled)
            .put("source", item.source)
            .put("script_path", item.scriptPath)
            .put("system_prompt", item.systemPrompt)
            .put("commands", cmds)
            .put("tools", tools)
            .put("hooks", hooks)
            .put("ui", uiJson)
    }

    companion object {
        const val MAX_MODES_PER_EXTENSION = 8
        const val MAX_SUBAGENTS_PER_MODE = 8
        const val MAX_TOOLBAR_BUTTONS_PER_EXTENSION = 12
        const val MAX_PANELS_PER_EXTENSION = 10
        const val MAX_FIELDS_PER_PANEL = 12

        val VALID_ACCENTS = setOf("pri", "green", "amber", "cyan", "violet", "red", "dim")
        val VALID_MODE_POLICIES = setOf("allow", "ask", "readonly")
        val VALID_SUBAGENT_POLICIES = setOf("inherit", "allow", "ask", "readonly")
        val VALID_EXECUTION_MODES = setOf("sequential", "parallel", "on_demand")
        val VALID_ORCHESTRATIONS = setOf("single", "delegated", "sequential", "parallel")
        val VALID_FIELD_TYPES = setOf("text", "textarea", "toggle", "select", "number")
        val VALID_PANEL_ACTION_TYPES = setOf("prompt", "command", "mode", "shell", "script", "http", "close")

        val SAMPLE_MANIFEST_JSON: String = """
            {
              "name": "android-check",
              "version": "1.0.0",
              "description": "Diagnóstico rápido del workspace y git",
              "system_prompt": "Prioriza respuestas breves con comandos reproducibles.",
              "commands": [
                {
                  "cmd": "/audit",
                  "description": "pide a Pi auditar el proyecto actual",
                  "action_type": "prompt",
                  "payload": "Revisa los archivos del workspace y señala posibles bugs o mejoras de seguridad."
                }
              ],
              "tools": [
                {
                  "name": "ws_size",
                  "description": "Calcula el tamaño total del workspace",
                  "executor": "shell",
                  "target": "du -sh ."
                }
              ],
              "hooks": []
            }
        """.trimIndent()

        val AGENT_TEAM_TEMPLATE_JSON: String = """
            {
              "id": "ext_equipo_agentes",
              "name": "equipo-dev",
              "version": "1.0.0",
              "description": "Agrega el modo «equipo» junto a build/plan con 3 sub-agentes coordinados y un panel de lanzamiento.",
              "ui": {
                "modes": [
                  {
                    "id": "equipo",
                    "label": "equipo",
                    "icon": "◈",
                    "accent": "violet",
                    "description": "Orquestador que divide tareas entre arquitecto, implementador y revisor.",
                    "permission_policy": "ask",
                    "orchestration": "parallel",
                    "system_prompt": "Eres el líder técnico del equipo. Divide cada tarea compleja en subtareas claras, delega análisis y verificación a tus sub-agentes usando spawn_subagent o spawn_subagent_batch, y sintetiza el resultado final.",
                    "subagents": [
                      {
                        "id": "arquitecto",
                        "name": "Arquitecto",
                        "role": "diseño y exploración",
                        "focus": "estructura de módulos y contratos",
                        "permission_policy": "readonly",
                        "execution": "parallel",
                        "system_prompt": "Analiza la arquitectura y localiza los archivos exactos implicados. No edites archivos; entrega un plan concreto."
                      },
                      {
                        "id": "implementador",
                        "name": "Implementador",
                        "role": "código y pruebas",
                        "focus": "cambios mínimos y limpios",
                        "permission_policy": "ask",
                        "execution": "sequential",
                        "system_prompt": "Aplica cambios precisos siguiendo las convenciones existentes del repositorio."
                      },
                      {
                        "id": "revisor",
                        "name": "Revisor",
                        "role": "QA y seguridad",
                        "focus": "bugs, casos borde y regresiones",
                        "permission_policy": "readonly",
                        "execution": "parallel",
                        "system_prompt": "Revisa cambios, diffs y riesgos de seguridad o rendimiento. Solo lectura."
                      }
                    ]
                  }
                ],
                "toolbar_buttons": [
                  {
                    "id": "tb_equipo_panel",
                    "icon": "◈",
                    "label": "equipo",
                    "accent": "violet",
                    "action": "panel:lanzar_equipo",
                    "placement": "status_bar"
                  }
                ],
                "panels": [
                  {
                    "id": "lanzar_equipo",
                    "title": "Lanzar equipo de sub-agentes",
                    "subtitle": "Activa el modo equipo y asigna el objetivo",
                    "badge": "3 sub-agentes",
                    "accent": "violet",
                    "fields": [
                      {
                        "id": "objetivo",
                        "label": "Objetivo",
                        "type": "textarea",
                        "placeholder": "Describe qué quieres construir o revisar…",
                        "required": true
                      },
                      {
                        "id": "estrategia",
                        "label": "Estrategia",
                        "type": "select",
                        "default": "paralela",
                        "options": ["paralela", "secuencial", "solo revisión"]
                      }
                    ],
                    "actions": [
                      {
                        "id": "run_team",
                        "label": "iniciar equipo",
                        "accent": "violet",
                        "action_type": "prompt",
                        "target": "[Modo equipo · estrategia {{estrategia}}] {{objetivo}}",
                        "close_on_run": true
                      },
                      {
                        "id": "only_switch",
                        "label": "solo activar modo",
                        "accent": "cyan",
                        "action_type": "mode",
                        "target": "equipo",
                        "close_on_run": true
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
    }
}
