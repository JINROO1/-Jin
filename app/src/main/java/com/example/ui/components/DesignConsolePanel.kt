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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.PiFxSettings
import com.example.engine.PiThemeId
import com.example.ui.theme.AllPiPalettes
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme

@Composable
fun DesignConsolePanel(
    themeId: PiThemeId,
    fx: PiFxSettings,
    onSelectTheme: (PiThemeId) -> Unit,
    onUpdateFx: ((PiFxSettings) -> PiFxSettings) -> Unit,
    onToggleSound: () -> Unit,
    onReset: () -> Unit,
    onRandomize: () -> Unit,
    onExportJson: () -> Unit,
    onCopyCss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = PiTheme.palette

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface.copy(alpha = 0.88f))
            .border(1.dp, palette.border, RoundedCornerShape(16.dp))
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "⚙ consola de diseño",
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp,
                color = palette.pri
            )
            Text(
                text = "todo se aplica en vivo — esto es la spec",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = palette.faint
            )
        }

        // TEMAS
        ConsoleSectionHeader("tema")
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AllPiPalettes.forEach { pal ->
                val selected = pal.id == themeId
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable { onSelectTheme(pal.id) }
                        .testTag("theme_swatch_${pal.id.key}"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .then(
                                if (selected) {
                                    Modifier.shadow(10.dp, CircleShape, ambientColor = pal.pri, spotColor = pal.pri)
                                } else Modifier
                            )
                            .clip(CircleShape)
                            .background(pal.pri)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) palette.text else Color.Transparent,
                                shape = CircleShape
                            )
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = palette.label.lowercase(),
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.5.sp,
                color = palette.dim
            )
        }

        // PANTALLA CRT
        ConsoleSectionHeader("pantalla crt")
        ConsoleSlider(
            label = "glow de fósforo",
            valueText = "${(fx.glow * 100).toInt()}%",
            value = fx.glow,
            range = 0f..1f,
            onValueChange = { v -> onUpdateFx { it.copy(glow = v) } }
        )
        ConsoleSlider(
            label = "bloom exterior",
            valueText = "${(fx.bloom * 100).toInt()}%",
            value = fx.bloom,
            range = 0f..1f,
            onValueChange = { v -> onUpdateFx { it.copy(bloom = v) } }
        )
        ConsoleSlider(
            label = "scanlines",
            valueText = "${(fx.scanlines * 100).toInt()}%",
            value = fx.scanlines,
            range = 0f..0.5f,
            onValueChange = { v -> onUpdateFx { it.copy(scanlines = v) } }
        )
        ConsoleSlider(
            label = "curvatura",
            valueText = "${fx.curvatureDp.toInt()}px",
            value = fx.curvatureDp,
            range = 0f..28f,
            onValueChange = { v -> onUpdateFx { it.copy(curvatureDp = v) } }
        )
        ConsoleToggle(
            label = "parpadeo crt",
            checked = fx.flicker,
            onCheckedChange = { c -> onUpdateFx { it.copy(flicker = c) } }
        )

        // TIPOGRAFÍA Y RITMO
        ConsoleSectionHeader("tipografía y ritmo")
        ConsoleSlider(
            label = "tamaño de fuente",
            valueText = "${"%.1f".format(fx.fontSizeSp)}sp",
            value = fx.fontSizeSp,
            range = 11f..17f,
            onValueChange = { v -> onUpdateFx { it.copy(fontSizeSp = v) } }
        )
        ConsoleSlider(
            label = "densidad (interlínea)",
            valueText = "${"%.2f".format(fx.lineHeight)}×",
            value = fx.lineHeight,
            range = 1.3f..1.9f,
            onValueChange = { v -> onUpdateFx { it.copy(lineHeight = v) } }
        )
        ConsoleSlider(
            label = "velocidad de escritura",
            valueText = "${"%.1f".format(fx.typingSpeed)}×",
            value = fx.typingSpeed,
            range = 0.5f..3.0f,
            onValueChange = { v -> onUpdateFx { it.copy(typingSpeed = v) } }
        )

        // AMBIENTE
        ConsoleSectionHeader("ambiente")
        ConsoleToggle(
            label = "partículas de fósforo",
            checked = fx.particles,
            onCheckedChange = { c -> onUpdateFx { it.copy(particles = c) } }
        )
        ConsoleToggle(
            label = "sonido de teclas y eventos",
            checked = fx.sound,
            onCheckedChange = { onToggleSound() }
        )

        // ACCIONES
        ConsoleSectionHeader("acciones")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ConsoleActionButton("↺ reset", false, "console_reset", Modifier.weight(1f), onReset)
            ConsoleActionButton("⚄ aleatorio", false, "console_random", Modifier.weight(1f), onRandomize)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ConsoleActionButton("↓ json", true, "console_export_json", Modifier.weight(1f), onExportJson)
            ConsoleActionButton("⧉ css", false, "console_copy_css", Modifier.weight(1f), onCopyCss)
        }

        // NOTA
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(palette.accents.cyan.copy(alpha = 0.06f))
                .border(1.dp, palette.accents.cyan.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                .padding(10.dp)
        ) {
            Text(
                text = "cómo usar esta referencia: exporta el JSON y pásaselo a pi — incluye los 16 ANSI, tipografía, efectos CRT y radios.",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                lineHeight = 16.sp,
                color = palette.dim
            )
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun ConsoleSectionHeader(label: String) {
    val palette = PiTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider(color = palette.border)
        Text(
            text = label.uppercase(),
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            letterSpacing = 2.sp,
            color = palette.faint
        )
    }
}

@Composable
private fun ConsoleSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    val palette = PiTheme.palette
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, color = palette.dim)
            Text(valueText, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, color = palette.pri, fontWeight = FontWeight.Medium)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = palette.priBright,
                activeTrackColor = palette.pri,
                inactiveTrackColor = palette.border
            )
        )
    }
}

@Composable
private fun ConsoleToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = PiTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable { onCheckedChange(!checked) },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, color = palette.dim)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.pri,
                checkedTrackColor = palette.pri.copy(alpha = 0.28f),
                uncheckedThumbColor = palette.faint,
                uncheckedTrackColor = palette.border
            )
        )
    }
}

@Composable
private fun ConsoleActionButton(
    label: String,
    primary: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = PiTheme.palette
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(9.dp))
            .background(if (primary) palette.pri else Color.Transparent)
            .border(1.dp, if (primary) palette.pri else palette.priDim.copy(alpha = 0.55f), RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = if (primary) palette.bg0 else palette.pri
        )
    }
}
