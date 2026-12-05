package dev.boy.finboy.core.ui.jelly

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntSize
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.VisualEffect
import dev.chrisbanes.haze.VisualEffectContext
import dev.chrisbanes.haze.blur.BlurVisualEffect

/** Refract only Haze's captured background, leaving foreground ink crisp. */
@RequiresApi(33)
@OptIn(ExperimentalHazeApi::class)
internal class JellyGlassRefraction(
    private val blur: BlurVisualEffect,
    private val shape: RoundedCornerShape,
) : VisualEffect by blur {
    private val shader = runCatching { RuntimeShader(GlassRimAgsl) }.getOrNull()
    private var layer: GraphicsLayer? = null
    private var lastSize = IntSize.Zero
    private var lastRadius = -1f
    private var lastEdge = -1f

    override fun DrawScope.draw(context: VisualEffectContext) {
        val runtime = shader
        val outline = shape.createOutline(size, layoutDirection, this) as? Outline.Rounded
        if (runtime == null || outline == null || !drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
            with(blur) { draw(context) }
            return
        }

        val pixels = size.roundToIntSize()
        if (pixels.width <= 0 || pixels.height <= 0) return
        val radius = outline.roundRect.topLeftCornerRadius.x.coerceAtMost(size.minDimension / 2f)
        val edge = 5.dp.toPx()
        val refracted = layer ?: context.requireGraphicsContext().createGraphicsLayer().also { layer = it }
        if (pixels != lastSize || radius != lastRadius || edge != lastEdge) {
            runtime.setFloatUniform("resolution", size.width, size.height)
            runtime.setFloatUniform("cornerRadius", radius)
            runtime.setFloatUniform("edgeWidth", edge)
            refracted.renderEffect = RenderEffect.createRuntimeShaderEffect(runtime, "backdrop").asComposeRenderEffect()
            lastSize = pixels
            lastRadius = radius
            lastEdge = edge
        }
        refracted.record(this, layoutDirection, pixels) { with(blur) { draw(context) } }
        drawLayer(refracted)
    }

    override fun detach(context: VisualEffectContext) {
        layer?.let { context.requireGraphicsContext().releaseGraphicsLayer(it) }
        layer = null
        lastSize = IntSize.Zero
        blur.detach(context)
    }
}

internal const val GlassRimAgsl = """
    uniform shader backdrop;
    uniform float2 resolution;
    uniform float cornerRadius;
    uniform float edgeWidth;

    half4 main(float2 p) {
        float2 centered = p - resolution * 0.5;
        float2 q = abs(centered) - (resolution * 0.5 - cornerRadius);
        float2 outer = max(q, 0.0);
        float lengthOuter = length(outer);
        float distanceToEdge = cornerRadius - lengthOuter - min(max(q.x, q.y), 0.0);
        float2 normal = lengthOuter > 0.001
            ? outer / lengthOuter
            : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
        float rim = 1.0 - smoothstep(0.0, edgeWidth, distanceToEdge);
        float2 displaced = p - sign(centered) * normal * rim * rim * edgeWidth * 0.53;
        return backdrop.eval(clamp(displaced, float2(0.5), resolution - 0.5));
    }
"""
