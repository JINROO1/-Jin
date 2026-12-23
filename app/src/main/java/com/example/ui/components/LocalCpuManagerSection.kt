package com.example.ui.components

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.BadgeKind
import com.example.engine.LlamaCpuCatalogItem
import com.example.engine.LocalGgufModel
import com.example.engine.PiOllamaManager
import com.example.engine.PiProvider
import com.example.engine.PiUiState
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocalCpuManagerSection(
    state: PiUiState,
    rootfsInstalled: Boolean,
    onInstallLocalCpu: () -> Unit,
    onCancelInstallLocalCpu: () -> Unit = {},
    onStopServer: () -> Unit,
    onRefresh: () -> Unit,
    onSearchCatalog: (query: String, category: String) -> Unit,
    onDownloadGguf: (url: String, filename: String, autoUse: Boolean) -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteGguf: (String) -> Unit,
    onUseGguf: (String) -> Unit,
    onOpenLinuxEnv: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = PiTheme.palette
    var activeTab by remember { mutableIntStateOf(if (state.localCpuGgufModels.isNotEmpty()) 0 else 1) }
    var customUrlInput by remember { mutableStateOf("") }
    var showLogs by remember { mutableStateOf(false) }

    val localNames = remember(state.localCpuGgufModels) {
        state.localCpuGgufModels.map { it.filename.lowercase() }.toSet()
    }
    val statusColor = when {
        state.localCpuInstallBusy -> palette.accents.amber
        state.localCpuServerAlive -> palette.accents.green
        state.localCpuInstalled -> palette.accents.cyan
        else -> palette.pri
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Tarjeta del motor ligero CPU (~35 MB)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(statusColor.copy(alpha = 0.08f))
                .border(1.dp, statusColor.copy(alpha = 0.42f), RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = buildString {
                        append(if (state.localCpuInstalled) "✔ llama.cpp solo-CPU" else "⚡ Motor ligero solo-CPU (~35 MB)")
                        append(" · ")
                        append(if (state.localCpuServerAlive) ":11435 ON" else ":11435 OFF")
                    },
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = statusColor,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${state.localCpuGgufModels.size} GGUF",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    color = palette.dim
                )
            }

            Text(
                text = state.localCpuStatusText.ifBlank {
                    "No descarga 1.7 GB de librerías CUDA/GPU: usa solo el binario ARM64/x64 de llama-server y modelos .gguf compactos."
                },
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                color = if (state.localCpuStatusText.startsWith("✖")) palette.accents.red else palette.text
            )

            if (state.localCpuInstallBusy) {
                val cpuPct = state.localCpuInstallPercent
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (cpuPct != null) {
                        LinearProgressIndicator(
                            progress = { (cpuPct / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.weight(1f),
                            color = palette.pri,
                            trackColor = palette.bg0
                        )
                        Text(
                            text = "$cpuPct%",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.5.sp,
                            color = palette.accents.amber
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.weight(1f),
                            color = palette.pri,
                            trackColor = palette.bg0
                        )
                    }
                    LocalActionBtn(
                        label = "⏸ pausar",
                        fg = palette.accents.amber,
                        bg = palette.bg1,
                        border = palette.accents.amber.copy(alpha = 0.55f),
                        enabled = true,
                        tag = "cpu_lite_pause_install_btn",
                        onClick = onCancelInstallLocalCpu
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LocalActionBtn(
                    label = when {
                        state.localCpuInstallBusy -> state.localCpuInstallPercent?.let { "⏳ descargando ($it%)…" } ?: "⏳ conectando…"
                        state.localCpuInstalled -> "↻ actualizar motor CPU"
                        rootfsInstalled -> "⬇ descargar motor CPU (~35 MB)"
                        else -> "⬇ instalar linux + motor CPU"
                    },
                    fg = if (state.localCpuInstalled) palette.pri else palette.bg0,
                    bg = if (state.localCpuInstalled) palette.pri.copy(alpha = 0.12f) else palette.pri,
                    border = palette.pri,
                    enabled = !state.localCpuInstallBusy,
                    tag = "cpu_lite_install_btn",
                    onClick = onInstallLocalCpu
                )

                if (!rootfsInstalled) {
                    LocalActionBtn(
                        label = "◫ abrir entorno",
                        fg = palette.accents.cyan,
                        bg = Color.Transparent,
                        border = palette.accents.cyan.copy(alpha = 0.5f),
                        enabled = true,
                        tag = "cpu_lite_open_env_btn",
                        onClick = {
                            onDismiss()
                            onOpenLinuxEnv()
                        }
                    )
                } else if (state.localCpuServerAlive) {
                    LocalActionBtn(
                        label = "■ detener :11435",
                        fg = palette.accents.red,
                        bg = palette.accents.red.copy(alpha = 0.14f),
                        border = palette.accents.red.copy(alpha = 0.55f),
                        enabled = !state.localCpuInstallBusy,
                        tag = "cpu_lite_stop_btn",
                        onClick = onStopServer
                    )
                }

                LocalActionBtn(
                    label = "↺ refrescar",
                    fg = palette.accents.cyan,
                    bg = palette.accents.cyan.copy(alpha = 0.12f),
                    border = palette.accents.cyan.copy(alpha = 0.45f),
                    enabled = !state.localCpuInstallBusy,
                    tag = "cpu_lite_refresh_btn",
                    onClick = onRefresh
                )

                LocalActionBtn(
                    label = if (showLogs) "ocultar logs" else "logs",
                    fg = palette.dim,
                    bg = palette.bg1,
                    border = palette.border,
                    enabled = true,
                    tag = "cpu_lite_logs_toggle_btn",
                    onClick = { showLogs = !showLogs }
                )
            }

            if (showLogs) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 110.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.bg0)
                        .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                        .padding(8.dp)
                ) {
                    Text(
                        text = state.localCpuLogs.ifBlank { "(sin registros recientes de llama-server)" },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = palette.dim
                    )
                }
            }
        }

        // Progreso de descarga GGUF activa
        if (state.localCpuDownloadingName != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.accents.cyan.copy(alpha = 0.10f))
                    .border(1.dp, palette.accents.cyan.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "⬇ ${state.localCpuDownloadingName}",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.5.sp,
                        color = palette.accents.cyan,
                        modifier = Modifier.weight(1f)
                    )
                    LocalActionBtn(
                        label = "✕ cancelar",
                        fg = palette.accents.red,
                        bg = palette.bg1,
                        border = palette.accents.red.copy(alpha = 0.5f),
                        enabled = true,
                        tag = "cpu_lite_cancel_dl_btn",
                        onClick = onCancelDownload
                    )
                }
                val pct = state.localCpuDownloadPercent
                if (pct != null) {
                    LinearProgressIndicator(
                        progress = { (pct / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.accents.cyan,
                        trackColor = palette.bg0
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.accents.cyan,
                        trackColor = palette.bg0
                    )
                }
                Text(
                    text = state.localCpuDownloadStatus.ifBlank { "descargando desde Hugging Face…" },
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = palette.dim
                )
            }
        }

        // Pestañas: Mis GGUF / Buscar y descargar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val tabs = listOf(
                0 to "mis modelos GGUF (${state.localCpuGgufModels.size})",
                1 to "buscar y descargar GGUF"
            )
            tabs.forEach { (idx, label) ->
                val selected = activeTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (selected) palette.pri.copy(alpha = 0.16f) else palette.bg1)
                        .border(1.dp, if (selected) palette.pri else palette.border, RoundedCornerShape(9.dp))
                        .clickable { activeTab = idx }
                        .testTag("cpu_lite_tab_$idx")
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 11.sp,
                        color = if (selected) palette.priBright else palette.dim,
                        maxLines = 1
                    )
                }
            }
        }

        HorizontalDivider(color = palette.border)

        if (activeTab == 0) {
            LocalGgufList(
                models = state.localCpuGgufModels,
                activeModel = state.activeModel,
                isActiveProvider = state.providerConfig.provider == PiProvider.OLLAMA && state.localCpuServerAlive,
                onUse = onUseGguf,
                onDelete = onDeleteGguf,
                onGoToSearch = { activeTab = 1 }
            )
        } else {
            GgufCatalogSection(
                query = state.localCpuSearchQuery,
                category = state.localCpuCategory,
                searching = state.localCpuSearching,
                catalog = state.localCpuCatalogModels,
                localNames = localNames,
                downloadingName = state.localCpuDownloadingName,
                customUrlInput = customUrlInput,
                onCustomUrlChange = { customUrlInput = it },
                onQueryChange = { q -> onSearchCatalog(q, state.localCpuCategory) },
                onSelectCategory = { cat -> onSearchCatalog(state.localCpuSearchQuery, cat) },
                onDownload = onDownloadGguf,
                onUse = onUseGguf
            )
        }
    }
}

