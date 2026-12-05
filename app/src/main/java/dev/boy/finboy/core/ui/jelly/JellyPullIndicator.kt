package dev.boy.finboy.core.ui.jelly

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.boy.finboy.R
import dev.boy.finboy.core.ui.FinboyColors
import dev.boy.finboy.core.ui.FinboyTheme
import kotlin.math.sin

/** Top-center overlay for Material's pull-to-refresh state. Leave it above the scrolling content. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JellyPullIndicator(
    state: PullToRefreshState,
    refreshing: Boolean,
    modifier: Modifier = Modifier,
) {
    val level = jellyMotionLevel()
    val still = level == JellyMotionLevel.Still
    val haptics = rememberJellyHaptics()
    val field = LocalJellyField.current
    val colors = FinboyTheme.colors
    val overThreshold by remember(state) { derivedStateOf { state.distanceFraction >= 1f } }
    val detached = refreshing || overThreshold
    val pinch = animateFloatAsState(if (detached) 1f else 0f, JellyMotion.Snap, label = "Meniscus pinch")
    val wait = rememberJellyClock(refreshing && level == JellyMotionLevel.Lively)
    LaunchedEffect(state, haptics, field, refreshing) {
        if (refreshing) return@LaunchedEffect
        var armed = true
        snapshotFlow { state.distanceFraction }.collect { distance ->
            if (!state.isAnimating) {
                if (distance < 0.85f) armed = true
                if (distance >= 1f && armed) {
                    armed = false
                    haptics.threshold()
                    field.kick(Offset(0f, 0.30f))
                }
            }
        }
    }

    val refreshingLabel = stringResource(R.string.jelly_refreshing)
    val semantics = if (!refreshing) Modifier else Modifier.progressSemantics().semantics {
        stateDescription = refreshingLabel
        liveRegion = LiveRegionMode.Polite
    }
    Box(modifier.size(76.dp, 92.dp).then(semantics).drawWithCache {
        val glass = Brush.verticalGradient(
            0f to colors.jellyTop, 0.44f to colors.jellyMid, 0.79f to colors.jellyBottom, 1f to colors.jellyBottom,
        )
        val faceGlow = Brush.radialGradient(
            listOf(FinboyColors.Cyan.copy(alpha = 0.34f), Color.Transparent),
            center = Offset.Zero, radius = 11.dp.toPx(),
        )
        val shape = Path()
        val smile = Path()
        val rim = Stroke(1.dp.toPx(), cap = StrokeCap.Round)
        val dropRadius = 14.dp.toPx()
        val opening = size.width / 2f
        onDrawBehind {
            val pull = if (refreshing) 1f else state.distanceFraction.coerceIn(0f, 1f)
            if (pull <= 0f) return@onDrawBehind
            val split = if (still) if (detached) 1f else 0f else pinch.value.coerceIn(0f, 1f)
            val x = center.x
            val dropY = (6.dp.toPx() + 38.dp.toPx() * pull + 6.dp.toPx() * split)
            val radius = dropRadius * (0.64f + pull * 0.36f)
            val opacity = (pull * 5f).coerceAtMost(1f)
            val neck = dropRadius * (0.92f - 0.72f * pull) * (1f - split)
            val sag = 16.dp.toPx() * pull * (1f - split)

            shape.rewind()
            shape.moveTo(x - opening, 0f)
            if (split < 0.99f) {
                shape.cubicTo(x - opening * 0.44f, sag * 0.12f, x - neck, sag, x - neck, dropY - radius * 0.64f)
                shape.quadraticTo(x, dropY - radius * 0.48f, x + neck, dropY - radius * 0.64f)
                shape.cubicTo(x + neck, sag, x + opening * 0.44f, sag * 0.12f, x + opening, 0f)
            }
            shape.close()
            drawPath(shape, glass, alpha = opacity * (1f - split))

            val pulse = if (refreshing) sin(wait.floatValue * 5f) * 0.05f else 0f
            val y = dropY + pulse * radius
            val dropCenter = Offset(x, y)
            scale(1f + pulse, 1f - pulse, pivot = dropCenter) {
                drawCircle(glass, radius, dropCenter, alpha = opacity)
                drawArc(
                    Color(0xBCEEE1FF), 218f, 59f, useCenter = false,
                    topLeft = dropCenter - Offset(radius * 0.77f, radius * 0.77f),
                    size = Size(radius * 1.54f, radius * 1.54f),
                    alpha = opacity, style = rim,
                )
                val eyes = ((split - 0.35f) / 0.65f).coerceIn(0f, 1f)
                if (eyes > 0f) {
                    translate(x, y) {
                        drawCircle(faceGlow, 11.dp.toPx(), Offset.Zero, alpha = eyes)
                        val eye = Offset(radius * 0.34f, -radius * 0.04f)
                        drawCircle(FinboyColors.Cyan, 1.65.dp.toPx(), eye, alpha = eyes)
                        drawCircle(FinboyColors.Cyan, 1.65.dp.toPx(), eye.copy(x = -eye.x), alpha = eyes)
                        smile.rewind()
                        smile.moveTo(-radius * 0.16f, radius * 0.26f)
                        smile.quadraticTo(0f, radius * 0.46f, radius * 0.16f, radius * 0.26f)
                        drawPath(smile, FinboyColors.Cyan, alpha = eyes * 0.78f, style = rim)
                    }
                }
            }
        }
    })
}
