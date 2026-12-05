package dev.boy.finboy.core.ui.jelly

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyExtendedColors
import dev.boy.finboy.core.ui.FinboyTheme
import kotlin.math.sin

/** The tank behind the app. [ambient] lets a preview stop its drift when outside the viewport. */
@Composable
fun JellyBackdrop(
    modifier: Modifier = Modifier,
    ambient: Boolean = true,
    accentTint: Color? = null,
) {
    val colors = FinboyTheme.colors
    val level = jellyMotionLevel()
    val tier = LocalJellyPerformanceTier.current
    val sloshEnabled = level == JellyMotionLevel.Lively
    val drift = ambient && sloshEnabled && tier == JellyPerformanceTier.Full
    val clock = rememberJellyClock(drift, resetWhenInactive = false, updatesPerSecond = 30)
    val tiltEnabled = LocalJellyTiltEnabled.current && level != JellyMotionLevel.Still
    val field = LocalJellyField.current
    val canShader = tier != JellyPerformanceTier.Minimal && Build.VERSION.SDK_INT >= 33 && !isRobolectric && LocalView.current.isHardwareAccelerated
    Box(
        modifier.graphicsLayer().drawWithCache {
            val tank = Brush.verticalGradient(0f to colors.tankTop, 0.55f to colors.tankMid, 1f to colors.tankBottom)
            val bulbs = backdropBlobs(colors, accentTint)
            val radiusScale = 320.dp.toPx()
            val x = FloatArray(bulbs.size)
            val y = FloatArray(bulbs.size)
            val radii = FloatArray(bulbs.size) { bulbs[it].radius * radiusScale }
            val gradients = bulbs.mapIndexed { index, bulb ->
                Brush.radialGradient(
                    0f to bulb.color.copy(alpha = bulb.alpha),
                    0.34f to bulb.color.copy(alpha = bulb.alpha * 0.77f),
                    0.70f to bulb.color.copy(alpha = bulb.alpha * 0.28f),
                    1f to bulb.color.copy(alpha = 0f),
                    center = Offset.Zero,
                    radius = radii[index].coerceAtLeast(1f),
                )
            }
            val shader = if (canShader && Build.VERSION.SDK_INT >= 33 && size.minDimension > 0f) {
                runCatching { LavaLamp(size.width, size.height, colors, bulbs, radii) }.getOrNull()
            } else null
            val parallax = 6.dp.toPx()
            val lag = 8.dp.toPx()
            onDrawBehind {
                val time = if (sloshEnabled) clock.floatValue else 0f
                val tilt = if (tiltEnabled) field.tilt else Offset.Zero
                val slosh = if (sloshEnabled) field.slosh else Offset.Zero
                for (i in bulbs.indices) {
                    val bulb = bulbs[i]
                    val phase = time * bulb.frequency
                    x[i] = (bulb.x + sin(phase) * 0.025f) * size.width +
                        (tilt.x * parallax + slosh.x * lag) * bulb.depth
                    y[i] = (bulb.y + sin(phase * 0.71f) * 0.014f) * size.height +
                        (tilt.y * parallax + slosh.y * lag) * bulb.depth
                }

                val canvas = drawContext.canvas.nativeCanvas
                if (shader != null && Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated) {
                    shader.draw(canvas, x, y)
                } else {
                    drawRect(tank)
                    for (i in bulbs.indices) {
                        if (bulbs[i].alpha == 0f) continue
                        // Stretch the radial field vertically; retain the same normalized shape in AGSL.
                        val token = canvas.save()
                        canvas.translate(x[i], y[i])
                        scale(1f, BlobHeightScale, pivot = Offset.Zero) {
                            drawCircle(gradients[i], radii[i], Offset.Zero)
                        }
                        canvas.restoreToCount(token)
                    }
                }
            }
        },
    )
}

private const val BlobHeightScale = 1.24f

internal data class TankBlob(
    val color: Color,
    val x: Float,
    val y: Float,
    val radius: Float,
    val alpha: Float,
    val frequency: Float,
    val depth: Float,
)

