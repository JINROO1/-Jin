package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.BadgeKind
import com.example.engine.PiMode
import com.example.engine.PiSoundSynth
import com.example.engine.PiUiState
import com.example.engine.defaultFileRows
import com.example.ui.components.BlinkingCursor
import com.example.ui.components.BrailleSpinner
import com.example.ui.components.IndeterminateSweepBar
import com.example.ui.components.PhosphorKbd
import com.example.ui.components.PiActionChip
import com.example.ui.components.PulseDots
import com.example.ui.components.StatusBadge
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme
import com.example.ui.theme.SpaceGroteskFamily
import com.example.ui.theme.toHexString

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TokensScreen(
    onCopyHex: (String, String) -> Unit
) {
    val p = PiTheme.palette
    val surfaceTokens = listOf(
        Triple("bg0", p.bg0, "fondo de página"),
        Triple("bg1", p.bg1, "fondo de terminal"),
        Triple("surface", p.surface, "paneles y tarjetas"),
        Triple("overlay", p.overlay, "paleta · popups"),
        Triple("border", p.border, "bordes y divisores"),
        Triple("pri", p.pri, "voz del agente"),
        Triple("priBright", p.priBright, "énfasis · input"),
        Triple("priDim", p.priDim, "bordes activos"),
        Triple("text", p.text, "texto principal"),
        Triple("dim", p.dim, "texto secundario"),
        Triple("faint", p.faint, "metadatos · gutters")
    )
    val accentTokens = listOf(
        Triple("green", p.accents.green, "✔ éxito · tests ok"),
        Triple("amber", p.accents.amber, "⚠ permisos · atención"),
        Triple("red", p.accents.red, "✖ error · destructivo"),
        Triple("cyan", p.accents.cyan, "ℹ info · diffs"),
        Triple("magenta", p.accents.magenta, "keywords · usuario"),
        Triple("violet", p.accents.violet, "git · macros · plan"),
        Triple("blue", p.accents.blue, "rutas · enlaces")
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionHeader("01", "Tokens de color", "El color nunca es decoración: pri es la voz del agente, amber pide atención, red es destructivo, cyan informa. Toca cualquier token para copiar su hex.")

        SubHeader("superficie y fósforo")
        FlowRow(
            maxItemsInEachRow = 3,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            surfaceTokens.forEach { (name, color, role) ->
                TokenCard(
                    name = name,
                    color = color,
                    role = role,
                    modifier = Modifier.weight(1f, fill = true),
                    onClick = { onCopyHex(color.toHexString(), color.toHexString()) }
                )
            }
        }

        SubHeader("acentos y semántica")
        FlowRow(
            maxItemsInEachRow = 2,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            accentTokens.forEach { (name, color, role) ->
                TokenCard(
                    name = name,
                    color = color,
                    role = role,
                    modifier = Modifier.weight(1f, fill = true),
                    onClick = { onCopyHex(color.toHexString(), color.toHexString()) }
                )
            }
        }

        SubHeader("mapa ansi-16 · fallback sin truecolor")
        FlowRow(
            maxItemsInEachRow = 4,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            p.ansi16().forEachIndexed { idx, (label, color) ->
                val hex = color.toHexString()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(p.surface)
                        .border(1.dp, p.border, RoundedCornerShape(9.dp))
                        .clickable { onCopyHex(hex, hex) }
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(20.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(color)
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(4.dp))
                    )
                    Text("$idx · ${label.substringBefore(" ")}", fontFamily = JetBrainsMonoFamily, fontSize = 9.5.sp, color = p.dim, maxLines = 1)
                    Text(hex, fontFamily = JetBrainsMonoFamily, fontSize = 9.5.sp, color = p.faint)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun TokenCard(
    name: String,
    color: Color,
    role: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val p = PiTheme.palette
    val hex = color.toHexString()
    Column(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(11.dp))
            .background(p.surface)
            .border(1.dp, p.border, RoundedCornerShape(11.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .background(color)
        )
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(name, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 11.sp, color = p.text, maxLines = 1)
            Text(hex, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = p.pri)
            Text(role, fontFamily = JetBrainsMonoFamily, fontSize = 9.5.sp, color = p.faint, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComponentsScreen(
    state: PiUiState,
    onToggleMode: () -> Unit,
    onToggleTask: (String) -> Unit,
    onToast: (String, String) -> Unit,
    onCopy: (String, String) -> Unit
) {
    val p = PiTheme.palette
    var demoEcho by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionHeader("02", "Componentes", "Cada pieza de la TUI, viva y con el tema aplicado. Estados de herramienta, permisos, progreso, alertas y cursores con feedback <100ms.")

        // Botones
        RefCard("botones") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PiActionChip("▶ ejecutar tests", p.bg0, p.pri, p.pri, "demo_run_tests") {
                    PiSoundSynth.chime()
                    onToast("7/7 tests en verde · 0.42s", "✔")
                }
                PiActionChip("⧉ ver diff", p.pri, Color.Transparent, p.priDim, "demo_copy_diff") {
                    onCopy("diff de ejemplo", "@@ -41,8 +41,15 @@ build_args")
                }
                PiActionChip("✕ cancelar", p.accents.red, p.accents.red.copy(alpha = 0.14f), p.accents.red.copy(alpha = 0.45f), "demo_cancel") {
                    PiSoundSynth.err()
                    onToast("acción cancelada", "✕")
                }
            }
        }

        // Badges y modo
        RefCard("estados y badges") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusBadge("✔ ok", BadgeKind.OK)
                StatusBadge("running", BadgeKind.RUN)
                StatusBadge("✖ error", BadgeKind.ERR)
                StatusBadge("+9 −2", BadgeKind.DIFF)
                StatusBadge("plan", BadgeKind.INFO)
            }
            val modeColor = com.example.ui.components.extAccentColor(state.activeModeAccent, p)
            val modeIcon = state.activeExtMode?.icon ?: "●"
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(6.dp))
                        .background(modeColor.copy(alpha = 0.12f))
                        .border(1.dp, modeColor.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                        .clickable(onClick = onToggleMode)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text("$modeIcon ${state.activeModeLabel}", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = modeColor)
                }
                Text("← clicable, alterna modos activos", fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, color = p.faint)
            }
        }

        // Progreso y tareas interactivas
        RefCard("progreso y tareas") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("contexto", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = p.faint)
                Text("${state.contextPercent}% · 128k", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = p.pri)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(9.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(p.border)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(state.contextPercent / 100f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Brush.horizontalGradient(listOf(p.pri, p.accents.cyan)))
                )
            }
            state.demoTasks.forEach { task ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clickable { onToggleTask(task.id) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (task.done) p.pri else Color.Transparent)
                            .border(1.dp, if (task.done) p.pri else p.priDim, RoundedCornerShape(5.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (task.done) {
                            Text("✔", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = p.bg0)
                        }
                    }
                    Text(
                        text = task.label,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        color = if (task.done) p.faint else p.dim,
                        textDecoration = if (task.done) TextDecoration.LineThrough else TextDecoration.None
                    )
                }
            }
            IndeterminateSweepBar(modifier = Modifier.fillMaxWidth())
        }

        // Alertas semánticas
        RefCard("alertas semánticas") {
            SemanticAlert("✔", "7/7 tests en verde · sin regresiones", p.accents.green)
            SemanticAlert("⚠", "bind omitido: /sdcard sin permisos", p.accents.amber)
            SemanticAlert("✖", "proot salió con código 137 (oom)", p.accents.red)
            SemanticAlert("ℹ", "contexto al 82% — sugerencia: /compact", p.accents.cyan)
        }

        // Tabla de archivos
        RefCard("tabla de archivos") {
            Row(modifier = Modifier.fillMaxWidth()) {
                Text("archivo", color = p.faint, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, modifier = Modifier.weight(1.8f))
                Text("Δ", color = p.faint, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, modifier = Modifier.weight(0.7f))
                Text("estado", color = p.faint, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
            }
            HorizontalDivider(color = p.border)
            defaultFileRows.forEach { row ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.path, color = p.accents.cyan, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, modifier = Modifier.weight(1.8f))
                    Text(row.delta, color = if (row.isRunning) p.dim else p.accents.green, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, modifier = Modifier.weight(0.7f))
                    if (row.isRunning) StatusBadge("run", BadgeKind.RUN) else StatusBadge("✔", BadgeKind.OK)
                }
            }
        }

        // Diff unificado
        RefCard("diff unificado") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(p.bg0)
                    .horizontalScroll(rememberScrollState())
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text("@@ −41,8 +41,15 @@ build_args", color = p.accents.cyan, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
                Text("−  args.push(format!(\"--bind={}\", path));", color = Color(0xFFFF9D97), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, modifier = Modifier.background(p.accents.red.copy(alpha = 0.12f)).padding(horizontal = 4.dp))
                Text("+  let real = resolve_android_path(path, sdk);", color = Color(0xFF8DFFBE), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, modifier = Modifier.background(p.accents.green.copy(alpha = 0.12f)).padding(horizontal = 4.dp))
                Text("+  args.push(format!(\"--bind={}={}\", real, path));", color = Color(0xFF8DFFBE), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, modifier = Modifier.background(p.accents.green.copy(alpha = 0.12f)).padding(horizontal = 4.dp))
                Text("   args.push(\"--kill-on-exit\".into());", color = p.dim, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
            }
        }

        // Spinners y cursores
        RefCard("spinners y cursores") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SpinnerSample("braille") { BrailleSpinner(p.pri, 18f) }
                SpinnerSample("pulso") { PulseDots(p.accents.amber) }
                SpinnerSample("cursor") { BlinkingCursor(p.pri) }
                SpinnerSample("barrido") { IndeterminateSweepBar(modifier = Modifier.width(66.dp)) }
            }
        }

        // Entrada y teclado
        RefCard("entrada y teclado") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(p.bg1)
                    .border(1.dp, p.border, RoundedCornerShape(9.dp))
                    .padding(horizontal = 11.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("❯", color = p.pri, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold)
                BasicTextField(
                    value = demoEcho,
                    onValueChange = {
                        if (it.length > demoEcho.length) PiSoundSynth.key()
                        demoEcho = it
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = p.priBright, fontFamily = JetBrainsMonoFamily, fontSize = 12.5.sp),
                    cursorBrush = SolidColor(p.pri),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (demoEcho.isNotBlank()) {
                            onToast("eco: «${demoEcho.trim()}»", "❯")
                            PiSoundSynth.send()
                            demoEcho = ""
                        }
                    }),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (demoEcho.isEmpty()) {
                            Text("escribe y pulsa ↵ — hay eco real", color = p.faint, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp)
                        }
                        inner()
                    }
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf("↵", "⇧↵", "⌃K", "esc", "tab").forEach { PhosphorKbd(it) }
                Text("teclas con relieve", fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, color = p.faint)
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
fun ShortcutsScreen() {
    val p = PiTheme.palette
    val shortcuts = listOf(
        "enviar mensaje" to listOf("↵"),
        "nueva línea" to listOf("⇧", "↵"),
        "autocompletar comandos" to listOf("/", "tab"),
        "paleta de comandos" to listOf("⌃", "K"),
        "interrumpir generación" to listOf("esc"),
        "limpiar sesión (deshacer)" to listOf("⌃", "L"),
        "historial de mensajes" to listOf("↑", "↓"),
        "permiso: permitir / denegar" to listOf("y", "n")
    )
    val principles = listOf(
        Triple("◉", "El color significa", "verde = agente y éxito · ámbar = atención y permisos · rojo = destructivo · cian = información. nunca al azar.") to p.pri,
        Triple("⚡", "Feedback < 100ms", "cada tecla, envío, permiso y tema responde al instante: sonido suave, glow, spinner o cursor. nada mudo.") to p.accents.amber,
        Triple("▤", "Densidad con aire", "interlínea 1.6×, gutters de 2ch, bloques plegables. mucho contexto visible sin fatiga visual.") to p.accents.cyan,
        Triple("⌨", "Todo por teclado", "paleta ⌃K, comandos /, permisos y/n, historial ↑. el ratón es opcional, nunca obligatorio.") to p.accents.magenta
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SectionHeader("03", "Teclado primero", "Todo es alcanzable sin ratón. Estos atajos funcionan con teclado físico conectado a Android.")

        shortcuts.forEach { (label, keys) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(p.surface.copy(alpha = 0.72f))
                    .border(1.dp, p.border, RoundedCornerShape(11.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(label, fontFamily = JetBrainsMonoFamily, fontSize = 12.5.sp, color = p.dim, modifier = Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    keys.forEach { PhosphorKbd(it) }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        SubHeader("principios que sostienen el diseño")
        principles.forEach { (triple, accent) ->
            val (icon, title, body) = triple
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(p.surface.copy(alpha = 0.70f))
                    .border(1.dp, p.border, RoundedCornerShape(12.dp))
            ) {
                Box(modifier = Modifier.width(3.dp).height(86.dp).background(accent))
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("$icon  $title", fontFamily = SpaceGroteskFamily, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = p.text)
                    Text(body, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, lineHeight = 17.sp, color = p.dim)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun SectionHeader(num: String, title: String, desc: String) {
    val p = PiTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(num, fontFamily = JetBrainsMonoFamily, fontSize = 12.5.sp, color = p.pri, fontWeight = FontWeight.Bold)
            Text(title, fontFamily = SpaceGroteskFamily, fontWeight = FontWeight.Bold, fontSize = 23.sp, color = p.text)
        }
        Text(desc, fontFamily = SpaceGroteskFamily, fontSize = 13.5.sp, color = p.dim, lineHeight = 19.sp)
    }
}

@Composable
private fun SubHeader(title: String) {
    val p = PiTheme.palette
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
        Text(title.uppercase(), fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, letterSpacing = 1.6.sp, color = p.pri)
        HorizontalDivider(color = p.border, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun RefCard(title: String, content: @Composable () -> Unit) {
    val p = PiTheme.palette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(p.surface.copy(alpha = 0.78f))
            .border(1.dp, p.border, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("▸ ${title.uppercase()}", fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, letterSpacing = 1.6.sp, color = p.pri, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun SemanticAlert(icon: String, text: String, color: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(color.copy(alpha = 0.08f))
            .border(1.dp, color.copy(alpha = 0.36f), RoundedCornerShape(9.dp))
            .padding(horizontal = 11.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, color = color, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        Text(text, color = color, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp)
    }
}

@Composable
private fun SpinnerSample(label: String, sample: @Composable () -> Unit) {
    val p = PiTheme.palette
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(modifier = Modifier.height(24.dp), contentAlignment = Alignment.Center) { sample() }
        Text(label, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = p.faint)
    }
}
