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
        assertTrue(RootfsInstaller.bootstrapPackagesCommand(LinuxDistro.ALPINE_321).contains("apk add"))
        assertTrue(RootfsInstaller.bootstrapPackagesCommand(LinuxDistro.DEBIAN_BOOKWORM).contains("apt-get install"))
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
            "/mcp", "/skills", "/pty", "/find", "/grep", "/ls", "/read",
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
}
