package com.example.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Almacén de checkpoints para revertir ediciones de archivos (write_file / edit_file)
 * realizadas por el agente Pi dentro del workspace confinado.
 */
class PiCheckpointStore(context: Context) {

    data class Checkpoint(
        val id: String,
        val relPath: String,
        val existedBefore: Boolean,
        val previousContent: String,
        val toolName: String,
        val timestampMs: Long
    )

    private val file = File(File(context.filesDir, "checkpoints").apply { mkdirs() }, "history.json")
    private val maxItems = 40

    fun recordBeforeMutation(workspaceDir: String, relPath: String, toolName: String): Checkpoint? {
        val cleanRel = relPath.trimStart('/')
        if (cleanRel.isBlank() || cleanRel.contains("..")) return null
        return runCatching {
            val base = File(workspaceDir).canonicalFile
            val target = File(base, cleanRel).canonicalFile
            if (!target.path.startsWith(base.path)) return null
            val existed = target.isFile
            val prev = if (existed && target.length() <= 512 * 1024) target.readText() else ""
            val cp = Checkpoint(
                id = "cp_${UUID.randomUUID().toString().take(8)}",
                relPath = cleanRel,
                existedBefore = existed,
                previousContent = prev,
                toolName = toolName,
                timestampMs = System.currentTimeMillis()
            )
            val next = (loadAll() + cp).takeLast(maxItems)
            saveAll(next)
            cp
        }.getOrNull()
    }

    fun listCheckpoints(): List<Checkpoint> = loadAll().asReversed()

    fun count(): Int = loadAll().size

    fun revertLast(workspaceDir: String): Result<String> {
        val list = loadAll()
        val last = list.lastOrNull() ?: return Result.failure(IllegalStateException("no hay checkpoints para revertir"))
        return revertById(workspaceDir, last.id)
    }

    fun revertById(workspaceDir: String, id: String): Result<String> = runCatching {
        val list = loadAll().toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) throw IllegalArgumentException("checkpoint no encontrado")
        val cp = list[idx]
        val base = File(workspaceDir).canonicalFile
        val target = File(base, cp.relPath).canonicalFile
        if (!target.path.startsWith(base.path)) throw SecurityException("ruta fuera de workspace")
        if (cp.existedBefore) {
            target.parentFile?.mkdirs()
            target.writeText(cp.previousContent)
        } else {
            target.delete()
        }
        list.removeAt(idx)
        saveAll(list)
        if (cp.existedBefore) "restaurado `${cp.relPath}` al estado previo" else "eliminado `${cp.relPath}` (no existía antes)"
    }

    fun clearAll() {
        file.delete()
    }

    private fun loadAll(): List<Checkpoint> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        Checkpoint(
                            id = o.optString("id"),
                            relPath = o.optString("path"),
                            existedBefore = o.optBoolean("existed", false),
                            previousContent = o.optString("prev"),
                            toolName = o.optString("tool", "edit"),
                            timestampMs = o.optLong("ts", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveAll(items: List<Checkpoint>) {
        val arr = JSONArray()
        items.forEach { cp ->
            arr.put(
                JSONObject()
                    .put("id", cp.id)
                    .put("path", cp.relPath)
                    .put("existed", cp.existedBefore)
                    .put("prev", cp.previousContent)
                    .put("tool", cp.toolName)
                    .put("ts", cp.timestampMs)
            )
        }
        runCatching { file.writeText(arr.toString()) }
    }
}
