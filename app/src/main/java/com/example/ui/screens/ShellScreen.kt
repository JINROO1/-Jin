package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.LinuxEnvDiagnostics
import com.example.engine.PtyMode
import com.example.engine.PtyUiState
import com.example.engine.Vt100TerminalBuffer
import com.example.ui.PtyTabInfo
import com.example.ui.components.CrtScreenOverlay
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ShellScreen(
    ptyState: PtyUiState,
    terminalBuffer: Vt100TerminalBuffer,
    diag: LinuxEnvDiagnostics?,
    onStart: (PtyMode) -> Boolean,
    onStop: () -> Unit,
    onSendLine: (String) -> Unit,
    onSendRaw: (String) -> Unit,
    onSendArrow: (Char) -> Unit,
    onResize: (Int, Int) -> Unit,
    onClear: () -> Unit,
    onCopy: (String, String) -> Unit,
    ptyTabs: List<PtyTabInfo> = emptyList(),
    activeTabId: String = "",
    onSelectTab: (String) -> Unit = {},
    onNewTab: () -> Unit = {},
    onCloseTab: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = PiTheme.palette
    val fx = PiTheme.fx
    var lineInput by remember { mutableStateOf("") }
    var cursorBlink by remember { mutableStateOf(true) }
    var fontZoom by remember { mutableFloatStateOf(1f) }
    val scrollState = rememberScrollState()
    val hScrollState = rememberScrollState()
    val inputBringIntoView = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(ptyState.running) {
        if (!ptyState.running) {
            cursorBlink = false
            return@LaunchedEffect
        }
        while (true) {
            cursorBlink = true
            delay(560L)
            cursorBlink = false
            delay(560L)
        }
    }

    LaunchedEffect(ptyState.renderTick, ptyState.altScreenActive) {
        if (!ptyState.altScreenActive) {
            scrollState.scrollTo(scrollState.maxValue)
        } else {
            scrollState.scrollTo(0)
            hScrollState.scrollTo(0)
        }
    }

    val rendered = remember(ptyState.renderTick, cursorBlink, palette.priBright, palette.bg1, palette.pri) {
        terminalBuffer.renderAnnotatedString(
            defaultFg = palette.priBright,
            defaultBg = palette.bg1,
            cursorBg = palette.pri,
            showCursor = ptyState.running && cursorBlink,
            includeScrollback = !ptyState.altScreenActive
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(18.dp))
            .background(palette.surface)
            .border(1.dp, palette.pri.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
    ) {
        // Barra de pestañas multi-sesión PTY
        if (ptyTabs.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.bg0.copy(alpha = 0.85f))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                ptyTabs.forEach { tab ->
                    val isSelected = tab.id == activeTabId
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (isSelected) palette.pri.copy(alpha = 0.16f) else palette.surface)
                            .border(1.dp, if (isSelected) palette.pri else palette.border, RoundedCornerShape(7.dp))
                            .clickable { onSelectTab(tab.id) }
                            .testTag("pty_tab_${tab.id}")
                            .padding(start = 9.dp, end = if (ptyTabs.size > 1) 4.dp else 9.dp, top = 4.dp, bottom = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (tab.running) palette.accents.green else palette.faint)
                        )
                        Text(
                            text = tab.label,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) palette.priBright else palette.dim,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (ptyTabs.size > 1) {
                            Text(
                                text = "×",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                color = palette.dim,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable { onCloseTab(tab.id) }
                                    .testTag("pty_tab_close_${tab.id}")
                                    .padding(horizontal = 4.dp)
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(7.dp))
                        .background(palette.surface)
                        .border(1.dp, palette.pri.copy(alpha = 0.35f), RoundedCornerShape(7.dp))
                        .clickable(onClick = onNewTab)
                        .testTag("pty_new_tab_btn")
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("+", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = palette.pri)
                }
            }
            HorizontalDivider(color = palette.border)
        }

        // Cabecera PTY
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.overlay.copy(alpha = 0.72f))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(if (ptyState.running) palette.accents.green else palette.accents.amber)
            )
            Text(
                text = "VT100",
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = palette.pri
            )
            if (ptyState.altScreenActive) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.accents.violet.copy(alpha = 0.2f))
                        .border(1.dp, palette.accents.violet.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Text("ALT", fontFamily = JetBrainsMonoFamily, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = palette.accents.violet)
                }
            }
            PtyMode.entries.forEach { m ->
                val locked = (m == PtyMode.CHROOT_ROOT && diag?.hasRoot != true) ||
                    (m == PtyMode.PROOT_LINUX && diag?.rootfsInstalled != true)
                val active = ptyState.mode == m && ptyState.running
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (active) palette.pri.copy(alpha = 0.16f) else palette.bg1)
                        .border(
                            1.dp,
                            when {
                                active -> palette.pri
                                locked -> palette.accents.amber.copy(alpha = 0.35f)
                                else -> palette.border
                            },
                            RoundedCornerShape(7.dp)
                        )
                        .clickable { onStart(m) }
                        .testTag("pty_mode_${m.key}")
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = m.key,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) palette.pri else if (locked) palette.accents.amber else palette.dim,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            if (ptyState.running) {
                PtyHeaderBtn("■ stop", palette.accents.red, "pty_stop_btn", onStop)
            }
            PtyHeaderBtn("⌫", palette.dim, "pty_clear_btn", onClear)
            PtyHeaderBtn("⧉", palette.dim, "pty_copy_btn") {
                onCopy("salida PTY", terminalBuffer.getPlainText())
            }
        }
        HorizontalDivider(color = palette.border)

        // Estado + título OSC
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.bg0.copy(alpha = 0.6f))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (ptyState.title.isNotBlank()) "${ptyState.title} · ${ptyState.statusLine}" else ptyState.statusLine,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = palette.dim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            val linkUrl = ptyState.lastHyperlinkUrl
            if (linkUrl.startsWith("https://") || linkUrl.startsWith("http://")) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.accents.cyan.copy(alpha = 0.14f))
                        .border(1.dp, palette.accents.cyan.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                        .clickable {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(linkUrl)))
                            }
                        }
                        .testTag("pty_osc8_link_chip")
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "↗ enlace",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.accents.cyan
                    )
                }
            }
            if (ptyState.mouseTrackingEnabled) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.accents.amber.copy(alpha = 0.16f))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Text("MOUSE", fontFamily = JetBrainsMonoFamily, fontSize = 9.sp, color = palette.accents.amber)
                }
            }
            if (kotlin.math.abs(fontZoom - 1f) > 0.03f) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(5.dp))
                        .background(palette.surface)
                        .border(1.dp, palette.pri.copy(alpha = 0.4f), RoundedCornerShape(5.dp))
                        .clickable { fontZoom = 1f }
                        .testTag("pty_zoom_reset_chip")
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${(fontZoom * 100).toInt()}%",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        color = palette.pri,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            Text(
                text = "${ptyState.cols}×${ptyState.rows}",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = palette.faint,
                maxLines = 1,
                softWrap = false
            )
        }

        // Consola VT100/xterm-256color con cálculo dinámico de filas/columnas + pinch-to-zoom + mouse SGR
        val baseTermFontSp = (fx.fontSizeSp - 1.5f).coerceIn(10f, 16f)
        val termFontSp = (baseTermFontSp * fontZoom).coerceIn(8.5f, 22f)
        val termLineSp = termFontSp * 1.24f
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(6.dp)
                .clip(RoundedCornerShape(fx.curvatureDp.dp))
                .background(palette.bg1)
                .border(1.dp, palette.border.copy(alpha = 0.7f), RoundedCornerShape(fx.curvatureDp.dp))
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        if (zoom != 1f) {
                            fontZoom = (fontZoom * zoom).coerceIn(0.75f, 1.6f)
                        }
                    }
                }
        ) {
            val charW = with(density) { (termFontSp * 0.605f).sp.toPx() }.coerceAtLeast(1f)
            val lineH = with(density) { termLineSp.sp.toPx() }.coerceAtLeast(1f)
            val padXPx = with(density) { 8.dp.toPx() }
            val padYPx = with(density) { 7.dp.toPx() }
            val widthPx = with(density) { maxWidth.toPx() } - with(density) { 16.dp.toPx() }
            val heightPx = with(density) { maxHeight.toPx() } - with(density) { 14.dp.toPx() }
            val calcCols = (widthPx / charW).toInt().coerceIn(30, 180)
            val calcRows = (heightPx / lineH).toInt().coerceIn(12, 90)
            LaunchedEffect(calcCols, calcRows) {
                if (calcCols != ptyState.cols || calcRows != ptyState.rows) {
                    onResize(calcRows, calcCols)
                }
            }

            SelectionContainer {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .horizontalScroll(hScrollState)
                        .then(
                            if (ptyState.mouseTrackingEnabled) {
                                Modifier.pointerInput(charW, lineH, ptyState.cols, ptyState.rows) {
                                    detectTapGestures { offset ->
                                        val col1 = (((offset.x - padXPx) / charW).toInt() + 1).coerceIn(1, ptyState.cols)
                                        val row1 = (((offset.y - padYPx) / lineH).toInt() + 1).coerceIn(1, ptyState.rows)
                                        val down = terminalBuffer.formatMouseEvent(0, col1, row1, true)
                                        val up = terminalBuffer.formatMouseEvent(0, col1, row1, false)
                                        if (down.isNotEmpty()) onSendRaw(down + up)
                                    }
                                }
                            } else Modifier
                        )
                        .padding(horizontal = 8.dp, vertical = 7.dp)
                ) {
                    if (rendered.text.isEmpty() && !ptyState.running) {
                        Text(
                            text = "Pulsa «sh», «proot» o «chroot» para abrir una terminal real VT100/xterm-256color.\n" +
                                "Soporta ANSI 16/256/truecolor, pantalla alternativa (vim, nano, htop, less), scrollback,\n" +
                                "pestañas múltiples (+), ratón SGR, enlaces OSC 8 y zoom con pellizco.\n" +
                                "Para «proot»/«chroot» instala Alpine 3.21 o Ubuntu 24.04 en «entorno».",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = termFontSp.sp,
                            lineHeight = termLineSp.sp,
                            color = palette.faint
                        )
                    } else {
                        Text(
                            text = rendered,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = termFontSp.sp,
                            lineHeight = termLineSp.sp,
                            softWrap = false,
                            color = palette.priBright
                        )
                    }
                }
            }
            CrtScreenOverlay(modifier = Modifier.fillMaxSize())
        }

        // Teclado auxiliar rápido para terminal móvil (con teclas VT100)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val keys: List<Pair<String, () -> Unit>> = listOf(
                "ESC" to { onSendRaw("\u001B") },
                "TAB" to { onSendRaw("\t") },
                "^C" to { onSendRaw("\u0003") },
                "^D" to { onSendRaw("\u0004") },
                "^Z" to { onSendRaw("\u001A") },
                "^L" to { onSendRaw("\u000C") },
                "↑" to { onSendArrow('A') },
                "↓" to { onSendArrow('B') },
                "←" to { onSendArrow('D') },
                "→" to { onSendArrow('C') },
                "/" to { onSendRaw("/") },
                "-" to { onSendRaw("-") },
                "|" to { onSendRaw("|") },
                "~" to { onSendRaw("~") },
                "⎘" to {
                    val clip = clipboard.getText()?.text.orEmpty()
                    if (clip.isNotEmpty()) {
                        if (!ptyState.running) onStart(ptyState.mode)
                        onSendRaw(terminalBuffer.formatPastePayload(clip))
                    }
                },
                ":wq" to { onSendRaw("\u001B:wq\r") }
            )
            keys.forEach { (label, action) ->
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(7.dp))
                        .background(palette.bg0)
                        .border(1.dp, palette.border, RoundedCornerShape(7.dp))
                        .clickable(onClick = action)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = if (label == "^C") palette.accents.red else palette.pri,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Campo de entrada PTY siempre visible sobre el teclado
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .bringIntoViewRequester(inputBringIntoView)
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(palette.bg0)
                .border(1.dp, palette.pri.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("$", color = palette.pri, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold)
            BasicTextField(
                value = lineInput,
                onValueChange = { lineInput = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = palette.priBright,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 13.sp
                ),
                cursorBrush = SolidColor(palette.pri),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    val ready = ptyState.running || onStart(ptyState.mode)
                    if (ready) {
                        onSendLine(lineInput)
                        lineInput = ""
                    }
                }),
                modifier = Modifier
                    .weight(1f)
                    .testTag("pty_command_input")
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown || !ptyState.running) return@onPreviewKeyEvent false
                        val ctrl = ev.isCtrlPressed
                        val alt = ev.isAltPressed
                        when {
                            ctrl && ev.key == Key.C -> { onSendRaw("\u0003"); true }
                            ctrl && ev.key == Key.D -> { onSendRaw("\u0004"); true }
                            ctrl && ev.key == Key.Z -> { onSendRaw("\u001A"); true }
                            ctrl && ev.key == Key.L -> { onSendRaw("\u000C"); true }
                            ctrl && ev.key == Key.A -> { onSendRaw("\u0001"); true }
                            ctrl && ev.key == Key.E -> { onSendRaw("\u0005"); true }
                            ctrl && ev.key == Key.K -> { onSendRaw("\u000B"); true }
                            ctrl && ev.key == Key.U -> { onSendRaw("\u0015"); true }
                            ctrl && ev.key == Key.W -> { onSendRaw("\u0017"); true }
                            ctrl && ev.key == Key.R -> { onSendRaw("\u0012"); true }
                            alt && ev.key == Key.DirectionLeft -> { onSendRaw("\u001Bb"); true }
                            alt && ev.key == Key.DirectionRight -> { onSendRaw("\u001Bf"); true }
                            ev.key == Key.Escape -> { onSendRaw("\u001B"); true }
                            ev.key == Key.DirectionUp -> { onSendArrow('A'); true }
                            ev.key == Key.DirectionDown -> { onSendArrow('B'); true }
                            ev.key == Key.MoveHome -> { onSendRaw("\u001B[H"); true }
                            ev.key == Key.MoveEnd -> { onSendRaw("\u001B[F"); true }
                            ev.key == Key.PageUp -> { onSendRaw("\u001B[5~"); true }
                            ev.key == Key.PageDown -> { onSendRaw("\u001B[6~"); true }
                            else -> false
                        }
                    }
                    .onFocusEvent { ev ->
                        if (ev.isFocused) {
                            scope.launch { inputBringIntoView.bringIntoView() }
                        }
                    },
                decorationBox = { inner ->
                    if (lineInput.isEmpty()) {
                        Text(
                            text = if (ptyState.running) "comando para ${ptyState.mode.label}…" else "inicia sesión o escribe un comando…",
                            color = palette.faint,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    inner()
                }
            )
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.pri)
                    .clickable {
                        val ready = ptyState.running || onStart(ptyState.mode)
                        if (ready) {
                            onSendLine(lineInput)
                            lineInput = ""
                        }
                    }
                    .testTag("pty_send_button")
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("↵", color = palette.bg0, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun PtyHeaderBtn(label: String, color: Color, tag: String, onClick: () -> Unit) {
    val palette = PiTheme.palette
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(7.dp))
            .background(palette.bg1)
            .border(1.dp, palette.border, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = color, maxLines = 1, softWrap = false)
    }
}
