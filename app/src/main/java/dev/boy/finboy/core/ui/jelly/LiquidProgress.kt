package dev.boy.finboy.core.ui.jelly

import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.JellyMaterialPalette
import dev.boy.finboy.R
import dev.boy.finboy.core.ui.FinboyExtendedColors
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.formatStorageBytes
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.sin

/** Liquid accent families. OnMedia uses a dark translucent tube over artwork. */
enum class LiquidTone { Jelly, Transfer, Success, OnMedia }

internal data class LiquidColors(
    val start: Color,
    val mid: Color,
    val end: Color,
    val tube: Color,
    val quarter: Color? = null,
    val threeQuarter: Color? = null,
) {
    val stops: List<Color> get() = listOfNotNull(start, quarter, mid, threeQuarter, end)
}

internal fun liquidColors(tone: LiquidTone, colors: FinboyExtendedColors): LiquidColors {
    val dark = colors.tankMid.luminance() < 0.5f
    return when (tone) {
        LiquidTone.Jelly -> LiquidColors(
            colors.liquidStart, colors.liquidMid, colors.liquidEnd, colors.liquidTube,
            quarter = if (dark) Color(0xFFB25DFB) else Color(0xFF7833D1),
            threeQuarter = if (dark) Color(0xFFE882EB) else Color(0xFFA02FAD),
        )
        LiquidTone.Transfer -> if (dark) {
            JellyMaterialPalette.darkTransferLiquid.copy(tube = colors.liquidTube)
        } else {
            JellyMaterialPalette.lightTransferLiquid.copy(tube = colors.liquidTube)
        }
        LiquidTone.Success -> if (dark) {
            JellyMaterialPalette.darkSuccessLiquid.copy(tube = colors.liquidTube)
        } else {
            JellyMaterialPalette.lightSuccessLiquid.copy(tube = colors.liquidTube)
        }
        LiquidTone.OnMedia -> JellyMaterialPalette.mediaLiquid
    }
}

/** Spring-smoothed determinate progress. The supplier may read frequently changing snapshot state. */
@Composable
fun LiquidProgress(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    height: Dp = Dp.Unspecified,
    tone: LiquidTone = LiquidTone.Jelly,
    showBead: Boolean = false,
) {
    val tubeHeight = when {
        height != Dp.Unspecified -> height
        showBead -> 4.dp
        tone == LiquidTone.Transfer || tone == LiquidTone.Success -> 8.dp
        else -> 2.5.dp
    }
    val latest = rememberUpdatedState(progress)
    val level = jellyMotionLevel()
    val still = level == JellyMotionLevel.Still
    val animation = remember {
        val initial = Snapshot.withoutReadObservation { progress().liquidFraction() }
        Animatable(initial, visibilityThreshold = 0.001f)
    }
    LaunchedEffect(level) {
        if (!still) {
            animation.snapTo(latest.value().liquidFraction())
            snapshotFlow { latest.value().liquidFraction() }.collectLatest {
                animation.animateTo(it, JellyMotion.Goo)
            }
        }
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier
            .fillMaxWidth()
            .height(tubeHeight)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(latest.value().liquidFraction(), 0f..1f) }
            .liquidTrack(
                tone = tone,
                progress = { if (still) latest.value().liquidFraction() else animation.value },
                wave = { if (level == JellyMotionLevel.Lively) animation.velocity.coerceIn(-1f, 1f) else 0f },
                reverse = rtl,
                showBead = showBead,
            ),
    )
}

/** Indeterminate liquid. Still uses a stationary segment and retains indeterminate semantics. */
@Composable
fun LiquidProgressIndeterminate(
    modifier: Modifier = Modifier,
    height: Dp = 8.dp,
    tone: LiquidTone = LiquidTone.Jelly,
) {
    val level = jellyMotionLevel()
    val clock = rememberJellyClock(level != JellyMotionLevel.Still)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .progressSemantics()
            .liquidTrack(
                tone = tone,
                progress = {
                    val phase = clock.floatValue * 2.25f
                    0.36f + if (level == JellyMotionLevel.Still) 0f else 0.07f * sin(phase)
                },
                start = { if (level == JellyMotionLevel.Still) 0.08f else (0.5f - 0.5f * kotlin.math.cos(clock.floatValue * 2.25f)) * 0.56f },
                wave = { if (level == JellyMotionLevel.Lively) sin(clock.floatValue * 7f) else 0f },
                reverse = rtl,
            ),
    )
}

