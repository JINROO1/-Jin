package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.PaletteAction
import com.example.engine.ToastMessage
import com.example.engine.normalizeText
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme

@Composable
fun CommandPaletteOverlay(
    open: Boolean,
    actions: List<PaletteAction>,
    onDismiss: () -> Unit
) {
    val palette = PiTheme.palette
    var query by remember(open) { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(open) {
        if (open) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val filtered = remember(query, actions) {
        val q = normalizeText(query.trim())
        if (q.isEmpty()) actions
        else actions.filter {
            normalizeText(it.label).contains(q) || normalizeText(it.hint).contains(q)
        }
    }

    AnimatedVisibility(visible = open, enter = fadeIn(), exit = fadeOut()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xA8020604))
                .clickable(onClick = onDismiss)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
                .windowInsetsPadding(
                    WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)
                )
                .padding(top = 48.dp, start = 16.dp, end = 16.dp, bottom = 16.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(15.dp))
                    .background(palette.overlay)
                    .border(1.dp, palette.pri.copy(alpha = 0.45f), RoundedCornerShape(15.dp))
                    .clickable(enabled = false) {}
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "❯",
                        color = palette.pri,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = palette.priBright,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 14.5.sp
                        ),
                        cursorBrush = SolidColor(palette.pri),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                            .testTag("palette_input"),
                        decorationBox = { inner ->
                            if (query.isEmpty()) {
                                Text(
                                    text = "escribe un comando o acción…",
                                    color = palette.faint,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 14.sp
                                )
                            }
                            inner()
                        }
                    )
                }
                HorizontalDivider(color = palette.border)
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "sin resultados — prueba «tema», «exportar», «entorno»…",
                            color = palette.faint,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .padding(6.dp)
                    ) {
                        items(filtered, key = { it.id }) { action ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(9.dp))
                                    .clickable {
                                        onDismiss()
                                        action.onExecute()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = action.icon,
                                    color = palette.pri,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 14.sp,
                                    modifier = Modifier.width(20.dp)
                                )
                                Text(
                                    text = action.label,
                                    color = palette.text,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = action.hint,
                                    color = palette.faint,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = palette.border)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PhosphorKbd("↑↓")
                    Text("navegar", color = palette.faint, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                    PhosphorKbd("↵")
                    Text("ejecutar", color = palette.faint, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                    PhosphorKbd("esc")
                    Text("cerrar", color = palette.faint, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
fun ToastHostOverlay(
    toasts: List<ToastMessage>,
    onDismiss: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = PiTheme.palette
    Column(
        modifier = modifier
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .widthIn(max = 380.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.End
    ) {
        toasts.forEach { toast ->
            val accent = when {
                toast.isError -> palette.accents.red
                toast.isWarning -> palette.accents.amber
                else -> palette.pri
            }
            AnimatedVisibility(
                visible = true,
                enter = slideInVertically { it / 2 } + fadeIn(),
                exit = slideOutVertically { it / 2 } + fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(palette.overlay.copy(alpha = 0.96f))
                        .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(11.dp))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clickable { onDismiss(toast.id) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(accent))
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = toast.icon,
                                color = accent,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = toast.text,
                                color = palette.text,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            if (toast.actionLabel != null && toast.onAction != null) {
                                Box(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(7.dp))
                                        .border(1.dp, palette.priDim, RoundedCornerShape(7.dp))
                                        .clickable {
                                            toast.onAction.invoke()
                                            onDismiss(toast.id)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = toast.actionLabel,
                                        color = palette.pri,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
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