@Composable
private fun LocalGgufList(
    models: List<LocalGgufModel>,
    activeModel: String,
    isActiveProvider: Boolean,
    onUse: (String) -> Unit,
    onDelete: (String) -> Unit,
    onGoToSearch: () -> Unit
) {
    val palette = PiTheme.palette
    if (models.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(palette.bg1)
                .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Aún no tienes modelos .gguf descargados. Descarga el motor CPU (~35 MB) arriba y elige un modelo compacto como SmolLM2 360M o Qwen2.5-Coder 1.5B.",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = palette.dim
            )
            LocalActionBtn(
                label = "⌕ ver modelos recomendados",
                fg = palette.bg0,
                bg = palette.pri,
                border = palette.pri,
                enabled = true,
                tag = "cpu_lite_goto_search_btn",
                onClick = onGoToSearch
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 300.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(models, key = { _, m -> m.filename }) { idx, m ->
            val isActive = isActiveProvider && m.filename == activeModel
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isActive) palette.pri.copy(alpha = 0.14f) else palette.bg1)
                    .border(1.dp, if (isActive) palette.pri else palette.border, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = m.filename,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.5.sp,
                        color = if (isActive) palette.priBright else palette.text
                    )
                    Text(
                        text = "${PiOllamaManager.formatSizeBytes(m.sizeBytes)} · ${m.rootfsPath}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = palette.dim
                    )
                }
                LocalActionBtn(
                    label = if (isActive) "✔ activo" else "▶ usar",
                    fg = if (isActive) palette.pri else palette.bg0,
                    bg = if (isActive) palette.pri.copy(alpha = 0.16f) else palette.accents.green,
                    border = if (isActive) palette.pri else palette.accents.green,
                    enabled = true,
                    tag = "cpu_lite_use_$idx",
                    onClick = { onUse(m.filename) }
                )
                LocalActionBtn(
                    label = "⌫",
                    fg = palette.accents.red,
                    bg = Color.Transparent,
                    border = palette.accents.red.copy(alpha = 0.5f),
                    enabled = true,
                    tag = "cpu_lite_del_$idx",
                    onClick = { onDelete(m.filename) }
                )
            }
        }
    }
}

