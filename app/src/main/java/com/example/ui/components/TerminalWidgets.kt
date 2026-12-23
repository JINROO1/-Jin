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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import com.example.engine.BadgeKind
import com.example.engine.DiffLineKind
import com.example.engine.PermDecision
import com.example.engine.PiExtWidget
import com.example.engine.TermEntry
import com.example.engine.TodoItem
import com.example.engine.ToolKind
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiPalette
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
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val effFg = if (enabled) fg else fg.copy(alpha = fg.alpha * 0.45f)
    val effBg = if (enabled) bg else bg.copy(alpha = bg.alpha * 0.45f)
    val effBorder = if (enabled) border else border.copy(alpha = border.alpha * 0.45f)
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(effBg)
            .border(1.dp, effBorder, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = effFg
        )
    }
}

sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class CodeFence(val lang: String, val code: String, val closed: Boolean) : MdBlock
    data class Bullet(val text: String) : MdBlock
    data class Numbered(val number: String, val text: String) : MdBlock
    data class Quote(val text: String) : MdBlock
    data object Divider : MdBlock
    data class Paragraph(val text: String) : MdBlock
}

fun parseMarkdownBlocks(markdown: String): List<MdBlock> {
    if (markdown.isEmpty()) return listOf(MdBlock.Paragraph(""))
    val out = mutableListOf<MdBlock>()
    val lines = markdown.split("\n")
    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val trimmed = raw.trim()
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            var closed = false
            i++
            while (i < lines.size) {
                if (lines[i].trim().startsWith("```")) {
                    closed = true
                    i++
                    break
                }
                codeLines += lines[i]
                i++
            }
            out += MdBlock.CodeFence(lang = lang, code = codeLines.joinToString("\n"), closed = closed)
            continue
        }
        when {
            trimmed == "---" || trimmed == "***" -> out += MdBlock.Divider
            trimmed.startsWith("### ") -> out += MdBlock.Heading(3, trimmed.removePrefix("### "))
            trimmed.startsWith("## ") -> out += MdBlock.Heading(2, trimmed.removePrefix("## "))
            trimmed.startsWith("# ") -> out += MdBlock.Heading(1, trimmed.removePrefix("# "))
            trimmed.startsWith("> ") -> out += MdBlock.Quote(trimmed.removePrefix("> "))
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> out += MdBlock.Bullet(trimmed.drop(2))
            Regex("^\\d+\\.\\s+.*$").matches(trimmed) -> {
                val m = Regex("^(\\d+\\.)\\s+(.*)$").find(trimmed)
                out += MdBlock.Numbered(m?.groupValues?.get(1) ?: "1.", m?.groupValues?.get(2) ?: trimmed)
            }
            else -> out += MdBlock.Paragraph(raw)
        }
        i++
    }
    return out
}

