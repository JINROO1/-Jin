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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import com.example.engine.WorkspaceProject
import com.example.engine.WorkspaceProjectStore
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectsDialog(
    activeProjectId: String,
    projects: List<WorkspaceProject>,
    sessionsByProject: Map<String, Int> = emptyMap(),
    onSelectProject: (String) -> Unit,
    onCreateProject: (name: String, description: String, chatRules: String, maxVisibleMessages: Int, compactSysMessages: Boolean) -> Unit,
    onUpdateProject: (id: String, name: String, description: String, chatRules: String, maxVisibleMessages: Int, compactSysMessages: Boolean) -> Unit,
    onDeleteProject: (id: String) -> Unit,
    onImportFolder: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = PiTheme.palette
    var formOpen by remember { mutableStateOf(false) }
    var editingProjectId by remember { mutableStateOf<String?>(null) }
    var nameInput by remember { mutableStateOf("") }
    var descInput by remember { mutableStateOf("") }
    var rulesInput by remember { mutableStateOf("") }
    var maxVisibleInput by remember { mutableStateOf(WorkspaceProjectStore.DEFAULT_MAX_VISIBLE_MESSAGES) }
    var compactSysInput by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }

    fun resetForm() {
        formOpen = false
        editingProjectId = null
        nameInput = ""
        descInput = ""
        rulesInput = ""
        maxVisibleInput = WorkspaceProjectStore.DEFAULT_MAX_VISIBLE_MESSAGES
        compactSysInput = false
        formError = null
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
                    text = "⌂ proyectos del workspace",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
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
                        .testTag("projects_dialog_close")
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

            // Botones superiores: crear / importar carpeta
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.accents.green.copy(alpha = 0.16f))
                        .border(1.dp, palette.accents.green.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                        .clickable {
                            editingProjectId = null
                            nameInput = ""
                            descInput = ""
                            rulesInput = ""
                            maxVisibleInput = WorkspaceProjectStore.DEFAULT_MAX_VISIBLE_MESSAGES
                            compactSysInput = false
                            formError = null
                            formOpen = !formOpen
                        }
                        .testTag("btn_new_project")
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (formOpen && editingProjectId == null) "− cancelar" else "＋ nuevo proyecto",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = palette.accents.green,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.accents.cyan.copy(alpha = 0.12f))
                        .border(1.dp, palette.accents.cyan.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .clickable(onClick = onImportFolder)
                        .testTag("project_import_saf")
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "↓ importar carpeta",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = palette.accents.cyan,
                        maxLines = 1
                    )
                }
            }

            // Formulario inline crear/editar
            if (formOpen) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.bg1)
                        .border(1.dp, palette.pri.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (editingProjectId != null) "✎ editar proyecto y reglas" else "＋ crear proyecto con chat propio",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = palette.priBright
                    )
                    ProjectTextField(
                        value = nameInput,
                        placeholder = "Nombre del proyecto (ej: mi-app)",
                        tag = "project_name_input",
                        onValueChange = {
                            nameInput = it
                            formError = null
                        }
                    )
                    ProjectTextField(
                        value = descInput,
                        placeholder = "Descripción opcional (stack, objetivo…)",
                        tag = "project_desc_input",
                        onValueChange = { descInput = it }
                    )
                    Text(
                        text = "límite de mensajes visibles en el chat",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.5.sp,
                        color = palette.dim
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        WorkspaceProjectStore.VISIBLE_LIMIT_PRESETS.forEach { preset ->
                            val selected = maxVisibleInput == preset
                            val label = if (preset == 0) "todos" else "$preset"
                            PiActionChip(
                                label = label,
                                fg = if (selected) palette.priBright else palette.dim,
                                bg = if (selected) palette.pri.copy(alpha = 0.22f) else palette.surface,
                                border = if (selected) palette.pri else palette.border,
                                tag = "project_limit_$label",
                                onClick = { maxVisibleInput = preset }
                            )
                        }
                    }
                    PiActionChip(
                        label = if (compactSysInput) "✔ ocultar avisos del sistema" else "○ ocultar avisos del sistema",
                        fg = if (compactSysInput) palette.accents.cyan else palette.dim,
                        bg = if (compactSysInput) palette.accents.cyan.copy(alpha = 0.14f) else palette.surface,
                        border = if (compactSysInput) palette.accents.cyan.copy(alpha = 0.55f) else palette.border,
                        tag = "project_compact_sys_toggle",
                        onClick = { compactSysInput = !compactSysInput }
                    )
                    Text(
                        text = "reglas del agente para este proyecto (opcional)",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.5.sp,
                        color = palette.dim
                    )
                    ProjectTextField(
                        value = rulesInput,
                        placeholder = "Ej: respuestas cortas, usa Kotlin, no crees archivos extra…",
                        tag = "project_rules_input",
                        singleLine = false,
                        minLines = 2,
                        maxLines = 5,
                        onValueChange = { rulesInput = it.take(2000) }
                    )
                    formError?.let { err ->
                        Text(
                            text = err,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.5.sp,
                            color = palette.accents.red
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.pri.copy(alpha = 0.20f))
                                .border(1.dp, palette.pri, RoundedCornerShape(8.dp))
                                .clickable {
                                    val clean = nameInput.trim()
                                    if (clean.isEmpty()) {
                                        formError = "Escribe un nombre para el proyecto."
                                        return@clickable
                                    }
                                    if (clean.contains('/') || clean.contains('\\') || clean.contains("..")) {
                                        formError = "El nombre no puede incluir /, \\ ni .."
                                        return@clickable
                                    }
                                    val editId = editingProjectId
                                    if (editId != null) {
                                        onUpdateProject(editId, clean, descInput.trim(), rulesInput.trim(), maxVisibleInput, compactSysInput)
                                    } else {
                                        onCreateProject(clean, descInput.trim(), rulesInput.trim(), maxVisibleInput, compactSysInput)
                                    }
                                    resetForm()
                                }
                                .testTag("project_save_btn")
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (editingProjectId != null) "✔ guardar" else "✔ crear y abrir",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = palette.priBright
                            )
                        }
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.surface)
                                .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                                .clickable { resetForm() }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "cancelar",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = palette.dim
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = palette.border)

            // Lista de proyectos
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(projects, key = { _, p -> p.id }) { idx, proj ->
                    val isActive = proj.id == activeProjectId
                    val isDeleting = confirmDeleteId == proj.id
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isActive) palette.pri.copy(alpha = 0.14f) else palette.bg1)
                            .border(
                                1.dp,
                                if (isActive) palette.pri else palette.border,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { onSelectProject(proj.id) }
                            .testTag("project_item_$idx")
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (isActive) "✔" else "⌂",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = if (isActive) palette.priBright else palette.dim
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = proj.name,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = if (isActive) palette.priBright else palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (proj.description.isNotBlank()) {
                                    Text(
                                        text = proj.description,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.5.sp,
                                        color = palette.dim,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Text(
                                text = "${proj.fileCount} arch.",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = palette.faint
                            )
                        }

                        val chatCount = sessionsByProject[proj.id] ?: 0
                        val limitBadge = if (proj.maxVisibleMessages > 0) "máx ${proj.maxVisibleMessages} msgs" else "todos msgs"
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "$chatCount chat${if (chatCount == 1) "" else "s"}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.5.sp,
                                color = palette.pri,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(palette.pri.copy(alpha = 0.12f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                            Text(
                                text = limitBadge,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.5.sp,
                                color = palette.accents.cyan,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(palette.accents.cyan.copy(alpha = 0.10f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                            if (proj.compactSysMessages) {
                                Text(
                                    text = "sin sys",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 9.5.sp,
                                    color = palette.accents.amber,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(palette.accents.amber.copy(alpha = 0.10f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            if (proj.chatRules.isNotBlank()) {
                                Text(
                                    text = "reglas activas",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 9.5.sp,
                                    color = palette.accents.green,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(palette.accents.green.copy(alpha = 0.10f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Text(
                            text = if (proj.isDefault) "…/files/workspace" else "…/workspaces/${proj.id}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp,
                            color = palette.faint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isDeleting) {
                                Text(
                                    text = "¿eliminar?",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.5.sp,
                                    color = palette.accents.red,
                                    modifier = Modifier.weight(1f)
                                )
                                PiActionChip(
                                    label = "sí",
                                    fg = palette.accents.red,
                                    bg = palette.accents.red.copy(alpha = 0.16f),
                                    border = palette.accents.red.copy(alpha = 0.65f),
                                    tag = "project_confirm_delete_$idx",
                                    onClick = {
                                        onDeleteProject(proj.id)
                                        confirmDeleteId = null
                                    }
                                )
                                PiActionChip(
                                    label = "no",
                                    fg = palette.dim,
                                    bg = palette.surface,
                                    border = palette.border,
                                    tag = "project_cancel_delete_$idx",
                                    onClick = { confirmDeleteId = null }
                                )
                            } else {
                                PiActionChip(
                                    label = if (isActive) "activo" else "seleccionar",
                                    fg = if (isActive) palette.accents.green else palette.priBright,
                                    bg = (if (isActive) palette.accents.green else palette.pri).copy(alpha = 0.14f),
                                    border = (if (isActive) palette.accents.green else palette.pri).copy(alpha = 0.50f),
                                    tag = "project_select_$idx",
                                    onClick = { onSelectProject(proj.id) }
                                )
                                PiActionChip(
                                    label = "editar / reglas",
                                    fg = palette.accents.cyan,
                                    bg = palette.accents.cyan.copy(alpha = 0.12f),
                                    border = palette.accents.cyan.copy(alpha = 0.45f),
                                    tag = "project_edit_$idx",
                                    onClick = {
                                        editingProjectId = proj.id
                                        nameInput = proj.name
                                        descInput = proj.description
                                        rulesInput = proj.chatRules
                                        maxVisibleInput = proj.maxVisibleMessages
                                        compactSysInput = proj.compactSysMessages
                                        formError = null
                                        formOpen = true
                                    }
                                )
                                if (!proj.isDefault) {
                                    PiActionChip(
                                        label = "eliminar",
                                        fg = palette.accents.red,
                                        bg = palette.accents.red.copy(alpha = 0.10f),
                                        border = palette.accents.red.copy(alpha = 0.45f),
                                        tag = "project_delete_$idx",
                                        onClick = { confirmDeleteId = proj.id }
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

@Composable
private fun ProjectTextField(
    value: String,
    placeholder: String,
    tag: String,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = 1,
    onValueChange: (String) -> Unit
) {
    val palette = PiTheme.palette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(palette.surface)
            .border(1.dp, palette.border, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp)
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            textStyle = TextStyle(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.5.sp,
                color = palette.text
            ),
            cursorBrush = SolidColor(palette.priBright),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(tag),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        color = palette.faint
                    )
                }
                inner()
            }
        )
    }
}
