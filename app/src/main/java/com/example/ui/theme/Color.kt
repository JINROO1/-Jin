package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.example.engine.PiThemeId

@Immutable
data class PiAccents(
    val amber: Color = Color(0xFFFFB454),
    val cyan: Color = Color(0xFF53D8FF),
    val magenta: Color = Color(0xFFFF5FA8),
    val red: Color = Color(0xFFFF5F56),
    val green: Color = Color(0xFF3FDF8E),
    val violet: Color = Color(0xFFB48CFF),
    val blue: Color = Color(0xFF4FA8FF)
)

val DefaultPiAccents = PiAccents()

@Immutable
data class PiPalette(
    val id: PiThemeId,
    val label: String,
    val bg0: Color,
    val bg1: Color,
    val surface: Color,
    val overlay: Color,
    val border: Color,
    val pri: Color,
    val priDim: Color,
    val priBright: Color,
    val text: Color,
    val dim: Color,
    val faint: Color,
    val accents: PiAccents = DefaultPiAccents
) {
    fun ansi16(): List<Pair<String, Color>> = listOf(
        "black · fondo" to bg1,
        "red · error" to accents.red,
        "green · éxito" to accents.green,
        "yellow · atención" to accents.amber,
        "blue · rutas" to accents.blue,
        "magenta · keywords" to accents.magenta,
        "cyan · info" to accents.cyan,
        "white · texto" to text,
        "br.black · tenue" to faint,
        "br.red" to Color(0xFFFF8F88),
        "br.green" to Color(0xFF7DFFB0),
        "br.yellow" to Color(0xFFFFD08A),
        "br.blue" to Color(0xFF8AC2FF),
        "br.magenta" to Color(0xFFFF8FC2),
        "br.cyan" to Color(0xFF9AE6FF),
        "br.white · énfasis" to priBright
    )
}

val PhosphorPalette = PiPalette(
    id = PiThemeId.PHOSPHOR,
    label = "Fósforo",
    bg0 = Color(0xFF040906),
    bg1 = Color(0xFF06110C),
    surface = Color(0xFF0A1D15),
    overlay = Color(0xFF0E2A1E),
    border = Color(0xFF16382A),
    pri = Color(0xFF46FFA1),
    priDim = Color(0xFF2BBF7A),
    priBright = Color(0xFFA8FFD2),
    text = Color(0xFFD7FFE9),
    dim = Color(0xFF7FBF9D),
    faint = Color(0xFF4A7A62)
)

val AmbarPalette = PiPalette(
    id = PiThemeId.AMBAR,
    label = "Ámbar",
    bg0 = Color(0xFF0C0703),
    bg1 = Color(0xFF120B04),
    surface = Color(0xFF1F1408),
    overlay = Color(0xFF2B1D0C),
    border = Color(0xFF453115),
    pri = Color(0xFFFFB347),
    priDim = Color(0xFFC98A2E),
    priBright = Color(0xFFFFE0A8),
    text = Color(0xFFFFEDC9),
    dim = Color(0xFFC9A06A),
    faint = Color(0xFF8A6C42)
)

val HieloPalette = PiPalette(
    id = PiThemeId.HIELO,
    label = "Hielo",
    bg0 = Color(0xFF03080E),
    bg1 = Color(0xFF050E16),
    surface = Color(0xFF0A1A26),
    overlay = Color(0xFF0E2434),
    border = Color(0xFF173A50),
    pri = Color(0xFF5CD6FF),
    priDim = Color(0xFF2E9CC9),
    priBright = Color(0xFFC2EEFF),
    text = Color(0xFFDFF4FF),
    dim = Color(0xFF7FB3C9),
    faint = Color(0xFF48708A)
)

val MagentaPalette = PiPalette(
    id = PiThemeId.MAGENTA,
    label = "Magenta",
    bg0 = Color(0xFF0D0410),
    bg1 = Color(0xFF130618),
    surface = Color(0xFF220D2A),
    overlay = Color(0xFF2E1238),
    border = Color(0xFF4A1F56),
    pri = Color(0xFFFF5FA8),
    priDim = Color(0xFFC93A7E),
    priBright = Color(0xFFFFC2DD),
    text = Color(0xFFFFE3F0),
    dim = Color(0xFFC97FA5),
    faint = Color(0xFF8A4A6C)
)

val UvPalette = PiPalette(
    id = PiThemeId.UV,
    label = "Ultravioleta",
    bg0 = Color(0xFF070414),
    bg1 = Color(0xFF0B071C),
    surface = Color(0xFF150F2E),
    overlay = Color(0xFF1D153E),
    border = Color(0xFF32265E),
    pri = Color(0xFFB48CFF),
    priDim = Color(0xFF8A5FD6),
    priBright = Color(0xFFE0D0FF),
    text = Color(0xFFECE2FF),
    dim = Color(0xFFA08FC9),
    faint = Color(0xFF6A5A94)
)

val AllPiPalettes = listOf(
    PhosphorPalette,
    AmbarPalette,
    HieloPalette,
    MagentaPalette,
    UvPalette
)

fun piPaletteFor(id: PiThemeId): PiPalette = when (id) {
    PiThemeId.PHOSPHOR -> PhosphorPalette
    PiThemeId.AMBAR -> AmbarPalette
    PiThemeId.HIELO -> HieloPalette
    PiThemeId.MAGENTA -> MagentaPalette
    PiThemeId.UV -> UvPalette
}

fun Color.toHexString(): String {
    val r = (red * 255).toInt().coerceIn(0, 255)
    val g = (green * 255).toInt().coerceIn(0, 255)
    val b = (blue * 255).toInt().coerceIn(0, 255)
    return String.format("#%02x%02x%02x", r, g, b)
}
