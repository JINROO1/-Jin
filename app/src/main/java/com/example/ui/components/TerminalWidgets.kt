package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.BadgeKind
import com.example.engine.DiffLineKind
import com.example.engine.PermDecision
import com.example.engine.TermEntry
import com.example.engine.ToolKind
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme

private const val PI_ASCII = """ ██████╗ ██╗
 ██╔══██╗██║
 ██████╔╝██║
 ██╔═══╝ ██║
 ██║     ██║
 ╚═╝     ╚═╝"""

@Composable
fun PiBannerView(entry: TermEntry.Banner) {
    val palette = PiTheme.palette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = PI_ASCII,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 8.5.sp,
                lineHeight = 9.5.sp,
                color = palette.pri,
                modifier = Modifier.horizontalScroll(rememberScrollState())
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.weight(1f)
            ) {
                BannerMetaRow("pi", "${entry.version} · ${entry.edition}", palette.priBright)
                BannerMetaRow("modelo", "${entry.model} · ctx 128k", palette.priBright)
                BannerMetaRow("motor", entry.engineStatus, palette.accents.cyan)
                BannerMetaRow("cwd", "${entry.cwd} · ${entry.branch}", palette.accents.violet)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "/help comandos · /env android 15 · ⌃K paleta · esc interrumpe",
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.5.sp,
            color = palette.faint
        )
        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = palette.pri.copy(alpha = 0.22f), thickness = 1.dp)
    }
}

@Composable
private fun BannerMetaRow(label: String, value: String, valueColor: Color) {
    val palette = PiTheme.palette
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label.padEnd(7),
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.5.sp,
            color = palette.faint
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun StatusBadge(
    text: String,
    kind: BadgeKind,
    modifier: Modifier = Modifier
) {
    val palette = PiTheme.palette
    val color = when (kind) {
        BadgeKind.OK -> palette.accents.green
        BadgeKind.RUN -> palette.accents.amber
        BadgeKind.ERR -> palette.accents.red
        BadgeKind.DIFF -> palette.accents.cyan
        BadgeKind.INFO -> palette.accents.violet
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.13f))
            .border(1.dp, color.copy(alpha = 0.36f), RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (kind == BadgeKind.RUN) {
            BrailleSpinner(color = color, fontSizeSp = 10.5f)
        }
        Text(
            text = text,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            color = color,
            maxLines = 1
        )
    }
}

