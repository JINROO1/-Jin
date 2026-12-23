package com.example.engine

import android.content.Context
import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

@Immutable
data class WorkspaceProject(
    val id: String,
    val name: String,
    val description: String = "",
    val path: String,
    val isDefault: Boolean = false,
    val updatedAt: Long = 0L,
    val fileCount: Int = 0,
    val chatRules: String = "",
    val maxVisibleMessages: Int = WorkspaceProjectStore.DEFAULT_MAX_VISIBLE_MESSAGES,
    val compactSysMessages: Boolean = false,
    val lastSessionId: String = ""
)

data class FilteredChatEntries(
    val entries: List<TermEntry>,
    val hiddenByLimit: Int,
    val hiddenSysCount: Int
) {
    val totalHidden: Int get() = hiddenByLimit + hiddenSysCount
}

/**
 * Gestiona proyectos aislados del Workspace donde trabaja el agente y la PTY:
 *  - El proyecto "default" apunta a `filesDir/workspace` (100% compatible con archivos previos).
 *  - Los proyectos adicionales viven confinados dentro de `filesDir/workspaces/<slug>`.
 *  - Cada proyecto conserva su propio chat (`lastSessionId`) y sus reglas de vista/agente.
 */
class WorkspaceProjectStore(private val context: Context) {

    private val prefs = context.getSharedPreferences("pi_workspace_projects", Context.MODE_PRIVATE)
    private val defaultRoot: File
        get() = File(context.filesDir, "workspace").apply { mkdirs() }
    private val projectsBase: File
        get() = File(context.filesDir, "workspaces").apply { mkdirs() }

    companion object {
        const val DEFAULT_PROJECT_ID = "default"
        const val DEFAULT_MAX_VISIBLE_MESSAGES = 40
        val VISIBLE_LIMIT_PRESETS = listOf(15, 30, 60, 100, 0)
        private const val KEY_PROJECTS = "projects_json"
        private const val KEY_ACTIVE_ID = "active_project_id"
        private const val KEY_DEF_NAME = "default_name"
        private const val KEY_DEF_DESC = "default_desc"
        private const val KEY_DEF_RULES = "default_chat_rules"
        private const val KEY_DEF_MAX_MSGS = "default_max_visible_messages"
        private const val KEY_DEF_COMPACT_SYS = "default_compact_sys_messages"
        private const val KEY_DEF_LAST_SESSION = "default_last_session_id"

        fun sanitizeSlug(rawName: String): String {
            val cleaned = rawName.trim().lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9_-]+"), "-")
                .replace(Regex("-{2,}"), "-")
                .trim('-', '_')
                .take(40)
            return cleaned.ifBlank { "proyecto" }
        }

        fun normalizeMaxVisible(raw: Int): Int = when {
            raw <= 0 -> 0
            raw < 5 -> 5
            raw > 500 -> 500
            else -> raw
        }

