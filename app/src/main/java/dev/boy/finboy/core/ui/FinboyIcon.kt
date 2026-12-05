package dev.boy.finboy.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.jelly.finMark
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

const val FINBOY_ICON_STROKE_WIDTH = 1.75f

enum class FinboyIconKind {
    HOME,
    LIBRARY,
    DOWNLOADS,
    SEARCH,
    SETTINGS,
    OFFLINE,
    PLAY,
    PAUSE,
    CLOSE,
    REQUESTS,
    UPDATE,
    BACK,
    CHEVRON_RIGHT,
    CHEVRON_DOWN,
    ARROW_UP_RIGHT,
    PLUS,
    MINUS,
    CHECK,
    CHECK_CIRCLE,
    HEART,
    DELETE,
    REFRESH,
    CLOUD_OFF,
    SORT,
    FILTER,
    STAR,
    MOVIE,
    TV,
    MUSIC,
    VIDEO,
    SPARKLE,
    INFO,
    MORE,
}

private object FinboyGlyphCache {
    val stroke = Stroke(width = FINBOY_ICON_STROKE_WIDTH, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val boldStroke = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)

    val homeFilled = Path().apply {
        moveTo(11.3f, 3.4f)
        quadraticTo(12f, 2.85f, 12.7f, 3.4f)
        lineTo(20.6f, 9.8f)
        quadraticTo(21.1f, 10.2f, 20.8f, 10.8f)
        quadraticTo(20.6f, 11.2f, 20f, 11.2f)
        lineTo(19f, 11.2f)
        lineTo(19f, 19.3f)
        quadraticTo(19f, 20.5f, 17.8f, 20.5f)
        lineTo(14.4f, 20.5f)
        lineTo(14.4f, 14.8f)
        quadraticTo(14.4f, 13.8f, 13.4f, 13.8f)
        lineTo(10.6f, 13.8f)
        quadraticTo(9.6f, 13.8f, 9.6f, 14.8f)
        lineTo(9.6f, 20.5f)
        lineTo(6.2f, 20.5f)
        quadraticTo(5f, 20.5f, 5f, 19.3f)
        lineTo(5f, 11.2f)
        lineTo(4f, 11.2f)
        quadraticTo(3.4f, 11.2f, 3.2f, 10.8f)
        quadraticTo(2.9f, 10.2f, 3.4f, 9.8f)
        close()
    }

    val homeRoof = Path().apply {
        moveTo(3.2f, 10.5f)
        lineTo(11.3f, 3.8f)
        quadraticTo(12f, 3.25f, 12.7f, 3.8f)
        lineTo(20.8f, 10.5f)
    }

    val homeBody = Path().apply {
        moveTo(5.2f, 9.5f)
        lineTo(5.2f, 19f)
        quadraticTo(5.2f, 20.3f, 6.5f, 20.3f)
        lineTo(9.7f, 20.3f)
        lineTo(9.7f, 15.1f)
        quadraticTo(9.7f, 14.1f, 10.7f, 14.1f)
        lineTo(13.3f, 14.1f)
        quadraticTo(14.3f, 14.1f, 14.3f, 15.1f)
        lineTo(14.3f, 20.3f)
        lineTo(17.5f, 20.3f)
        quadraticTo(18.8f, 20.3f, 18.8f, 19f)
        lineTo(18.8f, 9.5f)
    }

    val libraryTilted = Path().apply {
        moveTo(14.7f, 5.2f)
        lineTo(18.1f, 4.3f)
        lineTo(21.2f, 18.8f)
        lineTo(17.8f, 19.7f)
        close()
    }

