package com.example.engine

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

/**
 * Emulador VT100 / xterm-256color en Kotlin puro para la pestaña PTY.
 * Soporta:
 *  - Grilla de celdas con SGR 16 / 256 / truecolor 24-bit
 *  - Pantalla alternativa (?1049h / ?1049l, ?47h / ?47l) para vim/nano/htop/less
 *  - Regiones de scroll, cursor guardado y scrollback circular
 *  - Caracteres de doble ancho (CJK / fullwidth / emojis BMP comunes)
 *  - Bracketed paste (?2004h / ?2004l)
 *  - Seguimiento de ratón SGR (?1000h / ?1002h / ?1006h)
 *  - Hipervínculos OSC 8 (subrayado + captura de URL activa)
 */
class Vt100TerminalBuffer(
    initialRows: Int = 28,
    initialCols: Int = 64,
    private val maxScrollback: Int = 400
) {
    companion object {
        const val ATTR_BOLD = 1
        const val ATTR_DIM = 2
        const val ATTR_ITALIC = 4
        const val ATTR_UNDERLINE = 8
        const val ATTR_INVERSE = 16
        const val ATTR_WIDE_CONT = 32 // celda de continuación para glifo de doble ancho
        const val ATTR_HYPERLINK = 64

        fun isDoubleWidth(ch: Char): Boolean {
            val cp = ch.code
            return cp in 0x1100..0x115F ||
                cp in 0x2E80..0xA4CF ||
                cp in 0xAC00..0xD7A3 ||
                cp in 0xF900..0xFAFF ||
                cp in 0xFE10..0xFE19 ||
                cp in 0xFE30..0xFE6F ||
                cp in 0xFF00..0xFF60 ||
                cp in 0xFFE0..0xFFE6 ||
                cp in 0x2600..0x27BF ||
                cp in 0x2B50..0x2B55
        }

        private val ANSI_16 = intArrayOf(
            0xFF1A2220.toInt(), 0xFFFF5F6D.toInt(), 0xFF5CF2A0.toInt(), 0xFFFFD166.toInt(),
            0xFF5AB9FF.toInt(), 0xFFE27CFF.toInt(), 0xFF4FF6F2.toInt(), 0xFFC8E2D8.toInt(),
            0xFF5C6F68.toInt(), 0xFFFF838D.toInt(), 0xFF8CFFBF.toInt(), 0xFFFFE08A.toInt(),
            0xFF86CEFF.toInt(), 0xFFF0A6FF.toInt(), 0xFF8BFBF8.toInt(), 0xFFF4FFF9.toInt()
        )

        fun xterm256ToArgb(index: Int): Int {
            val i = index.coerceIn(0, 255)
            if (i < 16) return ANSI_16[i]
            if (i < 232) {
                val c = i - 16
                val r = c / 36
                val g = (c % 36) / 6
                val b = c % 6
                val rv = if (r == 0) 0 else 55 + r * 40
                val gv = if (g == 0) 0 else 55 + g * 40
                val bv = if (b == 0) 0 else 55 + b * 40
                return (0xFF shl 24) or (rv shl 16) or (gv shl 8) or bv
            }
            val gray = 8 + (i - 232) * 10
            return (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
        }
    }

    private class Cell(
        var ch: Char = ' ',
        var fg: Int = 0,
        var bg: Int = 0,
        var attr: Int = 0
    ) {
        fun reset() { ch = ' '; fg = 0; bg = 0; attr = 0 }
        fun copyFrom(other: Cell) { ch = other.ch; fg = other.fg; bg = other.bg; attr = other.attr }
    }

    private class SavedLine(
        val chars: CharArray,
        val fgs: IntArray,
        val bgs: IntArray,
        val attrs: IntArray
    )

    var rows: Int = initialRows.coerceIn(10, 120)
        private set
    var cols: Int = initialCols.coerceIn(24, 200)
        private set

    private var mainGrid = createGrid(rows, cols)
    private var altGrid = createGrid(rows, cols)
    private var useAltScreen = false
    private val scrollback = ArrayDeque<SavedLine>(maxScrollback)

    private var cursorRow = 0
    private var cursorCol = 0
    private var savedRow = 0
    private var savedCol = 0
    private var savedAltRow = 0
    private var savedAltCol = 0
    private var scrollTop = 0
    private var scrollBottom = rows - 1
    private var wrapPending = false

    private var curFg = 0
    private var curBg = 0
    private var curAttr = 0

    var cursorVisible: Boolean = true
        private set
    var appCursorKeys: Boolean = false
        private set
    var bracketedPasteMode: Boolean = false
        private set
    var mouseTrackingEnabled: Boolean = false
        private set
    var sgrMouseMode: Boolean = false
        private set
    var windowTitle: String = ""
        private set
    var lastHyperlinkUrl: String = ""
        private set

    private enum class ParseState { GROUND, ESC, CSI, OSC, OSC_ESC, CHARSET }
    private var state = ParseState.GROUND
    private val csiBuf = StringBuilder()
    private val oscBuf = StringBuilder()

    private fun createGrid(r: Int, c: Int): Array<Array<Cell>> = Array(r) { Array(c) { Cell() } }
    private fun activeGrid(): Array<Array<Cell>> = if (useAltScreen) altGrid else mainGrid

    @Synchronized
    fun reset() {
        mainGrid = createGrid(rows, cols)
        altGrid = createGrid(rows, cols)
        scrollback.clear()
        useAltScreen = false
        cursorRow = 0; cursorCol = 0; savedRow = 0; savedCol = 0
        scrollTop = 0; scrollBottom = rows - 1
        wrapPending = false
        curFg = 0; curBg = 0; curAttr = 0
        cursorVisible = true; appCursorKeys = false
        bracketedPasteMode = false; mouseTrackingEnabled = false; sgrMouseMode = false
        state = ParseState.GROUND; csiBuf.clear(); oscBuf.clear()
        windowTitle = ""; lastHyperlinkUrl = ""
    }

    @Synchronized
    fun clearAll() {
        scrollback.clear()
        val g = activeGrid()
        for (r in 0 until rows) for (c in 0 until cols) g[r][c].reset()
        cursorRow = 0; cursorCol = 0; wrapPending = false
    }

    @Synchronized
    fun resize(newRows: Int, newCols: Int) {
        val nr = newRows.coerceIn(10, 120)
        val nc = newCols.coerceIn(24, 200)
        if (nr == rows && nc == cols) return
        mainGrid = resizeGrid(mainGrid, rows, cols, nr, nc)
        altGrid = resizeGrid(altGrid, rows, cols, nr, nc)
        rows = nr; cols = nc
        scrollTop = 0; scrollBottom = rows - 1
        cursorRow = cursorRow.coerceIn(0, rows - 1)
        cursorCol = cursorCol.coerceIn(0, cols - 1)
        wrapPending = false
    }

    private fun resizeGrid(old: Array<Array<Cell>>, oldR: Int, oldC: Int, newR: Int, newC: Int): Array<Array<Cell>> {
        val next = createGrid(newR, newC)
        val copyR = minOf(oldR, newR)
        val copyC = minOf(oldC, newC)
        for (r in 0 until copyR) for (c in 0 until copyC) next[r][c].copyFrom(old[r][c])
        return next
    }

    @Synchronized
    fun formatPastePayload(text: String): String =
        if (bracketedPasteMode) "\u001B[200~$text\u001B[201~" else text

    @Synchronized
    fun formatMouseEvent(button: Int, col1Based: Int, row1Based: Int, pressed: Boolean): String {
        if (!mouseTrackingEnabled) return ""
        val c = col1Based.coerceIn(1, cols)
        val r = row1Based.coerceIn(1, rows)
        return if (sgrMouseMode) {
            "\u001B[<$button;$c;$r${if (pressed) "M" else "m"}"
        } else {
            val b = (if (pressed) button else 3) + 32
            "\u001B[M${b.toChar()}${(c + 32).toChar()}${(r + 32).toChar()}"
        }
    }

    @Synchronized
    fun feed(text: String) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when (state) {
                ParseState.GROUND -> handleGround(ch)
                ParseState.ESC -> handleEsc(ch)
                ParseState.CSI -> handleCsi(ch)
                ParseState.OSC -> handleOsc(ch)
                ParseState.OSC_ESC -> {
                    if (ch == '\\') {
                        commitOsc()
                        state = ParseState.GROUND
                    } else {
                        state = ParseState.GROUND
                        handleGround(ch)
                    }
                }
                ParseState.CHARSET -> state = ParseState.GROUND
            }
            i++
        }
    }

    private fun handleGround(ch: Char) {
        when (ch) {
            '\u001B' -> state = ParseState.ESC
            '\r' -> { cursorCol = 0; wrapPending = false }
            '\n', '\u000B', '\u000C' -> lineFeed()
            '\b' -> {
                if (wrapPending) wrapPending = false
                else if (cursorCol > 0) cursorCol--
            }
            '\t' -> {
                wrapPending = false
                cursorCol = (((cursorCol / 8) + 1) * 8).coerceAtMost(cols - 1)
            }
            '\u0007', '\u000E', '\u000F', '\u0000' -> Unit
            else -> if (ch.code >= 0x20) putChar(ch)
        }
    }

    private fun handleEsc(ch: Char) {
        when (ch) {
            '[' -> { csiBuf.clear(); state = ParseState.CSI }
            ']' -> { oscBuf.clear(); state = ParseState.OSC }
            '(', ')', '*', '+' -> state = ParseState.CHARSET
            '7' -> { savedRow = cursorRow; savedCol = cursorCol; state = ParseState.GROUND }
            '8' -> { cursorRow = savedRow.coerceIn(0, rows - 1); cursorCol = savedCol.coerceIn(0, cols - 1); wrapPending = false; state = ParseState.GROUND }
            'D' -> { lineFeed(); state = ParseState.GROUND }
            'E' -> { cursorCol = 0; lineFeed(); state = ParseState.GROUND }
            'M' -> { reverseIndex(); state = ParseState.GROUND }
            'c' -> reset()
            else -> state = ParseState.GROUND
        }
    }

    private fun handleOsc(ch: Char) {
        when (ch) {
            '\u0007' -> { commitOsc(); state = ParseState.GROUND }
            '\u001B' -> state = ParseState.OSC_ESC
            else -> if (oscBuf.length < 512) oscBuf.append(ch)
        }
    }

    private fun commitOsc() {
        val raw = oscBuf.toString()
        val semi = raw.indexOf(';')
        if (semi > 0) {
            val code = raw.substring(0, semi)
            val rest = raw.substring(semi + 1)
            when (code) {
                "0", "2" -> windowTitle = rest.trim()
                "8" -> {
                    // OSC 8 ; params ; URI
                    val secondSemi = rest.indexOf(';')
                    val url = if (secondSemi >= 0) rest.substring(secondSemi + 1).trim() else ""
                    if (url.isNotEmpty()) {
                        lastHyperlinkUrl = url
                        curAttr = curAttr or ATTR_HYPERLINK
                    } else {
                        curAttr = curAttr and ATTR_HYPERLINK.inv()
                    }
                }
            }
        }
        oscBuf.clear()
    }

    private fun handleCsi(ch: Char) {
        if (ch.code in 0x40..0x7E) {
            dispatchCsi(csiBuf.toString(), ch)
            csiBuf.clear()
            state = ParseState.GROUND
        } else if (csiBuf.length < 64) {
            csiBuf.append(ch)
        }
    }

    private fun dispatchCsi(rawParams: String, finalChar: Char) {
        val privateMode = rawParams.startsWith("?")
        val clean = if (privateMode) rawParams.removePrefix("?") else rawParams
        val params = if (clean.isEmpty()) emptyList() else clean.split(';').map { it.toIntOrNull() ?: 0 }
        fun p(idx: Int, default: Int = 1): Int {
            val v = params.getOrNull(idx) ?: return default
            return if (v == 0) default else v
        }

        if (privateMode) {
            when (finalChar) {
                'h', 'l' -> {
                    val enable = finalChar == 'h'
                    params.forEach { code ->
                        when (code) {
                            1 -> appCursorKeys = enable
                            25 -> cursorVisible = enable
                            47, 1047, 1049 -> switchAltScreen(enable, saveCursor = code == 1049)
                            1000, 1002, 1003 -> mouseTrackingEnabled = enable
                            1006 -> sgrMouseMode = enable
                            2004 -> bracketedPasteMode = enable
                        }
                    }
                }
            }
            return
        }

        when (finalChar) {
            'A' -> { cursorRow = (cursorRow - p(0)).coerceAtLeast(scrollTop); wrapPending = false }
            'B' -> { cursorRow = (cursorRow + p(0)).coerceAtMost(scrollBottom); wrapPending = false }
            'C' -> { cursorCol = (cursorCol + p(0)).coerceAtMost(cols - 1); wrapPending = false }
            'D' -> { cursorCol = (cursorCol - p(0)).coerceAtLeast(0); wrapPending = false }
            'E' -> { cursorRow = (cursorRow + p(0)).coerceAtMost(rows - 1); cursorCol = 0; wrapPending = false }
            'F' -> { cursorRow = (cursorRow - p(0)).coerceAtLeast(0); cursorCol = 0; wrapPending = false }
            'G' -> { cursorCol = (p(0) - 1).coerceIn(0, cols - 1); wrapPending = false }
            'd' -> { cursorRow = (p(0) - 1).coerceIn(0, rows - 1); wrapPending = false }
            'H', 'f' -> {
                cursorRow = (p(0, 1) - 1).coerceIn(0, rows - 1)
                cursorCol = (p(1, 1) - 1).coerceIn(0, cols - 1)
                wrapPending = false
            }
            'J' -> eraseDisplay(params.getOrNull(0) ?: 0)
            'K' -> eraseLine(params.getOrNull(0) ?: 0)
            'L' -> insertLines(p(0))
            'M' -> deleteLines(p(0))
            'P' -> deleteChars(p(0))
            '@' -> insertChars(p(0))
            'X' -> eraseChars(p(0))
            'S' -> repeat(p(0)) { scrollUpRegion(scrollTop, scrollBottom) }
            'T' -> repeat(p(0)) { scrollDownRegion(scrollTop, scrollBottom) }
            'r' -> {
                val top = (p(0, 1) - 1).coerceIn(0, rows - 1)
                val bot = (p(1, rows) - 1).coerceIn(top, rows - 1)
                scrollTop = top; scrollBottom = bot; cursorRow = 0; cursorCol = 0; wrapPending = false
            }
            's' -> { savedRow = cursorRow; savedCol = cursorCol }
            'u' -> { cursorRow = savedRow.coerceIn(0, rows - 1); cursorCol = savedCol.coerceIn(0, cols - 1); wrapPending = false }
            'm' -> applySgr(if (params.isEmpty()) listOf(0) else params)
        }
    }

    private fun switchAltScreen(enable: Boolean, saveCursor: Boolean) {
        if (enable == useAltScreen) return
        if (enable) {
            if (saveCursor) { savedAltRow = cursorRow; savedAltCol = cursorCol }
            useAltScreen = true
            altGrid = createGrid(rows, cols)
            cursorRow = 0; cursorCol = 0
        } else {
            useAltScreen = false
            if (saveCursor) {
                cursorRow = savedAltRow.coerceIn(0, rows - 1)
                cursorCol = savedAltCol.coerceIn(0, cols - 1)
            }
        }
        scrollTop = 0; scrollBottom = rows - 1; wrapPending = false
    }

    private fun putChar(ch: Char) {
        val wide = isDoubleWidth(ch)
        if (wrapPending || (wide && cursorCol == cols - 1)) {
            cursorCol = 0
            lineFeed()
            wrapPending = false
        }
        val row = activeGrid()[cursorRow]
        val cell = row[cursorCol]
        cell.ch = ch
        cell.fg = curFg
        cell.bg = curBg
        cell.attr = curAttr
        if (wide && cursorCol + 1 < cols) {
            val cont = row[cursorCol + 1]
            cont.ch = ' '
            cont.fg = curFg
            cont.bg = curBg
            cont.attr = ATTR_WIDE_CONT
            if (cursorCol + 1 == cols - 1) wrapPending = true else cursorCol += 2
        } else if (cursorCol == cols - 1) {
            wrapPending = true
        } else {
            cursorCol++
        }
    }

    private fun lineFeed() {
        wrapPending = false
        if (cursorRow == scrollBottom) scrollUpRegion(scrollTop, scrollBottom)
        else if (cursorRow < rows - 1) cursorRow++
    }

    private fun reverseIndex() {
        wrapPending = false
        if (cursorRow == scrollTop) scrollDownRegion(scrollTop, scrollBottom)
        else if (cursorRow > 0) cursorRow--
    }

    private fun scrollUpRegion(top: Int, bottom: Int) {
        val g = activeGrid()
        if (!useAltScreen && top == 0) {
            val evicted = g[0]
            if (scrollback.size >= maxScrollback) scrollback.removeFirst()
            scrollback.addLast(
                SavedLine(
                    chars = CharArray(cols) { evicted[it].ch },
                    fgs = IntArray(cols) { evicted[it].fg },
                    bgs = IntArray(cols) { evicted[it].bg },
                    attrs = IntArray(cols) { evicted[it].attr }
                )
            )
        }
        for (r in top until bottom) for (c in 0 until cols) g[r][c].copyFrom(g[r + 1][c])
        for (c in 0 until cols) g[bottom][c].reset()
    }

    private fun scrollDownRegion(top: Int, bottom: Int) {
        val g = activeGrid()
        for (r in bottom downTo top + 1) for (c in 0 until cols) g[r][c].copyFrom(g[r - 1][c])
        for (c in 0 until cols) g[top][c].reset()
    }

    private fun eraseDisplay(mode: Int) {
        val g = activeGrid()
        when (mode) {
            0 -> {
                for (c in cursorCol until cols) g[cursorRow][c].reset()
                for (r in cursorRow + 1 until rows) for (c in 0 until cols) g[r][c].reset()
            }
            1 -> {
                for (r in 0 until cursorRow) for (c in 0 until cols) g[r][c].reset()
                for (c in 0..cursorCol) g[cursorRow][c].reset()
            }
            2, 3 -> {
                for (r in 0 until rows) for (c in 0 until cols) g[r][c].reset()
                if (mode == 3 && !useAltScreen) scrollback.clear()
            }
        }
    }

    private fun eraseLine(mode: Int) {
        val g = activeGrid()
        when (mode) {
            0 -> for (c in cursorCol until cols) g[cursorRow][c].reset()
            1 -> for (c in 0..cursorCol) g[cursorRow][c].reset()
            2 -> for (c in 0 until cols) g[cursorRow][c].reset()
        }
    }

    private fun insertLines(count: Int) {
        if (cursorRow < scrollTop || cursorRow > scrollBottom) return
        repeat(count.coerceAtMost(scrollBottom - cursorRow + 1)) { scrollDownRegion(cursorRow, scrollBottom) }
    }

    private fun deleteLines(count: Int) {
        if (cursorRow < scrollTop || cursorRow > scrollBottom) return
        repeat(count.coerceAtMost(scrollBottom - cursorRow + 1)) { scrollUpRegion(cursorRow, scrollBottom) }
    }

    private fun deleteChars(count: Int) {
        val row = activeGrid()[cursorRow]
        val n = count.coerceAtMost(cols - cursorCol)
        for (c in cursorCol until cols - n) row[c].copyFrom(row[c + n])
        for (c in cols - n until cols) row[c].reset()
    }

    private fun insertChars(count: Int) {
        val row = activeGrid()[cursorRow]
        val n = count.coerceAtMost(cols - cursorCol)
        for (c in cols - 1 downTo cursorCol + n) row[c].copyFrom(row[c - n])
        for (c in cursorCol until (cursorCol + n).coerceAtMost(cols)) row[c].reset()
    }

    private fun eraseChars(count: Int) {
        val row = activeGrid()[cursorRow]
        val end = (cursorCol + count).coerceAtMost(cols)
        for (c in cursorCol until end) row[c].reset()
    }

    private fun applySgr(params: List<Int>) {
        var i = 0
        while (i < params.size) {
            when (val code = params[i]) {
                0 -> { curFg = 0; curBg = 0; curAttr = curAttr and ATTR_HYPERLINK }
                1 -> curAttr = curAttr or ATTR_BOLD
                2 -> curAttr = curAttr or ATTR_DIM
                3 -> curAttr = curAttr or ATTR_ITALIC
                4 -> curAttr = curAttr or ATTR_UNDERLINE
                7 -> curAttr = curAttr or ATTR_INVERSE
                22 -> curAttr = curAttr and (ATTR_BOLD or ATTR_DIM).inv()
                23 -> curAttr = curAttr and ATTR_ITALIC.inv()
                24 -> curAttr = curAttr and ATTR_UNDERLINE.inv()
                27 -> curAttr = curAttr and ATTR_INVERSE.inv()
                in 30..37 -> curFg = ANSI_16[code - 30]
                39 -> curFg = 0
                in 40..47 -> curBg = ANSI_16[code - 40]
                49 -> curBg = 0
                in 90..97 -> curFg = ANSI_16[code - 90 + 8]
                in 100..107 -> curBg = ANSI_16[code - 100 + 8]
                38, 48 -> {
                    val isFg = code == 38
                    val mode = params.getOrNull(i + 1)
                    if (mode == 5 && i + 2 < params.size) {
                        val color = xterm256ToArgb(params[i + 2])
                        if (isFg) curFg = color else curBg = color
                        i += 2
                    } else if (mode == 2 && i + 4 < params.size) {
                        val r = params[i + 2].coerceIn(0, 255)
                        val g = params[i + 3].coerceIn(0, 255)
                        val b = params[i + 4].coerceIn(0, 255)
                        val color = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                        if (isFg) curFg = color else curBg = color
                        i += 4
                    }
                }
            }
            i++
        }
    }

    @Synchronized
    fun isAltScreenActive(): Boolean = useAltScreen

    @Synchronized
    fun getPlainText(): String {
        val sb = StringBuilder()
        if (!useAltScreen) {
            scrollback.forEach { line ->
                var end = line.chars.size
                while (end > 0 && line.chars[end - 1] == ' ') end--
                for (c in 0 until end) {
                    if ((line.attrs[c] and ATTR_WIDE_CONT) == 0) sb.append(line.chars[c])
                }
                sb.append('\n')
            }
        }
        val g = activeGrid()
        var lastRow = rows - 1
        while (lastRow > 0 && g[lastRow].all { it.ch == ' ' }) lastRow--
        for (r in 0..lastRow) {
            var end = cols
            while (end > 0 && g[r][end - 1].ch == ' ') end--
            for (c in 0 until end) {
                if ((g[r][c].attr and ATTR_WIDE_CONT) == 0) sb.append(g[r][c].ch)
            }
            if (r < lastRow) sb.append('\n')
        }
        return sb.toString()
    }

    @Synchronized
    fun renderAnnotatedString(
        defaultFg: Color,
        defaultBg: Color,
        cursorBg: Color,
        showCursor: Boolean,
        includeScrollback: Boolean = true
    ): AnnotatedString {
        val builder = AnnotatedString.Builder()

        fun appendStyledLine(
            length: Int,
            isActiveCursorRow: Boolean,
            charAt: (Int) -> Char,
            fgAt: (Int) -> Int,
            bgAt: (Int) -> Int,
            attrAt: (Int) -> Int
        ) {
            var runStart = 0
            var runFg = 0; var runBg = 0; var runAttr = 0; var runIsCursor = false

            fun flush(endExclusive: Int) {
                if (endExclusive <= runStart) return
                val hasCustomStyle = runFg != 0 || runBg != 0 || runAttr != 0 || runIsCursor
                if (hasCustomStyle) {
                    val inverse = (runAttr and ATTR_INVERSE) != 0
                    val baseFg = if (runFg != 0) Color(runFg) else defaultFg
                    val baseBg = if (runBg != 0) Color(runBg) else Color.Unspecified
                    val resolvedFg = when {
                        runIsCursor -> defaultBg
                        inverse -> if (baseBg != Color.Unspecified) baseBg else defaultBg
                        else -> if ((runAttr and ATTR_DIM) != 0) baseFg.copy(alpha = 0.62f) else baseFg
                    }
                    val resolvedBg = when {
                        runIsCursor -> cursorBg
                        inverse -> baseFg
                        else -> baseBg
                    }
                    val underline = (runAttr and (ATTR_UNDERLINE or ATTR_HYPERLINK)) != 0
                    builder.pushStyle(
                        SpanStyle(
                            color = resolvedFg,
                            background = resolvedBg,
                            fontWeight = if ((runAttr and ATTR_BOLD) != 0) FontWeight.Bold else null,
                            fontStyle = if ((runAttr and ATTR_ITALIC) != 0) FontStyle.Italic else null,
                            textDecoration = if (underline) TextDecoration.Underline else null
                        )
                    )
                    for (c in runStart until endExclusive) {
                        if ((attrAt(c) and ATTR_WIDE_CONT) == 0) builder.append(charAt(c))
                    }
                    builder.pop()
                } else {
                    for (c in runStart until endExclusive) {
                        if ((attrAt(c) and ATTR_WIDE_CONT) == 0) builder.append(charAt(c))
                    }
                }
            }

            for (c in 0 until length) {
                val isCur = isActiveCursorRow && showCursor && cursorVisible && c == cursorCol
                val fg = fgAt(c); val bg = bgAt(c); val attr = attrAt(c)
                if (c == 0) {
                    runFg = fg; runBg = bg; runAttr = attr; runIsCursor = isCur
                } else if (fg != runFg || bg != runBg || attr != runAttr || isCur != runIsCursor) {
                    flush(c)
                    runStart = c
                    runFg = fg; runBg = bg; runAttr = attr; runIsCursor = isCur
                }
            }
            flush(length)
        }

        if (includeScrollback && !useAltScreen) {
            scrollback.forEach { line ->
                var end = line.chars.size
                while (end > 0 && line.chars[end - 1] == ' ' && line.bgs[end - 1] == 0) end--
                if (end > 0) {
                    appendStyledLine(end, false, { line.chars[it] }, { line.fgs[it] }, { line.bgs[it] }, { line.attrs[it] })
                }
                builder.append('\n')
            }
        }

        val g = activeGrid()
        var lastRow = rows - 1
        if (!useAltScreen) {
            while (lastRow > cursorRow && g[lastRow].all { it.ch == ' ' && it.bg == 0 }) lastRow--
        }
        for (r in 0..lastRow) {
            val isCurRow = r == cursorRow
            val end = if (useAltScreen) cols else {
                var e = cols
                while (e > 0 && g[r][e - 1].ch == ' ' && g[r][e - 1].bg == 0) e--
                if (isCurRow) maxOf(e, (cursorCol + 1).coerceAtMost(cols)) else e
            }
            if (end > 0) {
                appendStyledLine(end, isCurRow, { g[r][it].ch }, { g[r][it].fg }, { g[r][it].bg }, { g[r][it].attr })
            }
            if (r < lastRow) builder.append('\n')
        }
        return builder.toAnnotatedString()
    }
}
