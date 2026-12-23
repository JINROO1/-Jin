package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.engine.McpToolDef
import com.example.engine.PiExtensionItem
import com.example.engine.PiMcpServerConfig
import com.example.engine.PiSkillItem
import com.example.engine.SavedSessionInfo
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SessionsDialog(
    activeSessionId: String,
    sessions: List<SavedSessionInfo>,
    alwaysAllowedCount: Int,
    checkpointCount: Int,
    activeProjectId: String = "default",
    activeProjectName: String = "workspace",
    projectNamesById: Map<String, String> = emptyMap(),
    onNewSession: () -> Unit,
    onSelectSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onExportSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onClearAlwaysAllowed: () -> Unit,
    onUndoEdit: () -> Unit,
    onImportFolder: () -> Unit,
    onExportFolder: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = PiTheme.palette
    var editingId by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var showAllProjects by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }
    val displayedSessions = remember(sessions, activeProjectId, showAllProjects) {
        if (showAllProjects) sessions else sessions.filter { it.projectId == activeProjectId }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(palette.overlay)
                .border(1.dp, palette.pri.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("◫ sesiones & workspace", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = palette.pri)
                Text(
                    "✕",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 16.sp,
                    color = palette.dim,
                    modifier = Modifier.minimumInteractiveComponentSize().clickable(onClick = onDismiss).padding(horizontal = 8.dp)
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.pri)
                        .clickable { onNewSession(); onDismiss() }
                        .testTag("sessions_new_btn")
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("+ nueva sesión", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = palette.bg0)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.bg1)
                        .border(1.dp, palette.pri.copy(alpha = 0.4f), RoundedCornerShape(9.dp))
                        .clickable { onDismiss(); onImportFolder() }
                        .testTag("sessions_import_folder_btn")
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("◫ importar carpeta", fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, color = palette.pri)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.bg1)
                        .border(1.dp, palette.accents.cyan.copy(alpha = 0.4f), RoundedCornerShape(9.dp))
                        .clickable { onDismiss(); onExportFolder() }
                        .testTag("sessions_export_folder_btn")
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("↑ exportar workspace", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = palette.accents.cyan)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.bg1)
                        .border(1.dp, palette.accents.amber.copy(alpha = 0.4f), RoundedCornerShape(9.dp))
                        .clickable { onUndoEdit() }
                        .testTag("sessions_undo_btn")
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("↶ deshacer ($checkpointCount)", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = palette.accents.amber)
                }
            }

            HorizontalDivider(color = palette.border)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PiActionChip(
                    label = "⌂ $activeProjectName (${sessions.count { it.projectId == activeProjectId }})",
                    fg = if (!showAllProjects) palette.priBright else palette.dim,
                    bg = if (!showAllProjects) palette.pri.copy(alpha = 0.20f) else palette.bg1,
                    border = if (!showAllProjects) palette.pri else palette.border,
                    tag = "sessions_filter_project",
                    onClick = { showAllProjects = false }
                )
                PiActionChip(
                    label = "todos (${sessions.size})",
                    fg = if (showAllProjects) palette.accents.cyan else palette.dim,
                    bg = if (showAllProjects) palette.accents.cyan.copy(alpha = 0.16f) else palette.bg1,
                    border = if (showAllProjects) palette.accents.cyan.copy(alpha = 0.55f) else palette.border,
                    tag = "sessions_filter_all",
                    onClick = { showAllProjects = true }
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (displayedSessions.isEmpty()) {
                    Text(
                        if (showAllProjects) "Aún no hay sesiones guardadas."
                        else "Aún no hay chats guardados en «$activeProjectName».",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        color = palette.faint
                    )
                }
                displayedSessions.forEach { s ->
                    val isCurrent = s.id == activeSessionId
                    val projLabel = projectNamesById[s.projectId] ?: s.projectId
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isCurrent) palette.pri.copy(alpha = 0.1f) else palette.bg1)
                            .border(1.dp, if (isCurrent) palette.pri else palette.border, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (editingId == s.id) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                BasicTextField(
                                    value = renameText,
                                    onValueChange = { renameText = it },
                                    singleLine = true,
                                    textStyle = TextStyle(color = palette.priBright, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp),
                                    cursorBrush = SolidColor(palette.pri),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(palette.bg0)
                                        .border(1.dp, palette.pri.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                                Text(
                                    "✔",
                                    fontFamily = JetBrainsMonoFamily,
                                    color = palette.accents.green,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.minimumInteractiveComponentSize().clickable {
                                        onRenameSession(s.id, renameText)
                                        editingId = null
                                    }.padding(horizontal = 8.dp)
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { onSelectSession(s.id); onDismiss() },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = (if (isCurrent) "● " else "") + s.title,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                        fontSize = 12.sp,
                                        color = if (isCurrent) palette.pri else palette.priBright,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${s.messageCount} msgs · ${fmt.format(Date(s.updatedAtMs))}" +
                                            if (showAllProjects) " · ⌂ $projLabel" else "",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        color = palette.faint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MiniAction("renombrar", palette.dim) { editingId = s.id; renameText = s.title }
                            MiniAction("exportar .md", palette.pri) { onExportSession(s.id) }
                            MiniAction("borrar", palette.accents.red) { onDeleteSession(s.id) }
                        }
                    }
                }
            }

            if (alwaysAllowedCount > 0) {
                HorizontalDivider(color = palette.border)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "reglas «permitir siempre»: $alwaysAllowedCount",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.dim
                    )
                    Text(
                        "limpiar",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.accents.amber,
                        modifier = Modifier.minimumInteractiveComponentSize().clickable(onClick = onClearAlwaysAllowed).padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun McpAndSkillsDialog(
    initialTab: Int = 0,
    servers: List<PiMcpServerConfig>,
    discoveredTools: List<McpToolDef>,
    extensions: List<PiExtensionItem>,
    skills: List<PiSkillItem>,
    rootfsInstalled: Boolean = false,
    distroLabel: String = "Linux",
    bansosInstallBusy: Boolean = false,
    bansosInstallStatus: String = "",
    onOpenLinuxEnv: () -> Unit = {},
    onAddServer: (name: String, urlOrCmd: String, token: String?, transport: String) -> Unit,
    onToggleServer: (String, Boolean) -> Unit,
    onDeleteServer: (String) -> Unit,
    onRefreshMcpTools: () -> Unit,
    onImportExtension: () -> Unit,
    onAddQuickExtension: (name: String, desc: String, slashCmd: String, actionType: String, payload: String, systemPrompt: String) -> Unit,
    onInstallPiBansos: () -> Unit = {},
    onInstallSampleExtension: () -> Unit,
    onInstallAgentTeamTemplate: () -> Unit = {},
    onToggleExtension: (String, Boolean) -> Unit,
    onDeleteExtension: (String) -> Unit,
    onReloadExtensions: () -> Unit,
    onAddSkill: (name: String, desc: String, prompt: String) -> Unit,
    onToggleSkill: (String, Boolean) -> Unit,
    onDeleteSkill: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = PiTheme.palette
    var tab by remember(initialTab) { mutableStateOf(initialTab.coerceIn(0, 2)) } // 0=MCP, 1=Ext, 2=Skills

    var srvName by remember { mutableStateOf("") }
    var srvUrl by remember { mutableStateOf("") }
    var srvToken by remember { mutableStateOf("") }
    var srvTransport by remember { mutableStateOf("http") }

    var extName by remember { mutableStateOf("") }
    var extDesc by remember { mutableStateOf("") }
    var extCmd by remember { mutableStateOf("") }
    var extActionType by remember { mutableStateOf("prompt") } // "prompt" | "shell" | "http"
    var extPayload by remember { mutableStateOf("") }
    var extSysPrompt by remember { mutableStateOf("") }

    var skName by remember { mutableStateOf("") }
    var skDesc by remember { mutableStateOf("") }
    var skPrompt by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(palette.overlay)
                .border(1.dp, palette.pri.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "⚙ MCP · extensiones · skills",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.pri,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "✕",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 16.sp,
                    color = palette.dim,
                    modifier = Modifier.minimumInteractiveComponentSize().clickable(onClick = onDismiss).padding(horizontal = 8.dp)
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TabChip("MCP (${servers.size})", tab == 0, Modifier.weight(1f)) { tab = 0 }
                TabChip("Ext (${extensions.count { it.enabled }})", tab == 1, Modifier.weight(1f)) { tab = 1 }
                TabChip("Skills (${skills.count { it.enabled }})", tab == 2, Modifier.weight(1f)) { tab = 2 }
            }

            HorizontalDivider(color = palette.border)

            if (tab == 0) {
                Text(
                    "Conecta servidores MCP por Streamable HTTP (JSON-RPC 2.0) o stdio local (sh / proot rootfs).",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    color = palette.dim
                )
                servers.forEach { srv ->
                    val toolCount = discoveredTools.count { it.serverId == srv.id }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(palette.bg1)
                            .border(1.dp, palette.border, RoundedCornerShape(9.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(srv.name, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = palette.priBright)
                            Text(
                                "[${srv.transport}] ${srv.url} · $toolCount tools" + if (srv.hasToken) " · 🔐" else "",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.5.sp,
                                color = palette.faint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = srv.enabled,
                            onCheckedChange = { onToggleServer(srv.id, it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = palette.pri, checkedTrackColor = palette.pri.copy(alpha = 0.25f))
                        )
                        Text(
                            "✕",
                            fontFamily = JetBrainsMonoFamily,
                            color = palette.accents.red,
                            modifier = Modifier.minimumInteractiveComponentSize().clickable { onDeleteServer(srv.id) }.padding(6.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.bg1)
                        .border(1.dp, palette.pri.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
                        .clickable(onClick = onRefreshMcpTools)
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("↻ descubrir herramientas (${discoveredTools.size} activas)", fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, color = palette.pri)
                }

                Spacer(Modifier.height(2.dp))
                Text("añadir servidor MCP", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.dim)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TabChip("HTTP remota", srvTransport == "http", Modifier.weight(1f)) { srvTransport = "http" }
                    TabChip("stdio local", srvTransport == "stdio", Modifier.weight(1f)) { srvTransport = "stdio" }
                }
                CompactInput("nombre (ej: github)", srvName) { srvName = it }
                CompactInput(
                    if (srvTransport == "http") "https://tu-servidor/mcp" else "comando (ej: npx -y @modelcontextprotocol/server-filesystem /)",
                    srvUrl
                ) { srvUrl = it }
                if (srvTransport == "http") {
                    CompactInput("Bearer token opcional (cifrado en Keystore)", srvToken, secret = true) { srvToken = it }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.pri)
                        .clickable {
                            if (srvUrl.isNotBlank()) {
                                onAddServer(srvName, srvUrl, srvToken.takeIf { it.isNotBlank() && srvTransport == "http" }, srvTransport)
                                srvName = ""; srvUrl = ""; srvToken = ""
                            }
                        }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("+ añadir MCP", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = palette.bg0)
                }
            } else if (tab == 1) {
                Text(
                    "Soporte seguro para Android (sin carga dinámica .dex/.so): manifiestos JSON (pi-extension.json), scripts en PRoot/sh (.sh, .js, .ts, .py), comandos /slash, tools LLM y webhooks HTTP anti-SSRF.",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    color = palette.dim
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.pri)
                            .clickable(onClick = onImportExtension)
                            .testTag("ext_import_btn")
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("◫ importar archivo", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.5.sp, color = palette.bg0, maxLines = 1, softWrap = false)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.bg1)
                            .border(1.dp, palette.pri.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .clickable(onClick = onReloadExtensions)
                            .testTag("ext_reload_btn")
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("↻ /reload", fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, color = palette.pri, maxLines = 1, softWrap = false)
                    }
                }
                val bansosInstalled = extensions.any { it.id == "ext_pi_bansos" }
                if (!rootfsInstalled) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.accents.amber.copy(alpha = 0.10f))
                            .border(1.dp, palette.accents.amber.copy(alpha = 0.50f), RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "🔒 pi-bansos bloqueado · requiere Linux instalado",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.5.sp,
                            color = palette.accents.amber,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "Instala primero una distribución Linux ($distroLabel) en «entorno». Luego pi-bansos instalará Node.js >= 22, npm y bansos-router automáticamente antes de activarse.",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp,
                            color = palette.dim
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(7.dp))
                                .background(palette.accents.amber.copy(alpha = 0.20f))
                                .border(1.dp, palette.accents.amber.copy(alpha = 0.65f), RoundedCornerShape(7.dp))
                                .clickable {
                                    onDismiss()
                                    onOpenLinuxEnv()
                                }
                                .testTag("ext_bansos_requires_linux_btn")
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "◫ ir a «entorno» a instalar Linux",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.5.sp,
                                color = palette.accents.amber,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (bansosInstalled) palette.accents.green.copy(alpha = 0.14f)
                                else palette.accents.cyan.copy(alpha = 0.14f)
                            )
                            .border(
                                1.dp,
                                if (bansosInstalled) palette.accents.green.copy(alpha = 0.65f)
                                else palette.accents.cyan.copy(alpha = 0.65f),
                                RoundedCornerShape(8.dp)
                            )
                            .clickable(enabled = !bansosInstallBusy) {
                                onInstallPiBansos()
                            }
                            .testTag("ext_install_bansos_btn")
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = when {
                                bansosInstallBusy -> "⏳ instalando dependencias de pi-bansos…"
                                bansosInstalled -> "✔ pi-bansos instalado (reinstalar deps / verificar)"
                                else -> "⚡ instalar dependencias + pi-bansos completo"
                            },
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.5.sp,
                            color = if (bansosInstalled) palette.accents.green else palette.accents.cyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (bansosInstallBusy && bansosInstallStatus.isNotBlank()) {
                                bansosInstallStatus
                            } else {
                                "Rootfs listo · instala Node.js ≥ 22, npm, bansos-router y luego registra /bansos"
                            },
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.sp,
                            color = palette.dim,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.bg1)
                        .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                        .clickable(onClick = onInstallSampleExtension)
                        .testTag("ext_sample_btn")
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("+ instalar extensión de ejemplo (android-check)", fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, color = palette.accents.cyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.accents.violet.copy(alpha = 0.10f))
                        .border(1.dp, palette.accents.violet.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .clickable(onClick = onInstallAgentTeamTemplate)
                        .testTag("ext_team_template_btn")
                        .padding(vertical = 7.dp, horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("+ plantilla UI: modo «equipo» + 3 sub-agentes", fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = palette.accents.violet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                if (extensions.isEmpty()) {
                    Text(
                        "Sin extensiones instaladas. Importa un .json/.sh/.js/.py o coloca archivos en <workspace>/.pi/extensions/ y usa /reload.",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.faint
                    )
                }
                extensions.forEach { ext ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(palette.bg1)
                            .border(1.dp, if (ext.enabled) palette.pri.copy(alpha = 0.5f) else palette.border, RoundedCornerShape(9.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${ext.name} [${ext.source}]",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.5.sp,
                                color = palette.priBright,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val uiSummary = buildList {
                                if (ext.ui.modes.isNotEmpty()) add("${ext.ui.modes.size} modo")
                                if (ext.ui.toolbarButtons.isNotEmpty()) add("${ext.ui.toolbarButtons.size} btn")
                                if (ext.ui.panels.isNotEmpty()) add("${ext.ui.panels.size} panel")
                            }.joinToString(" · ")
                            Text(
                                "${ext.commands.size} cmd · ${ext.tools.size} tool · ${ext.hooks.size} hook" +
                                    (if (uiSummary.isNotEmpty()) " · $uiSummary" else "") +
                                    if (ext.commands.isNotEmpty()) " (${ext.commands.joinToString(" ") { it.cmd }})" else "",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.5.sp,
                                color = palette.faint,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = ext.enabled,
                            onCheckedChange = { onToggleExtension(ext.id, it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = palette.pri, checkedTrackColor = palette.pri.copy(alpha = 0.25f))
                        )
                        Text(
                            "✕",
                            fontFamily = JetBrainsMonoFamily,
                            color = palette.accents.red,
                            modifier = Modifier.minimumInteractiveComponentSize().clickable { onDeleteExtension(ext.id) }.padding(6.dp)
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))
                Text("crear extensión rápida", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.dim)
                CompactInput("nombre (ej: review)", extName) { extName = it }
                CompactInput("descripción corta", extDesc) { extDesc = it }
                CompactInput("comando slash (ej: /review)", extCmd) { extCmd = it }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TabChip("prompt", extActionType == "prompt", Modifier.weight(1f)) { extActionType = "prompt" }
                    TabChip("shell", extActionType == "shell", Modifier.weight(1f)) { extActionType = "shell" }
                    TabChip("http", extActionType == "http", Modifier.weight(1f)) { extActionType = "http" }
                }
                CompactInput(
                    when (extActionType) {
                        "shell" -> "comando shell (usa {{input}} opcional)"
                        "http" -> "https://tu-webhook/pi-ext"
                        else -> "prompt para enviar al agente Pi"
                    },
                    extPayload,
                    singleLine = extActionType != "prompt"
                ) { extPayload = it }
                CompactInput("prompt extra de sistema (opcional)", extSysPrompt, singleLine = false) { extSysPrompt = it }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.pri)
                        .clickable {
                            if (extName.isNotBlank() && (extPayload.isNotBlank() || extSysPrompt.isNotBlank())) {
                                onAddQuickExtension(extName, extDesc, extCmd, extActionType, extPayload, extSysPrompt)
                                extName = ""; extDesc = ""; extCmd = ""; extPayload = ""; extSysPrompt = ""
                            }
                        }
                        .testTag("ext_save_btn")
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("+ guardar extensión", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = palette.bg0)
                }
            } else {
                Text(
                    "Las skills activas se inyectan en el prompt de sistema del agente Pi.",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    color = palette.dim
                )
                skills.forEach { sk ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(palette.bg1)
                            .border(1.dp, if (sk.enabled) palette.pri.copy(alpha = 0.5f) else palette.border, RoundedCornerShape(9.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(sk.name, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = palette.priBright)
                            Text(sk.description, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = palette.faint, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Switch(
                            checked = sk.enabled,
                            onCheckedChange = { onToggleSkill(sk.id, it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = palette.pri, checkedTrackColor = palette.pri.copy(alpha = 0.25f))
                        )
                        Text(
                            "✕",
                            fontFamily = JetBrainsMonoFamily,
                            color = palette.accents.red,
                            modifier = Modifier.minimumInteractiveComponentSize().clickable { onDeleteSkill(sk.id) }.padding(6.dp)
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text("crear skill local", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.dim)
                CompactInput("nombre", skName) { skName = it }
                CompactInput("descripción corta", skDesc) { skDesc = it }
                CompactInput("instrucciones para el agente", skPrompt, singleLine = false) { skPrompt = it }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.pri)
                        .clickable {
                            if (skName.isNotBlank() && skPrompt.isNotBlank()) {
                                onAddSkill(skName, skDesc, skPrompt)
                                skName = ""; skDesc = ""; skPrompt = ""
                            }
                        }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("+ guardar skill", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = palette.bg0)
                }
            }
        }
    }
}

@Composable
private fun TabChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val palette = PiTheme.palette
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) palette.pri.copy(alpha = 0.16f) else palette.bg1)
            .border(1.dp, if (selected) palette.pri else palette.border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            fontSize = 11.sp,
            color = if (selected) palette.pri else palette.dim,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MiniAction(label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    val palette = PiTheme.palette
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(6.dp))
            .background(palette.bg0)
            .border(1.dp, palette.border, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = color)
    }
}

@Composable
private fun CompactInput(
    placeholder: String,
    value: String,
    secret: Boolean = false,
    singleLine: Boolean = true,
    onValueChange: (String) -> Unit
) {
    val palette = PiTheme.palette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(palette.bg0)
            .border(1.dp, palette.border, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            maxLines = if (singleLine) 1 else 3,
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            textStyle = TextStyle(color = palette.priBright, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp),
            cursorBrush = SolidColor(palette.pri),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (value.isEmpty()) Text(placeholder, color = palette.faint, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
                inner()
            }
        )
    }
}
