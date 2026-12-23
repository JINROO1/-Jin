package com.example.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Persistencia completa multi-sesión del agente Pi.
 * Guarda tanto el historial de conversación LLM como los bloques visuales TermEntry
 * (tool calls, diffs, badges, permisos, notas de compactación) para restaurar todo al cambiar de sesión.
 */
class PiSessionStore(context: Context) {

    private val sessionsDir = File(context.filesDir, "sessions").apply { mkdirs() }

    data class LoadedSession(
        val id: String,
        val title: String,
        val messages: List<AgentConversationMessage>,
        val entries: List<TermEntry>,
        val tokIn: Int,
        val tokOut: Int,
        val costUsd: Double,
        val projectId: String = WorkspaceProjectStore.DEFAULT_PROJECT_ID
    )

    fun newSessionId(): String = "s_${UUID.randomUUID().toString().take(8)}"

    private fun sessionFile(id: String): File {
        val safe = id.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(40).ifEmpty { "default" }
        return File(sessionsDir, "$safe.json")
    }

    fun saveSession(
        id: String,
        messages: List<AgentConversationMessage>,
        entries: List<TermEntry>,
        tokIn: Int,
        tokOut: Int,
        costUsd: Double,
        explicitTitle: String? = null,
        projectId: String? = null
    ) {
        runCatching {
            val file = sessionFile(id)
            val prevObj = if (file.exists()) runCatching { JSONObject(file.readText()) }.getOrNull() else null
            val prevTitle = if (explicitTitle == null) prevObj?.optString("title") else null
            val effectiveProjectId = projectId?.takeIf { it.isNotBlank() }
                ?: prevObj?.optString("project_id")?.takeIf { it.isNotBlank() }
                ?: WorkspaceProjectStore.DEFAULT_PROJECT_ID

            val derivedTitle = explicitTitle?.take(48)
                ?: prevTitle?.takeIf { it.isNotBlank() && it != "sesión sin título" }
                ?: messages.firstOrNull { it.role == "user" }?.content
                    ?.lineSequence()?.firstOrNull()?.take(48)
                ?: "sesión sin título"

            val msgArr = JSONArray()
            messages.takeLast(80).forEach { msg ->
                val obj = JSONObject().put("role", msg.role).put("content", msg.content)
                if (msg.toolExchanges.isNotEmpty()) {
                    val exArr = JSONArray()
                    msg.toolExchanges.take(24).forEach { ex ->
                        exArr.put(
                            JSONObject()
                                .put("id", ex.callId)
                                .put("name", ex.name)
                                .put("args", ex.argsSummary.take(240))
                                .put("res", ex.resultSummary.take(400))
                        )
                    }
                    obj.put("tool_exchanges", exArr)
                }
                if (msg.thinkingText.isNotBlank()) {
                    obj.put("thinking", msg.thinkingText.take(4000))
                }
                msgArr.put(obj)
            }

            val entryArr = JSONArray()
            entries.takeLast(120).forEach { e ->
                serializeEntry(e)?.let { entryArr.put(it) }
            }

            val root = JSONObject()
                .put("id", id)
                .put("project_id", effectiveProjectId)
                .put("title", derivedTitle)
                .put("updated_at", System.currentTimeMillis())
                .put("tok_in", tokIn)
                .put("tok_out", tokOut)
                .put("cost_usd", costUsd)
                .put("messages", msgArr)
                .put("entries", entryArr)
            file.writeText(root.toString())
        }
    }

