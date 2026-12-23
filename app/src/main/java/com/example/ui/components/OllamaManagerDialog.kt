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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.engine.BadgeKind
import com.example.engine.OllamaCatalogModel
import com.example.engine.OllamaLocalModel
import com.example.engine.PiOllamaManager
import com.example.engine.PiProvider
import com.example.engine.PiUiState
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OllamaManagerDialog(
    state: PiUiState,
    onInstallOllama: () -> Unit,
    onCancelInstallOllama: () -> Unit = {},
    onStartServer: () -> Unit,
    onStopServer: () -> Unit,
    onRefresh: () -> Unit,
    onUpdateHostUrl: (String) -> Unit,
    onSearchCatalog: (query: String, category: String) -> Unit,
    onPullModel: (modelTag: String, autoUse: Boolean) -> Unit,
    onCancelPull: () -> Unit,
    onDeleteModel: (String) -> Unit,
    onUseModel: (String) -> Unit,
    onSelectEngineMode: (String) -> Unit = {},
    onInstallLocalCpu: () -> Unit = {},
    onCancelInstallLocalCpu: () -> Unit = {},
    onStopLocalCpuServer: () -> Unit = {},
    onSearchLocalCpuCatalog: (query: String, category: String) -> Unit = { _, _ -> },
    onDownloadGguf: (url: String, filename: String, autoUse: Boolean) -> Unit = { _, _, _ -> },
    onCancelGgufDownload: () -> Unit = {},
    onDeleteGguf: (String) -> Unit = {},
    onUseGguf: (String) -> Unit = {},
    onOpenLinuxEnv: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = PiTheme.palette
    var activeTab by remember { mutableIntStateOf(if (state.ollamaLocalModels.isNotEmpty()) 0 else 1) }
    var hostInput by remember(state.ollamaHostUrl) { mutableStateOf(state.ollamaHostUrl) }
    var customModelInput by remember { mutableStateOf("") }
    var showLogs by remember { mutableStateOf(false) }

    val rootfsInstalled = state.envDiagnostics?.rootfsInstalled == true
    val isOllamaProvider = state.providerConfig.provider == PiProvider.OLLAMA
    val localModelNames = remember(state.ollamaLocalModels) {
        state.ollamaLocalModels.map { it.name.lowercase() }.toSet()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 18.dp)
                .widthIn(max = 560.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(palette.overlay)
                .border(1.dp, palette.pri.copy(alpha = 0.48f), RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Encabezado
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "⚡ IA local · modelos en dispositivo",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.priBright,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                val anyAlive = state.localCpuServerAlive || state.ollamaServerAlive
                StatusBadge(
                    text = if (anyAlive) "ON" else "OFF",
                    kind = if (anyAlive) BadgeKind.OK else BadgeKind.RUN
                )
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.bg1)
                        .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                        .clickable(onClick = onDismiss)
                        .testTag("ollama_dialog_close")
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

            // Selector de motor local: CPU ligero (~35 MB) vs Ollama (streaming sin CUDA)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val modes = listOf(
                    Triple("cpu_lite", "⚡ Ligero CPU (~35 MB)", "recomendado · sin CUDA"),
                    Triple("ollama", "🦙 Ollama (sin CUDA)", "streaming (~150 MB)")
                )
                modes.forEach { (id, title, sub) ->
                    val sel = state.localEngineMode == id
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) palette.pri.copy(alpha = 0.16f) else palette.bg1)
                            .border(1.dp, if (sel) palette.pri else palette.border, RoundedCornerShape(10.dp))
                            .clickable { onSelectEngineMode(id) }
                            .testTag("engine_mode_$id")
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = title,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = if (sel) palette.priBright else palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = sub,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp,
                            color = if (sel) palette.accents.green else palette.dim,
                            maxLines = 1
                        )
                    }
                }
            }

            if (state.localEngineMode != "ollama") {
                LocalCpuManagerSection(
                    state = state,
                    rootfsInstalled = rootfsInstalled,
                    onInstallLocalCpu = onInstallLocalCpu,
                    onCancelInstallLocalCpu = onCancelInstallLocalCpu,
                    onStopServer = onStopLocalCpuServer,
                    onRefresh = onRefresh,
                    onSearchCatalog = onSearchLocalCpuCatalog,
                    onDownloadGguf = onDownloadGguf,
                    onCancelDownload = onCancelGgufDownload,
                    onDeleteGguf = onDeleteGguf,
                    onUseGguf = onUseGguf,
                    onOpenLinuxEnv = onOpenLinuxEnv,
                    onDismiss = onDismiss
                )
            } else {
            // Tarjeta de instalación y servidor Ollama
            val statusColor = when {
                state.ollamaInstallBusy -> palette.accents.amber
                state.ollamaServerAlive -> palette.accents.green
                state.ollamaInstalled -> palette.accents.cyan
                else -> palette.accents.amber
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(statusColor.copy(alpha = 0.08f))
                    .border(1.dp, statusColor.copy(alpha = 0.40f), RoundedCornerShape(10.dp))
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
                            append(if (state.ollamaInstalled) "✔ CLI Ollama" else "○ Sin instalar")
                            if (state.ollamaCliVersion.isNotBlank()) append(" (${state.ollamaCliVersion})")
                            append(" · ")
                            append(if (state.ollamaServerAlive) "servidor activo" else "servidor apagado")
                        },
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = statusColor,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${state.ollamaLocalModels.size} listos",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.dim
                    )
                }

                if (state.ollamaStatusText.isNotBlank()) {
                    Text(
                        text = state.ollamaStatusText,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = if (state.ollamaStatusText.startsWith("✖")) palette.accents.red else palette.text
                    )
                }

                if (state.ollamaInstallBusy) {
                    val installPct = state.ollamaInstallPercent
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (installPct != null) {
                            LinearProgressIndicator(
                                progress = { (installPct / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.weight(1f),
                                color = palette.pri,
                                trackColor = palette.bg0
                            )
                            Text(
                                text = "$installPct%",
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
                        SmallActionBtn(
                            label = "⏸ pausar",
                            fg = palette.accents.amber,
                            bg = palette.bg1,
                            border = palette.accents.amber.copy(alpha = 0.55f),
                            enabled = true,
                            tag = "ollama_pause_install_btn",
                            onClick = onCancelInstallOllama
                        )
                    }
                }

                // Endpoint local o remoto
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
                            .padding(horizontal = 9.dp, vertical = 7.dp)
                    ) {
                        BasicTextField(
                            value = hostInput,
                            onValueChange = { hostInput = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = palette.priBright,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp
                            ),
                            cursorBrush = SolidColor(palette.pri),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ollama_host_input"),
                            decorationBox = { inner ->
                                if (hostInput.isEmpty()) {
                                    Text(
                                        PiOllamaManager.DEFAULT_HOST_URL,
                                        color = palette.faint,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp
                                    )
                                }
                                inner()
                            }
                        )
                    }
                    SmallActionBtn(
                        label = "↺ probar",
                        fg = palette.accents.cyan,
                        bg = palette.accents.cyan.copy(alpha = 0.12f),
                        border = palette.accents.cyan.copy(alpha = 0.45f),
                        enabled = !state.ollamaBusy && !state.ollamaInstallBusy,
                        tag = "ollama_refresh_btn",
                        onClick = {
                            onUpdateHostUrl(hostInput)
                            onRefresh()
                        }
                    )
                }

                // Botones principales de descarga de Ollama y control del servidor
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallActionBtn(
                        label = when {
                            state.ollamaInstallBusy -> state.ollamaInstallPercent?.let { "⏳ descargando ($it%)…" } ?: "⏳ conectando…"
                            state.ollamaInstalled -> "↻ actualizar ollama"
                            rootfsInstalled -> "⬇ instalar ollama (sin CUDA)"
                            else -> "⬇ instalar linux + ollama"
                        },
                        fg = if (state.ollamaInstalled) palette.pri else palette.bg0,
                        bg = if (state.ollamaInstalled) palette.pri.copy(alpha = 0.12f) else palette.pri,
                        border = palette.pri,
                        enabled = !state.ollamaInstallBusy,
                        tag = "ollama_install_btn",
                        onClick = onInstallOllama
                    )

                    if (!rootfsInstalled) {
                        SmallActionBtn(
                            label = "◫ abrir entorno",
                            fg = palette.accents.cyan,
                            bg = Color.Transparent,
                            border = palette.accents.cyan.copy(alpha = 0.5f),
                            enabled = true,
                            tag = "ollama_open_env_btn",
                            onClick = {
                                onDismiss()
                                onOpenLinuxEnv()
                            }
                        )
                    } else if (state.ollamaInstalled) {
                        SmallActionBtn(
                            label = if (state.ollamaServerAlive) "■ detener servidor" else "▶ iniciar servidor",
                            fg = if (state.ollamaServerAlive) palette.accents.red else palette.accents.green,
                            bg = (if (state.ollamaServerAlive) palette.accents.red else palette.accents.green).copy(alpha = 0.14f),
                            border = (if (state.ollamaServerAlive) palette.accents.red else palette.accents.green).copy(alpha = 0.55f),
                            enabled = !state.ollamaBusy && !state.ollamaInstallBusy,
                            tag = "ollama_server_toggle_btn",
                            onClick = { if (state.ollamaServerAlive) onStopServer() else onStartServer() }
                        )
                    }

                    SmallActionBtn(
                        label = if (showLogs) "ocultar logs" else "logs",
                        fg = palette.dim,
                        bg = palette.bg1,
                        border = palette.border,
                        enabled = true,
                        tag = "ollama_logs_toggle_btn",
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
                            text = state.ollamaLogs.ifBlank { "(sin logs recientes de ollama serve)" },
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = palette.dim
                        )
                    }
                }
            }

            // Progreso de descarga activa de un modelo
            if (state.ollamaPullingModel != null) {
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
                            text = "⬇ descargando ${state.ollamaPullingModel}",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.5.sp,
                            color = palette.accents.cyan,
                            modifier = Modifier.weight(1f)
                        )
                        SmallActionBtn(
                            label = "✕ cancelar",
                            fg = palette.accents.red,
                            bg = palette.bg1,
                            border = palette.accents.red.copy(alpha = 0.5f),
                            enabled = true,
                            tag = "ollama_cancel_pull_btn",
                            onClick = onCancelPull
                        )
                    }
                    val pct = state.ollamaPullPercent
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
                        text = state.ollamaPullStatus.ifBlank { "conectando con registry.ollama.ai…" },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = palette.dim
                    )
                }
            }

            // Tabs: Mis modelos / Buscar y descargar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val tabs = listOf(
                    0 to "mis modelos (${state.ollamaLocalModels.size})",
                    1 to "buscar y descargar"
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
                            .testTag("ollama_tab_$idx")
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 11.5.sp,
                            color = if (selected) palette.priBright else palette.dim,
                            maxLines = 1
                        )
                    }
                }
            }

            HorizontalDivider(color = palette.border)

            if (activeTab == 0) {
                LocalModelsSection(
                    models = state.ollamaLocalModels,
                    runningModels = state.ollamaRunningModels,
                    activeModel = state.activeModel,
                    isOllamaActiveProvider = isOllamaProvider,
                    serverAlive = state.ollamaServerAlive,
                    onUseModel = onUseModel,
                    onDeleteModel = onDeleteModel,
                    onGoToSearch = { activeTab = 1 }
                )
            } else {
                CatalogSearchSection(
                    query = state.ollamaSearchQuery,
                    category = state.ollamaCategory,
                    searching = state.ollamaSearching,
                    catalog = state.ollamaCatalogModels,
                    localModelNames = localModelNames,
                    pullingModel = state.ollamaPullingModel,
                    customModelInput = customModelInput,
                    onCustomModelChange = { customModelInput = it },
                    onQueryChange = { q -> onSearchCatalog(q, state.ollamaCategory) },
                    onSelectCategory = { cat -> onSearchCatalog(state.ollamaSearchQuery, cat) },
                    onPullModel = onPullModel,
                    onUseModel = onUseModel
                )
            }
            }
        }
    }
}