@Composable
fun RichMarkdownBlock(
    markdown: String,
    isStreaming: Boolean = false,
    onCopyCode: ((String, String) -> Unit)? = null
) {
    val palette = PiTheme.palette
    val fx = PiTheme.fx
    val fs = fx.fontSizeSp.sp
    val lh = (fx.fontSizeSp * fx.lineHeight).sp

    val blocks = parseMarkdownBlocks(markdown)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        blocks.forEachIndexed { idx, block ->
            val isLast = idx == blocks.lastIndex
            when (block) {
                is MdBlock.Heading -> {
                    val delta = when (block.level) {
                        1 -> 2.0f
                        2 -> 1.0f
                        else -> 0.25f
                    }
                    Text(
                        text = buildInlineMarkdown(block.text, palette.priBright, palette.accents.amber),
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = (fx.fontSizeSp + delta).sp,
                        color = palette.priBright,
                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                    )
                }
                is MdBlock.Divider -> {
                    HorizontalDivider(
                        color = palette.border,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
                is MdBlock.Quote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.surface.copy(alpha = 0.55f))
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(palette.accents.cyan.copy(alpha = 0.7f))
                        )
                        Text(
                            text = buildInlineMarkdown(block.text, palette.priBright, palette.accents.amber),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = fs,
                            lineHeight = lh,
                            color = palette.dim,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
                is MdBlock.CodeFence -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(palette.bg0.copy(alpha = 0.85f))
                            .border(1.dp, palette.border, RoundedCornerShape(9.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.overlay.copy(alpha = 0.7f))
                                .padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = block.lang.ifBlank { "código" },
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.accents.cyan,
                                maxLines = 1,
                                softWrap = false
                            )
                            if (onCopyCode != null && block.code.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            val label = if (block.lang.isNotBlank()) "bloque ${block.lang}" else "código"
                                            onCopyCode(label, block.code)
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "⧉ copiar",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        color = palette.dim,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = palette.border.copy(alpha = 0.65f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            val codeSize = (fx.fontSizeSp - 1.0f).coerceIn(10.5f, 16f).sp
                            Text(
                                text = block.code.ifEmpty { " " },
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = codeSize,
                                lineHeight = (codeSize.value * 1.45f).sp,
                                color = palette.priBright,
                                softWrap = false
                            )
                            if (isStreaming && isLast && !block.closed) {
                                Spacer(Modifier.width(4.dp))
                                BlinkingCursor(palette.pri)
                            }
                        }
                    }
                }
                is MdBlock.Bullet -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "•",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = fs,
                            color = palette.pri
                        )
                        Text(
                            text = buildInlineMarkdown(block.text, palette.priBright, palette.accents.amber),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = fs,
                            lineHeight = lh,
                            color = palette.text,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                is MdBlock.Numbered -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = block.number,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = fs,
                            color = palette.accents.amber
                        )
                        Text(
                            text = buildInlineMarkdown(block.text, palette.priBright, palette.accents.amber),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = fs,
                            lineHeight = lh,
                            color = palette.text,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                is MdBlock.Paragraph -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = buildInlineMarkdown(block.text, palette.priBright, palette.accents.amber),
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
    val pattern = Regex("(\\*\\*[^*]+\\*\\*|`[^`]+`|\\*[^*\\s][^*]*\\*)")
    var cursor = 0
    for (m in pattern.findAll(text)) {
        if (m.range.first > cursor) {
            append(text.substring(cursor, m.range.first))
        }
        val token = m.value
        when {
            token.startsWith("**") -> {
                val inner = token.removePrefix("**").removeSuffix("**")
                pushStyle(SpanStyle(color = boldColor, fontWeight = FontWeight.Bold))
                append(inner)
                pop()
            }
            token.startsWith("`") -> {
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
            else -> {
                val inner = token.removePrefix("*").removeSuffix("*")
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(inner)
                pop()
            }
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

@Composable
fun TodoCardView(entry: TermEntry.TodoCard) {
    val palette = PiTheme.palette
    val doneCount = entry.items.count { it.status == "completed" }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.surface.copy(alpha = 0.72f))
            .border(1.dp, palette.pri.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "☑ plan de tareas",
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.priBright
            )
            StatusBadge(
                text = "$doneCount/${entry.items.size}",
                kind = if (doneCount == entry.items.size && entry.items.isNotEmpty()) BadgeKind.OK else BadgeKind.RUN
            )
        }
        entry.items.forEach { item ->
            val (glyph, color) = when (item.status) {
                "completed" -> "✔" to palette.accents.green
                "in_progress" -> "◐" to palette.accents.amber
                else -> "○" to palette.faint
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = glyph,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = color
                )
                Text(
                    text = item.content,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.5.sp,
                    color = if (item.status == "completed") palette.dim else palette.text,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun QuestionPromptCard(
    entry: TermEntry.QuestionPrompt,
    onAnswer: (String) -> Unit
) {
    val palette = PiTheme.palette
    val resolved = !entry.answer.isNullOrBlank()
    val accent = if (resolved) palette.accents.green else palette.accents.cyan
    var customReply by remember(entry.id) { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = if (resolved) 0.05f else 0.09f))
            .border(1.dp, accent.copy(alpha = 0.48f), RoundedCornerShape(10.dp))
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(accent))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (resolved) "✔ respondido: ${entry.answer}" else "? pi pregunta:",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
                Text(
                    text = entry.question,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.5.sp,
                    color = palette.priBright
                )
                if (!resolved) {
                    if (entry.options.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            entry.options.forEachIndexed { idx, opt ->
                                PiActionChip(
                                    label = opt,
                                    fg = if (idx == 0) palette.bg0 else palette.pri,
                                    bg = if (idx == 0) palette.pri else palette.bg0,
                                    border = palette.pri.copy(alpha = 0.55f),
                                    tag = "question_opt_$idx",
                                    onClick = { onAnswer(opt) }
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.bg0)
                            .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        BasicTextField(
                            value = customReply,
                            onValueChange = { customReply = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = palette.priBright,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp
                            ),
                            cursorBrush = SolidColor(palette.pri),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = {
                                val t = customReply.trim()
                                if (t.isNotEmpty()) onAnswer(t)
                            }),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("question_custom_input"),
                            decorationBox = { inner ->
                                if (customReply.isEmpty()) {
                                    Text(
                                        text = "escribe tu respuesta…",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.5.sp,
                                        color = palette.faint
                                    )
                                }
                                inner()
                            }
                        )
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(7.dp))
                                .background(palette.pri)
                                .clickable {
                                    val t = customReply.trim()
                                    if (t.isNotEmpty()) onAnswer(t)
                                }
                                .testTag("question_send_btn")
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("↵", color = palette.bg0, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

fun extAccentColor(accent: String, palette: PiPalette): Color = when (accent.lowercase()) {
    "green" -> palette.accents.green
    "amber" -> palette.accents.amber
    "cyan" -> palette.accents.cyan
    "violet" -> palette.accents.violet
    "red" -> palette.accents.red
    "dim" -> palette.dim
    else -> palette.pri
}

@Composable
fun ExtensionUiCardView(
    entry: TermEntry.ExtensionUiCard,
    onAction: (String) -> Unit
) {
    val palette = PiTheme.palette
    val accent = extAccentColor(entry.accent, palette)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.surface.copy(alpha = 0.78f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(accent))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "[${entry.extensionName}]",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.5.sp,
                            color = accent,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = entry.title,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.priBright,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (entry.badge.isNotBlank()) {
                        StatusBadge(
                            text = entry.badge,
                            kind = when (entry.accent.lowercase()) {
                                "green" -> BadgeKind.OK
                                "red" -> BadgeKind.ERR
                                else -> BadgeKind.RUN
                            }
                        )
                    }
                }
                if (entry.subtitle.isNotBlank()) {
                    Text(
                        text = entry.subtitle,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.dim
                    )
                }
                if (entry.rows.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        entry.rows.forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = row.label,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp,
                                    color = palette.dim,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.width(126.dp)
                                )
                                Text(
                                    text = row.value,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = extAccentColor(row.accent, palette),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                if (entry.body.isNotBlank()) {
                    Text(
                        text = entry.body,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = palette.text
                    )
                }
                if (entry.actions.isNotEmpty()) {
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        entry.actions.forEachIndexed { idx, act ->
                            val c = extAccentColor(act.accent, palette)
                            PiActionChip(
                                label = act.label,
                                fg = c,
                                bg = c.copy(alpha = 0.12f),
                                border = c.copy(alpha = 0.45f),
                                tag = "ext_card_act_${entry.extensionId}_$idx",
                                onClick = { onAction(act.cmd) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ExtensionWidgetsStrip(
    widgets: List<PiExtWidget>,
    onAction: (String) -> Unit,
    onDismissWidget: (String, String) -> Unit
) {
    if (widgets.isEmpty()) return
    val palette = PiTheme.palette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        widgets.forEach { w ->
            var collapsed by remember(w.extensionId, w.id) { mutableStateOf(false) }
            val accent = extAccentColor(w.accent, palette)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(palette.surface.copy(alpha = 0.88f))
                    .border(1.dp, accent.copy(alpha = 0.42f), RoundedCornerShape(9.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "⚡ ${w.title}",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.5.sp,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (w.badge.isNotBlank()) {
                        Text(
                            text = w.badge,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.bg0,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(accent)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (w.collapsible) {
                        Text(
                            text = if (collapsed) "▾" else "▴",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            color = palette.dim,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable { collapsed = !collapsed }
                                .padding(horizontal = 6.dp)
                        )
                    }
                    Text(
                        text = "✕",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = palette.faint,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { onDismissWidget(w.extensionId, w.id) }
                            .padding(horizontal = 6.dp)
                    )
                }
                AnimatedVisibility(visible = !collapsed) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (w.subtitle.isNotBlank()) {
                            Text(
                                text = w.subtitle,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = palette.dim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        w.rows.forEach { r ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = r.label,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.sp,
                                    color = palette.faint,
                                    maxLines = 1,
                                    modifier = Modifier.width(104.dp)
                                )
                                Text(
                                    text = r.value,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.sp,
                                    color = extAccentColor(r.accent, palette),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        if (w.body.isNotBlank()) {
                            Text(
                                text = w.body,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.5.sp,
                                color = palette.text
                            )
                        }
                        if (w.actions.isNotEmpty()) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                w.actions.forEachIndexed { idx, act ->
                                    val ac = extAccentColor(act.accent, palette)
                                    Box(
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(ac.copy(alpha = 0.12f))
                                            .border(1.dp, ac.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                            .clickable { onAction(act.cmd) }
                                            .testTag("ext_widget_act_${w.id}_$idx")
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = act.label,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 10.sp,
                                            color = ac,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