@Composable
private fun GgufCatalogSection(
    query: String,
    category: String,
    searching: Boolean,
    catalog: List<LlamaCpuCatalogItem>,
    localNames: Set<String>,
    downloadingName: String?,
    customUrlInput: String,
    onCustomUrlChange: (String) -> Unit,
    onQueryChange: (String) -> Unit,
    onSelectCategory: (String) -> Unit,
    onDownload: (url: String, filename: String, autoUse: Boolean) -> Unit,
    onUse: (String) -> Unit
) {
    val palette = PiTheme.palette
    val categories = listOf("todos", "ligero", "código", "razonamiento", "chat")

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Buscador en catálogo + Hugging Face GGUF
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(palette.bg0)
                .border(1.dp, palette.border, RoundedCornerShape(9.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("⌕", fontFamily = JetBrainsMonoFamily, fontSize = 13.sp, color = palette.faint)
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = palette.priBright, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp),
                cursorBrush = SolidColor(palette.pri),
                modifier = Modifier
                    .weight(1f)
                    .testTag("cpu_lite_search_input"),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text(
                            "buscar GGUF en catálogo y Hugging Face (ej: qwen, gemma, phi)…",
                            color = palette.faint,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp
                        )
                    }
                    inner()
                }
            )
            if (searching) {
                Text("⏳", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = palette.accents.cyan)
            } else if (query.isNotEmpty()) {
                Text(
                    text = "✕",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = palette.dim,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable { onQueryChange("") }
                        .padding(horizontal = 4.dp)
                )
            }
        }

        // URL directa .gguf
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.bg0)
                    .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                BasicTextField(
                    value = customUrlInput,
                    onValueChange = onCustomUrlChange,
                    singleLine = true,
                    textStyle = TextStyle(color = palette.text, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp),
                    cursorBrush = SolidColor(palette.pri),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cpu_lite_custom_url_input"),
                    decorationBox = { inner ->
                        if (customUrlInput.isEmpty()) {
                            Text(
                                "pegar URL directa .gguf (https://huggingface.co/...)",
                                color = palette.faint,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.5.sp
                            )
                        }
                        inner()
                    }
                )
            }
            LocalActionBtn(
                label = "⬇ bajar + usar",
                fg = palette.bg0,
                bg = palette.accents.cyan,
                border = palette.accents.cyan,
                enabled = customUrlInput.isNotBlank() && downloadingName == null,
                tag = "cpu_lite_custom_dl_btn",
                onClick = { onDownload(customUrlInput, "", true) }
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            categories.forEach { cat ->
                val selected = category.equals(cat, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(99.dp))
                        .background(if (selected) palette.pri.copy(alpha = 0.16f) else palette.bg1)
                        .border(1.dp, if (selected) palette.pri else palette.border, RoundedCornerShape(99.dp))
                        .clickable { onSelectCategory(cat) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = cat,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) palette.pri else palette.dim
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(catalog, key = { idx, item -> "${item.id}_$idx" }) { idx, item ->
                val downloaded = item.filename.lowercase() in localNames
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.bg1)
                        .border(
                            1.dp,
                            if (downloaded) palette.accents.green.copy(alpha = 0.5f) else palette.border,
                            RoundedCornerShape(10.dp)
                        )
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.name,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.priBright,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = item.sizeLabel,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = palette.accents.amber
                        )
                        StatusBadge(
                            text = if (item.isRemoteHit) "huggingface" else item.category,
                            kind = if (item.isRemoteHit) BadgeKind.INFO else BadgeKind.OK
                        )
                    }
                    Text(
                        text = "${item.repoId} · ${item.filename}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = palette.accents.cyan
                    )
                    Text(
                        text = item.description,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.dim
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (downloaded) {
                            LocalActionBtn(
                                label = "✔ descargado · usar",
                                fg = palette.bg0,
                                bg = palette.accents.green,
                                border = palette.accents.green,
                                enabled = true,
                                tag = "cpu_lite_cat_use_$idx",
                                onClick = { onUse(item.filename) }
                            )
                        } else {
                            LocalActionBtn(
                                label = "⬇ descargar",
                                fg = palette.priBright,
                                bg = palette.pri.copy(alpha = 0.14f),
                                border = palette.pri,
                                enabled = downloadingName == null,
                                tag = "cpu_lite_cat_dl_$idx",
                                onClick = { onDownload(item.downloadUrl, item.filename, false) }
                            )
                            LocalActionBtn(
                                label = "⬇ descargar y usar",
                                fg = palette.bg0,
                                bg = palette.pri,
                                border = palette.pri,
                                enabled = downloadingName == null,
                                tag = "cpu_lite_cat_dl_use_$idx",
                                onClick = { onDownload(item.downloadUrl, item.filename, true) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalActionBtn(
    label: String,
    fg: Color,
    bg: Color,
    border: Color,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) bg else bg.copy(alpha = 0.35f))
            .border(1.dp, if (enabled) border else border.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            color = if (enabled) fg else fg.copy(alpha = 0.45f),
            maxLines = 1
        )
    }
}