@Composable
private fun LocalModelsSection(
    models: List<OllamaLocalModel>,
    runningModels: List<String>,
    activeModel: String,
    isOllamaActiveProvider: Boolean,
    serverAlive: Boolean,
    onUseModel: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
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
                text = if (serverAlive) {
                    "Todavía no hay modelos descargados en este Ollama."
                } else {
                    "Inicia el servidor Ollama (o descarga Ollama arriba) para ver y gestionar tus modelos locales."
                },
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = palette.dim
            )
            SmallActionBtn(
                label = "⌕ ir a buscar y descargar modelos",
                fg = palette.bg0,
                bg = palette.pri,
                border = palette.pri,
                enabled = true,
                tag = "ollama_goto_search_btn",
                onClick = onGoToSearch
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(models, key = { _, m -> m.name }) { idx, m ->
            val isActive = isOllamaActiveProvider && m.name == activeModel
            val inRam = m.name in runningModels
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isActive) palette.pri.copy(alpha = 0.14f) else palette.bg1)
                    .border(1.dp, if (isActive) palette.pri else palette.border, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = m.name,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = if (isActive) palette.priBright else palette.text
                        )
                        val meta = listOfNotNull(
                            PiOllamaManager.formatSizeBytes(m.sizeBytes).takeIf { m.sizeBytes > 0L },
                            m.parameterSize.takeIf { it.isNotBlank() },
                            m.quantization.takeIf { it.isNotBlank() },
                            m.family.takeIf { it.isNotBlank() }
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = palette.dim
                            )
                        }
                    }
                    if (inRam) {
                        StatusBadge(text = "en RAM", kind = BadgeKind.INFO)
                    }
                    SmallActionBtn(
                        label = if (isActive) "✔ activo" else "▶ usar",
                        fg = if (isActive) palette.pri else palette.bg0,
                        bg = if (isActive) palette.pri.copy(alpha = 0.16f) else palette.accents.green,
                        border = if (isActive) palette.pri else palette.accents.green,
                        enabled = true,
                        tag = "ollama_use_local_$idx",
                        onClick = { onUseModel(m.name) }
                    )
                    SmallActionBtn(
                        label = "⌫",
                        fg = palette.accents.red,
                        bg = Color.Transparent,
                        border = palette.accents.red.copy(alpha = 0.5f),
                        enabled = true,
                        tag = "ollama_delete_local_$idx",
                        onClick = { onDeleteModel(m.name) }
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogSearchSection(
    query: String,
    category: String,
    searching: Boolean,
    catalog: List<OllamaCatalogModel>,
    localModelNames: Set<String>,
    pullingModel: String?,
    customModelInput: String,
    onCustomModelChange: (String) -> Unit,
    onQueryChange: (String) -> Unit,
    onSelectCategory: (String) -> Unit,
    onPullModel: (String, Boolean) -> Unit,
    onUseModel: (String) -> Unit
) {
    val palette = PiTheme.palette
    val categories = listOf("todos", "código", "ligero", "razonamiento", "chat", "embeddings")

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Buscador en catálogo + ollama.com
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
                    .testTag("ollama_catalog_search"),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text(
                            "buscar en catálogo y ollama.com (ej: qwen, gemma3, llama)…",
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

        // Descarga directa de cualquier modelo:tag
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
                    value = customModelInput,
                    onValueChange = onCustomModelChange,
                    singleLine = true,
                    textStyle = TextStyle(color = palette.text, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp),
                    cursorBrush = SolidColor(palette.pri),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ollama_custom_model_input"),
                    decorationBox = { inner ->
                        if (customModelInput.isEmpty()) {
                            Text(
                                "descargar tag exacto (ej: qwen2.5-coder:3b)",
                                color = palette.faint,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp
                            )
                        }
                        inner()
                    }
                )
            }
            SmallActionBtn(
                label = "⬇ pull + usar",
                fg = palette.bg0,
                bg = palette.accents.cyan,
                border = palette.accents.cyan,
                enabled = customModelInput.isNotBlank() && pullingModel == null,
                tag = "ollama_custom_pull_btn",
                onClick = { onPullModel(customModelInput, true) }
            )
        }

        // Chips de categoría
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

        // Lista de resultados del catálogo
        if (catalog.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Sin coincidencias. Puedes escribir cualquier modelo:tag arriba y pulsar «pull + usar».",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = palette.dim
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(catalog, key = { idx, item -> "${item.name}_$idx" }) { idx, item ->
                    CatalogModelCard(
                        item = item,
                        index = idx,
                        localModelNames = localModelNames,
                        pullingModel = pullingModel,
                        onPullModel = onPullModel,
                        onUseModel = onUseModel
                    )
                }
            }
        }
    }
}

