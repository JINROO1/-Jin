package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import com.example.engine.BansosRelayState
import com.example.engine.PiBansosRelay
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BansosRelayDialog(
    relayState: BansosRelayState,
    busy: Boolean,
    onRefresh: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onAddUrl: (String) -> Unit,
    onUseUrl: (String) -> Unit,
    onRemoveUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = PiTheme.palette
    var urlInput by remember { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }
    var showRawCli by remember { mutableStateOf(false) }

    val statusColor = when {
        !relayState.rootfsInstalled || !relayState.cliAvailable -> palette.accents.amber
        relayState.enabled -> palette.accents.green
        else -> palette.accents.cyan
    }
    val statusBadge = when {
        busy -> "cargando…"
        !relayState.rootfsInstalled -> "sin rootfs"
        !relayState.cliAvailable -> "sin CLI"
        relayState.enabled -> "ON"
        else -> "OFF"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 540.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.surface)
                .border(1.dp, palette.accents.cyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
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
                    text = "⇄ relay de pi-bansos",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    color = palette.priBright,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = statusBadge,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    color = palette.bg0,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(statusColor)
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                )
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.bg1)
                        .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                        .clickable(onClick = onDismiss)
                        .testTag("bansos_relay_dialog_close")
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

            // Active status summary
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.bg1)
                    .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "salida activa",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.dim,
                        maxLines = 1
                    )
                    Text(
                        text = if (relayState.enabled) "relay externo" else "directa (local)",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.5.sp,
                        color = statusColor,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    text = relayState.activeUrl.ifBlank { "(sin URL de relay activa)" },
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = if (relayState.activeUrl.isNotBlank()) palette.priBright else palette.faint,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!relayState.error.isNullOrBlank()) {
                    Text(
                        text = relayState.error,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.accents.amber
                    )
                }
            }

            // Primary actions
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PiActionChip(
                    label = if (relayState.enabled) "desactivar relay" else "activar relay",
                    fg = if (relayState.enabled) palette.accents.amber else palette.accents.green,
                    bg = (if (relayState.enabled) palette.accents.amber else palette.accents.green).copy(alpha = 0.14f),
                    border = (if (relayState.enabled) palette.accents.amber else palette.accents.green).copy(alpha = 0.5f),
                    tag = "bansos_relay_toggle_btn",
                    enabled = !busy && relayState.cliAvailable && relayState.rootfsInstalled,
                    onClick = { onToggleEnabled(!relayState.enabled) }
                )
                PiActionChip(
                    label = "↻ refrescar",
                    fg = palette.accents.cyan,
                    bg = palette.accents.cyan.copy(alpha = 0.12f),
                    border = palette.accents.cyan.copy(alpha = 0.45f),
                    tag = "bansos_relay_refresh_btn",
                    enabled = !busy,
                    onClick = onRefresh
                )
                PiActionChip(
                    label = if (showRawCli) "ocultar CLI" else "ver CLI",
                    fg = palette.dim,
                    bg = palette.bg1,
                    border = palette.border,
                    tag = "bansos_relay_raw_btn",
                    onClick = { showRawCli = !showRawCli }
                )
            }

            if (showRawCli) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 120.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.bg0)
                        .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                        .padding(8.dp)
                ) {
                    Text(
                        text = buildString {
                            appendLine("$ bansos relay status")
                            appendLine(relayState.rawStatus.ifBlank { "(sin salida)" })
                            if (relayState.rawList.isNotBlank()) {
                                appendLine("$ bansos relay list")
                                append(relayState.rawList)
                            }
                        }.trim(),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        lineHeight = 13.sp,
                        color = palette.dim
                    )
                }
            }

            HorizontalDivider(color = palette.border)

            // Add / use URL form
            Text(
                text = "añadir o usar URL de relay",
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = palette.pri
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.bg0)
                    .border(
                        1.dp,
                        if (inputError != null) palette.accents.red else palette.border,
                        RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 10.dp)
            ) {
                if (urlInput.isEmpty()) {
                    Text(
                        text = "https://tu-relay.example.com",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        color = palette.faint
                    )
                }
                BasicTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        if (inputError != null) inputError = null
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        color = palette.text
                    ),
                    cursorBrush = SolidColor(palette.priBright),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bansos_relay_url_input")
                )
            }
            if (!inputError.isNullOrBlank()) {
                Text(
                    text = inputError!!,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = palette.accents.red
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PiActionChip(
                    label = "guardar URL",
                    fg = palette.priBright,
                    bg = palette.pri.copy(alpha = 0.14f),
                    border = palette.pri.copy(alpha = 0.45f),
                    tag = "bansos_relay_save_btn",
                    enabled = !busy && relayState.cliAvailable && relayState.rootfsInstalled,
                    onClick = {
                        val valid = PiBansosRelay.validateRelayUrl(urlInput)
                        valid.fold(
                            onSuccess = { clean ->
                                inputError = null
                                urlInput = ""
                                onAddUrl(clean)
                            },
                            onFailure = { err -> inputError = err.message }
                        )
                    }
                )
                PiActionChip(
                    label = "usar y activar",
                    fg = palette.accents.green,
                    bg = palette.accents.green.copy(alpha = 0.14f),
                    border = palette.accents.green.copy(alpha = 0.5f),
                    tag = "bansos_relay_use_input_btn",
                    enabled = !busy && relayState.cliAvailable && relayState.rootfsInstalled,
                    onClick = {
                        val valid = PiBansosRelay.validateRelayUrl(urlInput)
                        valid.fold(
                            onSuccess = { clean ->
                                inputError = null
                                urlInput = ""
                                onUseUrl(clean)
                            },
                            onFailure = { err -> inputError = err.message }
                        )
                    }
                )
            }

            HorizontalDivider(color = palette.border)

            // Saved relays list
            Text(
                text = "relays guardados (${relayState.savedUrls.size})",
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = palette.dim
            )
            if (relayState.savedUrls.isEmpty()) {
                Text(
                    text = "Sin relays guardados todavía. bansos-router ya rota modelos automáticamente ante errores 429.",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    color = palette.faint
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(relayState.savedUrls) { idx, url ->
                        val isActive = url == relayState.activeUrl
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isActive) palette.accents.green.copy(alpha = 0.08f) else palette.bg1)
                                .border(
                                    1.dp,
                                    if (isActive) palette.accents.green.copy(alpha = 0.45f) else palette.border,
                                    RoundedCornerShape(8.dp)
                                )
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (isActive) "★ $url" else url,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.5.sp,
                                color = if (isActive) palette.accents.green else palette.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (!isActive) {
                                PiActionChip(
                                    label = "usar",
                                    fg = palette.accents.green,
                                    bg = palette.accents.green.copy(alpha = 0.12f),
                                    border = palette.accents.green.copy(alpha = 0.45f),
                                    tag = "bansos_relay_use_$idx",
                                    enabled = !busy,
                                    onClick = { onUseUrl(url) }
                                )
                                PiActionChip(
                                    label = "quitar",
                                    fg = palette.accents.red,
                                    bg = palette.accents.red.copy(alpha = 0.10f),
                                    border = palette.accents.red.copy(alpha = 0.40f),
                                    tag = "bansos_relay_rm_$idx",
                                    enabled = !busy,
                                    onClick = { onRemoveUrl(url) }
                                )
                            } else {
                                Text(
                                    text = "activo",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.accents.green
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