    fun loadSession(id: String): LoadedSession? {
        val file = sessionFile(id)
        if (!file.exists()) return null
        return runCatching {
            val root = JSONObject(file.readText())
            val msgArr = root.optJSONArray("messages") ?: JSONArray()
            val messages = buildList {
                for (i in 0 until msgArr.length()) {
                    val o = msgArr.getJSONObject(i)
                    val exArr = o.optJSONArray("tool_exchanges")
                    val exchanges = if (exArr != null) {
                        (0 until exArr.length()).map { j ->
                            val ex = exArr.getJSONObject(j)
                            AgentToolExchange(
                                name = ex.optString("name"),
                                argsSummary = ex.optString("args"),
                                resultSummary = ex.optString("res"),
                                callId = ex.optString("id")
                            )
                        }
                    } else emptyList()
                    add(
                        AgentConversationMessage(
                            role = o.optString("role", "user"),
                            content = o.optString("content", ""),
                            toolExchanges = exchanges,
                            thinkingText = o.optString("thinking", "")
                        )
                    )
                }
            }
            val entryArr = root.optJSONArray("entries") ?: JSONArray()
            val entries = buildList {
                for (i in 0 until entryArr.length()) {
                    deserializeEntry(entryArr.getJSONObject(i))?.let { add(it) }
                }
            }
            LoadedSession(
                id = root.optString("id", id),
                title = root.optString("title", "sesión"),
                messages = messages,
                entries = entries,
                tokIn = root.optInt("tok_in", 0),
                tokOut = root.optInt("tok_out", 0),
                costUsd = root.optDouble("cost_usd", 0.0),
                projectId = root.optString("project_id").ifBlank { WorkspaceProjectStore.DEFAULT_PROJECT_ID }
            )
        }.getOrNull()
    }

    fun renameSession(id: String, newTitle: String) {
        val file = sessionFile(id)
        if (!file.exists()) return
        runCatching {
            val root = JSONObject(file.readText())
            root.put("title", newTitle.trim().take(48).ifEmpty { "sesión" })
            root.put("updated_at", System.currentTimeMillis())
            file.writeText(root.toString())
        }
    }

    fun forkSession(
        baseTitle: String,
        messages: List<AgentConversationMessage>,
        entries: List<TermEntry>,
        tokIn: Int,
        tokOut: Int,
        costUsd: Double,
        projectId: String = WorkspaceProjectStore.DEFAULT_PROJECT_ID
    ): String {
        val newId = newSessionId()
        val forkTitle = "⑂ ${baseTitle.removePrefix("⑂ ").take(42)} (fork)"
        saveSession(
            id = newId,
            messages = messages,
            entries = entries,
            tokIn = tokIn,
            tokOut = tokOut,
            costUsd = costUsd,
            explicitTitle = forkTitle,
            projectId = projectId
        )
        return newId
    }

    fun deleteSession(id: String) {
        sessionFile(id).delete()
    }

    fun deleteSessionsForProject(projectId: String) {
        if (projectId.isBlank() || projectId == WorkspaceProjectStore.DEFAULT_PROJECT_ID) return
        listSessionsForProject(projectId).forEach { deleteSession(it.id) }
    }

    fun listSessionsForProject(projectId: String): List<SavedSessionInfo> =
        listSessions().filter { it.projectId == projectId }

    fun listSessions(): List<SavedSessionInfo> {
        return sessionsDir.listFiles { f -> f.extension == "json" }
            .orEmpty()
            .mapNotNull { file ->
                runCatching {
                    val root = JSONObject(file.readText())
                    val arr = root.optJSONArray("messages")
                    SavedSessionInfo(
                        id = root.optString("id", file.nameWithoutExtension),
                        title = root.optString("title", file.nameWithoutExtension),
                        updatedAtMs = root.optLong("updated_at", file.lastModified()),
                        messageCount = arr?.length() ?: 0,
                        projectId = root.optString("project_id").ifBlank { WorkspaceProjectStore.DEFAULT_PROJECT_ID }
                    )
                }.getOrNull()
            }
            .sortedByDescending { it.updatedAtMs }
    }

