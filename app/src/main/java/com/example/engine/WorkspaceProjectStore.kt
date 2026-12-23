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
    val fileCount: Int = 0
)

/**
 * Gestiona proyectos aislados del Workspace donde trabaja el agente y la PTY:
 *  - El proyecto "default" apunta a `filesDir/workspace` (100% compatible con archivos previos).
 *  - Los proyectos adicionales viven confinados dentro de `filesDir/workspaces/<slug>`.
 */
class WorkspaceProjectStore(private val context: Context) {

    private val prefs = context.getSharedPreferences("pi_workspace_projects", Context.MODE_PRIVATE)
    private val defaultRoot: File
        get() = File(context.filesDir, "workspace").apply { mkdirs() }
    private val projectsBase: File
        get() = File(context.filesDir, "workspaces").apply { mkdirs() }

    companion object {
        const val DEFAULT_PROJECT_ID = "default"
        private const val KEY_PROJECTS = "projects_json"
        private const val KEY_ACTIVE_ID = "active_project_id"

        fun sanitizeSlug(rawName: String): String {
            val cleaned = rawName.trim().lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9_-]+"), "-")
                .replace(Regex("-{2,}"), "-")
                .trim('-', '_')
                .take(40)
            return cleaned.ifBlank { "proyecto" }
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
                fileCount = countFilesBounded(file)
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
            )
        }
        prefs.edit().putString(KEY_PROJECTS, arr.toString()).apply()
    }

    fun listProjects(): List<WorkspaceProject> {
        val defDir = defaultRoot
        val defName = prefs.getString("default_name", "workspace")?.takeIf { it.isNotBlank() } ?: "workspace"
        val defDesc = prefs.getString("default_desc", "Workspace principal del agente").orEmpty()
        val defaultProj = WorkspaceProject(
            id = DEFAULT_PROJECT_ID,
            name = defName,
            description = defDesc,
            path = defDir.absolutePath,
            isDefault = true,
            updatedAt = defDir.lastModified(),
            fileCount = countFilesBounded(defDir)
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

    fun createProject(name: String, description: String = ""): Result<WorkspaceProject> {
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
            fileCount = 0
        )
        entries.add(0, project)
        persistEntries(entries)
        prefs.edit().putString(KEY_ACTIVE_ID, project.id).apply()
        return Result.success(project)
    }

    fun updateProject(id: String, newName: String, newDescription: String): Result<WorkspaceProject> {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) {
            return Result.failure(IllegalArgumentException("El nombre no puede estar vacío."))
        }
        val cleanDesc = newDescription.trim().take(160)
        if (id == DEFAULT_PROJECT_ID) {
            prefs.edit()
                .putString("default_name", cleanName.take(48))
                .putString("default_desc", cleanDesc)
                .apply()
            return Result.success(listProjects().first { it.id == DEFAULT_PROJECT_ID })
        }

        val entries = loadRawEntries()
        val idx = entries.indexOfFirst { it.id == id }
        if (idx < 0) {
            return Result.failure(NoSuchElementException("Proyecto no encontrado."))
        }
        val updated = entries[idx].copy(
            name = cleanName.take(48),
            description = cleanDesc,
            updatedAt = System.currentTimeMillis()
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
