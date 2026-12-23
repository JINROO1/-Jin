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
import com.example.engine.PiBansosExtension
import com.example.engine.PiCheckpointStore
import com.example.engine.PiExtWidgetAction
import com.example.engine.PiExtWidgetRow
import com.example.engine.PiExtensionStore
import com.example.engine.PiKeyStore
import com.example.engine.PiProvider
import com.example.engine.PiProviderConfig
import com.example.engine.PiSessionStore
import com.example.engine.PiSkillsStore
import com.example.engine.TermEntry
import com.example.engine.TodoItem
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

    @Test
    fun viewModel_cycleThinking_cyclesAndPersists() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = PiViewModel(app)
        val initial = vm.state.value.providerConfig.thinkingLevel
        val order = listOf("off", "low", "medium", "high")
        val expectedNext = order[(order.indexOf(initial).coerceAtLeast(0) + 1) % order.size]

        vm.cycleThinking()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(expectedNext, vm.state.value.providerConfig.thinkingLevel)
        assertEquals(expectedNext, PiKeyStore(app).loadProviderConfig().thinkingLevel)
    }

    @Test
    fun sessionStore_roundTripsTodoCardAndQuestionPrompt() {
        val store = PiSessionStore(appContext())
        val sid = store.newSessionId()
        val entries = listOf(
            TermEntry.TodoCard(
                id = "todo_1",
                items = listOf(
                    TodoItem("t1", "Analizar módulo", "completed"),
                    TodoItem("t2", "Ejecutar pruebas", "in_progress")
                )
            ),
            TermEntry.QuestionPrompt(
                id = "q_1",
                question = "¿Usar Rust JNI?",
                options = listOf("Sí", "No"),
                answer = "Sí"
            )
        )
        store.saveSession(sid, emptyList(), entries, tokIn = 0, tokOut = 0, costUsd = 0.0)
        val loaded = store.loadSession(sid)
        assertNotNull(loaded)
        assertEquals(2, loaded!!.entries.size)
        val todo = loaded.entries[0] as TermEntry.TodoCard
        assertEquals(2, todo.items.size)
        assertEquals("completed", todo.items[0].status)
        assertEquals("Ejecutar pruebas", todo.items[1].content)

        val prompt = loaded.entries[1] as TermEntry.QuestionPrompt
        assertEquals("¿Usar Rust JNI?", prompt.question)
        assertEquals(listOf("Sí", "No"), prompt.options)
        assertEquals("Sí", prompt.answer)

        val md = store.exportMarkdown(sid)
        assertTrue(md.contains("Analizar módulo"))
        assertTrue(md.contains("¿Usar Rust JNI?"))
        assertTrue(md.contains("Sí"))
        store.deleteSession(sid)
    }

    @Test
    fun viewModel_webSlashCommandWithoutArgs_showsUsageWithoutCrashing() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = PiViewModel(app)
        vm.submit("/web")
        var waits = 0
        while (vm.state.value.busy && waits < 80) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            delay(25)
            waits++
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(vm.state.value.busy)
        assertTrue(vm.state.value.entries.any { it is TermEntry.SysMsg && it.isError && it.text.contains("/web") })
    }

    @Test
    fun extensionStore_persistsDeclarativeUi_and_parsesRuntimeUiOps() {
        val store = PiExtensionStore(appContext())
        val bansos = PiBansosExtension.buildExtensionItem()
        store.addOrReplaceExtension(bansos)

        val reloaded = store.loadExtensions().first { it.id == PiBansosExtension.EXTENSION_ID }
        assertEquals(1, reloaded.ui.statusPills.size)
        assertEquals(1, reloaded.ui.widgets.size)
        assertEquals("pi-bansos router", reloaded.ui.widgets.first().title)

        val runtimeJson = """
            {
              "text": "ok",
              "ui": {
                "theme": "ámbar",
                "notify": { "message": "Widget actualizado", "icon": "⚡" },
                "status_pills": [{ "id": "p1", "label": "bansos:ON", "accent": "green", "cmd": "/bansos status" }],
                "card": {
                  "title": "Estado Bansos",
                  "badge": "ON",
                  "accent": "green",
                  "rows": [{ "label": "puerto", "value": "17070", "accent": "pri" }],
                  "actions": [{ "label": "ping", "cmd": "/bansos ping", "accent": "amber" }]
                }
              }
            }
        """.trimIndent()
        val ops = store.parseUiOpsFromOutput(PiBansosExtension.EXTENSION_ID, "pi-bansos", runtimeJson)
        assertNotNull(ops)
        assertEquals("ok", ops!!.textOutput)
        assertEquals("ámbar", ops.theme)
        assertEquals("Widget actualizado", ops.notify?.message)
        assertEquals(1, ops.statusPills?.size)
        assertEquals("bansos:ON", ops.statusPills?.first()?.label)
        assertEquals("Estado Bansos", ops.card?.title)
        assertEquals(1, ops.card?.actions?.size)

        store.deleteExtension(PiBansosExtension.EXTENSION_ID)
    }

    @Test
    fun sessionStore_roundTripsExtensionUiCard_and_viewModelTogglesExtensionUi() {
        val store = PiSessionStore(appContext())
        val sid = store.newSessionId()
        val card = TermEntry.ExtensionUiCard(
            id = "ext_c1",
            extensionId = PiBansosExtension.EXTENSION_ID,
            extensionName = "pi-bansos",
            title = "Estado router",
            subtitle = "127.0.0.1:17070",
            badge = "OK",
            accent = "green",
            body = "Conectado",
            rows = listOf(PiExtWidgetRow("modelo", "auto", "cyan")),
            actions = listOf(PiExtWidgetAction("ping", "/bansos ping", "amber"))
        )
        store.saveSession(sid, emptyList(), listOf(card), 0, 0, 0.0)
        val loaded = store.loadSession(sid)
        assertNotNull(loaded)
        val restored = loaded!!.entries.first() as TermEntry.ExtensionUiCard
        assertEquals("Estado router", restored.title)
        assertEquals("modelo", restored.rows.first().label)
        assertEquals("/bansos ping", restored.actions.first().cmd)
        assertTrue(store.exportMarkdown(sid).contains("[pi-bansos] Estado router"))
        store.deleteSession(sid)

        val app = ApplicationProvider.getApplicationContext<Application>()
        val extStore = PiExtensionStore(app)
        extStore.addOrReplaceExtension(PiBansosExtension.buildExtensionItem())
        val vm = PiViewModel(app)
        assertTrue(vm.state.value.extStatusPills.any { it.extensionId == PiBansosExtension.EXTENSION_ID })
        assertTrue(vm.state.value.extWidgets.any { it.extensionId == PiBansosExtension.EXTENSION_ID })

        vm.dismissExtensionWidget(PiBansosExtension.EXTENSION_ID, "bansos_panel")
        assertFalse(vm.state.value.extWidgets.any { it.id == "bansos_panel" })

        vm.toggleExtension(PiBansosExtension.EXTENSION_ID, false)
        assertTrue(vm.state.value.extStatusPills.none { it.extensionId == PiBansosExtension.EXTENSION_ID })
        extStore.deleteExtension(PiBansosExtension.EXTENSION_ID)
    }

    @Test
    fun viewModel_bansosInstallRequiresLinuxRootfs_andDoesNotRegisterWithoutIt() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val extStore = PiExtensionStore(app)
        extStore.deleteExtension(PiBansosExtension.EXTENSION_ID)

        // Asegura que no existe rootfs para la distro actual
        com.example.engine.LinuxDistro.entries.forEach { d ->
            File(app.filesDir, "rootfs/${d.key}").deleteRecursively()
        }

        val vm = PiViewModel(app)
        assertFalse(vm.state.value.envDiagnostics?.rootfsInstalled == true)

        vm.installPiBansosExtension()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertFalse(vm.state.value.extensions.any { it.id == PiBansosExtension.EXTENSION_ID })
        assertFalse(vm.state.value.bansosInstallBusy)
        assertEquals(com.example.engine.PiTab.ENTORNO, vm.state.value.activeTab)
        assertTrue(vm.state.value.entries.any { it is TermEntry.SysMsg && it.isError && it.text.contains("distribución Linux") })

        // Tampoco permite activar una entrada previa si no hay rootfs
        extStore.addOrReplaceExtension(PiBansosExtension.buildExtensionItem().copy(enabled = false))
        val vm2 = PiViewModel(app)
        vm2.toggleExtension(PiBansosExtension.EXTENSION_ID, true)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(vm2.state.value.extensions.first { it.id == PiBansosExtension.EXTENSION_ID }.enabled)
        extStore.deleteExtension(PiBansosExtension.EXTENSION_ID)
    }

    @Test
    fun viewModel_bootstrapRootfsPackages_handlesNonInstalledRootfsGracefully() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        com.example.engine.LinuxDistro.entries.forEach { d ->
            File(app.filesDir, "rootfs/${d.key}").deleteRecursively()
        }
        val vm = PiViewModel(app)
        assertFalse(vm.state.value.envDiagnostics?.rootfsInstalled == true)

        vm.bootstrapRootfsPackages()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(vm.state.value.rootfsBusy)
    }

    @Test
    fun extensionStore_parsesProviderOverrideModels_and_bansosDoesNotFallbackToZen() {
        val store = PiExtensionStore(appContext())
        val runtimeJson = """
            {
              "text": "ok",
              "ui": {
                "set_provider": {
                  "provider": "custom",
                  "model": "ext-model-a",
                  "base_url": "http://127.0.0.1:17070/v1/chat/completions",
                  "models": ["ext-model-a", "ext-model-b"]
                }
              }
            }
        """.trimIndent()
        val ops = store.parseUiOpsFromOutput(PiBansosExtension.EXTENSION_ID, "pi-bansos", runtimeJson)
        assertNotNull(ops)
        assertNotNull(ops!!.providerOverride)
        assertEquals("custom", ops.providerOverride!!.providerKey)
        assertEquals("ext-model-a", ops.providerOverride!!.model)
        assertEquals(listOf("ext-model-a", "ext-model-b"), ops.providerOverride!!.models)

        // When a previous saved provider key was "bansos", loading falls back safely to ANTHROPIC
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pi_provider_secrets", Context.MODE_PRIVATE)
            .edit().putString("active_provider", "bansos").commit()
        val loaded = PiKeyStore(app).loadProviderConfig()
        assertEquals(PiProvider.ANTHROPIC, loaded.provider)
    }

    @Test
    fun viewModel_modelPicker_and_bansosAgentTurnSkipsAnthropicKeyError() {
        val raw = """
            {"data":[{"id":"big-pickle"},{"id":"opencode/minimax-m2.5-free"},{"id":"big-pickle"},{"id":" "}]}
        """.trimIndent()
        assertEquals(listOf("big-pickle", "opencode/minimax-m2.5-free"), PiBansosExtension.parseOpenAiModels(raw))

        runBlocking {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val extStore = PiExtensionStore(app)
            extStore.addOrReplaceExtension(PiBansosExtension.buildExtensionItem())
            app.getSharedPreferences("pi_provider_secrets", Context.MODE_PRIVATE)
                .edit().clear().commit()

            val vm = PiViewModel(app)
            vm.setModelPickerOpen(true)
            assertTrue(vm.state.value.modelPickerOpen)
            vm.setModelPickerOpen(false)
            assertFalse(vm.state.value.modelPickerOpen)

            // Enviar prompt con pi-bansos activo y sin API key de Anthropic no debe mostrar error de Anthropic
            vm.submit("hola")
            var waits = 0
            while (vm.state.value.busy && waits < 80) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                delay(25)
                waits++
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertFalse(vm.state.value.busy)
            assertTrue(
                vm.state.value.entries.none {
                    it is TermEntry.SysMsg && it.text.contains("Falta la API key de Anthropic")
                }
            )
            assertTrue(
                vm.state.value.entries.any {
                    it is TermEntry.ExtensionUiCard && it.extensionId == PiBansosExtension.EXTENSION_ID
                }
            )

            extStore.deleteExtension(PiBansosExtension.EXTENSION_ID)
        }
    }

    @Test
    fun workspaceProjectStore_crudAndViewModelIntegration() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = com.example.engine.WorkspaceProjectStore(app)

        // Bloquear traversal en nombres de proyecto
        assertTrue(store.createProject("../escape").isFailure)
        assertTrue(store.createProject("a/b").isFailure)

        // Crear, editar y seleccionar proyecto
        val created = store.createProject("Mi App", "API Kotlin").getOrThrow()
        assertTrue(File(created.path).isDirectory)
        assertEquals(created.id, store.getActiveProjectId())

        val updated = store.updateProject(created.id, "Mi App v2", "Actualizado").getOrThrow()
        assertEquals("Mi App v2", updated.name)
        assertEquals("Actualizado", updated.description)

        val vm = PiViewModel(app)
        assertEquals(created.id, vm.state.value.activeProjectId)
        assertEquals(created.path, vm.state.value.envDiagnostics?.workspaceDir)

        vm.setProjectsDialogOpen(true)
        assertTrue(vm.state.value.projectsDialogOpen)
        vm.setProjectsDialogOpen(false)
        assertFalse(vm.state.value.projectsDialogOpen)

        // No permite borrar el proyecto principal
        assertTrue(store.deleteProject(com.example.engine.WorkspaceProjectStore.DEFAULT_PROJECT_ID).isFailure)

        // Eliminar proyecto activo debe volver a default y borrar su carpeta
        vm.deleteWorkspaceProject(created.id)
        assertFalse(File(created.path).exists())
        assertEquals(com.example.engine.WorkspaceProjectStore.DEFAULT_PROJECT_ID, vm.state.value.activeProjectId)
    }

    @Test
    fun workspaceProject_isolatedChatsAndRules() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val projectStore = com.example.engine.WorkspaceProjectStore(app)
        val sessionStore = com.example.engine.PiSessionStore(app)

        val projA = projectStore.createProject(
            name = "Alpha",
            description = "Backend",
            chatRules = "Responde en español conciso",
            maxVisibleMessages = 15,
            compactSysMessages = true
        ).getOrThrow()
        assertEquals("Responde en español conciso", projA.chatRules)
        assertEquals(15, projA.maxVisibleMessages)
        assertTrue(projA.compactSysMessages)

        val projB = projectStore.createProject(
            name = "Beta",
            description = "UI",
            chatRules = "Usa Jetpack Compose",
            maxVisibleMessages = 60,
            compactSysMessages = false
        ).getOrThrow()

        // Guardar sesiones aisladas para cada proyecto
        val sA = sessionStore.newSessionId()
        sessionStore.saveSession(
            id = sA,
            messages = listOf(com.example.engine.AgentConversationMessage("user", "pregunta en alpha")),
            entries = listOf(TermEntry.UserMsg("u1", "pregunta en alpha", "10:00")),
            tokIn = 10, tokOut = 20, costUsd = 0.0,
            projectId = projA.id
        )
        projectStore.setProjectLastSessionId(projA.id, sA)

        val sB = sessionStore.newSessionId()
        sessionStore.saveSession(
            id = sB,
            messages = listOf(com.example.engine.AgentConversationMessage("user", "pregunta en beta")),
            entries = listOf(TermEntry.UserMsg("u2", "pregunta en beta", "10:01")),
            tokIn = 5, tokOut = 10, costUsd = 0.0,
            projectId = projB.id
        )
        projectStore.setProjectLastSessionId(projB.id, sB)

        assertEquals(listOf(sA), sessionStore.listSessionsForProject(projA.id).map { it.id })
        assertEquals(listOf(sB), sessionStore.listSessionsForProject(projB.id).map { it.id })

        // Cambiar entre proyectos debe cambiar el chat visible automáticamente
        val vm = PiViewModel(app)
        assertEquals(projB.id, vm.state.value.activeProjectId)
        assertEquals(sB, vm.state.value.activeSessionId)
        assertTrue(vm.state.value.entries.any { it is TermEntry.UserMsg && it.text == "pregunta en beta" })

        vm.selectWorkspaceProject(projA.id)
        assertEquals(projA.id, vm.state.value.activeProjectId)
        assertEquals(sA, vm.state.value.activeSessionId)
        assertTrue(vm.state.value.entries.any { it is TermEntry.UserMsg && it.text == "pregunta en alpha" })
        assertTrue(vm.state.value.entries.none { it is TermEntry.UserMsg && it.text == "pregunta en beta" })

        // Borrar Alpha también elimina sus sesiones asociadas
        vm.deleteWorkspaceProject(projA.id)
        assertTrue(sessionStore.listSessionsForProject(projA.id).isEmpty())
        sessionStore.deleteSession(sB)
        projectStore.deleteProject(projB.id)
    }

    @Test
    fun declarativeUiExtensions_modesSubagentsPanelsAndReload() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = com.example.engine.PiExtensionStore(app)
        val tmpWorkspace = java.io.File(app.filesDir, "test_ws_ext_ui").apply {
            deleteRecursively()
            mkdirs()
        }

        // Validación estricta de manifiestos
        assertTrue(store.validateManifestJson("{invalid").isFailure)
        assertTrue(store.validateManifestJson("""{"description":"sin nombre"}""").isFailure)

        val saved = store.saveWorkspaceExtensionManifest(
            workspaceDir = tmpWorkspace.absolutePath,
            slug = "equipo-custom",
            rawJson = com.example.engine.PiExtensionStore.AGENT_TEAM_TEMPLATE_JSON
        ).getOrThrow()
        assertTrue(saved.first.exists())
        assertEquals(1, saved.second.ui.modes.size)
        assertEquals(3, saved.second.ui.modes.first().subagents.size)
        assertEquals(1, saved.second.ui.toolbarButtons.size)
        assertEquals(1, saved.second.ui.panels.size)

        // parseUiOpsFromOutput soporta set_mode, open_panel y reload_extensions
        val uiOps = store.parseUiOpsFromOutput(
            "ext_equipo_agentes",
            "equipo-dev",
            """{"text":"ok","ui":{"set_mode":"equipo","open_panel":"lanzar_equipo","reload_extensions":true}}"""
        )
        assertNotNull(uiOps)
        assertEquals("equipo", uiOps?.setMode)
        assertEquals("lanzar_equipo", uiOps?.openPanel)
        assertTrue(uiOps?.reloadExtensions == true)

        val vm = PiViewModel(app)
        vm.installAgentTeamTemplate()
        assertTrue(vm.state.value.extModes.any { it.id == "equipo" && it.subagents.size == 3 })
        assertEquals("equipo", vm.state.value.activeModeLabel)

        // toggleMode cicla build -> plan -> equipo -> build
        vm.selectBuiltinMode(com.example.engine.PiMode.BUILD)
        assertEquals("build", vm.state.value.activeModeLabel)
        vm.toggleMode()
        assertEquals("plan", vm.state.value.activeModeLabel)
        vm.toggleMode()
        assertEquals("equipo", vm.state.value.activeModeLabel)
        vm.toggleMode()
        assertEquals("build", vm.state.value.activeModeLabel)

        // Botón de barra abre el panel declarativo y acción mode cambia al modo equipo
        val btn = vm.state.value.extToolbarButtons.first { it.id == "tb_equipo_panel" }
        vm.onExtensionToolbarButtonClick(btn)
        assertEquals("lanzar_equipo", vm.state.value.activeExtPanel?.id)

        val panel = vm.state.value.activeExtPanel!!
        val switchAction = panel.actions.first { it.id == "only_switch" }
        vm.executeExtensionPanelAction(panel, switchAction, emptyMap())
        assertEquals(null, vm.state.value.activeExtPanel)
        assertEquals("equipo", vm.state.value.activeModeLabel)

        // Limpieza
        vm.deleteExtension("ext_equipo_agentes")
        tmpWorkspace.deleteRecursively()
    }

    @Test
    fun ollamaManager_parsesApiJson_and_viewModelActivatesOllamaModel() {
        val mgr = com.example.engine.PiOllamaManager

        val tagsJson = """
            {
              "models": [
                {
                  "name": "qwen2.5-coder:3b",
                  "size": 1929379840,
                  "modified_at": "2026-03-01T12:00:00Z",
                  "details": {
                    "family": "qwen2",
                    "parameter_size": "3.1B",
                    "quantization_level": "Q4_K_M"
                  }
                }
              ]
            }
        """.trimIndent()
        val local = mgr.parseTagsResponse(tagsJson)
        assertEquals(1, local.size)
        assertEquals("qwen2.5-coder:3b", local[0].name)
        assertEquals("3.1B", local[0].parameterSize)
        assertEquals("Q4_K_M", local[0].quantization)
        assertEquals(1929379840L, local[0].sizeBytes)

        assertEquals(listOf("qwen2.5-coder:3b"), mgr.parseRunningModelsResponse(tagsJson))
        assertEquals("0.6.8", mgr.parseVersionResponse("""{"version":"0.6.8"}"""))

        val prog = mgr.parsePullProgressLine(
            "qwen2.5-coder:3b",
            """{"status":"pulling sha256","total":1000,"completed":250}"""
        )
        assertNotNull(prog)
        assertEquals(25, prog?.percent)
        assertEquals("pulling sha256", prog?.status)

        val errProg = mgr.parsePullProgressLine("bad", """{"error":"pull model manifest: file does not exist"}""")
        assertTrue(errProg?.error?.contains("does not exist") == true)

        assertEquals("""{"model":"qwen2.5-coder:3b","stream":true}""", mgr.buildPullRequestBody("qwen2.5-coder:3b"))
        assertEquals("""{"model":"qwen2.5-coder:3b"}""", mgr.buildDeleteRequestBody("qwen2.5-coder:3b"))

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = PiViewModel(app)
        assertTrue(vm.buildPaletteActions().any { it.id == "open_ollama" })

        vm.setOllamaDialogOpen(true, initialHostUrl = "http://127.0.0.1:11434/v1/chat/completions")
        assertTrue(vm.state.value.ollamaDialogOpen)
        assertEquals("http://127.0.0.1:11434", vm.state.value.ollamaHostUrl)

        vm.useOllamaModel("qwen2.5-coder:3b", closeDialogs = true)
        assertFalse(vm.state.value.ollamaDialogOpen)
        assertEquals(PiProvider.OLLAMA, vm.state.value.providerConfig.provider)
        assertEquals("qwen2.5-coder:3b", vm.state.value.activeModel)
        assertEquals("http://127.0.0.1:11434/v1/chat/completions", vm.state.value.providerConfig.baseUrl)
        assertTrue(vm.state.value.providerKeyReady)

        vm.searchOllamaCatalog("gemma", category = "ligero")
        assertTrue(vm.state.value.ollamaCatalogModels.any { it.baseName == "gemma3" })

        vm.selectModelFromPicker("smollm2:360m")
        assertEquals(PiProvider.OLLAMA, vm.state.value.providerConfig.provider)
        assertEquals("smollm2:360m", vm.state.value.activeModel)
    }

    @Test
    fun localCpuEngine_parsesReleaseAndHfJson_and_viewModelSwitchesMode() {
        val cpu = com.example.engine.PiLocalCpuEngine
        val relJson = """
            {
              "tag_name": "b5000",
              "assets": [
                {"name":"llama-b5000-bin-ubuntu-vulkan-x64.tar.gz","size":90000000,"browser_download_url":"https://example.com/vulkan.tar.gz"},
                {"name":"llama-b5000-bin-ubuntu-arm64.tar.gz","size":36700160,"browser_download_url":"https://example.com/arm64.tar.gz"},
                {"name":"llama-b5000-bin-ubuntu-x64.tar.gz","size":42000000,"browser_download_url":"https://example.com/x64.tar.gz"}
              ]
            }
        """.trimIndent()
        val armPick = cpu.extractCpuAssetUrlFromReleaseJson(relJson, "arm64-v8a")
        assertNotNull(armPick)
        assertEquals("https://example.com/arm64.tar.gz", armPick!!.first)

        val x64Pick = cpu.extractCpuAssetUrlFromReleaseJson(relJson, "x86_64")
        assertEquals("https://example.com/x64.tar.gz", x64Pick?.first)

        val cpuTokenRel = """
            {
              "tag_name": "b12328",
              "assets": [
                {"name":"llama-b12328-bin-ubuntu-cpu-arm64.tar.gz","size":38000000,"browser_download_url":"https://example.com/cpu-arm64.tar.gz"}
              ]
            }
        """.trimIndent()
        assertEquals("https://example.com/cpu-arm64.tar.gz", cpu.extractCpuAssetUrlFromReleaseJson(cpuTokenRel, "arm64-v8a")?.first)

        val releasesArray = """
            [
              {"tag_name":"b9999","assets":[{"name":"llama-b9999-bin-ubuntu-x64.tar.gz","size":40000000,"browser_download_url":"https://example.com/x64.tar.gz"}]},
              {"tag_name":"b9998","assets":[{"name":"llama-b9998-bin-linux-aarch64.zip","size":35000000,"browser_download_url":"https://example.com/arm64.zip"}]}
            ]
        """.trimIndent()
        val arrayPick = cpu.extractCpuAssetFromReleasesArrayJson(releasesArray, "arm64-v8a")
        assertNotNull(arrayPick)
        assertEquals("https://example.com/arm64.zip", arrayPick!!.first)
        assertFalse(arrayPick.third)

        val vulkanOnlyArray = """
            [
              {"tag_name":"b9999","assets":[{"name":"llama-b9999-bin-ubuntu-vulkan-arm64.tar.gz","size":45000000,"browser_download_url":"https://example.com/vk-arm64.tar.gz"}]}
            ]
        """.trimIndent()
        val vkPick = cpu.extractCpuAssetFromReleasesArrayJson(vulkanOnlyArray, "arm64-v8a")
        assertNotNull(vkPick)
        assertEquals("https://example.com/vk-arm64.tar.gz", vkPick!!.first)
        assertTrue(vkPick.third)

        val hfSearchJson = """
            [
              {"id":"Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF","downloads":54321},
              {"id":"invalid"}
            ]
        """.trimIndent()
        val hits = cpu.parseHfSearchModelsJson(hfSearchJson)
        assertEquals(1, hits.size)
        assertEquals("Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF", hits[0].first)

        val treeJson = """
            [
              {"type":"file","path":"README.md","size":1200},
              {"type":"file","path":"model-Q8_0.gguf","size":1600000000},
              {"type":"file","path":"model-Q4_K_M.gguf","size":950000000},
              {"type":"file","path":"split-00001-of-00002.gguf","size":500000000}
            ]
        """.trimIndent()
        val pickedFile = cpu.pickBestGgufFilenameFromTreeJson(treeJson)
        assertEquals("model-Q4_K_M.gguf", pickedFile?.first)

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = PiViewModel(app)
        vm.setLocalEngineMode("ollama")
        assertEquals("ollama", vm.state.value.localEngineMode)
        vm.setLocalEngineMode("cpu_lite")
        assertEquals("cpu_lite", vm.state.value.localEngineMode)

        vm.searchLocalCpuCatalog("smollm", category = "ligero")
        assertTrue(vm.state.value.localCpuCatalogModels.any { it.id == "smollm2-360m" })
    }

    @Test
    fun resumableDownloader_resumesAfterSocketDrop_and_handles416() = runBlocking {
        val payload = ByteArray(1000) { i -> ((i * 31 + 7) and 0xFF).toByte() }
        val seenRanges = mutableListOf<String>()
        val seenIfRanges = mutableListOf<String>()

        val server = java.net.ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val serverThread = Thread {
            try {
                // Attempt 1: send 200 OK + first 400 bytes, then drop socket
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.getOutputStream()
                    out.write(
                        ("HTTP/1.1 200 OK\r\n" +
                            "Content-Length: 1000\r\n" +
                            "ETag: \"v1\"\r\n" +
                            "Connection: close\r\n\r\n").toByteArray()
                    )
                    out.write(payload, 0, 400)
                    out.flush()
                }
                // Attempt 2: verify Range & If-Range, send 206 Partial Content + remaining 600 bytes
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Range:", ignoreCase = true)) seenRanges += line
                        if (line.startsWith("If-Range:", ignoreCase = true)) seenIfRanges += line
                    }
                    val out = sock.getOutputStream()
                    out.write(
                        ("HTTP/1.1 206 Partial Content\r\n" +
                            "Content-Range: bytes 400-999/1000\r\n" +
                            "Content-Length: 600\r\n" +
                            "ETag: \"v1\"\r\n" +
                            "Connection: close\r\n\r\n").toByteArray()
                    )
                    out.write(payload, 400, 600)
                    out.flush()
                }
                // Attempt 3 (for pre-populated 416 test): respond with 416 bytes */1000
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.getOutputStream()
                    out.write(
                        ("HTTP/1.1 416 Range Not Satisfiable\r\n" +
                            "Content-Range: bytes */1000\r\n" +
                            "Content-Length: 0\r\n" +
                            "Connection: close\r\n\r\n").toByteArray()
                    )
                    out.flush()
                }
            } catch (_: Exception) {
            } finally {
                runCatching { server.close() }
            }
        }
        serverThread.isDaemon = true
        serverThread.start()

        val progressEvents = mutableListOf<com.example.engine.ResumableDownloadProgress>()
        val tempDir = File(appContext().cacheDir, "dl_test_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val dest = File(tempDir, "model.bin")
            val url = "http://127.0.0.1:$port/model.bin"
            val result = com.example.engine.ResumableDownloader.downloadFileResumable(
                url = url,
                destFile = dest,
                maxRetries = 3,
                onProgress = { progressEvents += it }
            )
            assertTrue("Expected download to succeed after resume, error=${result.error}", result.ok)
            assertEquals(2, result.attempts)
            assertArrayEquals(payload, dest.readBytes())
            assertFalse(File(tempDir, "model.bin.part").exists())
            assertFalse(File(tempDir, "model.bin.meta").exists())
            assertTrue(seenRanges.any { it.contains("bytes=400-") })
            assertTrue(seenIfRanges.any { it.contains("\"v1\"") })
            assertTrue("Expected 100% progress event", progressEvents.any { it.percent == 100 })

            // Test 416 promotion when .part already contains all 1000 bytes
            val dest416 = File(tempDir, "complete.bin")
            File(tempDir, "complete.bin.part").writeBytes(payload)
            File(tempDir, "complete.bin.meta").writeText(
                JSONObject().put("url", url).put("total_bytes", 1000).toString()
            )
            val res416 = com.example.engine.ResumableDownloader.downloadFileResumable(
                url = url,
                destFile = dest416,
                maxRetries = 1
            )
            assertTrue("Expected 416 complete .part promotion, error=${res416.error}", res416.ok)
            assertArrayEquals(payload, dest416.readBytes())

            // Verify SSRF guard blocks local addresses for agent downloads
            assertNotNull(com.example.engine.PiWebFetcher.validatePublicUrlAndResolve("http://127.0.0.1:$port/model.bin"))
            assertNotNull(com.example.engine.PiWebFetcher.validatePublicUrlAndResolve("http://192.168.1.10/secret"))
            assertNotNull(com.example.engine.PiWebFetcher.validatePublicUrlAndResolve("ftp://example.com/file"))
        } finally {
            tempDir.deleteRecursively()
            runCatching { server.close() }
        }
    }
}