@Composable
private fun CatalogModelCard(
    item: OllamaCatalogModel,
    index: Int,
    localModelNames: Set<String>,
    pullingModel: String?,
    onPullModel: (String, Boolean) -> Unit,
    onUseModel: (String) -> Unit
) {
    val palette = PiTheme.palette
    var selectedModelName by remember(item.name) { mutableStateOf(item.name) }
    val isDownloaded = selectedModelName.lowercase() in localModelNames ||
        ("${item.baseName}:latest".lowercase() in localModelNames && !selectedModelName.contains(':'))

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.bg1)
            .border(1.dp, if (isDownloaded) palette.accents.green.copy(alpha = 0.5f) else palette.border, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = selectedModelName,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.priBright,
                modifier = Modifier.weight(1f)
            )
            if (item.sizeHint.isNotBlank()) {
                Text(
                    text = item.sizeHint,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = palette.accents.amber
                )
            }
            StatusBadge(
                text = if (item.isRemoteSearchHit) "ollama.com" else item.category,
                kind = if (item.isRemoteSearchHit) BadgeKind.INFO else BadgeKind.OK
            )
        }
        Text(
            text = item.description,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
            color = palette.dim
        )
        if (item.tags.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                item.tags.forEach { tag ->
                    val candidate = if (tag == "latest") item.baseName else "${item.baseName}:$tag"
                    val sel = selectedModelName == candidate
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (sel) palette.pri.copy(alpha = 0.16f) else palette.bg0)
                            .border(1.dp, if (sel) palette.pri else palette.border, RoundedCornerShape(6.dp))
                            .clickable { selectedModelName = candidate }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tag,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                            color = if (sel) palette.pri else palette.dim
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isDownloaded) {
                SmallActionBtn(
                    label = "✔ listo · usar modelo",
                    fg = palette.bg0,
                    bg = palette.accents.green,
                    border = palette.accents.green,
                    enabled = true,
                    tag = "ollama_catalog_use_$index",
                    onClick = { onUseModel(selectedModelName) }
                )
            } else {
                SmallActionBtn(
                    label = "⬇ descargar",
                    fg = palette.priBright,
                    bg = palette.pri.copy(alpha = 0.14f),
                    border = palette.pri,
                    enabled = pullingModel == null,
                    tag = "ollama_catalog_pull_$index",
                    onClick = { onPullModel(selectedModelName, false) }
                )
                SmallActionBtn(
                    label = "⬇ descargar y usar",
                    fg = palette.bg0,
                    bg = palette.pri,
                    border = palette.pri,
                    enabled = pullingModel == null,
                    tag = "ollama_catalog_pull_use_$index",
                    onClick = { onPullModel(selectedModelName, true) }
                )
            }
        }
    }
}

@Composable
private fun SmallActionBtn(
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