@Composable
fun ToolBlockCard(
    entry: TermEntry.ToolBlock,
    onToggle: () -> Unit,
    onCopy: (String) -> Unit,
    onRevert: (() -> Unit)? = null
) {
    val palette = PiTheme.palette
    val fx = PiTheme.fx
    val accent = when (entry.kind) {
        ToolKind.READ -> palette.priDim
        ToolKind.EDIT -> palette.accents.cyan
        ToolKind.BASH -> palette.accents.amber
        ToolKind.ERR -> palette.accents.red
    }
    val chevronDeg by animateFloatAsState(if (entry.isOpen) 90f else 0f, label = "chev")

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.surface.copy(alpha = 0.62f))
            .border(1.dp, palette.border, RoundedCornerShape(10.dp))
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(accent)
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clickable(onClick = onToggle)
                        .testTag("tool_head_${entry.name}")
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text(
                        text = entry.icon,
                        color = accent,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = entry.name,
                        color = palette.text,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = entry.detail,
                        color = palette.dim,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    StatusBadge(text = entry.badgeText, kind = entry.badgeKind)
                    if (entry.duration.isNotBlank()) {
                        Text(
                            text = entry.duration,
                            color = palette.faint,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp
                        )
                    }
                    if (onRevert != null && (entry.name == "edit_file" || entry.name == "write_file")) {
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable(onClick = onRevert)
                                .testTag("tool_revert_${entry.name}")
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("↶", color = palette.accents.amber, fontFamily = JetBrainsMonoFamily, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (entry.copyPayload != null) {
                        IconButton(
                            onClick = { onCopy(entry.copyPayload) },
                            modifier = Modifier.testTag("tool_copy_${entry.name}")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "Copiar contenido",
                                tint = palette.faint,
                                modifier = Modifier.padding(2.dp)
                            )
                        }
                    }
                    Text(
                        text = "▸",
                        color = palette.faint,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 13.sp,
                        modifier = Modifier.rotate(chevronDeg)
                    )
                }

                AnimatedVisibility(
                    visible = entry.isOpen,
                    enter = expandVertically(),
                    exit = shrinkVertically()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.bg0.copy(alpha = 0.65f))
                            .border(1.dp, palette.border.copy(alpha = 0.7f))
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val lineSize = (fx.fontSizeSp - 1.5f).coerceIn(10.5f, 15.5f).sp
                        if (entry.codeLines.isNotEmpty()) {
                            entry.codeLines.forEach { line ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        text = line.lineNo.toString().padStart(3),
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = lineSize,
                                        color = palette.faint
                                    )
                                    Text(
                                        text = line.content,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = lineSize,
                                        color = palette.text
                                    )
                                }
                            }
                        }
                        if (entry.diffLines.isNotEmpty()) {
                            entry.diffLines.forEach { dl ->
                                val bg = when (dl.kind) {
                                    DiffLineKind.ADD -> palette.accents.green.copy(alpha = 0.12f)
                                    DiffLineKind.DEL -> palette.accents.red.copy(alpha = 0.12f)
                                    else -> Color.Transparent
                                }
                                val fg = when (dl.kind) {
                                    DiffLineKind.ADD -> Color(0xFF8DFFBE)
                                    DiffLineKind.DEL -> Color(0xFFFF9D97)
                                    DiffLineKind.HUNK -> palette.accents.cyan
                                    DiffLineKind.CTX -> palette.dim
                                }
                                val gutFg = when (dl.kind) {
                                    DiffLineKind.ADD -> palette.accents.green
                                    DiffLineKind.DEL -> palette.accents.red
                                    DiffLineKind.HUNK -> palette.accents.cyan
                                    DiffLineKind.CTX -> palette.faint
                                }
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(bg)
                                        .padding(horizontal = 6.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = dl.gutter.padEnd(2),
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = lineSize,
                                        color = gutFg
                                    )
                                    Text(
                                        text = dl.text,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = lineSize,
                                        color = fg
                                    )
                                }
                            }
                        }
                        if (entry.rawOutput.isNotBlank()) {
                            Text(
                                text = entry.rawOutput,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = lineSize,
                                lineHeight = (lineSize.value * 1.45f).sp,
                                color = palette.dim
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionCard(
    entry: TermEntry.PermissionPrompt,
    onDecision: (PermDecision) -> Unit
) {
    val palette = PiTheme.palette
    val resolved = entry.decision != PermDecision.PENDING
    val denied = entry.decision == PermDecision.DENY
    val borderAccent = when {
        denied -> palette.accents.red
        resolved -> palette.accents.green
        else -> palette.accents.amber
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(borderAccent.copy(alpha = if (resolved) 0.05f else 0.08f))
            .border(1.dp, borderAccent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(borderAccent))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = when (entry.decision) {
                        PermDecision.PENDING -> if (entry.isRealShell) {
                            "⚠ ejecutar comando REAL en sh del dispositivo"
                        } else {
                            "⚠ pi quiere ejecutar un comando"
                        }
                        PermDecision.DENY -> "✖ denegaste la ejecución"
                        PermDecision.ALWAYS -> "✔ permitiste ejecutar siempre"
                        PermDecision.ALLOW -> "✔ permitiste ejecutar · ${entry.command}"
                    },
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = borderAccent
                )
                if (!resolved) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(7.dp))
                            .background(palette.bg0)
                            .border(1.dp, palette.border, RoundedCornerShape(7.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = "$ ${entry.command}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            color = palette.priBright
                        )
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PiActionChip(
                            label = "✔ permitir",
                            fg = palette.bg0,
                            bg = palette.pri,
                            border = palette.pri,
                            tag = "perm_allow",
                            onClick = { onDecision(PermDecision.ALLOW) }
                        )
                        PiActionChip(
                            label = "✔✔ siempre",
                            fg = palette.pri,
                            bg = Color.Transparent,
                            border = palette.priDim,
                            tag = "perm_always",
                            onClick = { onDecision(PermDecision.ALWAYS) }
                        )
                        PiActionChip(
                            label = "✕ denegar",
                            fg = palette.accents.red,
                            bg = palette.accents.red.copy(alpha = 0.14f),
                            border = palette.accents.red.copy(alpha = 0.45f),
                            tag = "perm_deny",
                            onClick = { onDecision(PermDecision.DENY) }
                        )
                    }
                    Text(
                        text = "teclado: y permitir · n denegar",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = palette.faint
                    )
                }
            }
        }
    }
}

@Composable
fun PiActionChip(
    label: String,
    fg: Color,
    bg: Color,
    border: Color,
    tag: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = fg
        )
    }
}