        fun filterVisibleEntries(
            entries: List<TermEntry>,
            maxVisibleMessages: Int,
            compactSysMessages: Boolean,
            showAllOverride: Boolean
        ): FilteredChatEntries {
            if (showAllOverride || entries.isEmpty()) {
                return FilteredChatEntries(entries = entries, hiddenByLimit = 0, hiddenSysCount = 0)
            }
            val banner = entries.firstOrNull() as? TermEntry.Banner
            val rest = if (banner != null) entries.drop(1) else entries

            var hiddenSys = 0
            val sysFiltered = if (compactSysMessages) {
                rest.filter { entry ->
                    val drop = entry is TermEntry.SysMsg && !entry.isError
                    if (drop) hiddenSys++
                    !drop
                }
            } else {
                rest
            }

            val limit = normalizeMaxVisible(maxVisibleMessages)
            val hiddenLimit = if (limit in 1 until sysFiltered.size) sysFiltered.size - limit else 0
            val tail = if (hiddenLimit > 0) sysFiltered.takeLast(limit) else sysFiltered
            val visible = if (banner != null) listOf(banner) + tail else tail
            return FilteredChatEntries(
                entries = visible,
                hiddenByLimit = hiddenLimit,
                hiddenSysCount = hiddenSys
            )
        }
    }

    private fun countFilesBounded(dir: File, limit: Int = 500): Int {
        if (!dir.exists() || !dir.isDirectory) return 0
        var count = 0
        val stack = ArrayDeque<File>()
        stack.addLast(dir)
        while (stack.isNotEmpty() && count < limit) {
            val cur = stack.removeLast()
            val children = cur.listFiles() ?: continue
            for (child in children) {
                if (child.name == ".git" || child.name == "node_modules") continue
                if (child.isDirectory) {
                    stack.addLast(child)
                } else {
                    count++
                    if (count >= limit) break
                }
            }
        }
        return count
    }

    private fun loadRawEntries(): MutableList<WorkspaceProject> {
        val raw = prefs.getString(KEY_PROJECTS, "[]").orEmpty()
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val list = mutableListOf<WorkspaceProject>()
        val baseCanonical = projectsBase.canonicalPath
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isBlank() || id == DEFAULT_PROJECT_ID) continue
            val name = obj.optString("name").trim().ifBlank { id }
            val desc = obj.optString("description").trim()
            val pathStr = obj.optString("path").trim()
            val file = File(pathStr)
            val canonical = runCatching { file.canonicalPath }.getOrNull() ?: continue
            if (!canonical.startsWith("$baseCanonical${File.separator}")) continue
            list += WorkspaceProject(
                id = id,
                name = name,
                description = desc,
                path = file.absolutePath,
                isDefault = false,
                updatedAt = obj.optLong("updated_at", 0L),
                fileCount = countFilesBounded(file),
                chatRules = obj.optString("chat_rules", "").trim().take(2000),
                maxVisibleMessages = normalizeMaxVisible(
                    if (obj.has("max_visible_messages")) obj.optInt("max_visible_messages", DEFAULT_MAX_VISIBLE_MESSAGES)
                    else DEFAULT_MAX_VISIBLE_MESSAGES
                ),
                compactSysMessages = obj.optBoolean("compact_sys_messages", false),
                lastSessionId = obj.optString("last_session_id", "").trim()
            )
        }
        return list
    }

    private fun persistEntries(entries: List<WorkspaceProject>) {
        val arr = JSONArray()
        entries.filterNot { it.isDefault || it.id == DEFAULT_PROJECT_ID }.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("description", p.description)
                    .put("path", p.path)
                    .put("updated_at", p.updatedAt)
                    .put("chat_rules", p.chatRules)
                    .put("max_visible_messages", p.maxVisibleMessages)
                    .put("compact_sys_messages", p.compactSysMessages)
                    .put("last_session_id", p.lastSessionId)
            )
        }
        prefs.edit().putString(KEY_PROJECTS, arr.toString()).apply()
    }

    fun listProjects(): List<WorkspaceProject> {
        val defDir = defaultRoot
        val defName = prefs.getString(KEY_DEF_NAME, "workspace")?.takeIf { it.isNotBlank() } ?: "workspace"
        val defDesc = prefs.getString(KEY_DEF_DESC, "Workspace principal del agente").orEmpty()
        val defRules = prefs.getString(KEY_DEF_RULES, "").orEmpty().trim().take(2000)
        val defMaxMsgs = normalizeMaxVisible(prefs.getInt(KEY_DEF_MAX_MSGS, DEFAULT_MAX_VISIBLE_MESSAGES))
        val defCompactSys = prefs.getBoolean(KEY_DEF_COMPACT_SYS, false)
        val defLastSession = prefs.getString(KEY_DEF_LAST_SESSION, "").orEmpty().trim()
        val defaultProj = WorkspaceProject(
            id = DEFAULT_PROJECT_ID,
            name = defName,
            description = defDesc,
            path = defDir.absolutePath,
            isDefault = true,
            updatedAt = defDir.lastModified(),
            fileCount = countFilesBounded(defDir),
            chatRules = defRules,
            maxVisibleMessages = defMaxMsgs,
            compactSysMessages = defCompactSys,
            lastSessionId = defLastSession
        )
        return listOf(defaultProj) + loadRawEntries().sortedByDescending { it.updatedAt }
    }

    fun getActiveProjectId(): String {
        val saved = prefs.getString(KEY_ACTIVE_ID, DEFAULT_PROJECT_ID)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_PROJECT_ID
        return if (listProjects().any { it.id == saved }) saved else DEFAULT_PROJECT_ID
    }

    fun getActiveProject(): WorkspaceProject {
        val activeId = getActiveProjectId()
        return listProjects().firstOrNull { it.id == activeId } ?: listProjects().first()
    }

    fun selectProject(id: String): WorkspaceProject {
        val match = listProjects().firstOrNull { it.id == id } ?: listProjects().first()
        File(match.path).mkdirs()
        prefs.edit().putString(KEY_ACTIVE_ID, match.id).apply()
        return match
    }

    fun setProjectLastSessionId(projectId: String, sessionId: String) {
        val cleanSession = sessionId.trim()
        if (projectId == DEFAULT_PROJECT_ID) {
            prefs.edit().putString(KEY_DEF_LAST_SESSION, cleanSession).apply()
            return
        }
        val entries = loadRawEntries()
        val idx = entries.indexOfFirst { it.id == projectId }
        if (idx < 0) return
        if (entries[idx].lastSessionId == cleanSession) return
        entries[idx] = entries[idx].copy(lastSessionId = cleanSession)
        persistEntries(entries)
    }

    fun createProject(
        name: String,
        description: String = "",
        chatRules: String = "",
        maxVisibleMessages: Int = DEFAULT_MAX_VISIBLE_MESSAGES,
        compactSysMessages: Boolean = false
    ): Result<WorkspaceProject> {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            return Result.failure(IllegalArgumentException("Escribe un nombre para el proyecto."))
        }
        if (cleanName.contains('/') || cleanName.contains('\\') || cleanName.contains("..")) {
            return Result.failure(IllegalArgumentException("El nombre no puede contener /, \\ ni .."))
        }

        val entries = loadRawEntries()
        val baseSlug = sanitizeSlug(cleanName)
        var slug = baseSlug
        var suffix = 2
        val baseDir = projectsBase
        while (File(baseDir, slug).exists() || entries.any { it.id == slug } || slug == DEFAULT_PROJECT_ID) {
            slug = "${baseSlug.take(35)}-$suffix"
            suffix++
        }

        val targetDir = File(baseDir, slug)
        val baseCanonical = baseDir.canonicalPath
        val targetCanonical = runCatching { targetDir.canonicalPath }.getOrElse {
            return Result.failure(it)
        }
        if (!targetCanonical.startsWith("$baseCanonical${File.separator}")) {
            return Result.failure(SecurityException("Ruta de proyecto fuera de workspaces."))
        }

        if (!targetDir.mkdirs() && !targetDir.isDirectory) {
            return Result.failure(IllegalStateException("No se pudo crear la carpeta del proyecto."))
        }

        val now = System.currentTimeMillis()
        val project = WorkspaceProject(
            id = slug,
            name = cleanName.take(48),
            description = description.trim().take(160),
            path = targetDir.absolutePath,
            isDefault = false,
            updatedAt = now,
            fileCount = 0,
            chatRules = chatRules.trim().take(2000),
            maxVisibleMessages = normalizeMaxVisible(maxVisibleMessages),
            compactSysMessages = compactSysMessages,
            lastSessionId = ""
        )
        entries.add(0, project)
        persistEntries(entries)
        prefs.edit().putString(KEY_ACTIVE_ID, project.id).apply()
        return Result.success(project)
    }

    fun updateProject(
        id: String,
        newName: String,
        newDescription: String,
        chatRules: String? = null,
        maxVisibleMessages: Int? = null,
        compactSysMessages: Boolean? = null
    ): Result<WorkspaceProject> {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) {
            return Result.failure(IllegalArgumentException("El nombre no puede estar vacío."))
        }
        val cleanDesc = newDescription.trim().take(160)
        if (id == DEFAULT_PROJECT_ID) {
            val editor = prefs.edit()
                .putString(KEY_DEF_NAME, cleanName.take(48))
                .putString(KEY_DEF_DESC, cleanDesc)
            if (chatRules != null) editor.putString(KEY_DEF_RULES, chatRules.trim().take(2000))
            if (maxVisibleMessages != null) editor.putInt(KEY_DEF_MAX_MSGS, normalizeMaxVisible(maxVisibleMessages))
            if (compactSysMessages != null) editor.putBoolean(KEY_DEF_COMPACT_SYS, compactSysMessages)
            editor.apply()
            return Result.success(listProjects().first { it.id == DEFAULT_PROJECT_ID })
        }

        val entries = loadRawEntries()
        val idx = entries.indexOfFirst { it.id == id }
        if (idx < 0) {
            return Result.failure(NoSuchElementException("Proyecto no encontrado."))
        }
        val current = entries[idx]
        val updated = current.copy(
            name = cleanName.take(48),
            description = cleanDesc,
            updatedAt = System.currentTimeMillis(),
            chatRules = chatRules?.trim()?.take(2000) ?: current.chatRules,
            maxVisibleMessages = maxVisibleMessages?.let { normalizeMaxVisible(it) } ?: current.maxVisibleMessages,
            compactSysMessages = compactSysMessages ?: current.compactSysMessages
        )
        entries[idx] = updated
        persistEntries(entries)
        return Result.success(updated)
    }

    fun deleteProject(id: String): Result<List<WorkspaceProject>> {
        if (id == DEFAULT_PROJECT_ID) {
            return Result.failure(IllegalArgumentException("El proyecto principal no se puede eliminar."))
        }
        val entries = loadRawEntries()
        val target = entries.firstOrNull { it.id == id }
            ?: return Result.failure(NoSuchElementException("Proyecto no encontrado."))

        val baseCanonical = projectsBase.canonicalPath
        val targetDir = File(target.path)
        val targetCanonical = runCatching { targetDir.canonicalPath }.getOrNull()
        if (targetCanonical != null && targetCanonical.startsWith("$baseCanonical${File.separator}")) {
            runCatching { targetDir.deleteRecursively() }
        }

        val remaining = entries.filterNot { it.id == id }
        persistEntries(remaining)
        if (getActiveProjectId() == id) {
            prefs.edit().putString(KEY_ACTIVE_ID, DEFAULT_PROJECT_ID).apply()
        }
        return Result.success(listProjects())
    }
}
