package com.example

import com.example.engine.AgentConversationMessage
import com.example.engine.AgentToolExchange
import com.example.engine.LinuxDistro
import com.example.engine.PI_COMMANDS
import com.example.engine.PiAgentClient
import com.example.engine.PiPricing
import com.example.engine.PiProvider
import com.example.engine.PiWebFetcher
import com.example.engine.RootfsInstaller
import com.example.engine.Vt100TerminalBuffer
import com.example.ui.components.MdBlock
import com.example.ui.components.parseMarkdownBlocks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PiEngineUnitTest {

    @Test
    fun vt100_altScreen_restoresMainBuffer() {
        val buf = Vt100TerminalBuffer(initialRows = 12, initialCols = 40)
        buf.feed("main-line\r\nsecond")
        assertFalse(buf.isAltScreenActive())
        assertTrue(buf.getPlainText().contains("main-line"))

        buf.feed("\u001b[?1049h\u001b[2J\u001b[Hvim-screen")
        assertTrue(buf.isAltScreenActive())
        assertTrue(buf.getPlainText().contains("vim-screen"))
        assertFalse(buf.getPlainText().contains("main-line"))

        buf.feed("\u001b[?1049l")
        assertFalse(buf.isAltScreenActive())
        assertTrue(buf.getPlainText().contains("main-line"))
    }

    @Test
    fun vt100_doubleWidthCjk_and_bracketedPaste_and_mouse() {
        assertTrue(Vt100TerminalBuffer.isDoubleWidth('中'))
        assertTrue(Vt100TerminalBuffer.isDoubleWidth('日'))
        assertFalse(Vt100TerminalBuffer.isDoubleWidth('A'))

        val buf = Vt100TerminalBuffer(initialRows = 10, initialCols = 32)
        buf.feed("A中B")
        assertEquals("A中B", buf.getPlainText().trim())

        assertEquals("ls -la", buf.formatPastePayload("ls -la"))
        buf.feed("\u001b[?2004h")
        assertTrue(buf.bracketedPasteMode)
        assertEquals("\u001b[200~ls -la\u001b[201~", buf.formatPastePayload("ls -la"))
        buf.feed("\u001b[?2004l")
        assertFalse(buf.bracketedPasteMode)

        buf.feed("\u001b[?1000h\u001b[?1006h")
        assertTrue(buf.mouseTrackingEnabled)
        assertTrue(buf.sgrMouseMode)
        assertEquals("\u001b[<0;5;3M", buf.formatMouseEvent(0, 5, 3, true))
        assertEquals("\u001b[<0;5;3m", buf.formatMouseEvent(0, 5, 3, false))
    }

    @Test
    fun vt100_osc8_hyperlink_and_xterm256() {
        val buf = Vt100TerminalBuffer(initialRows = 10, initialCols = 40)
        buf.feed("\u001b]8;;https://example.com\u0007click-here\u001b]8;;\u0007")
        assertEquals("https://example.com", buf.lastHyperlinkUrl)
        assertTrue(buf.getPlainText().contains("click-here"))

        // Color index 196 = bright red in 6x6x6 cube (r=5, g=0, b=0 -> 255,0,0)
        assertEquals(0xFFFF0000.toInt(), Vt100TerminalBuffer.xterm256ToArgb(196))
        // Grayscale 232 -> #080808
        assertEquals(0xFF080808.toInt(), Vt100TerminalBuffer.xterm256ToArgb(232))
    }

    @Test
    fun pricing_calculatesExpectedCostsAndContextWindows() {
        val claudeCost = PiPricing.calculateCostUsd(PiProvider.ANTHROPIC, "claude-sonnet-4-5", 100_000, 10_000)
        assertEquals(0.45, claudeCost, 0.0001)
        assertEquals(200_000, PiPricing.specFor(PiProvider.ANTHROPIC, "claude-sonnet-4-5").contextWindowTokens)

        val gptCost = PiPricing.calculateCostUsd(PiProvider.OPENAI, "gpt-4.1", 500_000, 50_000)
        assertEquals(1.40, gptCost, 0.0001)
        assertEquals("1M", PiPricing.formatWindowLabel(PiPricing.specFor(PiProvider.OPENAI, "gpt-4.1").contextWindowTokens))

        val geminiCost = PiPricing.calculateCostUsd(PiProvider.GEMINI, "gemini-2.5-flash", 1_000_000, 0)
        assertEquals(0.30, geminiCost, 0.0001)

        val ollamaCost = PiPricing.calculateCostUsd(PiProvider.OLLAMA, "qwen2.5-coder:7b", 50_000, 50_000)
        assertEquals(0.0, ollamaCost, 0.00001)
    }

    @Test
    fun conversationMessage_toModelText_includesStructuredToolHistory() {
        val plain = AgentConversationMessage("user", "hola")
        assertEquals("hola", plain.toModelText())

        val withTools = AgentConversationMessage(
            role = "assistant",
            content = "Listo",
            toolExchanges = listOf(
                AgentToolExchange("read_file", "{\"path\":\"main.rs\"}", "fn main() {}")
            )
        )
        val rendered = withTools.toModelText()
        assertTrue(rendered.contains("Listo"))
        assertTrue(rendered.contains("<tool_history>"))
        assertTrue(rendered.contains("read_file"))
        assertTrue(rendered.contains("main.rs"))
    }

    @Test
    fun rootfsBootstrapCommands_matchDistro() {
        val alpine = RootfsInstaller.bootstrapPackagesCommand(LinuxDistro.ALPINE_321)
        assertTrue(alpine.contains("apk add"))
        assertTrue(alpine.contains("/lib/apk/db/lock"))

        val ubuntu = RootfsInstaller.bootstrapPackagesCommand(LinuxDistro.DEBIAN_BOOKWORM)
        assertTrue(ubuntu.contains("APT::Sandbox::User"))
        assertTrue(ubuntu.contains("lock-frontend"))
        assertTrue(ubuntu.contains("apt-get"))

        val debian = RootfsInstaller.bootstrapPackagesCommand(LinuxDistro.DEBIAN_12)
        assertTrue(debian.contains("APT::Sandbox::User"))
        assertTrue(debian.contains("lock-frontend"))
        assertTrue(debian.contains("apt-get"))

        val (arch, url) = RootfsInstaller.debianBookwormUrlForAbi("arm64-v8a")
        assertEquals("aarch64", arch)
        assertTrue(url.endsWith("debian-aarch64-pd-v4.5.0.tar.xz"))
    }

    @Test
    fun webFetcher_validatePublicUrl_blocksPrivateAndLocalHosts() {
        assertNull(PiWebFetcher.validatePublicUrl("https://example.com/docs"))
        assertNull(PiWebFetcher.validatePublicUrl("http://rust-lang.org"))

        assertNotNull(PiWebFetcher.validatePublicUrl("http://127.0.0.1:8080/secret"))
        assertNotNull(PiWebFetcher.validatePublicUrl("http://localhost/admin"))
        assertNotNull(PiWebFetcher.validatePublicUrl("http://printer.local"))
        assertNotNull(PiWebFetcher.validatePublicUrl("http://metadata.internal"))
        assertNotNull(PiWebFetcher.validatePublicUrl("http://10.0.0.1"))
        assertNotNull(PiWebFetcher.validatePublicUrl("http://172.16.0.5"))
        assertNotNull(PiWebFetcher.validatePublicUrl("http://192.168.1.5"))
        assertNotNull(PiWebFetcher.validatePublicUrl("http://169.254.169.254/latest/meta-data"))
        assertNotNull(PiWebFetcher.validatePublicUrl("http://100.64.0.1"))
        assertNotNull(PiWebFetcher.validatePublicUrl("http://[::1]/"))
        assertNotNull(PiWebFetcher.validatePublicUrl("file:///etc/passwd"))
        assertNotNull(PiWebFetcher.validatePublicUrl("ftp://example.com/file"))
    }

    @Test
    fun webFetcher_stripHtml_removesScriptsStylesAndDecodesEntities() {
        val raw = "<html><head><style>body{color:red}</style></head>" +
            "<body><h1>Hola &amp; mundo</h1><script>alert(1)</script><p>Texto &lt;ok&gt; &quot;ya&quot;</p></body></html>"
        val stripped = PiWebFetcher.stripHtml(raw)
        assertTrue(stripped.contains("Hola & mundo"))
        assertTrue(stripped.contains("Texto <ok> \"ya\""))
        assertFalse(stripped.contains("alert(1)"))
        assertFalse(stripped.contains("color:red"))
        assertFalse(stripped.contains("<h1>"))
    }

    @Test
    fun piCommands_includeAllCoreAgentCommands() {
        val cmds = PI_COMMANDS.map { it.cmd }.toSet()
        val required = listOf(
            "/new", "/resume", "/name", "/model", "/thinking", "/tree", "/fork",
            "/copy", "/export", "/share", "/reload", "/settings", "/hotkeys",
            "/changelog", "/compact", "/undo", "/diff", "/cost", "/extensions",
            "/mcp", "/skills", "/pty", "/find", "/grep", "/web", "/ls", "/read",
            "/git", "/clone", "/sh", "/linux", "/backend", "/env", "/theme",
            "/clear", "/help"
        )
        required.forEach { expected ->
            assertTrue("Missing command $expected", expected in cmds)
        }
    }

    @Test
    fun findWorkspaceFiles_matchesGlobAndBlocksTraversal() = runBlocking {
        val ws = File(System.getProperty("java.io.tmpdir"), "pi_find_test_${System.nanoTime()}").apply {
            mkdirs()
        }
        try {
            File(ws, "src/Main.kt").apply { parentFile?.mkdirs(); writeText("fun main(){}") }
            File(ws, "src/Helper.rs").apply { parentFile?.mkdirs(); writeText("fn hi(){}") }
            File(ws, ".git/config").apply { parentFile?.mkdirs(); writeText("ignored") }

            val client = PiAgentClient()
            val ktHits = client.findWorkspaceFiles(ws.absolutePath, ".", "*.kt").getOrThrow()
            assertTrue(ktHits.contains("Main.kt"))
            assertFalse(ktHits.contains("Helper.rs"))
            assertFalse(ktHits.contains("config"))

            val escape = client.findWorkspaceFiles(ws.absolutePath, "../", "*")
            assertTrue(escape.isFailure)
        } finally {
            ws.deleteRecursively()
        }
    }

    @Test
    fun markdownParser_parsesFencedCodeBlocksHeadingsQuotesAndUnclosedStreamFences() {
        val md = """
            # Título
            > Nota importante
            ```kotlin
            fun greet() = "hola"
            ```
            - primer punto
            ```rust
            fn streaming_now() {
        """.trimIndent()

        val blocks = parseMarkdownBlocks(md)
        assertTrue(blocks[0] is MdBlock.Heading)
        assertEquals(1, (blocks[0] as MdBlock.Heading).level)
        assertTrue(blocks[1] is MdBlock.Quote)
        assertTrue(blocks[2] is MdBlock.CodeFence)
        val kotlinFence = blocks[2] as MdBlock.CodeFence
        assertEquals("kotlin", kotlinFence.lang)
        assertTrue(kotlinFence.closed)
        assertEquals("fun greet() = \"hola\"", kotlinFence.code)
        assertTrue(blocks[3] is MdBlock.Bullet)
        assertTrue(blocks[4] is MdBlock.CodeFence)
        val rustFence = blocks[4] as MdBlock.CodeFence
        assertEquals("rust", rustFence.lang)
        assertFalse(rustFence.closed)
    }

    @Test
    fun friendlyHttpError_includesHelpfulHintsAndPreservesRetryPrefix() {
        val e401 = PiAgentClient.friendlyHttpError(401, "invalid x-api-key")
        assertTrue(e401.startsWith("HTTP 401:"))
        assertTrue(e401.contains("/provider"))

        val e429 = PiAgentClient.friendlyHttpError(429, "rate_limit_exceeded")
        assertTrue(e429.startsWith("HTTP 429:"))
    }

    @Test
    fun webFetcher_extractTargetUrl_and_parseDuckDuckGoHtml_filtersSsrf() {
        val decoded = PiWebFetcher.extractTargetUrl("//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2Fdocs&rut=abc")
        assertEquals("https://kotlinlang.org/docs", decoded)
        assertEquals("https://rust-lang.org/tools", PiWebFetcher.extractTargetUrl("https://rust-lang.org/tools"))

        val html = """
            <div class="result">
              <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2Fdocs">Kotlin <b>Docs</b></a>
              <a class="result__snippet">Documentación oficial de Kotlin &amp; coroutines.</a>
            </div>
            <div class="result">
              <a class="result__a" href="//duckduckgo.com/l/?uddg=http%3A%2F%2F127.0.0.1%2Fadmin">Local Admin</a>
              <a class="result__snippet">Debe ser bloqueado por SSRF.</a>
            </div>
        """.trimIndent()

        val hits = PiWebFetcher.parseDuckDuckGoHtml(html, limit = 5)
        assertEquals(1, hits.size)
        assertEquals("Kotlin Docs", hits[0].title)
        assertEquals("https://kotlinlang.org/docs", hits[0].url)
        assertTrue(hits[0].snippet.contains("Documentación oficial de Kotlin & coroutines."))
    }

    @Test
    fun bansosProvider_removedFromBuiltIns_and_extensionDeclaresCommandsToolsAndUi() {
        assertTrue(PiProvider.entries.none { it.key == "bansos" })
        assertEquals(PiProvider.ANTHROPIC, PiProvider.fromKey("bansos"))

        val item = com.example.engine.PiBansosExtension.buildExtensionItem()
        assertEquals("ext_pi_bansos", item.id)
        assertEquals("pi-bansos", item.name)
        assertTrue(item.commands.any { it.cmd == "/bansos" && it.actionType == "builtin" })
        assertTrue(item.commands.any { it.cmd == "/bansos-models" })
        assertTrue(item.commands.any { it.cmd == "/bansos-use" })
        assertTrue(item.tools.any { it.exposedName == "ext_bansos_status" })
        assertTrue(item.tools.any { it.exposedName == "ext_bansos_models" })
        assertTrue(item.ui.statusPills.isNotEmpty())
        assertTrue(item.ui.widgets.isNotEmpty())
    }

    @Test
    fun bansosDependencyCommand_targetsAlpineAndUbuntuWithNode22AndBansosRouter() {
        val alpineCmd = com.example.engine.PiBansosExtension.dependencyInstallCommand(com.example.engine.LinuxDistro.ALPINE_321)
        assertTrue(alpineCmd.contains("/lib/apk/db/lock"))
        assertTrue(alpineCmd.contains("apk add"))
        assertTrue(alpineCmd.contains("nodejs"))
        assertTrue(alpineCmd.contains("npm install -g"))
        assertTrue(alpineCmd.contains("bansos-router"))
        assertTrue(alpineCmd.contains("NODE_MAJ"))

        listOf(
            com.example.engine.LinuxDistro.DEBIAN_BOOKWORM,
            com.example.engine.LinuxDistro.DEBIAN_12
        ).forEach { d ->
            val cmd = com.example.engine.PiBansosExtension.dependencyInstallCommand(d)
            assertTrue(cmd.contains("APT::Sandbox::User"))
            assertTrue(cmd.contains("lock-frontend"))
            assertTrue(cmd.contains("dpkg --configure -a"))
            assertTrue(cmd.contains("apt-get"))
            assertTrue(cmd.contains("setup_22.x"))
            assertTrue(cmd.contains("nodejs.org/dist"))
            assertTrue(cmd.contains("npm install -g"))
            assertTrue(cmd.contains("bansos-router"))
        }
    }

    @Test
    fun bootstrapPackagesCommand_containsCleanStagesAndVerification() {
        val alpine = RootfsInstaller.bootstrapPackagesCommand(LinuxDistro.ALPINE_321)
        assertTrue(alpine.contains("apk update"))
        assertTrue(alpine.contains("apk add"))
        assertTrue(alpine.contains("python3"))
        assertTrue(alpine.contains("nodejs"))

        listOf(LinuxDistro.DEBIAN_BOOKWORM, LinuxDistro.DEBIAN_12).forEach { d ->
            val deb = RootfsInstaller.bootstrapPackagesCommand(d)
            assertTrue(deb.contains("APT::Sandbox::User"))
            assertTrue(deb.contains("lock-frontend"))
            assertTrue(deb.contains("dpkg --configure -a"))
            assertTrue(deb.contains("apt-get"))
            assertTrue(deb.contains("build-essential"))
        }
    }

    @Test
    fun launchPlanFallback_usesEffectiveShellAndSuPath() {
        val dummyDiag = com.example.engine.LinuxEnvDiagnostics(
            sdkInt = 35,
            androidRelease = "15",
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            pageSizeBytes = 16384L,
            is16KbReady = true,
            nativeLibDir = "/data/app/lib/arm64",
            workspaceDir = "/data/user/0/app/files/workspace",
            rootfsDir = "/tmp/non_existent_rootfs_test_123",
            tmpDir = "/data/user/0/app/cache",
            hasRoot = true,
            rootMethod = "su (/system/bin/su)",
            rustSoLoaded = false,
            prootBinaryPresent = true,
            loaderBinaryPresent = true,
            rootfsInstalled = false,
            suPath = "/system/bin/su"
        )

        // En ausencia de /bin/bash en rootfsDir ficticio, debe hacer fallback a /bin/sh -l
        val prootPlan = com.example.engine.AndroidLinuxEnv.buildLaunchPlanFallback(
            backend = com.example.engine.LinuxBackend.PROOT,
            distro = LinuxDistro.DEBIAN_12,
            diag = dummyDiag,
            binds = listOf("/sdcard"),
            link2Symlink = true,
            killOnExit = true
        )
        assertTrue(prootPlan.executable.endsWith("libproot.so"))
        assertEquals("/bin/sh", prootPlan.args[prootPlan.args.size - 2])
        assertEquals("-l", prootPlan.args.last())

        // En chroot con hasRoot = true, debe usar suPath y script con chroot y /bin/sh -l
        val chrootPlan = com.example.engine.AndroidLinuxEnv.buildLaunchPlanFallback(
            backend = com.example.engine.LinuxBackend.CHROOT,
            distro = LinuxDistro.DEBIAN_12,
            diag = dummyDiag,
            binds = listOf("/sdcard"),
            link2Symlink = true,
            killOnExit = true
        )
        assertEquals("/system/bin/su", chrootPlan.executable)
        assertTrue(chrootPlan.args[1].contains("exec chroot"))
        assertTrue(chrootPlan.args[1].contains("/bin/sh -l"))
    }

    @Test
    fun bansosModelActions_produceTappableChips() {
        val models = listOf("big-pickle", "opencode/minimax-m2.5-free", "big-pickle")
        val actions = com.example.engine.PiBansosExtension.buildModelSelectionActions(models)
        assertEquals(4, actions.size)
        assertTrue(actions.any { it.cmd == "/bansos use big-pickle" })
        assertTrue(actions.any { it.cmd == "/bansos use opencode/minimax-m2.5-free" })
        assertTrue(actions.any { it.cmd == "/model" })
        assertTrue(actions.any { it.cmd == "/bansos refresh" })
    }

    @Test
    fun workspaceProjectSlug_sanitizesSafely() {
        assertEquals("mi-app-kotlin", com.example.engine.WorkspaceProjectStore.sanitizeSlug("Mi App Kotlin!!"))
        assertEquals("proyecto", com.example.engine.WorkspaceProjectStore.sanitizeSlug("   ///   "))
    }

    @Test
    fun bansosRelay_urlValidationAndShellQuoting() {
        assertEquals(
            "https://my-relay.workers.dev",
            com.example.engine.PiBansosRelay.validateRelayUrl("  https://my-relay.workers.dev/  ").getOrNull()
        )
        assertEquals(
            "http://10.0.0.2:8787",
            com.example.engine.PiBansosRelay.validateRelayUrl("http://10.0.0.2:8787").getOrNull()
        )
        assertTrue(com.example.engine.PiBansosRelay.validateRelayUrl("").isFailure)
        assertTrue(com.example.engine.PiBansosRelay.validateRelayUrl("ftp://relay.example.com").isFailure)
        assertTrue(com.example.engine.PiBansosRelay.validateRelayUrl("https://evil.com;rm -rf /").isFailure)
        assertTrue(com.example.engine.PiBansosRelay.validateRelayUrl("https://evil.com\$(id)").isFailure)
        assertTrue(com.example.engine.PiBansosRelay.validateRelayUrl("https://evil.com/a b").isFailure)

        val useCmd = com.example.engine.PiBansosRelay.buildRelayCommandLine("use", "https://my-relay.workers.dev/").getOrThrow()
        assertTrue(useCmd.contains("bansos relay use 'https://my-relay.workers.dev'"))
        val offCmd = com.example.engine.PiBansosRelay.buildRelayCommandLine("off").getOrThrow()
        assertTrue(offCmd.endsWith("bansos relay off"))
    }

    @Test
    fun bansosRelay_parsesStatusAndList_andExtensionDeclaresRelay() {
        val (onEnabled, onUrl) = com.example.engine.PiBansosRelay.parseRelayStatus("Relay: ON\nActive: https://r1.workers.dev/\n")
        assertTrue(onEnabled)
        assertEquals("https://r1.workers.dev", onUrl)

        val (offEnabled, _) = com.example.engine.PiBansosRelay.parseRelayStatus("Relay: OFF (direct)")
        assertTrue(!offEnabled)

        val (saved, active) = com.example.engine.PiBansosRelay.parseRelayList(
            """
            https://r1.workers.dev
            ☆ https://r2.vercel.app
            https://r1.workers.dev
            """.trimIndent()
        )
        assertEquals(listOf("https://r1.workers.dev", "https://r2.vercel.app"), saved)
        assertEquals("https://r2.vercel.app", active)

        val item = com.example.engine.PiBansosExtension.buildExtensionItem()
        assertTrue(item.commands.any { it.cmd == "/bansos-relay" })
        assertTrue(item.ui.widgets.first().actions.any { it.cmd == "/bansos-relay" && it.label == "relay" })
    }

    @Test
    fun workspaceProject_filterVisibleEntries_appliesLimitAndCompactSys() {
        val banner = com.example.engine.TermEntry.Banner(model = "m", engineStatus = "ok")
        val entries = listOf(
            banner,
            com.example.engine.TermEntry.UserMsg("u1", "hola 1", "10:00"),
            com.example.engine.TermEntry.SysMsg("s1", "info sistema", isError = false),
            com.example.engine.TermEntry.AgentMsg("a1", "resp 1"),
            com.example.engine.TermEntry.SysMsg("s2", "error critico", isError = true),
            com.example.engine.TermEntry.UserMsg("u2", "hola 2", "10:02"),
            com.example.engine.TermEntry.AgentMsg("a2", "resp 2")
        )

        val limited = com.example.engine.WorkspaceProjectStore.filterVisibleEntries(
            entries = entries,
            maxVisibleMessages = 5,
            compactSysMessages = true,
            showAllOverride = false
        )
        // Banner preserved + 1 non-error SysMsg dropped leaving 5 items -> 0 hidden by limit, 1 sys hidden
        assertEquals(6, limited.entries.size)
        assertTrue(limited.entries.first() is com.example.engine.TermEntry.Banner)
        assertEquals(1, limited.hiddenSysCount)
        assertEquals(0, limited.hiddenByLimit)
        assertTrue(limited.entries.any { it.id == "s2" })
        assertTrue(limited.entries.none { it.id == "s1" })

        val showAll = com.example.engine.WorkspaceProjectStore.filterVisibleEntries(
            entries = entries,
            maxVisibleMessages = 5,
            compactSysMessages = true,
            showAllOverride = true
        )
        assertEquals(entries.size, showAll.entries.size)
        assertEquals(0, showAll.totalHidden)
    }

    @Test
    fun declarativeUiExtensions_templateAndConstantsAreValid() {
        val raw = com.example.engine.PiExtensionStore.AGENT_TEAM_TEMPLATE_JSON
        assertTrue(raw.contains("\"name\": \"equipo-dev\""))
        assertTrue(raw.contains("\"modes\""))
        assertTrue(raw.contains("\"subagents\""))
        assertTrue(raw.contains("\"toolbar_buttons\""))
        assertTrue(raw.contains("\"panels\""))
        assertTrue("readonly" in com.example.engine.PiExtensionStore.VALID_MODE_POLICIES)
        assertTrue("parallel" in com.example.engine.PiExtensionStore.VALID_ORCHESTRATIONS)
        assertTrue(com.example.engine.PI_COMMANDS.any { it.cmd == "/mode" })
    }

    @Test
    fun ollamaManager_urlsTagsCatalogAndHtmlParsing() {
        val mgr = com.example.engine.PiOllamaManager
        assertTrue(PI_COMMANDS.any { it.cmd == "/ollama" })

        assertEquals("http://127.0.0.1:11434", mgr.deriveHostUrl(""))
        assertEquals("http://127.0.0.1:11434", mgr.deriveHostUrl("http://127.0.0.1:11434/v1/chat/completions"))
        assertEquals("http://192.168.1.50:11434", mgr.deriveHostUrl("192.168.1.50:11434/v1/"))
        assertEquals("http://192.168.1.50:11434/v1/chat/completions", mgr.chatCompletionsUrl("192.168.1.50:11434"))

        assertEquals("qwen2.5-coder:3b", mgr.sanitizeModelTag(" ollama/qwen2.5-coder:3b "))
        assertEquals("hf.co/bartowski/gemma-3-1b:Q4_K_M", mgr.sanitizeModelTag("hf.co/bartowski/gemma-3-1b:Q4_K_M"))
        assertNull(mgr.sanitizeModelTag(""))
        assertNull(mgr.sanitizeModelTag("qwen; rm -rf /"))
        assertNull(mgr.sanitizeModelTag("../secret"))

        assertEquals("arm64", mgr.ollamaArchiveArchForAbi("arm64-v8a"))
        assertEquals("amd64", mgr.ollamaArchiveArchForAbi("x86_64"))
        assertNull(mgr.ollamaArchiveArchForAbi("armeabi-v7a"))
        assertTrue(mgr.ollamaDownloadUrlsForArch("arm64").any { it.contains("ollama-linux-arm64") })

        val codeHits = mgr.filterCatalog("qwen", category = "código")
        assertTrue(codeHits.any { it.baseName == "qwen2.5-coder" })

        val sampleHtml = """
            <ul>
              <li>
                <a href="/library/qwen3">
                  <span>qwen3</span>
                  <p>Qwen 3 dense and MoE models.</p>
                  <span>1.7b</span><span>4b</span><span>1.2M Pulls</span>
                </a>
              </li>
              <li>
                <a href="/library/gemma3">
                  <span>gemma3</span>
                  <p>Single-chip multimodal Gemma 3.</p>
                  <span>1b</span><span>4b</span>
                </a>
              </li>
            </ul>
        """.trimIndent()
        val parsed = mgr.parseOllamaLibraryHtml(sampleHtml)
        assertEquals(2, parsed.size)
        assertEquals("qwen3", parsed[0].baseName)
        assertEquals("qwen3:1.7b", parsed[0].name)
        assertTrue(parsed[0].isRemoteSearchHit)
        assertEquals("gemma3:1b", parsed[1].name)
    }

    @Test
    fun localCpuEngine_and_ollamaCpuFiltering() {
        val mgr = com.example.engine.PiOllamaManager
        assertTrue(mgr.shouldIncludeOllamaCpuEntry("bin/ollama"))
        assertTrue(mgr.shouldIncludeOllamaCpuEntry("lib/ollama/libggml-cpu-haswell.so"))
        assertFalse(mgr.shouldIncludeOllamaCpuEntry("lib/ollama/cuda_v12/libcublas.so"))
        assertFalse(mgr.shouldIncludeOllamaCpuEntry("lib/ollama/libggml-cuda.so"))
        assertFalse(mgr.shouldIncludeOllamaCpuEntry("lib/ollama/rocm/libhipblas.so"))
        assertFalse(mgr.shouldIncludeOllamaCpuEntry("lib/ollama/libggml-vulkan.so"))

        val cpu = com.example.engine.PiLocalCpuEngine
        assertTrue(cpu.shouldIncludeLlamaCpuEntry("build/bin/llama-server"))
        assertTrue(cpu.shouldIncludeLlamaCpuEntry("build/bin/libllama.so"))
        assertFalse(cpu.shouldIncludeLlamaCpuEntry("build/bin/llama-bench"))

        assertEquals("qwen2.5-1.5b-q4_k_m.gguf", cpu.sanitizeGgufFilename("Qwen/qwen2.5-1.5b-q4_k_m.gguf?download=true"))
        assertEquals("test_model.gguf", cpu.sanitizeGgufFilename("test model"))
        assertNull(cpu.sanitizeGgufFilename(".."))

        val light = cpu.filterCuratedGguf("", category = "ligero")
        assertTrue(light.any { it.id == "smollm2-360m" })
        assertTrue(cpu.filterCuratedGguf("qwen", category = "código").isNotEmpty())
    }

    @Test
    fun resumableDownloader_helpers_and_agentRetryableErrors() {
        val rd = com.example.engine.ResumableDownloader
        assertEquals(100L to 500L, rd.parseContentRange("bytes 100-199/500"))
        assertEquals(0L to null, rd.parseContentRange("bytes 0-99/*"))
        assertEquals(-1L to 1000L, rd.parseContentRange("bytes */1000"))
        assertNull(rd.parseContentRange("invalid"))
        assertNull(rd.parseContentRange(null))

        assertTrue(rd.isRetryableHttpCode(408))
        assertTrue(rd.isRetryableHttpCode(429))
        assertTrue(rd.isRetryableHttpCode(503))
        assertFalse(rd.isRetryableHttpCode(200))
        assertFalse(rd.isRetryableHttpCode(404))
        assertFalse(rd.isRetryableHttpCode(401))

        assertEquals(1200L, rd.computeRetryDelayMs(0))
        assertEquals(2400L, rd.computeRetryDelayMs(1))
        assertEquals(5000L, rd.computeRetryDelayMs(0, "5"))
        assertEquals(30000L, rd.computeRetryDelayMs(0, "999"))

        val client = PiAgentClient()
        assertTrue(client.isRetryableError("Error de red: SocketTimeoutException"))
        assertTrue(client.isRetryableError("unexpected EOF on stream"))
        assertTrue(client.isRetryableError("Connection reset by peer"))
        assertTrue(client.isRetryableError("HTTP 503: upstream unavailable"))
        assertFalse(client.isRetryableError("Generación cancelada por el usuario"))
        assertFalse(client.isRetryableError("HTTP 401: invalid API key"))
        assertFalse(client.isRetryableError(null))
    }
}