/** Segmented Finboy, other and free storage. Values are clamped to the available total. */
@Composable
fun LiquidStorageBar(
    finboyBytes: Long,
    otherBytes: Long,
    totalBytes: Long,
    modifier: Modifier = Modifier,
    height: Dp = 10.dp,
) {
    val total = totalBytes.coerceAtLeast(0)
    val finboy = finboyBytes.coerceIn(0L, total)
    val other = otherBytes.coerceIn(0L, total - finboy)
    val free = total - finboy - other
    val description = stringResource(
        R.string.jelly_storage_usage,
        formatStorageBytes(finboy),
        formatStorageBytes(other),
        formatStorageBytes(free),
    )
    val progress = if (total == 0L) 0f else (finboy.toDouble() / total).toFloat()
    val used = if (total == 0L) 0f else ((finboy + other).toDouble() / total).toFloat()
    val colors = FinboyTheme.colors
    val otherColors = storageOtherColors(colors)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics { contentDescription = description }
            .drawWithCache {
                val tube = tubePath(size)
                val rim = liquidRim(size.height)
                val gel = LiquidPaint(liquidColors(LiquidTone.Jelly, colors), size.height)
                val others = LiquidPaint(otherColors, size.height)
                onDrawBehind {
                    drawPath(tube, colors.liquidTube)
                    reflectHorizontally(rtl) {
                        clipPath(tube) {
                            if (used > progress) {
                                // Paint from zero and cover the first segment to keep the join straight.
                                val width = used * size.width
                                others.fill(width, 0f, 0f, size.width)
                                others.draw(this, 0f, width, glossy = true)
                            }
                            if (progress > 0f) {
                                val end = progress * size.width
                                gel.fill(end, 0f, 0f, size.width, flatEnd = used > progress)
                                gel.draw(this, 0f, end, glossy = true)
                                if (used > progress) {
                                    drawLine(colors.liquidTube.copy(alpha = 0.78f), Offset(end, 0f), Offset(end, size.height), 1.dp.toPx())
                                }
                            }
                        }
                    }
                    drawPath(tube, rim)
                }
            },
    )
}

internal fun storageOtherColors(colors: FinboyExtendedColors): LiquidColors =
    if (colors.tankMid.luminance() < 0.5f) {
        JellyMaterialPalette.darkStorageOther.copy(tube = colors.liquidTube)
    } else {
        JellyMaterialPalette.lightStorageOther.copy(tube = colors.liquidTube)
    }

internal fun Modifier.liquidTrack(
    progress: () -> Float,
    wave: () -> Float,
    tone: LiquidTone = LiquidTone.Jelly,
    start: () -> Float = { 0f },
    gloss: Boolean = true,
    reverse: Boolean = false,
    muted: Boolean = false,
    showBead: Boolean = false,
    trackColors: LiquidColors? = null,
): Modifier = composed {
    val palette = trackColors ?: liquidColors(tone, FinboyTheme.colors)
    val colors = if (muted) palette.copy(
        start = lerp(palette.tube, palette.start, 0.36f),
        mid = lerp(palette.tube, palette.mid, 0.36f),
        end = lerp(palette.tube, palette.end, 0.36f),
        quarter = palette.quarter?.let { lerp(palette.tube, it, 0.36f) },
        threeQuarter = palette.threeQuarter?.let { lerp(palette.tube, it, 0.36f) },
    ) else palette
    Modifier.drawWithCache {
        val tube = tubePath(size)
        val rim = liquidRim(size.height)
        val paint = LiquidPaint(colors, size.height)
        val beadGlow = Brush.radialGradient(
            listOf(colors.end.copy(alpha = 0.53f), Color.Transparent),
            center = Offset.Zero, radius = (size.height * 1.45f).coerceAtLeast(1f),
        )
        val thin = size.height <= 3.dp.toPx() + 0.5f
        onDrawBehind {
            val left = start().liquidFraction() * size.width
            val width = (progress().liquidFraction() * size.width).coerceAtMost(size.width - left)
            drawPath(tube, colors.tube)
            reflectHorizontally(reverse) {
                if (width > 0f && size.height > 0f) {
                    paint.fill(width, left, if (thin) 0f else wave(), size.width)
                    if (gloss && !thin) paint.drawGlow(this)
                    clipPath(tube) { paint.draw(this, left, width, glossy = gloss && !thin) }
                }
                if (gloss && !thin) drawPath(tube, rim)
                if (showBead && width >= size.height && size.height > 0f) {
                    val radius = size.height * 0.68f
                    val bead = Offset((left + width - radius).coerceIn(0f, size.width), size.height / 2f)
                    translate(bead.x, bead.y) {
                        drawCircle(beadGlow, size.height * 1.45f, Offset.Zero)
                        drawCircle(colors.end, radius, Offset.Zero)
                        drawCircle(Color.White.copy(alpha = 0.81f), radius * 0.29f, Offset(-radius * 0.25f, -radius * 0.30f))
                    }
                }
            }
        }
    }
}

