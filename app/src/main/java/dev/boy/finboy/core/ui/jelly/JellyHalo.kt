package dev.boy.finboy.core.ui.jelly

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate

/** An elliptical falloff drawn with a cached shader at any size, including while stretching. */
internal class JellyHalo(color: Color, opacity: Float) {
    private val brush = Brush.radialGradient(
        0f to color.copy(alpha = opacity),
        0.44f to color.copy(alpha = opacity * 0.77f),
        0.72f to color.copy(alpha = opacity * 0.30f),
        1f to color.copy(alpha = 0f),
        center = Offset.Zero,
        radius = 1f,
    )

    fun draw(scope: DrawScope, origin: Offset, radiusX: Float, radiusY: Float) {
        with(scope) {
            translate(origin.x, origin.y) {
                scale(radiusX, radiusY, pivot = Offset.Zero) {
                    drawCircle(brush, radius = 1f, center = Offset.Zero)
                }
            }
        }
    }
}
