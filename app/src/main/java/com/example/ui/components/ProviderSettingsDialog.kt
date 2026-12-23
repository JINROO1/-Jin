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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.engine.PiProvider
import com.example.engine.PiProviderConfig
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme

import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProviderSettingsDialog(
    initialConfig: PiProviderConfig,
    hasStoredKeyFor: (PiProvider) -> Boolean,
    ollamaInstalled: Boolean = false,
    ollamaServerAlive: Boolean = false,
    ollamaLocalCount: Int = 0,
    onOpenOllamaManager: (String) -> Unit = {},
    onSave: (PiProviderConfig, String?) -> Unit,
    onTestConnection: (suspend (PiProviderConfig, String?) -> Result<String>)? = null,
    onDismiss: () -> Unit
) {
    val palette = PiTheme.palette
    val scope = rememberCoroutineScope()
    var provider by remember(initialConfig) { mutableStateOf(initialConfig.provider) }
    var model by remember(initialConfig) { mutableStateOf(initialConfig.model) }
    var baseUrl by remember(initialConfig) { mutableStateOf(initialConfig.baseUrl) }
    var useRootfs by remember(initialConfig) { mutableStateOf(initialConfig.executeShellInRootfs) }
    var thinkingLevel by remember(initialConfig) { mutableStateOf(initialConfig.thinkingLevel.ifBlank { "off" }) }
    var systemPrompt by remember(initialConfig) { mutableStateOf(initialConfig.customSystemPrompt) }
    var apiKeyInput by remember(provider) { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testFeedback by remember(provider) { mutableStateOf<Pair<Boolean, String>?>(null) }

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
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(palette.overlay)
                .border(1.dp, palette.pri.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "⚙ proveedor del agente pi",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.pri
                )
                Text(
                    text = "✕",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 16.sp,
                    color = palette.dim,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 8.dp)
                )
            }
            Text(
                text = "Conecta tu propio proveedor (BYOK). Las claves se cifran en este dispositivo con Android Keystore (AES-256-GCM) y nunca se incluyen en el APK.",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
                color = palette.dim
            )

            // Selector de proveedor
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PiProvider.entries.forEach { p ->
                    val selected = p == provider
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) palette.pri.copy(alpha = 0.16f) else palette.bg1)
                            .border(1.dp, if (selected) palette.pri else palette.border, RoundedCornerShape(8.dp))
                            .clickable {
                                provider = p
                                model = p.defaultModel
                                baseUrl = p.defaultBaseUrl
                            }
                            .testTag("provider_chip_${p.key}")
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = p.label,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) palette.pri else palette.dim
                        )
                    }
                }
            }

            // Acceso rápido a descarga y modelos locales de Ollama
            val isOllama = provider == PiProvider.OLLAMA
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isOllama) palette.pri.copy(alpha = 0.14f) else palette.bg1)
                    .border(
                        1.dp,
                        if (isOllama) palette.pri else palette.accents.cyan.copy(alpha = 0.40f),
                        RoundedCornerShape(10.dp)
                    )
                    .clickable {
                        val hintUrl = if (isOllama) baseUrl else PiProvider.OLLAMA.defaultBaseUrl
                        onOpenOllamaManager(hintUrl)
                    }
                    .testTag("provider_ollama_manager_btn")
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (ollamaInstalled) {
                            "🦙 gestionar / buscar modelos Ollama ($ollamaLocalCount listos)"
                        } else {
                            "⬇ descargar Ollama y modelos locales"
                        },
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.5.sp,
                        color = if (isOllama) palette.priBright else palette.accents.cyan
                    )
                    Text(
                        text = when {
                            ollamaServerAlive -> "● servidor :11434 activo · pulsa para buscar/descargar modelos"
                            ollamaInstalled -> "CLI instalado · pulsa para iniciar servidor y descargar modelos"
                            else -> "sin instalar · descarga Ollama + modelos directo en el teléfono"
                        },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = palette.dim
                    )
                }
                Text(
                    text = "abrir ▸",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = if (isOllama) palette.pri else palette.accents.cyan
                )
            }

            HorizontalDivider(color = palette.border)

            PhosphorField(
                label = "modelo",
                value = model,
                placeholder = provider.defaultModel,
                onValueChange = { model = it }
            )
            PhosphorField(
                label = "endpoint url",
                value = baseUrl,
                placeholder = provider.defaultBaseUrl,
                onValueChange = { baseUrl = it }
            )

            // API Key (cifrada con Android Keystore)
            val alreadySaved = hasStoredKeyFor(provider)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (provider.requiresKey) "api key (obligatoria)" else "api key (opcional)",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.dim
                    )
                    Text(
                        text = if (alreadySaved) "✔ guardada en keystore" else "sin guardar",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = if (alreadySaved) palette.accents.green else palette.faint
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.bg0)
                        .border(1.dp, palette.border, RoundedCornerShape(9.dp))
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BasicTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        textStyle = TextStyle(
                            color = palette.priBright,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp
                        ),
                        cursorBrush = SolidColor(palette.pri),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("provider_api_key_input"),
                        decorationBox = { inner ->
                            if (apiKeyInput.isEmpty()) {
                                Text(
                                    text = if (alreadySaved) "•••••• (deja vacío para conservar)" else "pega tu clave aquí",
                                    color = palette.faint,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.5.sp
                                )
                            }
                            inner()
                        }
                    )
                    Text(
                        text = if (showKey) "ocultar" else "ver",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = palette.pri,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { showKey = !showKey }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }

            PhosphorField(
                label = "instrucciones extra de sistema (opcional)",
                value = systemPrompt,
                placeholder = "ej: prioriza código Rust sin dependencias",
                singleLine = false,
                onValueChange = { systemPrompt = it }
            )

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = "razonamiento (/thinking)",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    color = palette.dim
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("off", "low", "medium", "high").forEach { lvl ->
                        val selected = thinkingLevel == lvl
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) palette.pri.copy(alpha = 0.16f) else palette.bg1)
                                .border(1.dp, if (selected) palette.pri else palette.border, RoundedCornerShape(8.dp))
                                .clickable { thinkingLevel = lvl }
                                .testTag("thinking_chip_$lvl")
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = lvl,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) palette.pri else palette.dim,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable { useRootfs = !useRootfs },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "ejecutar run_shell en rootfs Linux (proot/chroot)",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = palette.dim,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = useRootfs,
                    onCheckedChange = { useRootfs = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = palette.pri,
                        checkedTrackColor = palette.pri.copy(alpha = 0.25f)
                    )
                )
            }

            testFeedback?.let { (ok, msg) ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background((if (ok) palette.accents.green else palette.accents.red).copy(alpha = 0.12f))
                        .border(1.dp, (if (ok) palette.accents.green else palette.accents.red).copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = msg,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = if (ok) palette.accents.green else palette.accents.red
                    )
                }
            }

            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .border(1.dp, palette.border, RoundedCornerShape(9.dp))
                        .clickable(onClick = onDismiss)
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("cancelar", fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = palette.dim, maxLines = 1, softWrap = false)
                }
                if (onTestConnection != null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(9.dp))
                            .background(palette.surface)
                            .border(1.dp, palette.accents.cyan.copy(alpha = 0.55f), RoundedCornerShape(9.dp))
                            .clickable(enabled = !testing) {
                                testing = true
                                testFeedback = null
                                val cfg = PiProviderConfig(
                                    provider = provider,
                                    model = model.trim().ifBlank { provider.defaultModel },
                                    baseUrl = baseUrl.trim().ifBlank { provider.defaultBaseUrl },
                                    executeShellInRootfs = useRootfs,
                                    customSystemPrompt = systemPrompt.trim(),
                                    thinkingLevel = thinkingLevel
                                )
                                scope.launch {
                                    val res = onTestConnection(cfg, apiKeyInput.takeIf { it.isNotBlank() })
                                    testing = false
                                    testFeedback = res.fold(
                                        onSuccess = { true to it },
                                        onFailure = { false to "✖ ${it.message ?: "error de conexión"}" }
                                    )
                                }
                            }
                            .testTag("provider_test_button")
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (testing) "probando…" else "⚡ probar",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.accents.cyan,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.pri)
                        .clickable {
                            onSave(
                                PiProviderConfig(
                                    provider = provider,
                                    model = model.trim().ifBlank { provider.defaultModel },
                                    baseUrl = baseUrl.trim().ifBlank { provider.defaultBaseUrl },
                                    executeShellInRootfs = useRootfs,
                                    customSystemPrompt = systemPrompt.trim(),
                                    thinkingLevel = thinkingLevel
                                ),
                                apiKeyInput.takeIf { it.isNotBlank() }
                            )
                        }
                        .testTag("provider_save_button")
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "✔ guardar",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.bg0,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun PhosphorField(
    label: String,
    value: String,
    placeholder: String,
    singleLine: Boolean = true,
    onValueChange: (String) -> Unit
) {
    val palette = PiTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, color = palette.dim)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(palette.bg0)
                .border(1.dp, palette.border, RoundedCornerShape(9.dp))
                .padding(horizontal = 10.dp, vertical = 9.dp)
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                maxLines = if (singleLine) 1 else 3,
                textStyle = TextStyle(
                    color = palette.priBright,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp
                ),
                cursorBrush = SolidColor(palette.pri),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (value.isEmpty()) {
                        Text(placeholder, color = palette.faint, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp)
                    }
                    inner()
                }
            )
        }
    }
}
