package dev.boy.finboy.core.ui.jelly

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A restrained halo shared by focused inputs and selected rows. */
internal fun Modifier.jellyGlowRing(
    shape: Shape,
    color: Color,
    fraction: () -> Float,
    drawRim: Boolean = true,
    topInset: Dp = 0.dp,
    bottomInset: Density.() -> Float = { 0f },
): Modifier = drawWithCache {
    val top = topInset.toPx()
    val outlineSize = Size(size.width, (size.height - top - bottomInset()).coerceAtLeast(0f))
    val path = Path().apply { addOutline(shape.createOutline(outlineSize, layoutDirection, this@drawWithCache)) }
    val outer = Stroke(10.dp.toPx())
    val middle = Stroke(6.dp.toPx())
    val inner = Stroke(3.dp.toPx())
    val rim = Stroke(1.5.dp.toPx())
    onDrawWithContent {
        if (drawRim) drawContent()
        val strength = fraction().coerceIn(0f, 1f)
        if (strength > 0f) {
            translate(top = top) {
                drawPath(path, color.copy(alpha = strength * 0.035f), style = outer)
                drawPath(path, color.copy(alpha = strength * 0.06f), style = middle)
                drawPath(path, color.copy(alpha = strength * 0.12f), style = inner)
                if (drawRim) drawPath(path, color.copy(alpha = strength), style = rim)
            }
        }
        if (!drawRim) drawContent()
    }
}
