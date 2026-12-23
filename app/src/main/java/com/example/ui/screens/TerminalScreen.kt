package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.PI_COMMANDS
import com.example.engine.PermDecision
import com.example.engine.PiExtToolbarButton
import com.example.engine.PiMode
import com.example.engine.PiUiState
import com.example.engine.SlashCommand
import com.example.engine.TermEntry
import com.example.ui.components.BrailleSpinner
import com.example.ui.components.CompactNoteView
import com.example.ui.components.CostCardView
import com.example.ui.components.CrtScreenOverlay
import com.example.ui.components.ExtensionUiCardView
import com.example.ui.components.ExtensionWidgetsStrip
import com.example.ui.components.HelpCardView
import com.example.ui.components.PermissionCard
import com.example.ui.components.PiBannerView
import com.example.ui.components.QuestionPromptCard
import com.example.ui.components.RichMarkdownBlock
import com.example.ui.components.TodoCardView
import com.example.ui.components.ToolBlockCard
import com.example.engine.WorkspaceProjectStore
import com.example.ui.components.extAccentColor
import com.example.ui.components.rememberCrtFlickerAlpha
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun TerminalScreen(
    state: PiUiState,
    onPromptChange: (String) -> Unit,
    onSubmit: (String?) -> Unit,
    onInterrupt: () -> Unit,
    onClear: () -> Unit,
    onToggleTool: (String) -> Unit,
    onPermissionDecision: (String, PermDecision) -> Unit,
    onCopy: (String, String) -> Unit,
    onToggleMode: () -> Unit,
    onOpenModePicker: () -> Unit = onToggleMode,
    onCycleModel: () -> Unit,
    onOpenModelPicker: () -> Unit = onCycleModel,
    onCycleThinking: () -> Unit = {},
    onOpenProvider: () -> Unit = {},
    onOpenPalette: () -> Unit,
    onOpenConsole: () -> Unit,
    onOpenSessions: () -> Unit,
    onOpenProjects: () -> Unit = {},
    onOpenMcp: () -> Unit,
    onPickImage: () -> Unit,
    onPickDocument: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onHistoryUp: () -> Unit,
    onHistoryDown: () -> Unit,
    onForkFromEntry: (String) -> Unit,
    onRegenerateLast: () -> Unit,
    onRevertLastEdit: () -> Unit,
    onEditUserMessage: (String, String) -> Unit = { _, _ -> },
    onAnswerQuestion: (String, String) -> Unit = { _, _ -> },
    onExtensionAction: (String) -> Unit = {},
    onExtensionToolbarClick: (PiExtToolbarButton) -> Unit = {},
    onDismissExtensionWidget: (String, String) -> Unit = { _, _ -> },
    onToggleShowAllEntries: () -> Unit = {},
    showConsoleButton: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = PiTheme.palette
    val fx = PiTheme.fx
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val flickerAlpha = rememberCrtFlickerAlpha()
    val inputBringIntoView = remember { BringIntoViewRequester() }
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0

    var followAgent by remember { mutableStateOf(true) }
    var isProgrammaticScroll by remember { mutableStateOf(false) }
    val userDragging by listState.interactionSource.collectIsDraggedAsState()

    val activeProject = state.activeProject
    val filteredChat = remember(
        state.entries,
        activeProject?.maxVisibleMessages,
        activeProject?.compactSysMessages,
        state.showAllChatEntries
    ) {
        WorkspaceProjectStore.filterVisibleEntries(
            entries = state.entries,
            maxVisibleMessages = activeProject?.maxVisibleMessages ?: WorkspaceProjectStore.DEFAULT_MAX_VISIBLE_MESSAGES,
            compactSysMessages = activeProject?.compactSysMessages ?: false,
            showAllOverride = state.showAllChatEntries
        )
    }
    val visibleEntries = filteredChat.entries
    val wouldHideIfLimited by remember(
        state.entries,
        activeProject?.maxVisibleMessages,
        activeProject?.compactSysMessages
    ) {
        derivedStateOf {
            WorkspaceProjectStore.filterVisibleEntries(
                entries = state.entries,
                maxVisibleMessages = activeProject?.maxVisibleMessages ?: WorkspaceProjectStore.DEFAULT_MAX_VISIBLE_MESSAGES,
                compactSysMessages = activeProject?.compactSysMessages ?: false,
                showAllOverride = false
            ).totalHidden
        }
    }

    val canScrollToBottom by remember {
        derivedStateOf {
            listState.canScrollForward && visibleEntries.isNotEmpty()
        }
    }

    suspend fun scrollToExactBottom(animate: Boolean) {
        val last = visibleEntries.lastIndex
        if (last < 0) return
        isProgrammaticScroll = true
        try {
            if (animate) {
                listState.animateScrollToItem(last)
            }
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()
            if (lastVisible != null && lastVisible.index == last) {
                val delta = (lastVisible.offset + lastVisible.size) - layout.viewportEndOffset
                if (delta > 2) {
                    listState.scrollBy(delta.toFloat())
                }
            } else {
                listState.scrollToItem(last)
                withFrameNanos { }
                val postLayout = listState.layoutInfo
                val postLast = postLayout.visibleItemsInfo.lastOrNull()
                if (postLast != null && postLast.index == last) {
                    val delta = (postLast.offset + postLast.size) - postLayout.viewportEndOffset
                    if (delta > 2) {
                        listState.scrollBy(delta.toFloat())
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        } finally {
            isProgrammaticScroll = false
        }
    }

    // Al enviar un nuevo mensaje del usuario, volver a seguir al agente automáticamente
    val lastEntryId = visibleEntries.lastOrNull()?.id
    val lastEntryIsUser = visibleEntries.lastOrNull() is TermEntry.UserMsg
    LaunchedEffect(lastEntryId, lastEntryIsUser) {
        if (lastEntryIsUser) {
            followAgent = true
        }
    }

    // Si el usuario se desplaza hacia arriba deja de seguir; si vuelve abajo, retoma seguimiento
    LaunchedEffect(listState) {
        var prevIdx = listState.firstVisibleItemIndex
        var prevOff = listState.firstVisibleItemScrollOffset
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.isScrollInProgress
            )
        }.collect { (idx, off, inProgress) ->
            val scrolledUp = idx < prevIdx || (idx == prevIdx && off < prevOff)
            if (!isProgrammaticScroll && (inProgress || userDragging)) {
                if (scrolledUp) {
                    followAgent = false
                } else if (!listState.canScrollForward) {
                    followAgent = true
                }
            }
            prevIdx = idx
            prevOff = off
        }
    }

    // Seguir al agente en tiempo real cuando llegan nuevos mensajes o crece el contenido en streaming
    val tailContentSize by remember(visibleEntries) {
        derivedStateOf {
            when (val last = visibleEntries.lastOrNull()) {
                is TermEntry.AgentMsg -> last.markdown.length
                is TermEntry.ThinkLine -> last.label.length
                is TermEntry.ToolBlock -> last.rawOutput.length + if (last.isOpen) 1 else 0
                else -> 0
            }
        }
    }

    LaunchedEffect(visibleEntries.size, tailContentSize, followAgent, userDragging) {
        if (followAgent && !userDragging && visibleEntries.isNotEmpty()) {
            withFrameNanos { }
            scrollToExactBottom(animate = false)
        }
    }

    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            runCatching { inputBringIntoView.bringIntoView() }
            if (followAgent && !userDragging) {
                scrollToExactBottom(animate = true)
            }
        }
    }

    val allCommands = remember(state.extensions) {
        val extCmds = state.extensions
            .filter { it.enabled }
            .flatMap { ext ->
                ext.commands.map { c ->
                    SlashCommand(
                        cmd = c.cmd,
                        description = "[${ext.name}] ${c.description}",
                        takesArgs = c.actionType == "prompt" || c.payload.contains("{{input}}")
                    )
                }
            }
        PI_COMMANDS + extCmds
    }

    val autocompleteCommands = remember(state.promptText, allCommands) {
        val raw = state.promptText
        if (raw.startsWith("/") && !raw.contains(" ")) {
            val q = raw.lowercase()
            allCommands.filter { it.cmd.lowercase().startsWith(q) || it.description.lowercase().contains(q.removePrefix("/")) && q.length > 2 }
        } else emptyList()
    }

    val bloomElevation = (fx.bloom * 24f).dp
    val curve = fx.curvatureDp.dp

    Column(
        modifier = modifier
            .fillMaxSize()
            .shadow(
                elevation = bloomElevation,
                shape = RoundedCornerShape(18.dp),
                ambientColor = palette.pri,
                spotColor = palette.pri
            )
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.verticalGradient(listOf(palette.surface, palette.bg1))
            )
            .border(
                width = 1.dp,
                color = palette.pri.copy(alpha = 0.28f),
                shape = RoundedCornerShape(18.dp)
            )
    ) {
        // Barra de título de terminal (compacta, sin ocultar el título)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.overlay.copy(alpha = 0.65f))
                .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = 6.dp)
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(palette.accents.red))
                Box(Modifier.size(8.dp).clip(CircleShape).background(palette.accents.amber))
                Box(Modifier.size(8.dp).clip(CircleShape).background(palette.accents.green))
            }
            Text(
                text = "pi · ${state.backend.key}",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = palette.dim,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            state.extToolbarButtons.filter { it.placement == "header" }.forEach { btn ->
                TerminalHeaderChip(
                    label = "${btn.icon} ${btn.label}".trim(),
                    tag = "ext_hdr_btn_${btn.id}",
                    onClick = { onExtensionToolbarClick(btn) }
                )
            }
            TerminalHeaderChip(label = "◫", tag = "btn_open_sessions", onClick = onOpenSessions)
            TerminalHeaderChip(label = "⚡", tag = "btn_open_mcp", onClick = onOpenMcp)
            TerminalHeaderChip(label = "＋", tag = "btn_new_session", onClick = onClear)
            if (showConsoleButton) {
                IconButton(
                    onClick = onOpenConsole,
                    modifier = Modifier.testTag("btn_open_console")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "Consola de diseño",
                        tint = palette.pri,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            TerminalHeaderChip(label = "⌃K", tag = "btn_open_palette", onClick = onOpenPalette)
        }
        HorizontalDivider(color = palette.border)

        // Pantalla CRT
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(6.dp)
                .clip(RoundedCornerShape(curve))
                .background(palette.bg1)
                .border(1.dp, palette.border.copy(alpha = 0.7f), RoundedCornerShape(curve))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(flickerAlpha)
            ) {
                AnimatedVisibility(visible = state.extWidgets.isNotEmpty() && !imeVisible) {
                    ExtensionWidgetsStrip(
                        widgets = state.extWidgets,
                        onAction = onExtensionAction,
                        onDismissWidget = onDismissExtensionWidget
                    )
                }
                if (filteredChat.totalHidden > 0 || (state.showAllChatEntries && wouldHideIfLimited > 0)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val showAll = filteredChat.totalHidden > 0
                        val chipLabel = if (showAll) {
                            "↑ ${filteredChat.totalHidden} anteriores ocultos · ver todos"
                        } else {
                            "↺ aplicar límite (${activeProject?.name ?: "workspace"})"
                        }
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(99.dp))
                                .background(palette.surface.copy(alpha = 0.92f))
                                .border(1.dp, palette.accents.cyan.copy(alpha = 0.45f), RoundedCornerShape(99.dp))
                                .clickable {
                                    followAgent = false
                                    onToggleShowAllEntries()
                                }
                                .testTag(if (showAll) "btn_show_all_messages" else "btn_apply_chat_limit")
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = chipLabel,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.5.sp,
                                color = palette.accents.cyan,
                                maxLines = 1
                            )
                        }
                    }
                }
                // Lista de mensajes
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val lastAgentId = visibleEntries.lastOrNull { it is TermEntry.AgentMsg }?.id
                        itemsIndexed(visibleEntries, key = { idx, item -> "${idx}_${item.id}" }) { _, entry ->
                            when (entry) {
                                is TermEntry.Banner -> PiBannerView(entry)
                                is TermEntry.UserMsg -> UserMessageRow(
                                    entry = entry,
                                    enabled = !state.busy,
                                    onEditSubmit = { newText -> onEditUserMessage(entry.id, newText) }
                                )
                                is TermEntry.AgentMsg -> AgentMessageRow(
                                    entry = entry,
                                    isLatest = entry.id == lastAgentId && !state.busy,
                                    onCopy = { onCopy("respuesta", entry.markdown) },
                                    onCopyCode = onCopy,
                                    onFork = { onForkFromEntry(entry.id) },
                                    onRegenerate = onRegenerateLast
                                )
                                is TermEntry.SysMsg -> SysMessageRow(entry)
                                is TermEntry.ThinkLine -> ThinkLineRow(entry)
                                is TermEntry.ToolBlock -> ToolBlockCard(
                                    entry = entry,
                                    onToggle = { onToggleTool(entry.id) },
                                    onCopy = { payload -> onCopy("contenido", payload) },
                                    onRevert = if (state.checkpointCount > 0) onRevertLastEdit else null
                                )
                                is TermEntry.PermissionPrompt -> PermissionCard(
                                    entry = entry,
                                    onDecision = { d -> onPermissionDecision(entry.id, d) }
                                )
                                is TermEntry.HelpCard -> HelpCardView(entry)
                                is TermEntry.CostCard -> CostCardView(entry)
                                is TermEntry.CompactNote -> CompactNoteView(entry)
                                is TermEntry.TodoCard -> TodoCardView(entry)
                                is TermEntry.QuestionPrompt -> QuestionPromptCard(
                                    entry = entry,
                                    onAnswer = { ans -> onAnswerQuestion(entry.id, ans) }
                                )
                                is TermEntry.ExtensionUiCard -> ExtensionUiCardView(
                                    entry = entry,
                                    onAction = onExtensionAction
                                )
                            }
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = canScrollToBottom,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 10.dp, bottom = 10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .shadow(
                                    elevation = 8.dp,
                                    shape = RoundedCornerShape(99.dp),
                                    ambientColor = palette.pri,
                                    spotColor = palette.pri
                                )
                                .clip(RoundedCornerShape(99.dp))
                                .background(palette.surface.copy(alpha = 0.96f))
                                .border(1.5.dp, palette.pri, RoundedCornerShape(99.dp))
                                .clickable {
                                    followAgent = true
                                    scope.launch {
                                        scrollToExactBottom(animate = true)
                                    }
                                }
                                .testTag("btn_scroll_to_bottom")
                                .padding(horizontal = 13.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "↓ último",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.priBright,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                // Chips rápidos (compactados o plegados cuando el teclado ocupa pantalla)
                AnimatedVisibility(visible = !imeVisible) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 1.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (!state.providerKeyReady) {
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable(onClick = onOpenProvider)
                                    .testTag("quick_setup_api_chip"),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(palette.accents.amber.copy(alpha = 0.16f))
                                        .border(1.dp, palette.accents.amber.copy(alpha = 0.65f), RoundedCornerShape(99.dp))
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = "⚙ configurar API",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.accents.amber,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable(onClick = onOpenProjects)
                                .testTag("quick_projects_chip"),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(palette.accents.cyan.copy(alpha = 0.14f))
                                    .border(1.dp, palette.accents.cyan.copy(alpha = 0.55f), RoundedCornerShape(99.dp))
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = "⌂ ${state.activeProjectName}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.accents.cyan,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        val quickPrompts = listOf(
                            "/help",
                            "/model",
                            "/thinking",
                            "/projects",
                            "/extensions",
                            "/tree",
                            "/mcp",
                            "/pty",
                            "/git status",
                            "/env"
                        )
                        quickPrompts.forEach { q ->
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable { onSubmit(q) },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(palette.surface.copy(alpha = 0.85f))
                                        .border(1.dp, palette.border, RoundedCornerShape(99.dp))
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = q,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.5.sp,
                                        color = palette.dim,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                // Popup de autocompletado de comandos slash (scrollable, incluye extensiones)
                AnimatedVisibility(visible = autocompleteCommands.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.overlay)
                            .border(1.dp, palette.pri.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                            .heightIn(max = if (imeVisible) 140.dp else 220.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        autocompleteCommands.forEach { cmd ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .clickable {
                                        if (cmd.takesArgs) onPromptChange("${cmd.cmd} ")
                                        else onSubmit(cmd.cmd)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = cmd.cmd,
                                    color = palette.accents.amber,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.width(96.dp)
                                )
                                Text(
                                    text = cmd.description,
                                    color = palette.dim,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // Chips de archivos/imágenes adjuntas
                AnimatedVisibility(visible = state.attachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.attachments.forEach { att ->
                            Row(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.pri.copy(alpha = 0.12f))
                                    .border(1.dp, palette.pri.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = (if (att.isImage) "▣ " else "◫ ") + att.displayName.take(18),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp,
                                    color = palette.priBright
                                )
                                Text(
                                    text = "✕",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = palette.accents.red,
                                    modifier = Modifier
                                        .clickable { onRemoveAttachment(att.id) }
                                        .padding(horizontal = 2.dp)
                                )
                            }
                        }
                    }
                }

                // Zona de entrada (siempre visible por encima del teclado)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewRequester(inputBringIntoView)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(palette.surface.copy(alpha = 0.78f))
                        .border(1.dp, palette.pri.copy(alpha = 0.36f), RoundedCornerShape(11.dp))
                        .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "▣",
                        color = palette.dim,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onPickImage)
                            .testTag("attach_image_btn")
                            .padding(horizontal = 5.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "◫",
                        color = palette.dim,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onPickDocument)
                            .testTag("attach_doc_btn")
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "❯",
                        color = palette.pri,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    BasicTextField(
                        value = state.promptText,
                        onValueChange = onPromptChange,
                        maxLines = 3,
                        textStyle = TextStyle(
                            color = palette.priBright,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = fx.fontSizeSp.sp
                        ),
                        cursorBrush = SolidColor(palette.pri),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { onSubmit(null) }),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("terminal_prompt_input")
                            .onFocusEvent { ev ->
                                if (ev.isFocused) {
                                    scope.launch { inputBringIntoView.bringIntoView() }
                                }
                            }
                            .onPreviewKeyEvent { ev ->
                                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when {
                                    ev.key == Key.Enter && !ev.isShiftPressed -> {
                                        onSubmit(null); true
                                    }
                                    ev.key == Key.DirectionUp && state.promptText.isEmpty() -> {
                                        onHistoryUp(); true
                                    }
                                    ev.key == Key.DirectionDown -> {
                                        onHistoryDown(); true
                                    }
                                    else -> false
                                }
                            },
                        decorationBox = { inner ->
                            if (state.promptText.isEmpty()) {
                                Text(
                                    text = if (state.busy) {
                                        "pi trabajando… (esc)"
                                    } else {
                                        "pídele algo a pi… (/ comandos)"
                                    },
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
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (state.busy) palette.accents.red
                                else palette.pri
                            )
                            .clickable {
                                if (state.busy) onInterrupt() else onSubmit(null)
                            }
                            .testTag("terminal_send_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (state.busy) "■" else "↵",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = palette.bg0
                        )
                    }
                }

                // Barra de estado
                HorizontalDivider(color = palette.border)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.overlay.copy(alpha = 0.62f))
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val activeExtMode = state.activeExtMode
                    val modeColor = extAccentColor(state.activeModeAccent, palette)
                    val modeIcon = activeExtMode?.icon ?: "●"
                    val subCountSuffix = if (activeExtMode != null && activeExtMode.subagents.isNotEmpty()) {
                        " · ${activeExtMode.subagents.size}sub"
                    } else ""
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(6.dp))
                            .background(modeColor.copy(alpha = 0.12f))
                            .border(1.dp, modeColor.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                            .clickable(onClick = onOpenModePicker)
                            .testTag("status_mode_pill")
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "$modeIcon ${state.activeModeLabel}$subCountSuffix ▾",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.5.sp,
                            color = modeColor,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.accents.cyan.copy(alpha = 0.10f))
                            .border(1.dp, palette.accents.cyan.copy(alpha = 0.40f), RoundedCornerShape(6.dp))
                            .clickable(onClick = onOpenProjects)
                            .testTag("status_project_pill")
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "⌂ ${state.activeProjectName} ▾",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.5.sp,
                            color = palette.accents.cyan,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.pri.copy(alpha = 0.08f))
                            .border(1.dp, palette.pri.copy(alpha = 0.30f), RoundedCornerShape(6.dp))
                            .clickable(onClick = onOpenModelPicker)
                            .testTag("status_model_pill")
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${state.activeModel} ▾",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.5.sp,
                            color = palette.priBright,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    val thinkLvl = state.providerConfig.thinkingLevel.ifBlank { "off" }
                    val thinkActive = thinkLvl != "off"
                    Text(
                        text = "think:$thinkLvl",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        fontWeight = if (thinkActive) FontWeight.Bold else FontWeight.Normal,
                        color = if (thinkActive) palette.accents.cyan else palette.faint,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onCycleThinking)
                            .testTag("status_thinking_pill")
                            .padding(vertical = 4.dp)
                    )
                    Text(
                        text = "main*",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.accents.violet,
                        maxLines = 1,
                        softWrap = false
                    )
                    state.extStatusPills.forEach { pill ->
                        val pColor = extAccentColor(pill.accent, palette)
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(6.dp))
                                .background(pColor.copy(alpha = 0.14f))
                                .border(1.dp, pColor.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                .clickable(enabled = !pill.onClickCmd.isNullOrBlank()) {
                                    pill.onClickCmd?.let(onExtensionAction)
                                }
                                .testTag("ext_status_pill_${pill.id}")
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${pill.icon} ${pill.label}".trim(),
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                color = pColor,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    state.extToolbarButtons.filter { it.placement != "header" }.forEach { btn ->
                        val bColor = extAccentColor(btn.accent, palette)
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(6.dp))
                                .background(bColor.copy(alpha = 0.14f))
                                .border(1.dp, bColor.copy(alpha = 0.48f), RoundedCornerShape(6.dp))
                                .clickable { onExtensionToolbarClick(btn) }
                                .testTag("ext_toolbar_btn_${btn.id}")
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${btn.icon} ${btn.label}".trim(),
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                color = bColor,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    if (state.busy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.clickable(onClick = onInterrupt)
                        ) {
                            BrailleSpinner(color = palette.accents.amber, fontSizeSp = 11f)
                            Text("generando · esc", color = palette.accents.amber, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                        }
                    }
                    // Barra de contexto
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text("ctx", color = palette.faint, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                        Box(
                            modifier = Modifier
                                .width(54.dp)
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(palette.border)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(state.contextPercent / 100f)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(palette.pri, palette.accents.amber, palette.accents.red)
                                        )
                                    )
                            )
                        }
                        Text("${state.contextPercent}%", color = palette.dim, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                    }
                    Text(
                        text = "↑${"%.1f".format(state.tokIn / 1000.0)}k ↓${"%.1f".format(state.tokOut / 1000.0)}k",
                        color = palette.dim,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp
                    )
                    Text(
                        text = "$${"%.3f".format(state.costUsd)}",
                        color = palette.dim,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp
                    )
                    val mins = state.elapsedSecs / 60
                    val secs = state.elapsedSecs % 60
                    Text(
                        text = String.format("%02d:%02d", mins, secs),
                        color = palette.faint,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp
                    )
                }
            }

            // Capa CRT superpuesta (scanlines + banda + viñeta)
            CrtScreenOverlay(modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun TerminalHeaderChip(label: String, tag: String, onClick: () -> Unit) {
    val palette = PiTheme.palette
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(palette.bg1)
                .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                .padding(horizontal = 7.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = palette.dim,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun UserMessageRow(
    entry: TermEntry.UserMsg,
    enabled: Boolean = true,
    onEditSubmit: (String) -> Unit = {}
) {
    val palette = PiTheme.palette
    val fx = PiTheme.fx
    var editing by remember(entry.id) { mutableStateOf(false) }
    var draft by remember(entry.id, entry.text) { mutableStateOf(entry.text) }

    if (editing) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(palette.surface)
                .border(1.dp, palette.accents.amber.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("✎", color = palette.accents.amber, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold)
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                maxLines = 4,
                textStyle = TextStyle(
                    color = palette.priBright,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = fx.fontSizeSp.sp,
                    lineHeight = (fx.fontSizeSp * fx.lineHeight).sp
                ),
                cursorBrush = SolidColor(palette.pri),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    val trimmed = draft.trim()
                    if (trimmed.isNotEmpty()) {
                        editing = false
                        onEditSubmit(trimmed)
                    }
                }),
                modifier = Modifier
                    .weight(1f)
                    .testTag("user_edit_input")
            )
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(7.dp))
                    .background(palette.bg1)
                    .border(1.dp, palette.border, RoundedCornerShape(7.dp))
                    .clickable {
                        draft = entry.text
                        editing = false
                    }
                    .testTag("user_edit_cancel_btn")
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("✕", color = palette.dim, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
            }
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(7.dp))
                    .background(palette.pri)
                    .clickable {
                        val trimmed = draft.trim()
                        if (trimmed.isNotEmpty()) {
                            editing = false
                            onEditSubmit(trimmed)
                        }
                    }
                    .testTag("user_edit_send_btn")
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("↵", color = palette.bg0, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("❯", color = palette.accents.amber, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold)
            Text(
                text = entry.text,
                color = palette.priBright,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Medium,
                fontSize = fx.fontSizeSp.sp,
                lineHeight = (fx.fontSizeSp * fx.lineHeight).sp,
                modifier = Modifier.weight(1f)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = entry.time,
                    color = palette.faint,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    softWrap = false
                )
                if (enabled) {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable {
                                draft = entry.text
                                editing = true
                            }
                            .testTag("user_edit_btn"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "✎",
                            color = palette.dim,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentMessageRow(
    entry: TermEntry.AgentMsg,
    isLatest: Boolean = false,
    onCopy: () -> Unit = {},
    onCopyCode: ((String, String) -> Unit)? = null,
    onFork: () -> Unit = {},
    onRegenerate: () -> Unit = {}
) {
    val palette = PiTheme.palette
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("π", color = palette.pri, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RichMarkdownBlock(
                markdown = entry.markdown,
                isStreaming = entry.isStreaming,
                onCopyCode = onCopyCode
            )
            if (!entry.isStreaming) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 2.dp)
                ) {
                    if (!entry.meta.isNullOrBlank()) {
                        Text(
                            text = entry.meta,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = palette.faint,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Text(
                        text = "⧉ copiar",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = palette.dim,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onCopy)
                            .testTag("agent_copy_btn")
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                    Text(
                        text = "⑂ fork",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = palette.dim,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onFork)
                            .testTag("agent_fork_btn")
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                    if (isLatest) {
                        Text(
                            text = "↻ regenerar",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = palette.pri,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable(onClick = onRegenerate)
                                .testTag("agent_regen_btn")
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SysMessageRow(entry: TermEntry.SysMsg) {
    val palette = PiTheme.palette
    val color = if (entry.isError) palette.accents.red else palette.accents.cyan
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(if (entry.isError) "✖" else "ℹ", color = color, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold)
        Text(
            text = entry.text,
            color = color,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ThinkLineRow(entry: TermEntry.ThinkLine) {
    val palette = PiTheme.palette
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (entry.done) {
            Text("✔", color = palette.accents.green, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold)
        } else {
            BrailleSpinner(color = palette.accents.amber, fontSizeSp = 12f)
        }
        Text(
            text = entry.label,
            color = palette.dim,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 12.sp
        )
    }
}