    val requestsFilled: Path = run {
        val outer = Path().apply {
            addRoundRect(RoundRect(Rect(3.2f, 3.2f, 20.8f, 20.8f), CornerRadius(4.6f)))
        }
        val plus = Path().apply {
            addRoundRect(RoundRect(Rect(11.05f, 7.6f, 12.95f, 16.4f), CornerRadius(0.95f)))
            addRoundRect(RoundRect(Rect(7.6f, 11.05f, 16.4f, 12.95f), CornerRadius(0.95f)))
        }
        Path().apply { op(outer, plus, PathOperation.Difference) }
    }

    val downloadsArrowFilled = Path().apply {
        moveTo(10.8f, 3.5f)
        lineTo(13.2f, 3.5f)
        lineTo(13.2f, 10.5f)
        lineTo(16.8f, 10.5f)
        lineTo(12f, 15.6f)
        lineTo(7.2f, 10.5f)
        lineTo(10.8f, 10.5f)
        close()
    }

    val downloadsChevron = Path().apply {
        moveTo(7.6f, 10.4f)
        lineTo(12f, 14.8f)
        lineTo(16.4f, 10.4f)
    }

    val downloadsTray = Path().apply {
        moveTo(4.2f, 15.8f)
        lineTo(4.2f, 18.7f)
        quadraticTo(4.2f, 20.2f, 5.7f, 20.2f)
        lineTo(18.3f, 20.2f)
        quadraticTo(19.8f, 20.2f, 19.8f, 18.7f)
        lineTo(19.8f, 15.8f)
    }

    val searchLensFilled: Path = run {
        val outer = Path().apply {
            addOval(Rect(3.1f, 3.1f, 17.9f, 17.9f))
        }
        val inner = Path().apply {
            addOval(Rect(6.1f, 6.1f, 14.9f, 14.9f))
        }
        Path().apply { op(outer, inner, PathOperation.Difference) }
    }

