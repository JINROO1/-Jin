package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.engine.AgentConversationMessage
import com.example.engine.AgentToolExchange
import com.example.engine.BadgeKind
import com.example.engine.DiffLine
import com.example.engine.DiffLineKind
import com.example.engine.PiBackgroundService
import com.example.engine.PiCheckpointStore
import com.example.engine.PiExtensionStore
import com.example.engine.PiKeyStore
import com.example.engine.PiProvider
import com.example.engine.PiProviderConfig
import com.example.engine.PiSessionStore
import com.example.engine.PiSkillsStore
import com.example.engine.TermEntry
import com.example.engine.ToolKind
import com.example.ui.PiViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PiRobolectricTest {

    private fun appContext(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun sessionStore_persistsToolExchanges_toolBlocks_rename_fork_export_delete() {
        val store = PiSessionStore(appContext())
        val sid = store.newSessionId()
        val msgs = listOf(
            AgentConversationMessage("user", "Revisa main.rs"),
            AgentConversationMessage(
                role = "assistant",
                content = "Actualizado correctamente.",
                thinkingText = "Verifiqué el confinamiento antes de editar.",
                toolExchanges = listOf(
                    AgentToolExchange("edit_file", "{\"path\":\"main.rs\"}", "ok", callId = "call_abc123")
                )
            )
        )
        val entries = listOf(
            TermEntry.UserMsg("u1", "Revisa main.rs", "12:00"),
            TermEntry.ToolBlock(
                id = "t1",
                kind = ToolKind.EDIT,
                icon = "✎",
                name = "edit_file",
                detail = "main.rs",
                badgeText = "+1 −1",
                badgeKind = BadgeKind.DIFF,
                duration = "0.12s",
                diffLines = listOf(
                    DiffLine(DiffLineKind.DEL, "−", "old()"),
                    DiffLine(DiffLineKind.ADD, "+", "new()")
                ),
                rawOutput = "-old()\n+new()"
            ),
            TermEntry.AgentMsg("a1", "Actualizado correctamente.", "claude-sonnet-4-5")
        )

        store.saveSession(sid, msgs, entries, tokIn = 500, tokOut = 120, costUsd = 0.0033)
        val loaded = store.loadSession(sid)
        assertNotNull(loaded)
        assertEquals(2, loaded!!.messages.size)
        assertEquals("Verifiqué el confinamiento antes de editar.", loaded.messages[1].thinkingText)
        assertEquals(1, loaded.messages[1].toolExchanges.size)
        assertEquals("edit_file", loaded.messages[1].toolExchanges[0].name)
        assertEquals("call_abc123", loaded.messages[1].toolExchanges[0].callId)
        assertEquals(3, loaded.entries.size)
        assertTrue(loaded.entries[1] is TermEntry.ToolBlock)

        store.renameSession(sid, "Refactor core")
        assertEquals("Refactor core", store.loadSession(sid)?.title)

        val forkedId = store.forkSession("Refactor core", msgs.take(1), entries.take(1), 100, 0, 0.001)
        assertEquals(1, store.loadSession(forkedId)?.messages?.size)
        assertTrue(store.loadSession(forkedId)?.title?.contains("fork") == true)

        val md = store.exportMarkdown(sid)
        assertTrue(md.contains("# Refactor core"))
        assertTrue(md.contains("edit_file"))

        store.deleteSession(sid)
        store.deleteSession(forkedId)
        assertEquals(null, store.loadSession(sid))
    }

    @Test
    fun checkpointStore_revertsModifiedAndNewlyCreatedFiles() {
        val ctx = appContext()
        val ws = File(ctx.cacheDir, "ws_cp_test").apply {
            deleteRecursively()
            mkdirs()
        }
        val store = PiCheckpointStore(ctx)
        store.clearAll()

        val existing = File(ws, "hello.txt").apply { writeText("v1") }
        store.recordBeforeMutation(ws.absolutePath, "hello.txt", "edit_file")
        existing.writeText("v2")

        val brandNew = File(ws, "created.txt")
        store.recordBeforeMutation(ws.absolutePath, "created.txt", "write_file")
        brandNew.writeText("new-content")
        assertEquals(2, store.count())

        // Revertir primero el archivo nuevo -> debe eliminarse
        val r1 = store.revertLast(ws.absolutePath)
        assertTrue(r1.isSuccess)
        assertFalse(brandNew.exists())

        // Revertir luego el archivo modificado -> debe volver a v1
        val r2 = store.revertLast(ws.absolutePath)
        assertTrue(r2.isSuccess)
        assertEquals("v1", existing.readText())
        assertEquals(0, store.count())

        // Bloquear path traversal
        assertEquals(null, store.recordBeforeMutation(ws.absolutePath, "../escape.txt", "write_file"))
    }

    @Test
    fun checkpointStore_revertsBinary_delete_and_move() {
        val ctx = appContext()
        val ws = File(ctx.cacheDir, "ws_cp_bin_test").apply {
            deleteRecursively()
            mkdirs()
        }
        val store = PiCheckpointStore(ctx)
        store.clearAll()

        // Binary delete revert
        val originalBytes = byteArrayOf(0x00, 0x01, 0x7F, 0xFF.toByte(), 0x42, 0x0A, 0x00)
        val binFile = File(ws, "data.bin").apply { writeBytes(originalBytes) }
        assertNotNull(store.recordBeforeMutation(ws.absolutePath, "data.bin", "delete_file"))
        assertTrue(binFile.delete())
        assertFalse(binFile.exists())

        // Move revert
        val src = File(ws, "old.txt").apply { writeText("moved-payload") }
        val dst = File(ws, "sub/new.txt")
        assertNotNull(store.recordBeforeMutation(ws.absolutePath, "old.txt", "move_file", movedToRelPath = "sub/new.txt"))
        dst.parentFile?.mkdirs()
        assertTrue(src.renameTo(dst))
        assertFalse(src.exists())
        assertTrue(dst.exists())

        // Revertir move_file -> regresa a old.txt y borra sub/new.txt
        val rMove = store.revertLast(ws.absolutePath)
        assertTrue(rMove.isSuccess)
        assertTrue(src.exists())
        assertFalse(dst.exists())
        assertEquals("moved-payload", src.readText())

        // Revertir delete_file binario -> restaura bytes exactos
        val rDel = store.revertLast(ws.absolutePath)
        assertTrue(rDel.isSuccess)
        assertTrue(binFile.exists())
        assertArrayEquals(originalBytes, binFile.readBytes())
        assertEquals(0, store.count())
    }

    @Test
    fun skillsStore_loadsDefaults_adds_toggles_andDeletes() {
        val store = PiSkillsStore(appContext())
        val initial = store.loadSkills()
        assertTrue(initial.isNotEmpty())

        val afterAdd = store.addSkill("Kotlin Pro", "Reglas Kotlin", "Usa corrutinas y Flow.")
        val added = afterAdd.first { it.name == "Kotlin Pro" }
        assertTrue(added.enabled)

        val toggled = store.toggleSkill(added.id, false)
        assertFalse(toggled.first { it.id == added.id }.enabled)

        val deleted = store.deleteSkill(added.id)
        assertFalse(deleted.any { it.id == added.id })
    }

    @Test
    fun extensionStore_quickCrud_parseJson_and_scanWorkspace() {
        val ctx = appContext()
        val store = PiExtensionStore(ctx)
        val afterAdd = store.addQuickExtension(
            name = "reviewer",
            description = "Revisa cambios",
            slashCmd = "review",
            actionType = "prompt",
            payload = "Revisa el diff",
            systemPrompt = "Sé conciso"
        )
        val added = afterAdd.first { it.name == "reviewer" }
        assertTrue(added.enabled)
        assertEquals("/review", added.commands.first().cmd)

        val toggled = store.toggleExtension(added.id, false)
        assertFalse(toggled.first { it.id == added.id }.enabled)

        val sample = store.parseExtensionJson(JSONObject(PiExtensionStore.SAMPLE_MANIFEST_JSON))
        assertNotNull(sample)
        assertEquals("android-check", sample!!.name)
        assertEquals("/audit", sample.commands.first().cmd)
        assertEquals(1, sample.tools.size)

        val ws = File(ctx.cacheDir, "ws_ext_test").apply {
            deleteRecursively()
            mkdirs()
        }
        val extDir = File(ws, ".pi/extensions").apply { mkdirs() }
        File(extDir, "hello.json").writeText(
            JSONObject()
                .put("name", "ws-hello")
                .put("description", "ext workspace")
                .toString()
        )
        File(extDir, "ping.sh").writeText("#!/bin/sh\necho pong\n")

        val (scanned, discovered) = store.scanWorkspaceExtensions(ws.absolutePath)
        assertEquals(2, discovered)
        assertTrue(scanned.any { it.name == "ws-hello" && it.source == "workspace" })
        assertTrue(scanned.any { it.name == "ping.sh" && it.commands.any { c -> c.cmd == "/ping" } })

        val afterDelete = store.deleteExtension(added.id)
        assertFalse(afterDelete.any { it.id == added.id })
        ws.deleteRecursively()
    }

    @Test
    fun keyStore_persistsThinkingLevel() {
        val ks = PiKeyStore(appContext())
        val cfg = PiProviderConfig(
            provider = PiProvider.ANTHROPIC,
            model = "claude-sonnet-4-5",
            baseUrl = PiProvider.ANTHROPIC.defaultBaseUrl,
            thinkingLevel = "high"
        )
        ks.saveProviderConfig(cfg)
        assertEquals("high", ks.loadProviderConfig().thinkingLevel)
    }

    @Test
    fun backgroundService_handlesImmediateStopWithoutCrashing() {
        val ctx = appContext()
        PiBackgroundService.updateStatus(ctx, "Agente Pi")
        PiBackgroundService.stop(ctx)

        val controller = Robolectric.buildService(
            PiBackgroundService::class.java,
            Intent(ctx, PiBackgroundService::class.java).apply {
                action = PiBackgroundService.ACTION_START_OR_UPDATE
                putExtra(PiBackgroundService.EXTRA_STATUS, "Agente Pi")
            }
        )
        controller.create().startCommand(0, 1).destroy()
    }

    @Test
    fun viewModel_submitWithoutApiKey_showsErrorWithoutCrashing() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = PiViewModel(app)
        vm.submit("hola pi")
        var waits = 0
        while (vm.state.value.busy && waits < 80) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            delay(25)
            waits++
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(vm.state.value.busy)
        assertTrue(vm.state.value.entries.any { it is TermEntry.UserMsg && it.text == "hola pi" })
        assertTrue(vm.state.value.entries.any { it is TermEntry.SysMsg && it.isError })
    }
}