internal fun Float.liquidFraction(): Float = if (isFinite()) coerceIn(0f, 1f) else 0f

private fun tubePath(size: Size) = Path().apply {
    addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.height / 2f)))
}

internal fun liquidRim(height: Float) = Brush.verticalGradient(
    0f to Color.White.copy(alpha = 0.14f),
    0.14f to Color.Transparent,
    0.84f to Color.Transparent,
    1f to Color.Black.copy(alpha = 0.14f),
    endY = height.coerceAtLeast(1f),
)

private inline fun DrawScope.reflectHorizontally(reverse: Boolean, draw: DrawScope.() -> Unit) {
    if (reverse) scale(-1f, 1f, pivot = center, block = draw) else draw()
}

/** Shared liquid renderer for indicators with custom tracks or overlays. */
internal class LiquidPaint(colors: LiquidColors, private val height: Float) {
    private val gradient = colors.stops.let { stops ->
        LinearGradient(
            0f, 0f, 1f, 0f, stops.map(Color::toArgb).toIntArray(),
            if (stops.size == 3) floatArrayOf(0f, 0.58f, 1f) else null,
            Shader.TileMode.CLAMP,
        )
    }
    private val matrix = Matrix()
    private var lastLeft = Float.NaN
    private var lastWidth = Float.NaN
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = gradient }
    private val halo = JellyHalo(colors.mid, opacity = 0.24f)
    private val path = Path()
    private val glossBrush = Brush.horizontalGradient(
        0f to Color.White.copy(alpha = 0.40f),
        0.55f to Color.White.copy(alpha = 0.24f),
        1f to Color.Transparent,
        endX = 220f,
    )

    fun fill(width: Float, left: Float, wave: Float, tubeWidth: Float, flatEnd: Boolean = false) {
        val right = left + width
        val radius = minOf(height * 0.5f, width * 0.5f)
        path.rewind()
        if (abs(wave) < 0.04f || flatEnd || width < height * 2f || right >= tubeWidth - 0.5f) {
            val endRadius = if (flatEnd) 0f else radius
            path.moveTo(left + radius, 0f)
            path.lineTo(right - endRadius, 0f)
            path.quadraticTo(right, 0f, right, endRadius)
            path.lineTo(right, height - endRadius)
            path.quadraticTo(right, height, right - endRadius, height)
            path.lineTo(left + radius, height)
            path.quadraticTo(left, height, left, height - radius)
            path.lineTo(left, radius)
            path.quadraticTo(left, 0f, left + radius, 0f)
            path.close()
        } else {
            val curl = wave.coerceIn(-1f, 1f) * height * 0.24f
            path.moveTo(left + radius, 0f)
            path.lineTo(right - radius, 0f)
            path.cubicTo(right + curl, height * 0.12f, right - curl, height * 0.72f, right - radius * 0.6f, height)
            path.lineTo(left + radius, height)
            path.quadraticTo(left, height, left, height * 0.5f)
            path.quadraticTo(left, 0f, left + radius, 0f)
            path.close()
        }
        if (left != lastLeft || width != lastWidth) {
            matrix.setScale(width, 1f)
            matrix.postTranslate(left, 0f)
            gradient.setLocalMatrix(matrix)
            lastLeft = left
            lastWidth = width
        }
    }

    fun drawGlow(scope: DrawScope) {
        halo.draw(
            scope, Offset(lastLeft + lastWidth / 2f, height / 2f),
            radiusX = lastWidth / 2f + height * 0.8f,
            radiusY = height * 1.2f,
        )
    }

    fun draw(scope: DrawScope, left: Float, width: Float, glossy: Boolean) {
        scope.drawContext.canvas.nativeCanvas.drawPath(path.asAndroidPath(), paint)
        val inset = height * 0.34f
        val glossWidth = width - inset * 2.4f
        if (glossy && glossWidth > 0f) {
            scope.translate(left, 0f) {
                drawRoundRect(
                    glossBrush,
                    topLeft = Offset(inset, height * 0.16f),
                    size = Size(glossWidth, height * 0.23f),
                    cornerRadius = CornerRadius(height * 0.14f),
                )
            }
        }
    }
}