    val settingsGear = Path().apply {
        val outerR = 9.7f
        val innerR = 7.3f
        val teeth = 6
        val offsets = doubleArrayOf(-19.0, -11.0, 11.0, 19.0)
        val radii = floatArrayOf(innerR, outerR, outerR, innerR)
        for (i in 0 until teeth) {
            val baseDeg = i * (360.0 / teeth) - 90.0
            for (idx in offsets.indices) {
                val rad = (baseDeg + offsets[idx]) * PI / 180.0
                val x = 12f + (radii[idx] * cos(rad)).toFloat()
                val y = 12f + (radii[idx] * sin(rad)).toFloat()
                if (i == 0 && idx == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
        close()
    }

    val settingsGearFilled: Path = run {
        val hole = Path().apply { addOval(Rect(9.1f, 9.1f, 14.9f, 14.9f)) }
        Path().apply { op(settingsGear, hole, PathOperation.Difference) }
    }

    val cloudOff = Path().apply {
        moveTo(6.2f, 9.8f)
        cubicTo(2.4f, 10.4f, 2.2f, 17.5f, 6.8f, 17.5f)
        lineTo(14.4f, 17.5f)
        moveTo(8.8f, 6.2f)
        cubicTo(12.2f, 3.6f, 17.6f, 5.4f, 17.9f, 10.1f)
        cubicTo(21.4f, 10.6f, 21.8f, 15.8f, 18.8f, 17.1f)
    }

    val playFilled = Path().apply {
        moveTo(7.4f, 5.3f)
        quadraticTo(7.4f, 4.1f, 8.5f, 4.7f)
        lineTo(18.9f, 11.3f)
        quadraticTo(19.9f, 12f, 18.9f, 12.7f)
        lineTo(8.5f, 19.3f)
        quadraticTo(7.4f, 19.9f, 7.4f, 18.7f)
        close()
    }

    val updateHead = Path().apply {
        moveTo(8.6f, 11.4f)
        lineTo(12f, 8f)
        lineTo(15.4f, 11.4f)
    }

    val backChevron = Path().apply {
        moveTo(11.2f, 6.2f)
        lineTo(5.2f, 12f)
        lineTo(11.2f, 17.8f)
    }

    val chevronRight = Path().apply {
        moveTo(9.2f, 6f)
        lineTo(15.2f, 12f)
        lineTo(9.2f, 18f)
    }

    val chevronDown = Path().apply {
        moveTo(6.5f, 9.2f)
        lineTo(12f, 14.8f)
        lineTo(17.5f, 9.2f)
    }

    val arrowUpRightCorner = Path().apply {
        moveTo(9.4f, 6.8f)
        lineTo(17.2f, 6.8f)
        lineTo(17.2f, 14.6f)
    }

    val check = Path().apply {
        moveTo(4.6f, 12.4f)
        lineTo(9.6f, 17.4f)
        lineTo(19.4f, 6.6f)
    }

    val checkCircleInner = Path().apply {
        moveTo(8.2f, 12.2f)
        lineTo(10.9f, 14.9f)
        lineTo(16f, 9.3f)
    }

    val heart = Path().apply {
        moveTo(12f, 20.2f)
        cubicTo(9f, 17.7f, 3.2f, 13.2f, 3.2f, 8.7f)
        cubicTo(3.2f, 4.4f, 8.4f, 2.8f, 12f, 6.9f)
        cubicTo(15.6f, 2.8f, 20.8f, 4.4f, 20.8f, 8.7f)
        cubicTo(20.8f, 13.2f, 15f, 17.7f, 12f, 20.2f)
        close()
    }

    val deleteHandle = Path().apply {
        moveTo(9.2f, 6.8f)
        lineTo(9.2f, 5f)
        quadraticTo(9.2f, 4f, 10.2f, 4f)
        lineTo(13.8f, 4f)
        quadraticTo(14.8f, 4f, 14.8f, 5f)
        lineTo(14.8f, 6.8f)
    }

    val deleteBin = Path().apply {
        moveTo(6.4f, 6.8f)
        lineTo(7.4f, 18.8f)
        quadraticTo(7.5f, 20f, 8.8f, 20f)
        lineTo(15.2f, 20f)
        quadraticTo(16.5f, 20f, 16.6f, 18.8f)
        lineTo(17.6f, 6.8f)
    }

    val refreshHead = Path().apply {
        moveTo(19.6f, 5.2f)
        lineTo(19.4f, 9.6f)
        lineTo(15f, 9.4f)
    }

    val filterFunnel = Path().apply {
        moveTo(3.8f, 5.2f)
        lineTo(20.2f, 5.2f)
        lineTo(14f, 12.6f)
        lineTo(14f, 18.2f)
        lineTo(10f, 19.8f)
        lineTo(10f, 12.6f)
        close()
    }

    val star = Path().apply {
        val outer = 9.2f
        val inner = 4.2f
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) outer else inner
            val angle = (i * 36.0 - 90.0) * PI / 180.0
            val x = 12f + (r * cos(angle)).toFloat()
            val y = 12.2f + (r * sin(angle)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    val musicStems = Path().apply {
        moveTo(9.6f, 17.4f)
        lineTo(9.6f, 6.4f)
        lineTo(19.2f, 4.6f)
        lineTo(19.2f, 15.6f)
    }

    val videoLens = Path().apply {
        moveTo(15.4f, 10.2f)
        lineTo(20.6f, 7.2f)
        lineTo(20.6f, 16.8f)
        lineTo(15.4f, 13.8f)
        close()
    }

    val sparkleMain = Path().apply {
        moveTo(11f, 3.2f)
        quadraticTo(11.9f, 10.1f, 18.8f, 11f)
        quadraticTo(11.9f, 11.9f, 11f, 18.8f)
        quadraticTo(10.1f, 11.9f, 3.2f, 11f)
        quadraticTo(10.1f, 10.1f, 11f, 3.2f)
        close()
    }

    val moreDotsX = floatArrayOf(5.8f, 12f, 18.2f)
}

/**
 * Small code-native icon set keeps the foundation independent of an icon-font dependency.
 * Preserves the original parameter order (`kind`, `modifier`, `description`, `tint`) while
 * supporting active `filled` states.
 */
@Composable
fun FinboyIcon(
    kind: FinboyIconKind,
    modifier: Modifier = Modifier,
    description: String? = null,
    tint: Color = LocalContentColor.current,
    filled: Boolean = false,
) {
    FinboyIconCanvas(
        kind = kind,
        contentDescription = description,
        modifier = modifier,
        tint = tint,
        filled = filled,
    )
}

/** Overload with Material-standard `(kind, contentDescription, modifier, tint, filled)` order. */
@Composable
fun FinboyIcon(
    kind: FinboyIconKind,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    filled: Boolean = false,
) {
    FinboyIconCanvas(
        kind = kind,
        contentDescription = contentDescription,
        modifier = modifier,
        tint = tint,
        filled = filled,
    )
}

@Composable
private fun FinboyIconCanvas(
    kind: FinboyIconKind,
    contentDescription: String?,
    modifier: Modifier,
    tint: Color,
    filled: Boolean,
) {
    Canvas(
        modifier
            .size(24.dp)
            .semantics { if (contentDescription != null) this.contentDescription = contentDescription },
    ) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            drawFinboyGlyph(kind = kind, tint = tint, filled = filled)
        }
    }
}

private fun DrawScope.drawFinboyGlyph(kind: FinboyIconKind, tint: Color, filled: Boolean) {
    val stroke = FinboyGlyphCache.stroke
    val boldStroke = FinboyGlyphCache.boldStroke
    val softFill = tint.copy(alpha = 0.22f)

    fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float = FINBOY_ICON_STROKE_WIDTH) {
        drawLine(tint, Offset(x1, y1), Offset(x2, y2), strokeWidth = width, cap = StrokeCap.Round)
    }

    when (kind) {
        FinboyIconKind.HOME -> {
            if (filled) {
                drawPath(FinboyGlyphCache.homeFilled, tint, style = Fill)
            } else {
                drawPath(FinboyGlyphCache.homeRoof, tint, style = stroke)
                drawPath(FinboyGlyphCache.homeBody, tint, style = stroke)
            }
        }

        FinboyIconKind.LIBRARY -> {
            val style = if (filled) Fill else stroke
            drawRoundRect(tint, Offset(3.2f, 4.2f), Size(4.1f, 15.6f), CornerRadius(1.3f), style = style)
            drawRoundRect(tint, Offset(9.2f, 4.2f), Size(4.1f, 15.6f), CornerRadius(1.3f), style = style)
            drawPath(FinboyGlyphCache.libraryTilted, tint, style = style)
        }

        FinboyIconKind.REQUESTS -> {
            if (filled) {
                drawPath(FinboyGlyphCache.requestsFilled, tint, style = Fill)
            } else {
                drawRoundRect(tint, Offset(3.8f, 3.8f), Size(16.4f, 16.4f), CornerRadius(4.2f), style = stroke)
                line(12f, 8.4f, 12f, 15.6f)
                line(8.4f, 12f, 15.6f, 12f)
            }
        }

        FinboyIconKind.DOWNLOADS -> {
            if (filled) {
                drawPath(FinboyGlyphCache.downloadsArrowFilled, tint, style = Fill)
                drawRoundRect(tint, Offset(3.8f, 17.5f), Size(16.4f, 3f), CornerRadius(1.5f), style = Fill)
            } else {
                line(12f, 3.5f, 12f, 14.5f)
                drawPath(FinboyGlyphCache.downloadsChevron, tint, style = stroke)
                drawPath(FinboyGlyphCache.downloadsTray, tint, style = stroke)
            }
        }

        FinboyIconKind.SEARCH -> {
            if (filled) {
                drawPath(FinboyGlyphCache.searchLensFilled, tint, style = Fill)
                line(15.6f, 15.6f, 20.4f, 20.4f, width = 2.8f)
            } else {
                drawCircle(tint, radius = 6.6f, center = Offset(10.5f, 10.5f), style = stroke)
                line(15.4f, 15.4f, 20.2f, 20.2f)
            }
        }

        FinboyIconKind.SETTINGS -> {
            if (filled) {
                drawPath(FinboyGlyphCache.settingsGearFilled, tint, style = Fill)
            } else {
                drawPath(FinboyGlyphCache.settingsGear, tint, style = stroke)
                drawCircle(tint, radius = 2.9f, center = Offset(12f, 12f), style = stroke)
            }
        }

        FinboyIconKind.OFFLINE, FinboyIconKind.CLOUD_OFF -> {
            drawPath(FinboyGlyphCache.cloudOff, tint, style = stroke)
            line(3.5f, 3.5f, 20.5f, 20.5f)
        }

        FinboyIconKind.PLAY -> {
            drawPath(FinboyGlyphCache.playFilled, tint, style = Fill)
        }

        FinboyIconKind.PAUSE -> {
            drawRoundRect(tint, Offset(6.5f, 4.5f), Size(3.8f, 15f), CornerRadius(1.4f), style = Fill)
            drawRoundRect(tint, Offset(13.7f, 4.5f), Size(3.8f, 15f), CornerRadius(1.4f), style = Fill)
        }

        FinboyIconKind.CLOSE -> {
            line(6f, 6f, 18f, 18f)
            line(18f, 6f, 6f, 18f)
        }

        FinboyIconKind.UPDATE -> {
            if (filled) {
                drawCircle(softFill, radius = 8.8f, center = Offset(12f, 12f), style = Fill)
            }
            drawCircle(tint, radius = 8.8f, center = Offset(12f, 12f), style = if (filled) boldStroke else stroke)
            line(12f, 16f, 12f, 8.2f)
            drawPath(FinboyGlyphCache.updateHead, tint, style = stroke)
        }

        FinboyIconKind.BACK -> {
            line(19f, 12f, 5.5f, 12f)
            drawPath(FinboyGlyphCache.backChevron, tint, style = stroke)
        }

        FinboyIconKind.CHEVRON_RIGHT -> {
            drawPath(FinboyGlyphCache.chevronRight, tint, style = stroke)
        }

        FinboyIconKind.CHEVRON_DOWN -> {
            drawPath(FinboyGlyphCache.chevronDown, tint, style = stroke)
        }

        FinboyIconKind.ARROW_UP_RIGHT -> {
            line(6.8f, 17.2f, 17.2f, 6.8f)
            drawPath(FinboyGlyphCache.arrowUpRightCorner, tint, style = stroke)
        }

        FinboyIconKind.PLUS -> {
            line(12f, 5f, 12f, 19f)
            line(5f, 12f, 19f, 12f)
        }

        FinboyIconKind.MINUS -> {
            line(5f, 12f, 19f, 12f)
        }

        FinboyIconKind.CHECK -> {
            drawPath(FinboyGlyphCache.check, tint, style = stroke)
        }

        FinboyIconKind.CHECK_CIRCLE -> {
            if (filled) {
                drawCircle(softFill, radius = 8.8f, center = Offset(12f, 12f), style = Fill)
            }
            drawCircle(tint, radius = 8.8f, center = Offset(12f, 12f), style = if (filled) boldStroke else stroke)
            drawPath(FinboyGlyphCache.checkCircleInner, tint, style = stroke)
        }

        FinboyIconKind.HEART -> {
            drawPath(FinboyGlyphCache.heart, tint, style = if (filled) Fill else stroke)
        }

        FinboyIconKind.DELETE -> {
            line(4.5f, 6.8f, 19.5f, 6.8f)
            drawPath(FinboyGlyphCache.deleteHandle, tint, style = stroke)
            drawPath(FinboyGlyphCache.deleteBin, tint, style = stroke)
            line(10.2f, 10.6f, 10.5f, 16.4f)
            line(13.8f, 10.6f, 13.5f, 16.4f)
        }

        FinboyIconKind.REFRESH -> {
            drawArc(
                color = tint,
                startAngle = 35f,
                sweepAngle = 290f,
                useCenter = false,
                topLeft = Offset(4.2f, 4.2f),
                size = Size(15.6f, 15.6f),
                style = stroke,
            )
            drawPath(FinboyGlyphCache.refreshHead, tint, style = stroke)
        }

        FinboyIconKind.SORT -> {
            line(4f, 6.5f, 20f, 6.5f)
            line(4f, 12f, 15.2f, 12f)
            line(4f, 17.5f, 10.4f, 17.5f)
        }

        FinboyIconKind.FILTER -> {
            if (filled) drawPath(FinboyGlyphCache.filterFunnel, softFill, style = Fill)
            drawPath(FinboyGlyphCache.filterFunnel, tint, style = stroke)
        }

        FinboyIconKind.STAR -> {
            drawPath(FinboyGlyphCache.star, tint, style = if (filled) Fill else stroke)
        }

        FinboyIconKind.MOVIE -> {
            drawRoundRect(tint, Offset(3.5f, 5.2f), Size(17f, 13.6f), CornerRadius(2.4f), style = stroke)
            line(3.5f, 9.6f, 20.5f, 9.6f)
            line(8.2f, 5.2f, 6.4f, 9.6f)
            line(13.6f, 5.2f, 11.8f, 9.6f)
            line(18.6f, 5.2f, 16.8f, 9.6f)
        }

        FinboyIconKind.TV -> {
            drawRoundRect(tint, Offset(3.2f, 6.8f), Size(17.6f, 11.2f), CornerRadius(2.4f), style = stroke)
            line(8.8f, 20.4f, 15.2f, 20.4f)
            line(8.8f, 3.8f, 12f, 6.8f)
            line(15.2f, 3.8f, 12f, 6.8f)
        }

        FinboyIconKind.MUSIC -> {
            drawCircle(tint, radius = 2.4f, center = Offset(7.2f, 17.6f), style = stroke)
            drawCircle(tint, radius = 2.4f, center = Offset(16.8f, 15.8f), style = stroke)
            drawPath(FinboyGlyphCache.musicStems, tint, style = stroke)
            line(9.6f, 9.6f, 19.2f, 7.8f)
        }

        FinboyIconKind.VIDEO -> {
            drawRoundRect(tint, Offset(3.2f, 6.2f), Size(12.2f, 11.6f), CornerRadius(2.4f), style = stroke)
            drawPath(FinboyGlyphCache.videoLens, tint, style = stroke)
        }

        FinboyIconKind.SPARKLE -> {
            if (filled) drawPath(FinboyGlyphCache.sparkleMain, softFill, style = Fill)
            drawPath(FinboyGlyphCache.sparkleMain, tint, style = stroke)
            line(18.6f, 4.2f, 18.6f, 7.2f, width = 1.5f)
            line(17.1f, 5.7f, 20.1f, 5.7f, width = 1.5f)
        }

        FinboyIconKind.INFO -> {
            drawCircle(tint, radius = 8.8f, center = Offset(12f, 12f), style = stroke)
            drawCircle(tint, radius = 1.05f, center = Offset(12f, 8.2f), style = Fill)
            line(12f, 11.4f, 12f, 16.2f)
        }

        FinboyIconKind.MORE -> {
            for (x in FinboyGlyphCache.moreDotsX) {
                drawCircle(tint, radius = 1.6f, center = Offset(x, 12f), style = Fill)
            }
        }
    }
}

/** The dedicated compact Fin silhouette. Use 24 dp alongside the wordmark. */
@Composable
fun FinboyBrandMark(
    size: Dp = 24.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(size).finMark()) {}
}
