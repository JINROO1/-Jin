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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.engine.PiExtModeDef
import com.example.engine.PiExtPanelAction
import com.example.engine.PiExtPanelDef
import com.example.engine.PiMode
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModePickerDialog(
    builtinMode: PiMode,
    activeExtModeId: String?,
    extModes: List<PiExtModeDef>,
    onSelectBuiltin: (PiMode) -> Unit,
    onSelectExtMode: (String) -> Unit,
    onOpenExtensions: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = PiTheme.palette

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.surface)
                .border(1.dp, palette.pri.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "selector de agente / modo",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        color = palette.priBright
                    )
                    Text(
                        text = "modos base + modos declarativos de extensiones",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = palette.dim
                    )
                }
                Text(
                    text = "✕",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 14.sp,
                    color = palette.dim,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(onClick = onDismiss)
                        .testTag("mode_picker_close")
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            HorizontalDivider(color = palette.border)

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ModeCardRow(
                    icon = "●",
                    label = "build",
                    description = "Ejecución ágil: permite editar archivos del workspace sin pedir confirmación en cada paso.",
                    accent = palette.accents.green,
                    selected = activeExtModeId == null && builtinMode == PiMode.BUILD,
                    badges = listOf("base", "allow"),
                    subagents = emptyList(),
                    tag = "mode_option_build",
                    onClick = { onSelectBuiltin(PiMode.BUILD) }
                )

                ModeCardRow(
                    icon = "●",
                    label = "plan",
                    description = "Modo prudente: solicita permiso antes de editar archivos o ejecutar comandos shell.",
                    accent = palette.accents.amber,
                    selected = activeExtModeId == null && builtinMode == PiMode.PLAN,
                    badges = listOf("base", "ask"),
                    subagents = emptyList(),
                    tag = "mode_option_plan",
                    onClick = { onSelectBuiltin(PiMode.PLAN) }
                )

                if (extModes.isNotEmpty()) {
                    Text(
                        text = "agentes de extensiones (${extModes.size})",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        color = palette.accents.violet,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    extModes.forEach { m ->
                        val accent = extAccentColor(m.accent, palette)
                        val isSelected = activeExtModeId == m.fullId || activeExtModeId == m.id
                        val badges = buildList {
                            add(m.extensionName)
                            add(m.orchestration)
                            add(m.permissionPolicy)
                            if (m.preferredModel.isNotBlank()) add(m.preferredModel)
                        }
                        ModeCardRow(
                            icon = m.icon,
                            label = m.label,
                            description = m.description.ifBlank { "Modo registrado por ${m.extensionName}." },
                            accent = accent,
                            selected = isSelected,
                            badges = badges,
                            subagents = m.subagents.map { "${it.name} (${it.role})" },
                            tag = "mode_option_${m.id}",
                            onClick = { onSelectExtMode(m.fullId) }
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.bg1.copy(alpha = 0.7f))
                            .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            text = "Sin modos de extensión activos. Pídele al agente «crea una extensión que agregue un nuevo modo con sub-agentes» o instala la plantilla desde Extensiones.",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = palette.dim
                        )
                    }
                }
            }

            HorizontalDivider(color = palette.border)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PiActionChip(
                    label = "gestionar extensiones",
                    fg = palette.accents.cyan,
                    bg = palette.accents.cyan.copy(alpha = 0.12f),
                    border = palette.accents.cyan.copy(alpha = 0.45f),
                    tag = "mode_picker_manage_ext",
                    onClick = {
                        onDismiss()
                        onOpenExtensions()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModeCardRow(
    icon: String,
    label: String,
    description: String,
    accent: Color,
    selected: Boolean,
    badges: List<String>,
    subagents: List<String>,
    tag: String,
    onClick: () -> Unit
) {
    val palette = PiTheme.palette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.14f) else palette.bg1)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) accent else palette.border,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(if (selected) accent else accent.copy(alpha = 0.45f))
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$icon $label",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        color = if (selected) accent else palette.priBright,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (selected) {
                        Text(
                            text = "activo",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.5.sp,
                            color = accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(accent.copy(alpha = 0.18f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = description,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = palette.dim
                )
                if (badges.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        badges.forEach { b ->
                            Text(
                                text = b,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.sp,
                                color = accent.copy(alpha = 0.9f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(accent.copy(alpha = 0.10f))
                                    .border(1.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                if (subagents.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "sub-agentes (${subagents.size}):",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp,
                            color = palette.faint
                        )
                        subagents.forEach { sa ->
                            Text(
                                text = "  ↳ $sa",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.5.sp,
                                color = palette.priBright.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ExtensionPanelDialog(
    panel: PiExtPanelDef,
    onExecuteAction: (PiExtPanelDef, PiExtPanelAction, Map<String, String>) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = PiTheme.palette
    val accent = extAccentColor(panel.accent, palette)
    val values = remember(panel.fullId) {
        mutableStateMapOf<String, String>().apply {
            panel.fields.forEach { f ->
                val initVal = when {
                    f.defaultValue.isNotBlank() -> f.defaultValue
                    f.type == "select" && f.options.isNotEmpty() -> f.options.first()
                    f.type == "toggle" -> "false"
                    else -> ""
                }
                put(f.id, initVal)
            }
        }
    }
    var validationError by remember(panel.fullId) { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .heightIn(max = 660.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.surface)
                .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "[${panel.extensionName}]",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            color = accent
                        )
                        if (panel.badge.isNotBlank()) {
                            Text(
                                text = panel.badge,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.sp,
                                color = accent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(accent.copy(alpha = 0.14f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text(
                        text = panel.title,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        color = palette.priBright
                    )
                    if (panel.subtitle.isNotBlank()) {
                        Text(
                            text = panel.subtitle,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = palette.dim
                        )
                    }
                }
                Text(
                    text = "✕",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 14.sp,
                    color = palette.dim,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(onClick = onDismiss)
                        .testTag("ext_panel_close")
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            HorizontalDivider(color = palette.border)

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (panel.body.isNotBlank()) {
                    Text(
                        text = panel.body,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = palette.priBright.copy(alpha = 0.9f)
                    )
                }

                if (panel.rows.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.bg1)
                            .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        panel.rows.forEach { r ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(r.label, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = palette.dim)
                                Text(
                                    r.value,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    color = extAccentColor(r.accent, palette)
                                )
                            }
                        }
                    }
                }

                panel.fields.forEach { field ->
                    val current = values[field.id].orEmpty()
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = field.label + if (field.required) " *" else "",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.5.sp,
                            color = palette.priBright
                        )
                        when (field.type) {
                            "toggle" -> {
                                val checked = current.equals("true", ignoreCase = true)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = field.placeholder.ifBlank { if (checked) "activado" else "desactivado" },
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        color = palette.dim
                                    )
                                    Switch(
                                        checked = checked,
                                        onCheckedChange = { values[field.id] = it.toString() },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = accent,
                                            checkedTrackColor = accent.copy(alpha = 0.25f)
                                        ),
                                        modifier = Modifier.testTag("ext_field_${field.id}")
                                    )
                                }
                            }
                            "select" -> {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    field.options.forEach { opt ->
                                        val isSel = current == opt
                                        Box(
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (isSel) accent.copy(alpha = 0.18f) else palette.bg1)
                                                .border(1.dp, if (isSel) accent else palette.border, RoundedCornerShape(8.dp))
                                                .clickable { values[field.id] = opt }
                                                .testTag("ext_field_${field.id}_$opt")
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = opt,
                                                fontFamily = JetBrainsMonoFamily,
                                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                                fontSize = 10.5.sp,
                                                color = if (isSel) accent else palette.dim
                                            )
                                        }
                                    }
                                }
                            }
                            else -> {
                                OutlinedTextField(
                                    value = current,
                                    onValueChange = {
                                        values[field.id] = it
                                        if (validationError != null) validationError = null
                                    },
                                    placeholder = {
                                        Text(
                                            field.placeholder,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 10.5.sp,
                                            color = palette.faint
                                        )
                                    },
                                    singleLine = field.type != "textarea",
                                    minLines = if (field.type == "textarea") 3 else 1,
                                    maxLines = if (field.type == "textarea") 6 else 1,
                                    keyboardOptions = if (field.type == "number") KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = accent,
                                        unfocusedBorderColor = palette.border,
                                        focusedTextColor = palette.priBright,
                                        unfocusedTextColor = palette.priBright,
                                        cursorColor = accent
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ext_field_${field.id}")
                                )
                            }
                        }
                    }
                }

                validationError?.let { err ->
                    Text(
                        text = "⚠ $err",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = palette.accents.red
                    )
                }
            }

            HorizontalDivider(color = palette.border)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                panel.actions.forEach { action ->
                    val aColor = extAccentColor(action.accent, palette)
                    PiActionChip(
                        label = action.label,
                        fg = aColor,
                        bg = aColor.copy(alpha = 0.14f),
                        border = aColor.copy(alpha = 0.50f),
                        tag = "ext_panel_act_${action.id}",
                        onClick = {
                            if (action.actionType != "close" && action.actionType != "mode") {
                                val missing = panel.fields.firstOrNull { f ->
                                    f.required && values[f.id].orEmpty().isBlank()
                                }
                                if (missing != null) {
                                    validationError = "Completa el campo «${missing.label}»."
                                    return@PiActionChip
                                }
                            }
                            onExecuteAction(panel, action, values.toMap())
                        }
                    )
                }
                if (panel.actions.isEmpty()) {
                    Spacer(Modifier.width(1.dp))
                    PiActionChip(
                        label = "cerrar",
                        fg = palette.dim,
                        bg = palette.bg1,
                        border = palette.border,
                        tag = "ext_panel_default_close",
                        onClick = onDismiss
                    )
                }
            }
        }
    }
}
