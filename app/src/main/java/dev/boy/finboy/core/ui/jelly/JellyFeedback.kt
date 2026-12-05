package dev.boy.finboy.core.ui.jelly

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.JellyMaterialPalette
import dev.boy.finboy.core.ui.FinboyTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.sin

/** Inline loading feedback. Size the container with [modifier] to use smaller beads in a button. */
@Composable
fun JellyLoader(
    modifier: Modifier = Modifier,
    color: Color = FinboyTheme.colors.jellyMid,
) {
    val motion = jellyMotionLevel() != JellyMotionLevel.Still
    val clock = rememberJellyClock(motion)
    Box(
        modifier
            .defaultMinSize(minWidth = 30.dp, minHeight = 18.dp)
            .progressSemantics()
            .drawWithCache {
                val radius = minOf(size.width * 0.106f, size.height * 0.21f)
                val spacing = radius * 3.05f
                val bead = Brush.radialGradient(
                    0f to lerp(color, Color.White, 0.61f),
                    0.53f to color,
                    1f to lerp(color, JellyMaterialPalette.beadShade, 0.48f),
                    center = Offset(-radius * 0.28f, -radius * 0.34f),
                    radius = (radius * 1.34f).coerceAtLeast(1f),
                )
                onDrawBehind {
                    if (radius <= 0f) return@onDrawBehind
                    val time = clock.floatValue
                    for (i in 0..2) {
                        val lift = if (motion) sin(time * 5.2f - i * 0.96f).coerceAtLeast(0f) else 0f
                        val x = center.x + (i - 1) * spacing
                        val y = center.y + radius * 0.36f - radius * 1.23f * lift
                        translate(x, y) {
                            drawCircle(color.copy(alpha = 0.15f), radius * 1.34f, Offset(0f, radius * 0.23f))
                            drawCircle(bead, radius, Offset.Zero)
                            drawCircle(Color.White.copy(alpha = 0.47f), radius * 0.18f, Offset(-radius * 0.31f, -radius * 0.42f))
                        }
                    }
                }
            },
    )
}

/** Own one state per place that emits a burst. Call [fire] after a confirmed action. */
@Stable
class BubblePopState internal constructor() {
    internal val generation = mutableIntStateOf(0)

    /** Starts a burst. A second pop restarts the burst from its origin. */
    fun fire() {
        generation.intValue++
    }
}

@Composable
fun rememberBubblePop(): BubblePopState = remember { BubblePopState() }

/** Layer a standalone burst over a point or control, without a touch target of its own. */
@Composable
fun JellyBubbles(pop: BubblePopState, modifier: Modifier = Modifier) {
    Box(modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).bubblePop(pop, scaleContent = false))
}

/** Pops the content and paints six rising bubbles. Leave space above the origin for the burst. */
fun Modifier.bubblePop(pop: BubblePopState, scaleContent: Boolean = true): Modifier = composed {
    if (jellyMotionLevel() == JellyMotionLevel.Still) return@composed Modifier
    val palette = FinboyTheme.colors
    val animation = remember(pop) { Animatable(1f, visibilityThreshold = 0.002f) }
    val body = remember(pop) { Animatable(1f, visibilityThreshold = 0.001f) }
    LaunchedEffect(pop, scaleContent) {
        snapshotFlow { pop.generation.intValue }.drop(1).collectLatest {
            coroutineScope {
                if (scaleContent) {
                    launch {
                        body.snapTo(1f)
                        body.animateTo(1f, JellyMotion.Wobble, initialVelocity = 2.8f)
                    }
                }
                animation.snapTo(0f)
                animation.animateTo(1f, JellyMotion.Float)
            }
        }
    }
    Modifier.drawWithCache {
        val distance = 52.dp.toPx()
        val baseRadius = 3.8.dp.toPx()
        val stroke = Stroke(0.85.dp.toPx())
        val rim = palette.glowAqua
        val purple = palette.jellyGlow
        onDrawWithContent {
            if (scaleContent) {
                val zoom = body.value
                scale(zoom, zoom) { this@onDrawWithContent.drawContent() }
            } else {
                drawContent()
            }
            val phase = animation.value
            if (phase >= 0.997f) return@onDrawWithContent
            for (i in BubbleX.indices) {
                val t = ((phase - i * 0.034f) / (1f - i * 0.034f)).coerceIn(0f, 1f)
                if (t <= 0f) continue
                val opacity = ((1f - t) * 1.45f).coerceAtMost(1f) * (t * 11f).coerceAtMost(1f)
                val x = center.x + distance * t * BubbleX[i] + sin(t * 3.14f + i) * t * baseRadius
                val y = center.y - distance * t * BubbleY[i]
                val radius = baseRadius * BubbleSizes[i] * (0.52f + t * 0.67f)
                drawCircle(purple, radius, Offset(x, y), alpha = opacity * 0.25f)
                drawCircle(rim, radius, Offset(x, y), alpha = opacity * 0.84f, style = stroke)
                drawCircle(Color.White, radius * 0.22f, Offset(x - radius * 0.35f, y - radius * 0.43f), alpha = opacity * 0.86f)
            }
        }
    }
}

private val BubbleX = floatArrayOf(-0.55f, 0.29f, -0.22f, 0.51f, 0.04f, -0.41f)
private val BubbleY = floatArrayOf(0.74f, 0.94f, 1.12f, 0.60f, 0.83f, 0.52f)
private val BubbleSizes = floatArrayOf(1f, 0.65f, 0.48f, 0.72f, 0.94f, 0.40f)
