package com.example.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Almacén de checkpoints para revertir ediciones, creaciones, borrados y movimientos
 * (write_file / edit_file / delete_file / move_file) realizados por el agente Pi.
 * Soporta tanto archivos de texto como binarios (hasta 2 MB) guardando copias reales en disco.
 */
class PiCheckpointStore(context: Context) {

    data class Checkpoint(
        val id: String,
        val relPath: String,
        val existedBefore: Boolean,
        val blobName: String,
        val movedToRelPath: String = "",
        val toolName: String,
        val timestampMs: Long
    )

    private val dir = File(context.filesDir, "checkpoints").apply { mkdirs() }
    private val blobsDir = File(dir, "blobs").apply { mkdirs() }
    private val file = File(dir, "history.json")
    private val maxItems = 40
    private val maxBlobBytes = 2L * 1024L * 1024L

    fun recordBeforeMutation(workspaceDir: String, relPath: String, toolName: String, movedToRelPath: String = ""): Checkpoint? {
        val cleanRel = relPath.trimStart('/')
        if (cleanRel.isBlank() || cleanRel.contains("..")) return null
        return runCatching {
            val base = File(workspaceDir).canonicalFile
            val target = File(base, cleanRel).canonicalFile
            if (!target.path.startsWith(base.path)) return null
            val existed = target.isFile
            val id = "cp_${UUID.randomUUID().toString().take(8)}"
            var blobName = ""
            if (existed && target.length() <= maxBlobBytes) {
                blobName = "$id.bak"
                target.copyTo(File(blobsDir, blobName), overwrite = true)
            }
            val cp = Checkpoint(
                id = id,
                relPath = cleanRel,
                existedBefore = existed,
                blobName = blobName,
                movedToRelPath = movedToRelPath.trimStart('/'),
                toolName = toolName,
                timestampMs = System.currentTimeMillis()
            )
            val all = loadAll() + cp
            val kept = if (all.size > maxItems) {
                val dropped = all.subList(0, all.size - maxItems)
                dropped.forEach { old -> if (old.blobName.isNotEmpty()) File(blobsDir, old.blobName).delete() }
                all.subList(all.size - maxItems, all.size)
            } else all
            saveAll(kept)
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

        if (cp.movedToRelPath.isNotBlank() && !cp.movedToRelPath.contains("..")) {
            val movedTarget = File(base, cp.movedToRelPath).canonicalFile
            if (movedTarget.path.startsWith(base.path) && movedTarget.exists()) {
                target.parentFile?.mkdirs()
                if (!movedTarget.renameTo(target)) {
                    movedTarget.copyTo(target, overwrite = true)
                    movedTarget.delete()
                }
            }
        } else if (cp.existedBefore) {
            val blob = if (cp.blobName.isNotEmpty()) File(blobsDir, cp.blobName) else null
            if (blob != null && blob.exists()) {
                target.parentFile?.mkdirs()
                blob.copyTo(target, overwrite = true)
                blob.delete()
            } else {
                throw IllegalStateException("el respaldo de `${cp.relPath}` excedía 2 MB o ya no existe")
            }
        } else {
            target.delete()
        }
        list.removeAt(idx)
        saveAll(list)
        when {
            cp.movedToRelPath.isNotBlank() -> "movido `${cp.movedToRelPath}` de vuelta a `${cp.relPath}`"
            cp.existedBefore -> "restaurado `${cp.relPath}` al estado previo"
            else -> "eliminado `${cp.relPath}` (no existía antes)"
        }
    }

    fun clearAll() {
        file.delete()
        blobsDir.listFiles()?.forEach { it.delete() }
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
                            blobName = o.optString("blob", ""),
                            movedToRelPath = o.optString("moved_to", ""),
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
                    .put("blob", cp.blobName)
                    .put("moved_to", cp.movedToRelPath)
                    .put("tool", cp.toolName)
                    .put("ts", cp.timestampMs)
            )
        }
        runCatching { file.writeText(arr.toString()) }
    }
}