internal fun backdropBlobs(colors: FinboyExtendedColors, accentTint: Color? = null): List<TankBlob> {
    val violet = colors.blobViolet
    val pool = if (accentTint != null && accentTint != Color.Unspecified && accentTint.alpha > 0f) {
        val base = violet.convert(ColorSpaces.Oklab)
        val art = accentTint.convert(ColorSpaces.Oklab)
        // Borrow hue from the art while holding the water at the same lightness.
        val hue = Color(base.red, art.green, art.blue, colorSpace = ColorSpaces.Oklab)
        lerp(base, hue, 0.20f * accentTint.alpha).convert(ColorSpaces.Srgb)
    } else violet
    return listOf(
        TankBlob(pool, 0.94f, 0.16f, 1f, 0.40f, 0.105f, 0.75f),
        TankBlob(colors.blobOrchid, 0f, 0f, 1f, 0f, 0f, 0f),
        TankBlob(colors.blobIndigo, 0f, 0f, 1f, 0f, 0f, 0f),
        TankBlob(colors.blobAqua, 0f, 0f, 1f, 0f, 0f, 0f),
    )
}

@RequiresApi(33)
private class LavaLamp(
    private val width: Float,
    private val height: Float,
    colors: FinboyExtendedColors,
    blobs: List<TankBlob>,
    private val radii: FloatArray,
) {
    private val shader = RuntimeShader(LavaLampAgsl)
    private val paint = Paint().apply { shader = this@LavaLamp.shader }

    init {
        shader.setFloatUniform("resolution", width, height)
        shader.setFloatUniform("verticalScale", BlobHeightScale)
        shader.setTint("top", colors.tankTop)
        shader.setTint("middle", colors.tankMid)
        shader.setTint("bottom", colors.tankBottom)
        for (i in blobs.indices) shader.setTint(Tints[i], blobs[i].color, blobs[i].alpha)
    }

    fun draw(canvas: android.graphics.Canvas, x: FloatArray, y: FloatArray) {
        for (i in radii.indices) shader.setFloatUniform(Centers[i], x[i], y[i], radii[i])
        canvas.drawRect(0f, 0f, width, height, paint)
    }

    private fun RuntimeShader.setTint(name: String, color: Color, alpha: Float = 1f) {
        setFloatUniform(name, color.red, color.green, color.blue, alpha)
    }

    private companion object {
        val Centers = arrayOf("bulb0", "bulb1", "bulb2", "bulb3")
        val Tints = arrayOf("tint0", "tint1", "tint2", "tint3")
    }
}

internal const val LavaLampAgsl = """
    uniform float2 resolution;
    uniform float verticalScale;
    uniform float4 top, middle, bottom;
    uniform float3 bulb0, bulb1, bulb2, bulb3;
    uniform float4 tint0, tint1, tint2, tint3;

    float field(float2 p, float3 bulb) {
        float2 d = (p - bulb.xy) / bulb.z;
        d.y /= verticalScale;
        return 1.0 - smoothstep(0.0, 1.0, length(d));
    }

    half4 main(float2 p) {
        float y = p.y / resolution.y;
        float3 water = y < 0.55 ? mix(top.rgb, middle.rgb, y / 0.55)
                               : mix(middle.rgb, bottom.rgb, (y - 0.55) / 0.45);
        float4 density = float4(field(p, bulb0), field(p, bulb1), field(p, bulb2), field(p, bulb3));
        float4 weights = density * float4(tint0.a, tint1.a, tint2.a, tint3.a);
        float mass = dot(weights, float4(1.0));
        float3 glow = (tint0.rgb * weights.x + tint1.rgb * weights.y +
                       tint2.rgb * weights.z + tint3.rgb * weights.w) / max(mass, 0.001);
        float grain = fract(52.9829189 * fract(dot(floor(p), float2(0.06711056, 0.00583715)))) - 0.5;
        return half4(clamp(mix(water, glow, mass) + grain / 220.0, 0.0, 1.0), 1.0);
    }
"""
