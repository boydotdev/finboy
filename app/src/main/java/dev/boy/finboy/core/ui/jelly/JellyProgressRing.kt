package dev.boy.finboy.core.ui.jelly

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyTheme
import kotlinx.coroutines.flow.collectLatest

/**
 * Circular liquid feedback in the same tones as [LiquidProgress]. Return a fraction in 0..1
 * from [progress] or null for indeterminate. Still uses a fixed arc while preserving semantics.
 */
@Composable
fun JellyProgressRing(
    progress: () -> Float?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    strokeWidth: Dp = 3.dp,
    tone: LiquidTone = LiquidTone.Jelly,
) {
    val latest = rememberUpdatedState(progress)
    val indeterminate by remember { derivedStateOf { latest.value() == null } }
    val still = jellyMotionLevel() == JellyMotionLevel.Still
    val clock = rememberJellyClock(indeterminate && !still)
    val value = remember {
        Animatable(Snapshot.withoutReadObservation { progress()?.liquidFraction() ?: 0f })
    }
    LaunchedEffect(still, indeterminate) {
        if (!still && !indeterminate) {
            value.snapTo(latest.value()?.liquidFraction() ?: 0f)
            snapshotFlow { latest.value()?.liquidFraction() ?: 0f }.collectLatest {
                value.animateTo(it, JellyMotion.Goo)
            }
        }
    }
    val colors = liquidColors(tone, FinboyTheme.colors)
    Box(
        modifier
            .size(size)
            .semantics {
                val current = latest.value()
                progressBarRangeInfo = if (current == null) ProgressBarRangeInfo.Indeterminate
                else ProgressBarRangeInfo(current.liquidFraction(), 0f..1f)
            }
            .drawWithCache {
                val diameter = this.size.minDimension
                val width = strokeWidth.toPx().coerceIn(0f, diameter / 2f)
                val radius = (diameter - width) / 2f
                val arcSize = Size(radius * 2f, radius * 2f)
                val center = Offset(this.size.width / 2f, this.size.height / 2f)
                val origin = center - Offset(radius, radius)
                val stroke = Stroke(width, cap = StrokeCap.Round)
                val gradient = Brush.sweepGradient(
                    0f to colors.start,
                    0.13f to colors.mid,
                    0.31f to colors.end,
                    0.68f to colors.mid,
                    1f to colors.start,
                    center = center,
                )
                onDrawBehind {
                    if (width <= 0f) return@onDrawBehind
                    val sweep = when {
                        indeterminate -> 110f
                        still -> (latest.value()?.liquidFraction() ?: 0f) * 360f
                        else -> value.value.coerceIn(0f, 1f) * 360f
                    }
                    drawCircle(colors.tube, radius = radius, style = stroke)
                    if (sweep > 0f) {
                        val phase = if (indeterminate && !still) clock.floatValue * 164f else 0f
                        rotate(-90f + phase) {
                            drawArc(gradient, 0f, sweep, false, origin, arcSize, style = stroke)
                        }
                    }
                }
            },
    )
}
