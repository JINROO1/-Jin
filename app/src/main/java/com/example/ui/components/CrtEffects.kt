package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PiTheme
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

private data class ParticleSeed(
    val xFrac: Float,
    val yFrac: Float,
    val radiusDp: Float,
    val speed: Float,
    val phase: Float,
    val alpha: Float
)

@Composable
fun AmbientAuroraAndParticles(
    modifier: Modifier = Modifier
) {
    val palette = PiTheme.palette
    val fx = PiTheme.fx

    val infinite = rememberInfiniteTransition(label = "ambient")
    val drift by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "drift"
    )

    val seeds = remember {
        val rng = Random(31415)
        List(38) {
            ParticleSeed(
                xFrac = rng.nextFloat(),
                yFrac = rng.nextFloat(),
                radiusDp = 1.6f + rng.nextFloat() * 3.0f,
                speed = 0.08f + rng.nextFloat() * 0.24f,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                alpha = 0.14f + rng.nextFloat() * 0.36f
            )
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        val wave = sin(drift * 2f * PI.toFloat())
        // Aurora 1 (primary phosphor glow top-left)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.pri.copy(alpha = 0.14f), Color.Transparent),
                center = Offset(w * (0.12f + wave * 0.08f), h * (0.04f + wave * 0.04f)),
                radius = w * 0.72f
            ),
            radius = w * 0.72f,
            center = Offset(w * (0.12f + wave * 0.08f), h * (0.04f + wave * 0.04f))
        )
        // Aurora 2 (cyan mid-right)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.accents.cyan.copy(alpha = 0.09f), Color.Transparent),
                center = Offset(w * (0.94f - wave * 0.07f), h * (0.36f + wave * 0.06f)),
                radius = w * 0.60f
            ),
            radius = w * 0.60f,
            center = Offset(w * (0.94f - wave * 0.07f), h * (0.36f + wave * 0.06f))
        )
        // Aurora 3 (magenta bottom-left)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.accents.magenta.copy(alpha = 0.07f), Color.Transparent),
                center = Offset(w * 0.28f, h * 0.96f),
                radius = w * 0.65f
            ),
            radius = w * 0.65f,
            center = Offset(w * 0.28f, h * 0.96f)
        )

        if (fx.particles) {
            for (p in seeds) {
                val yNorm = (p.yFrac - drift * p.speed * 2f).let { v ->
                    ((v % 1f) + 1f) % 1f
                }
                val xPx = p.xFrac * w + sin(drift * 2f * PI.toFloat() + p.phase) * 18f
                val yPx = yNorm * h
                val twinkle = 0.7f + 0.3f * sin(drift * 4f * PI.toFloat() + p.phase)
                val r = p.radiusDp.dp.toPx() * (1.2f + fx.glow * 0.7f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            palette.pri.copy(alpha = p.alpha * twinkle),
                            palette.pri.copy(alpha = p.alpha * 0.3f * twinkle),
                            Color.Transparent
                        ),
                        center = Offset(xPx, yPx),
                        radius = r * 2.2f
                    ),
                    radius = r * 2.2f,
                    center = Offset(xPx, yPx)
                )
            }
        }
    }
}

@Composable
fun CrtScreenOverlay(
    modifier: Modifier = Modifier
) {
    val palette = PiTheme.palette
    val fx = PiTheme.fx

    val infinite = rememberInfiniteTransition(label = "crt")
    val bandProgress by infinite.animateFloat(
        initialValue = -0.25f,
        targetValue = 1.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 8000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "band"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        // Scanlines horizontales
        if (fx.scanlines > 0.01f) {
            val step = 3.dp.toPx()
            val lineAlpha = (fx.scanlines * 0.78f).coerceIn(0f, 0.55f)
            val lineColor = Color.Black.copy(alpha = lineAlpha)
            var y = 0f
            while (y < h) {
                drawRect(
                    color = lineColor,
                    topLeft = Offset(0f, y),
                    size = Size(w, 1.dp.toPx())
                )
                y += step
            }
        }

        // Banda de refresco suave
        if (fx.glow > 0.08f) {
            val bandHeight = h * 0.16f
            val bandTop = h * bandProgress
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        palette.priBright.copy(alpha = 0.045f * (0.4f + fx.glow)),
                        Color.Transparent
                    ),
                    startY = bandTop,
                    endY = bandTop + bandHeight
                ),
                topLeft = Offset(0f, bandTop),
                size = Size(w, bandHeight)
            )
        }

        // Viñeta radial CRT
        drawRect(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.56f to Color.Transparent,
                    1.0f to Color.Black.copy(alpha = 0.42f)
                ),
                center = Offset(w / 2f, h / 2f),
                radius = maxOf(w, h) * 0.72f
            )
        )
    }
}

private val BRAILLE_FRAMES = arrayOf("⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏")

@Composable
fun BrailleSpinner(
    color: Color = PiTheme.palette.accents.amber,
    fontSizeSp: Float = 13f
) {
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(90)
            frame = (frame + 1) % BRAILLE_FRAMES.size
        }
    }
    Text(
        text = BRAILLE_FRAMES[frame],
        color = color,
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.Bold,
        fontSize = fontSizeSp.sp
    )
}

@Composable
fun PulseDots(color: Color = PiTheme.palette.accents.amber) {
    val transition = rememberInfiniteTransition(label = "dots")
    val p1 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "d1"
    )
    val p2 by transition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(750, delayMillis = 140), RepeatMode.Reverse),
        label = "d2"
    )
    val p3 by transition.animateFloat(
        initialValue = 0.8f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(750, delayMillis = 280), RepeatMode.Reverse),
        label = "d3"
    )
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(p1, p2, p3).forEach { v ->
            Box(
                modifier = Modifier
                    .offset(y = (-4f * v).dp)
                    .size(6.dp)
                    .alpha(0.45f + 0.55f * v)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

@Composable
fun BlinkingCursor(color: Color = PiTheme.palette.pri) {
    val transition = rememberInfiniteTransition(label = "cursor")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 520, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "blink"
    )
    Box(
        modifier = Modifier
            .size(width = 7.dp, height = 15.dp)
            .alpha(if (alpha > 0.45f) 1f else 0.05f)
            .background(color, RoundedCornerShape(1.5.dp))
    )
}

@Composable
fun IndeterminateSweepBar(
    modifier: Modifier = Modifier,
    trackColor: Color = PiTheme.palette.border,
    sweepColor: Color = PiTheme.palette.pri
) {
    val transition = rememberInfiniteTransition(label = "sweep")
    val pos by transition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweepPos"
    )
    Canvas(
        modifier = modifier
            .height(4.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(trackColor)
    ) {
        val barW = size.width * 0.36f
        val startX = pos * size.width
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, sweepColor, Color.Transparent),
                startX = startX,
                endX = startX + barW
            ),
            topLeft = Offset(startX, 0f),
            size = Size(barW, size.height)
        )
    }
}

@Composable
fun PhosphorKbd(
    label: String,
    modifier: Modifier = Modifier
) {
    val palette = PiTheme.palette
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(palette.overlay)
            .border(1.dp, palette.border, RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = palette.priBright
        )
    }
}

@Composable
fun rememberCrtFlickerAlpha(): Float {
    val fx = PiTheme.fx
    if (!fx.flicker) return 1f
    var alpha by remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1800)
            alpha = 0.972f
            delay(65)
            alpha = 1f
            delay(2400)
            alpha = 0.98f
            delay(50)
            alpha = 1f
        }
    }
    return alpha
}
