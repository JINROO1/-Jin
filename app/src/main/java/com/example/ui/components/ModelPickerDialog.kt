package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme

@Composable
fun ModelPickerDialog(
    activeModel: String,
    models: List<String>,
    bansosEnabled: Boolean,
    bansosDaemonAlive: Boolean,
    bansosBusy: Boolean,
    isOllamaActive: Boolean = false,
    ollamaInstalled: Boolean = false,
    ollamaServerAlive: Boolean = false,
    providerLabel: String,
    onSelectModel: (String) -> Unit,
    onRefreshModels: () -> Unit,
    onStartDaemon: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenOllamaManager: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val palette = PiTheme.palette
    var query by remember { mutableStateOf("") }
    val filtered = remember(models, query) {
        val q = query.trim()
        if (q.isEmpty()) models
        else models.filter { it.contains(q, ignoreCase = true) }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 520.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.surface)
                .border(1.dp, palette.pri.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (bansosEnabled) "⚡ modelos pi-bansos" else "◉ seleccionar modelo",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.priBright,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.bg1)
                        .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                        .clickable(onClick = onDismiss)
                        .testTag("model_picker_close")
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "✕",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.dim
                    )
                }
            }

            // Estado del daemon cuando pi-bansos está activo
            if (bansosEnabled) {
                val statusColor = if (bansosDaemonAlive) palette.accents.green else palette.accents.amber
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(statusColor.copy(alpha = 0.08f))
                        .border(1.dp, statusColor.copy(alpha = 0.40f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = when {
                                bansosBusy -> "⏳ conectando con :17070…"
                                bansosDaemonAlive -> "● daemon :17070 ON"
                                else -> "○ daemon :17070 OFF"
                            },
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = statusColor,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${models.size} mod",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.5.sp,
                            color = palette.dim
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!bansosDaemonAlive) {
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.accents.green.copy(alpha = 0.16f))
                                    .border(1.dp, palette.accents.green.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                                    .clickable(enabled = !bansosBusy, onClick = onStartDaemon)
                                    .testTag("model_picker_start_daemon")
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (bansosBusy) "iniciando…" else "▶ iniciar daemon",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = palette.accents.green,
                                    maxLines = 1
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.accents.cyan.copy(alpha = 0.12f))
                                .border(1.dp, palette.accents.cyan.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                .clickable(enabled = !bansosBusy, onClick = onRefreshModels)
                                .testTag("model_picker_refresh")
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "↻ refrescar",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = palette.accents.cyan,
                                maxLines = 1
                            )
                        }
                        if (!bansosDaemonAlive) {
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.bg1)
                                    .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                                    .clickable(onClick = onOpenLogs)
                                    .testTag("model_picker_logs")
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "logs",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = palette.dim,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "proveedor activo: $providerLabel" + if (isOllamaActive) {
                        if (ollamaServerAlive) " · servidor ON" else if (ollamaInstalled) " · servidor OFF" else " · sin instalar"
                    } else "",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = palette.dim
                )
            }

            // Botón directo para descargar Ollama y buscar/descargar/activar sus modelos
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(9.dp))
                    .background(palette.accents.cyan.copy(alpha = 0.10f))
                    .border(1.dp, palette.accents.cyan.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
                    .clickable(onClick = onOpenOllamaManager)
                    .testTag("model_picker_open_ollama")
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (ollamaInstalled) "⚡ IA local: gestionar / buscar modelos (CPU / Ollama)" else "⬇ IA local ligera (~35 MB) o Ollama",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = palette.accents.cyan
                )
                Text(
                    text = if (ollamaServerAlive) "ON ▸" else "abrir ▸",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.5.sp,
                    color = if (ollamaServerAlive) palette.accents.green else palette.accents.cyan
                )
            }

            // Buscador
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(palette.bg1)
                    .border(1.dp, palette.border, RoundedCornerShape(9.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "⌕",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 13.sp,
                    color = palette.faint
                )
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        color = palette.text
                    ),
                    cursorBrush = SolidColor(palette.priBright),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("model_picker_search"),
                    decorationBox = { inner ->
                        if (query.isEmpty()) {
                            Text(
                                text = "filtrar modelos…",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                color = palette.faint
                            )
                        }
                        inner()
                    }
                )
                if (query.isNotEmpty()) {
                    Text(
                        text = "✕",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        color = palette.dim,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { query = "" }
                            .padding(horizontal = 4.dp)
                    )
                }
            }

            HorizontalDivider(color = palette.border)

            // Lista de modelos
            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = when {
                            bansosEnabled && !bansosDaemonAlive ->
                                "Inicia el daemon pi-bansos para cargar los modelos ofrecidos por la extensión."
                            query.isNotBlank() ->
                                "Ningún modelo coincide con «$query»."
                            else ->
                                "No hay modelos disponibles todavía. Pulsa «refrescar»."
                        },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        color = palette.dim
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(filtered, key = { _, m -> m }) { idx, model ->
                        val isActive = model == activeModel
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    if (isActive) palette.pri.copy(alpha = 0.16f)
                                    else palette.bg1
                                )
                                .border(
                                    1.dp,
                                    if (isActive) palette.pri else palette.border,
                                    RoundedCornerShape(9.dp)
                                )
                                .clickable { onSelectModel(model) }
                                .testTag("model_picker_item_$idx")
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = if (isActive) "✔" else "○",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = if (isActive) palette.priBright else palette.faint
                            )
                            Text(
                                text = model,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 12.sp,
                                color = if (isActive) palette.priBright else palette.text,
                                modifier = Modifier.weight(1f)
                            )
                            if (isActive) {
                                Text(
                                    text = "activo",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    color = palette.pri
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
