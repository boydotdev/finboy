package dev.boy.finboy.player

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FINBOY_ICON_STROKE_WIDTH
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.jellyMotionLevel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal enum class PlayerGlyph {
    BACK, CLOSE, PLAY, PAUSE, MUSIC, ROTATE, REPLAY, SEEK_BACK, SEEK_FORWARD, PIP, AUDIO, SUBTITLES, SPEED,
    QUALITY, FIT, FILL, ZOOM, DOWNLOAD, SUN, VOLUME, NEXT, PREVIOUS, CHECK, STOP, TIMER,
    LOCK, CAST, SETTINGS, OUTPUT, QUEUE,
}

private object PlayerGlyphCache {
    val stroke = Stroke(width = FINBOY_ICON_STROKE_WIDTH, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val boxCorner = CornerRadius(1.4f)

    private fun poly(vararg points: Float, closed: Boolean = false) = Path().apply {
        moveTo(points[0], points[1])
        for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
        if (closed) close()
    }

    val seekHead = poly(4.5f, 3f, 4.5f, 8.5f, 10f, 8.5f)
    val rotateTopHead = poly(10.5f, 1f, 14f, 2.7f, 12f, 5.5f)
    val rotateBottomHead = poly(13.5f, 23f, 10f, 21.3f, 12f, 18.5f)
    val ccLeft = poly(10f, 10f, 7f, 10f, 7f, 14f, 10f, 14f)
    val ccRight = poly(17f, 10f, 14f, 10f, 14f, 14f, 17f, 14f)
    val cornerTopLeft = poly(3f, 9f, 3f, 5f, 7f, 5f)
    val cornerTopRight = poly(17f, 5f, 21f, 5f, 21f, 9f)
    val cornerBottomRight = poly(21f, 15f, 21f, 19f, 17f, 19f)
    val cornerBottomLeft = poly(7f, 19f, 3f, 19f, 3f, 15f)
    val speakerBody = poly(3f, 9f, 7f, 9f, 12f, 5f, 12f, 19f, 7f, 15f, 3f, 15f, closed = true)
    val nextTriangle = poly(5f, 5f, 16f, 12f, 5f, 19f, closed = true)
    val timerHands = poly(12f, 7f, 12f, 12f, 15f, 14f)

    val sunRays: List<Pair<Offset, Offset>> = List(8) { i ->
        val angle = i * PI / 4.0
        val x = cos(angle).toFloat()
        val y = sin(angle).toFloat()
        Offset(12f + 7f * x, 12f + 7f * y) to Offset(12f + 10f * x, 12f + 10f * y)
    }
}

@Composable
internal fun PlayerIcon(
    glyph: PlayerGlyph,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    val shared = when (glyph) {
        PlayerGlyph.BACK -> FinboyIconKind.BACK
        PlayerGlyph.CLOSE -> FinboyIconKind.CLOSE
        PlayerGlyph.PLAY -> FinboyIconKind.PLAY
        PlayerGlyph.PAUSE -> FinboyIconKind.PAUSE
        PlayerGlyph.MUSIC -> FinboyIconKind.MUSIC
        PlayerGlyph.DOWNLOAD -> FinboyIconKind.DOWNLOADS
        PlayerGlyph.CHECK -> FinboyIconKind.CHECK
        else -> null
    }
    if (shared != null) {
        FinboyIcon(kind = shared, modifier = modifier, tint = tint)
        return
    }
    Canvas(modifier.size(24.dp)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            val stroke = PlayerGlyphCache.stroke
            val corner = PlayerGlyphCache.boxCorner
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
                drawLine(tint, Offset(x1, y1), Offset(x2, y2), FINBOY_ICON_STROKE_WIDTH, StrokeCap.Round)
            }
            fun box(x: Float, y: Float, width: Float, height: Float, filled: Boolean = false) {
                if (filled) drawRoundRect(tint, Offset(x, y), Size(width, height), corner)
                else drawRoundRect(tint, Offset(x, y), Size(width, height), corner, style = stroke)
            }
            fun arc(start: Float, sweep: Float, x: Float, y: Float, width: Float, height: Float) {
                drawArc(tint, start, sweep, false, Offset(x, y), Size(width, height), style = stroke)
            }
            when (glyph) {
                PlayerGlyph.REPLAY, PlayerGlyph.SEEK_BACK, PlayerGlyph.SEEK_FORWARD -> {
                    val direction = if (glyph == PlayerGlyph.SEEK_FORWARD) -1f else 1f
                    scale(direction, 1f, pivot = Offset(12f, 12f)) {
                        arc(-137f, 295f, 4f, 5f, 16f, 16f)
                        drawPath(PlayerGlyphCache.seekHead, tint, style = stroke)
                    }
                }
                PlayerGlyph.ROTATE -> {
                    box(7f, 7f, 10f, 10f)
                    arc(185f, 100f, 2.5f, 2.5f, 19f, 19f)
                    drawPath(PlayerGlyphCache.rotateTopHead, tint, style = stroke)
                    arc(5f, 100f, 2.5f, 2.5f, 19f, 19f)
                    drawPath(PlayerGlyphCache.rotateBottomHead, tint, style = stroke)
                }
                PlayerGlyph.PIP -> {
                    box(2.5f, 5f, 19f, 14f)
                    box(12f, 11f, 7f, 5.5f, filled = true)
                }
                PlayerGlyph.AUDIO -> {
                    arc(180f, 180f, 4f, 4f, 16f, 16f)
                    box(4f, 11f, 4f, 8f, filled = true)
                    box(16f, 11f, 4f, 8f, filled = true)
                }
                PlayerGlyph.SUBTITLES -> {
                    box(2.5f, 5f, 19f, 14f)
                    drawPath(PlayerGlyphCache.ccLeft, tint, style = stroke)
                    drawPath(PlayerGlyphCache.ccRight, tint, style = stroke)
                }
                PlayerGlyph.SPEED -> {
                    arc(175f, 190f, 3f, 4f, 18f, 18f)
                    line(12f, 13f, 16f, 8f)
                    line(7f, 17f, 17f, 17f)
                }
                PlayerGlyph.QUALITY -> {
                    line(5f, 15f, 5f, 19f)
                    line(10f, 12f, 10f, 19f)
                    line(15f, 8f, 15f, 19f)
                    line(20f, 4f, 20f, 19f)
                }
                PlayerGlyph.FIT, PlayerGlyph.FILL, PlayerGlyph.ZOOM -> {
                    drawPath(PlayerGlyphCache.cornerTopLeft, tint, style = stroke)
                    drawPath(PlayerGlyphCache.cornerTopRight, tint, style = stroke)
                    drawPath(PlayerGlyphCache.cornerBottomRight, tint, style = stroke)
                    drawPath(PlayerGlyphCache.cornerBottomLeft, tint, style = stroke)
                    if (glyph == PlayerGlyph.FILL) box(7f, 8f, 10f, 8f, filled = true)
                    if (glyph == PlayerGlyph.ZOOM) {
                        line(8f, 12f, 16f, 12f)
                        line(12f, 8f, 12f, 16f)
                    }
                }
                PlayerGlyph.SUN -> {
                    drawCircle(tint, 4f, Offset(12f, 12f), style = stroke)
                    for ((start, end) in PlayerGlyphCache.sunRays) {
                        drawLine(tint, start, end, FINBOY_ICON_STROKE_WIDTH, StrokeCap.Round)
                    }
                }
                PlayerGlyph.VOLUME -> {
                    drawPath(PlayerGlyphCache.speakerBody, tint)
                    arc(-48f, 96f, 8f, 7f, 11f, 10f)
                    arc(-50f, 100f, 6f, 3f, 17f, 18f)
                }
                PlayerGlyph.NEXT, PlayerGlyph.PREVIOUS -> {
                    val direction = if (glyph == PlayerGlyph.PREVIOUS) -1f else 1f
                    scale(direction, 1f, pivot = Offset(12f, 12f)) {
                        drawPath(PlayerGlyphCache.nextTriangle, tint)
                        line(19f, 5f, 19f, 19f)
                    }
                }
                PlayerGlyph.LOCK -> {
                    arc(180f, 180f, 8f, 3f, 8f, 9f)
                    line(8f, 7f, 8f, 10f)
                    line(16f, 7f, 16f, 10f)
                    box(5f, 10f, 14f, 11f)
                    line(12f, 14f, 12f, 17f)
                }
                PlayerGlyph.CAST -> {
                    line(3f, 5f, 21f, 5f)
                    line(21f, 5f, 21f, 19f)
                    line(21f, 19f, 13f, 19f)
                    arc(-90f, 90f, -6f, 10f, 18f, 18f)
                    arc(-90f, 90f, -2f, 14f, 10f, 10f)
                    drawCircle(tint, 1.2f, Offset(3f, 19f))
                }
                PlayerGlyph.SETTINGS -> {
                    line(3f, 6f, 21f, 6f)
                    line(3f, 12f, 21f, 12f)
                    line(3f, 18f, 21f, 18f)
                    line(9f, 3f, 9f, 9f)
                    line(16f, 9f, 16f, 15f)
                    line(8f, 15f, 8f, 21f)
                }
                PlayerGlyph.OUTPUT -> {
                    box(5f, 3f, 14f, 18f)
                    drawCircle(tint, 3f, Offset(12f, 14f), style = stroke)
                    drawCircle(tint, 1f, Offset(12f, 7f))
                }
                PlayerGlyph.QUEUE -> {
                    line(4f, 6f, 20f, 6f)
                    line(4f, 12f, 13f, 12f)
                    line(4f, 18f, 13f, 18f)
                    line(17f, 11f, 21f, 15f)
                    line(21f, 15f, 17f, 19f)
                }
                PlayerGlyph.STOP -> box(6f, 6f, 12f, 12f, filled = true)
                PlayerGlyph.TIMER -> {
                    drawCircle(tint, 8f, Offset(12f, 12f), style = stroke)
                    drawPath(PlayerGlyphCache.timerHands, tint, style = stroke)
                }
                else -> Unit
            }
        }
    }
}

/** Cross-fade the filled playback marks inside a stationary touch target. */
@Composable
internal fun PlayerPlaybackGlyph(glyph: PlayerGlyph, size: Dp, tint: Color) {
    if (jellyMotionLevel() == JellyMotionLevel.Still || glyph !in playbackGlyphs) {
        PlayerIcon(glyph, Modifier.size(size), tint)
    } else {
        Crossfade(glyph, Modifier.size(size), animationSpec = JellyMotion.Bounce, label = "Playback glyph") {
            PlayerIcon(it, Modifier.size(size), tint)
        }
    }
}

private val playbackGlyphs = setOf(PlayerGlyph.PLAY, PlayerGlyph.PAUSE, PlayerGlyph.REPLAY)
