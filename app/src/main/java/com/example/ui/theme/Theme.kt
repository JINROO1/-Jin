package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.engine.PiFxSettings
import com.example.engine.PiThemeId

val LocalPiPalette = staticCompositionLocalOf { PhosphorPalette }
val LocalPiFx = staticCompositionLocalOf { PiFxSettings() }

object PiTheme {
    val palette: PiPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalPiPalette.current

    val fx: PiFxSettings
        @Composable
        @ReadOnlyComposable
        get() = LocalPiFx.current
}

@Composable
fun PiPhosphorTheme(
    themeId: PiThemeId = PiThemeId.PHOSPHOR,
    fx: PiFxSettings = PiFxSettings(),
    content: @Composable () -> Unit
) {
    val palette = piPaletteFor(themeId)
    val colorScheme = darkColorScheme(
        primary = palette.pri,
        onPrimary = palette.bg0,
        primaryContainer = palette.overlay,
        onPrimaryContainer = palette.priBright,
        secondary = palette.accents.cyan,
        onSecondary = palette.bg0,
        tertiary = palette.accents.amber,
        background = palette.bg0,
        onBackground = palette.text,
        surface = palette.surface,
        onSurface = palette.text,
        surfaceVariant = palette.overlay,
        onSurfaceVariant = palette.dim,
        outline = palette.border,
        error = palette.accents.red,
        onError = palette.bg0
    )

    CompositionLocalProvider(
        LocalPiPalette provides palette,
        LocalPiFx provides fx
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}
