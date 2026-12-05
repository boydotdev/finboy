package dev.boy.finboy.core.ui.jelly

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboyTheme
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.tan

/**
 * A decorative cap meter. Provide the formatted usage and cap next to it for accessibility.
 * [usage] can exceed one; the vessel fills to its rim and changes to coral when over capacity.
 */
@Composable
fun LiquidJar(usage: Double, modifier: Modifier = Modifier, overCap: Boolean = false) {
    val fill = usage.toFloat().liquidFraction()
    val level = jellyMotionLevel()
    val lively = level == JellyMotionLevel.Lively
    val ambient = lively && LocalJellyPerformanceTier.current == JellyPerformanceTier.Full
    val tilt = level != JellyMotionLevel.Still && LocalJellyTiltEnabled.current
    val field = LocalJellyField.current
    val clock = rememberJellyClock(ambient && fill > 0f)
    val palette = FinboyTheme.colors
    val scheme = MaterialTheme.colorScheme
    val gel = jellyBodyColors(
        when {
            overCap || usage > 1.0 -> JellyBodyStyle.Danger
            usage >= 0.9 -> JellyBodyStyle.Transfer
            else -> JellyBodyStyle.Primary
        },
        palette,
        scheme,
    )
    val shape = FinboyShapes.card
    Box(
        modifier = modifier.size(88.dp).graphicsLayer()
            .jellyGlass(shape, tint = scheme.surfaceContainerHigh, shadow = false, blurBehind = false)
            .drawWithCache {
                val wall = 3.dp.toPx()
                val width = (size.width - 2 * wall).coerceAtLeast(0f)
                val height = (size.height - 2 * wall).coerceAtLeast(0f)
                val chamber = Path().apply {
                    addRoundRect(RoundRect(Rect(wall, wall, wall + width, wall + height), CornerRadius(23.dp.toPx())))
                }
                val centerY = height * (1f - fill)
                val headroom = minOf(centerY, height - centerY)
                val meniscus = Path()
                val liquidBrush = Brush.verticalGradient(
                    0f to gel.top,
                    0.25f to gel.mid,
                    1f to gel.bottom,
                    startY = (centerY - height * 0.09f).coerceAtLeast(0f),
                    endY = height + 1.dp.toPx(),
                )
                val liquidLight = Brush.horizontalGradient(
                    0f to gel.top.copy(alpha = 0.20f),
                    0.39f to gel.top.copy(alpha = 0f),
                    1f to gel.glow.copy(alpha = 0.30f),
                    endX = width,
                )
                val glossTop = wall + height * 0.20f
                val glossHeight = height * 0.53f
                val glossWidth = 5.dp.toPx()
                val gloss = Brush.verticalGradient(
                    colors = listOf(palette.glassBorderTop, palette.glassBorderTop.copy(alpha = 0f)),
                    startY = glossTop,
                    endY = glossTop + glossHeight,
                )
                val surfaceRim = Stroke(1.5.dp.toPx())
                val bubbleRim = Stroke(1.dp.toPx())

                onDrawBehind {
                    if (fill > 0f && width > 0f && height > 0f) {
                        withTransform({
                            clipPath(chamber)
                            translate(wall, wall)
                        }) {
                            val time = clock.floatValue
                            val slosh = if (lively) field.slosh else Offset.Zero
                            val tiltX = if (tilt) field.tilt.x else 0f
                            // Rotate the liquid line relative to the glass and its markings.
                            val angle = (-tiltX * 25f + slosh.x * 10f).coerceIn(-30f, 30f)
                            val halfRise = (width * tan(angle * PI.toFloat() / 180f) / 2f)
                                .coerceIn(-headroom, headroom)
                            val waveLimit = minOf(4.dp.toPx(), headroom)
                            val wave = if (lively) waveLimit * ((if (ambient) sin(time * 2.4f) * 0.42f else 0f) + slosh.y * 0.58f) else 0f
                            val left = centerY - halfRise
                            val right = centerY + halfRise
                            meniscus.rewind()
                            meniscus.moveTo(0f, left)
                            meniscus.cubicTo(width * 0.32f, left + wave, width * 0.68f, right - wave, width, right)
                            drawPath(meniscus, gel.top, style = surfaceRim)
                            meniscus.lineTo(width, height)
                            meniscus.lineTo(0f, height)
                            meniscus.close()
                            drawPath(meniscus, liquidBrush)
                            drawPath(meniscus, liquidLight)

                            if (ambient && fill > 0.14f) {
                                for (index in 0..2) {
                                    val phase = ((time + index * 1.6f) % 5.1f) / 5.1f
                                    val x = width * (0.29f + index * 0.21f) + 2.dp.toPx() * sin(time + index)
                                    val localSurface = left + (x / width) * (right - left)
                                    val travel = (height - localSurface - 10.dp.toPx()).coerceAtLeast(0f)
                                    val y = height - 5.dp.toPx() - phase * travel
                                    val radius = (2.1f + index * 0.42f).dp.toPx()
                                    val alpha = sin(phase * PI.toFloat()).coerceAtLeast(0f) * 0.74f
                                    drawCircle(palette.glassBorderTop, radius, Offset(x, y), alpha = alpha, style = bubbleRim)
                                    drawCircle(gel.top, radius * 0.27f, Offset(x - radius / 3f, y - radius / 3f), alpha = alpha)
                                }
                            }
                        }
                    }
                    drawPath(chamber, palette.glassBorderTop.copy(alpha = 0.18f), style = bubbleRim)
                    drawRoundRect(
                        brush = gloss,
                        topLeft = Offset(wall + width * 0.13f, glossTop),
                        size = Size(glossWidth, glossHeight),
                        cornerRadius = CornerRadius(glossWidth / 2f),
                    )
                    for (mark in 1..3) {
                        val y = wall + height * mark / 4f
                        drawLine(
                            palette.glassBorderTop,
                            Offset(wall + width * 0.82f, y),
                            Offset(wall + width * 0.91f, y),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                }
            },
    )
}
