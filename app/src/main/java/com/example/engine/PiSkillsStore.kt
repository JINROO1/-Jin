package com.example.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Almacén local de Skills / perfiles de agente configurables (filesDir/skills/skills.json).
 * Las skills activas se inyectan dinámicamente en el system prompt del agente Pi.
 */
class PiSkillsStore(context: Context) {
    private val file = File(File(context.filesDir, "skills").apply { mkdirs() }, "skills.json")

    fun loadSkills(): List<PiSkillItem> {
        if (!file.exists()) {
            val defaults = defaultSkills()
            saveSkills(defaults)
            return defaults
        }
        return runCatching {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        PiSkillItem(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            description = o.optString("description"),
                            promptContent = o.optString("prompt"),
                            enabled = o.optBoolean("enabled", false)
                        )
                    )
                }
            }
        }.getOrElse { defaultSkills() }
    }

    fun saveSkills(skills: List<PiSkillItem>) {
        val arr = JSONArray()
        skills.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("description", s.description)
                    .put("prompt", s.promptContent)
                    .put("enabled", s.enabled)
            )
        }
        runCatching { file.writeText(arr.toString()) }
    }

    fun addSkill(name: String, description: String, prompt: String): List<PiSkillItem> {
        val next = loadSkills() + PiSkillItem(
            id = UUID.randomUUID().toString().take(8),
            name = name.trim().ifBlank { "skill" }.take(32),
            description = description.trim().take(120),
            promptContent = prompt.trim().take(4000),
            enabled = true
        )
        saveSkills(next)
        return next
    }

    fun toggleSkill(id: String, enabled: Boolean): List<PiSkillItem> {
        val next = loadSkills().map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveSkills(next)
        return next
    }

    fun deleteSkill(id: String): List<PiSkillItem> {
        val next = loadSkills().filterNot { it.id == id }
        saveSkills(next)
        return next
    }

    private fun defaultSkills(): List<PiSkillItem> = listOf(
        PiSkillItem(
            id = "rust_arm64",
            name = "Rust ARM64 / 16KB",
            description = "Buenas prácticas para crates Android 15 sin dependencias innecesarias",
            promptContent = "Cuando escribas código Rust para Android 15 ARM64, prioriza cero dependencias con proc-macros si no hay toolchain host, alineación ELF de 16KB y seguridad de memoria en FFI.",
            enabled = true
        ),
        PiSkillItem(
            id = "git_review",
            name = "Revisión Git estricta",
            description = "Usa git_status y git_diff antes de proponer o confirmar cambios",
            promptContent = "Antes de confirmar cambios con git_commit, inspecciona git_status y git_diff, explica brevemente cada cambio y evita incluir secretos o binarios temporales.",
            enabled = false
        ),
        PiSkillItem(
            id = "concise_senior",
            name = "Modo directo senior",
            description = "Respuestas cortas centradas en diagnóstico y parches exactos",
            promptContent = "Sé directo y técnico. Prioriza inspeccionar archivos reales con read_file/grep_search y aplicar cambios mínimos con edit_file antes que explicaciones largas.",
            enabled = false
        )
    )
}