    fun exportMarkdown(id: String): String {
        val loaded = loadSession(id) ?: return "# Sesión vacía\n"
        return buildString {
            appendLine("# ${loaded.title}")
            appendLine()
            appendLine("- Tokens: ↑${loaded.tokIn} / ↓${loaded.tokOut}")
            appendLine("- Coste estimado: $${"%.4f".format(loaded.costUsd)}")
            appendLine()
            loaded.entries.forEach { e ->
                when (e) {
                    is TermEntry.UserMsg -> appendLine("## Usuario (${e.time})\n\n${e.text}\n")
                    is TermEntry.AgentMsg -> appendLine("## Pi\n\n${e.markdown}\n")
                    is TermEntry.ToolBlock -> appendLine("### [${e.name}] ${e.detail} (${e.badgeText})\n```\n${e.rawOutput.take(2000)}\n```\n")
                    is TermEntry.CompactNote -> appendLine("> ${e.summary}\n")
                    is TermEntry.TodoCard -> {
                        appendLine("### Plan de tareas")
                        e.items.forEach { t -> appendLine("- [${t.status}] ${t.content}") }
                        appendLine()
                    }
                    is TermEntry.QuestionPrompt -> {
                        appendLine("### Pregunta de Pi\n${e.question}")
                        if (!e.answer.isNullOrBlank()) appendLine("> Respuesta: ${e.answer}\n")
                    }
                    is TermEntry.ExtensionUiCard -> {
                        appendLine("### [${e.extensionName}] ${e.title}")
                        if (e.body.isNotBlank()) appendLine(e.body)
                        e.rows.forEach { r -> appendLine("- **${r.label}**: ${r.value}") }
                        appendLine()
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun serializeEntry(entry: TermEntry): JSONObject? = when (entry) {
        is TermEntry.UserMsg -> JSONObject()
            .put("t", "user").put("id", entry.id).put("text", entry.text).put("time", entry.time)
        is TermEntry.AgentMsg -> JSONObject()
            .put("t", "agent").put("id", entry.id).put("md", entry.markdown)
            .put("meta", entry.meta ?: "")
        is TermEntry.SysMsg -> JSONObject()
            .put("t", "sys").put("id", entry.id).put("text", entry.text).put("err", entry.isError)
        is TermEntry.CompactNote -> JSONObject()
            .put("t", "compact").put("id", entry.id).put("summary", entry.summary)
        is TermEntry.PermissionPrompt -> JSONObject()
            .put("t", "perm").put("id", entry.id).put("cmd", entry.command)
            .put("dec", entry.decision.name).put("shell", entry.isRealShell)
        is TermEntry.ToolBlock -> {
            val diffs = JSONArray()
            entry.diffLines.take(80).forEach { dl ->
                diffs.put(JSONObject().put("k", dl.kind.name).put("g", dl.gutter).put("x", dl.text))
            }
            JSONObject()
                .put("t", "tool").put("id", entry.id)
                .put("kind", entry.kind.name).put("icon", entry.icon)
                .put("name", entry.name).put("detail", entry.detail)
                .put("badge", entry.badgeText).put("bkind", entry.badgeKind.name)
                .put("dur", entry.duration)
                .put("raw", entry.rawOutput.take(4000))
                .put("diffs", diffs)
        }
        is TermEntry.TodoCard -> {
            val arr = JSONArray()
            entry.items.forEach { t ->
                arr.put(JSONObject().put("id", t.id).put("c", t.content).put("s", t.status))
            }
            JSONObject().put("t", "todo").put("id", entry.id).put("items", arr)
        }
        is TermEntry.QuestionPrompt -> {
            JSONObject().put("t", "question").put("id", entry.id)
                .put("q", entry.question)
                .put("opts", JSONArray(entry.options))
                .put("ans", entry.answer ?: "")
        }
        is TermEntry.ExtensionUiCard -> {
            val rowsArr = JSONArray().apply {
                entry.rows.forEach { r -> put(JSONObject().put("l", r.label).put("v", r.value).put("a", r.accent)) }
            }
            val actsArr = JSONArray().apply {
                entry.actions.forEach { a -> put(JSONObject().put("l", a.label).put("c", a.cmd).put("a", a.accent)) }
            }
            JSONObject().put("t", "ext_ui").put("id", entry.id)
                .put("eid", entry.extensionId).put("ename", entry.extensionName)
                .put("title", entry.title).put("sub", entry.subtitle)
                .put("badge", entry.badge).put("acc", entry.accent)
                .put("body", entry.body).put("rows", rowsArr).put("acts", actsArr)
        }
        else -> null
    }

    private fun deserializeEntry(o: JSONObject): TermEntry? = runCatching {
        when (o.optString("t")) {
            "user" -> TermEntry.UserMsg(o.optString("id"), o.optString("text"), o.optString("time"))
            "agent" -> TermEntry.AgentMsg(o.optString("id"), o.optString("md"), o.optString("meta").takeIf { it.isNotBlank() })
            "sys" -> TermEntry.SysMsg(o.optString("id"), o.optString("text"), o.optBoolean("err"))
            "compact" -> TermEntry.CompactNote(o.optString("id"), o.optString("summary"))
            "perm" -> TermEntry.PermissionPrompt(
                id = o.optString("id"),
                command = o.optString("cmd"),
                decision = runCatching { PermDecision.valueOf(o.optString("dec")) }.getOrDefault(PermDecision.ALLOW),
                isRealShell = o.optBoolean("shell")
            )
            "tool" -> {
                val da = o.optJSONArray("diffs") ?: JSONArray()
                val diffs = (0 until da.length()).map { i ->
                    val d = da.getJSONObject(i)
                    DiffLine(
                        kind = runCatching { DiffLineKind.valueOf(d.optString("k")) }.getOrDefault(DiffLineKind.CTX),
                        gutter = d.optString("g", " "),
                        text = d.optString("x")
                    )
                }
                val raw = o.optString("raw")
                TermEntry.ToolBlock(
                    id = o.optString("id"),
                    kind = runCatching { ToolKind.valueOf(o.optString("kind")) }.getOrDefault(ToolKind.READ),
                    icon = o.optString("icon", "◫"),
                    name = o.optString("name"),
                    detail = o.optString("detail"),
                    badgeText = o.optString("badge"),
                    badgeKind = runCatching { BadgeKind.valueOf(o.optString("bkind")) }.getOrDefault(BadgeKind.OK),
                    duration = o.optString("dur"),
                    diffLines = diffs,
                    rawOutput = raw,
                    copyPayload = raw,
                    isOpen = false
                )
            }
            "todo" -> {
                val arr = o.optJSONArray("items") ?: JSONArray()
                val items = (0 until arr.length()).map { i ->
                    val itObj = arr.getJSONObject(i)
                    TodoItem(itObj.optString("id"), itObj.optString("c"), itObj.optString("s", "pending"))
                }
                TermEntry.TodoCard(o.optString("id"), items)
            }
            "question" -> {
                val optsArr = o.optJSONArray("opts") ?: JSONArray()
                val opts = (0 until optsArr.length()).map { i -> optsArr.optString(i) }.filter { it.isNotBlank() }
                TermEntry.QuestionPrompt(
                    id = o.optString("id"),
                    question = o.optString("q"),
                    options = opts,
                    answer = o.optString("ans").takeIf { it.isNotBlank() }
                )
            }
            "ext_ui" -> {
                val rowsArr = o.optJSONArray("rows") ?: JSONArray()
                val rows = (0 until rowsArr.length()).mapNotNull { i ->
                    rowsArr.optJSONObject(i)?.let { r -> PiExtWidgetRow(r.optString("l"), r.optString("v"), r.optString("a", "pri")) }
                }
                val actsArr = o.optJSONArray("acts") ?: JSONArray()
                val acts = (0 until actsArr.length()).mapNotNull { i ->
                    actsArr.optJSONObject(i)?.let { a -> PiExtWidgetAction(a.optString("l"), a.optString("c"), a.optString("a", "pri")) }
                }
                TermEntry.ExtensionUiCard(
                    id = o.optString("id"),
                    extensionId = o.optString("eid"),
                    extensionName = o.optString("ename"),
                    title = o.optString("title"),
                    subtitle = o.optString("sub"),
                    badge = o.optString("badge"),
                    accent = o.optString("acc", "pri"),
                    body = o.optString("body"),
                    rows = rows,
                    actions = acts
                )
            }
            else -> null
        }
    }.getOrNull()
}