@Composable
fun RichMarkdownBlock(
    markdown: String,
    isStreaming: Boolean = false
) {
    val palette = PiTheme.palette
    val fx = PiTheme.fx
    val fs = fx.fontSizeSp.sp
    val lh = (fx.fontSizeSp * fx.lineHeight).sp

    val lines = markdown.split("\n")
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        lines.forEachIndexed { idx, line ->
            val isLast = idx == lines.lastIndex
            when {
                line.startsWith("## ") -> {
                    Text(
                        text = buildInlineMarkdown(line.removePrefix("## "), palette.priBright, palette.accents.amber),
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = (fx.fontSizeSp + 0.5f).sp,
                        color = palette.priBright,
                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                    )
                }
                line.startsWith("- ") -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "•",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = fs,
                            color = palette.pri
                        )
                        Text(
                            text = buildInlineMarkdown(line.removePrefix("- "), palette.priBright, palette.accents.amber),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = fs,
                            lineHeight = lh,
                            color = palette.text,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Regex("^\\d+\\.\\s").containsMatchIn(line) -> {
                    val match = Regex("^(\\d+\\.)\\s+(.*)$").find(line)
                    val num = match?.groupValues?.get(1) ?: "1."
                    val rest = match?.groupValues?.get(2) ?: line
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = num,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = fs,
                            color = palette.accents.amber
                        )
                        Text(
                            text = buildInlineMarkdown(rest, palette.priBright, palette.accents.amber),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = fs,
                            lineHeight = lh,
                            color = palette.text,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = buildInlineMarkdown(line, palette.priBright, palette.accents.amber),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = fs,
                            lineHeight = lh,
                            color = palette.text,
                            modifier = if (isStreaming && isLast) Modifier.weight(1f, fill = false) else Modifier
                        )
                        if (isStreaming && isLast) {
                            Spacer(Modifier.width(3.dp))
                            BlinkingCursor(palette.pri)
                        }
                    }
                }
            }
        }
    }
}

private fun buildInlineMarkdown(
    text: String,
    boldColor: Color,
    codeColor: Color
): AnnotatedString = buildAnnotatedString {
    val pattern = Regex("(\\*\\*[^*]+\\*\\*|`[^`]+`)")
    var cursor = 0
    for (m in pattern.findAll(text)) {
        if (m.range.first > cursor) {
            append(text.substring(cursor, m.range.first))
        }
        val token = m.value
        if (token.startsWith("**")) {
            val inner = token.removePrefix("**").removeSuffix("**")
            pushStyle(SpanStyle(color = boldColor, fontWeight = FontWeight.Bold))
            append(inner)
            pop()
        } else {
            val inner = token.removePrefix("`").removeSuffix("`")
            pushStyle(
                SpanStyle(
                    color = codeColor,
                    background = codeColor.copy(alpha = 0.12f),
                    fontWeight = FontWeight.Medium
                )
            )
            append(" $inner ")
            pop()
        }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}

@Composable
fun HelpCardView(entry: TermEntry.HelpCard) {
    val palette = PiTheme.palette
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("ℹ", color = palette.accents.cyan, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
            Text(
                "comandos disponibles",
                color = palette.priBright,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.5.sp
            )
            entry.commands.forEach { cmd ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (cmd.takesArgs) "${cmd.cmd} <arg>" else cmd.cmd,
                        color = palette.accents.amber,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        modifier = Modifier.width(126.dp)
                    )
                    Text(
                        text = cmd.description,
                        color = palette.dim,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Text(
                "atajos: ⌃K paleta · esc interrumpir · ⌃L limpiar · ↑ historial",
                color = palette.faint,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
fun CostCardView(entry: TermEntry.CostCard) {
    val palette = PiTheme.palette
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("ℹ", color = palette.accents.cyan, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "coste de la sesión",
                color = palette.priBright,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.5.sp
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                Text("concepto", color = palette.faint, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, modifier = Modifier.weight(1.6f))
                Text("tokens", color = palette.faint, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, modifier = Modifier.weight(0.9f))
                Text("coste", color = palette.faint, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
            }
            HorizontalDivider(color = palette.border)
            entry.rows.forEach { r ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(
                        r.concept,
                        color = if (r.isTotal) palette.priBright else palette.dim,
                        fontWeight = if (r.isTotal) FontWeight.Bold else FontWeight.Normal,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1.6f)
                    )
                    Text(
                        r.tokens,
                        color = if (r.isTotal) palette.priBright else palette.dim,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(0.9f)
                    )
                    Text(
                        r.cost,
                        color = if (r.isTotal) palette.priBright else palette.dim,
                        fontWeight = if (r.isTotal) FontWeight.Bold else FontWeight.Normal,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp
                    )
                }
            }
            Text(entry.footer, color = palette.faint, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
        }
    }
}

@Composable
fun CompactNoteView(entry: TermEntry.CompactNote) {
    val palette = PiTheme.palette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.accents.violet.copy(alpha = 0.08f))
            .border(1.dp, palette.accents.violet.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .padding(12.dp)
    ) {
        Text(
            text = entry.summary,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.5.sp,
            color = palette.accents.violet
        )
    }
}
