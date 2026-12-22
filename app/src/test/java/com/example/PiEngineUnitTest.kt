package com.example

import com.example.engine.AgentConversationMessage
import com.example.engine.AgentToolExchange
import com.example.engine.LinuxDistro
import com.example.engine.PiPricing
import com.example.engine.PiProvider
import com.example.engine.RootfsInstaller
import com.example.engine.Vt100TerminalBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
