package dev.boy.finboy.core.ui.jelly

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyExtendedColors
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.JellyMaterialPalette
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.BlurVisualEffect
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource

/** Provide one state around both the shell's captured content and the glass above it. */
val LocalJellyHaze = compositionLocalOf<HazeState?> { null }

/** Marks a layer beneath floating glass. Install this on content that excludes the glass itself. */
fun Modifier.jellyHazeSource(zIndex: Float = 0f): Modifier = composed {
    val state = LocalJellyHaze.current
    if (state != null && supportsHaze()) Modifier.hazeSource(state, zIndex = zIndex) else Modifier
}

@Composable
private fun supportsHaze(): Boolean =
    LocalJellyPerformanceTier.current != JellyPerformanceTier.Minimal &&
        Build.VERSION.SDK_INT >= 31 && !isRobolectric && LocalView.current.isHardwareAccelerated

/** Floating glass for compact chrome and Dense blur for text-heavy surfaces. */
enum class JellyGlassTone(internal val tintAlpha: Float) { Floating(0.85f), Dense(0.87f) }

internal const val GlassFallbackAlpha = 0.92f
private val OrchidExit = Color(0xFFF482D6)
private val ClearGelFloor = Color(0xEB1B1727)
private val ClearGelInk = Color(0xFFF5F2FA)
private val UpperRim = Color(0x57EEE1FF)
private val LowerRim = Color(0xA6070510)

/** Floating rim-lit glass. Samples [jellyHazeSource] layers when one is available. */
fun Modifier.jellyGlass(
    shape: Shape = FinboyShapes.pill,
    tone: JellyGlassTone = JellyGlassTone.Floating,
): Modifier = jellyGlass(shape, tone, tint = Color.Unspecified)

/** A tinted variant for semantic chrome and overlays on artwork. */
@OptIn(ExperimentalHazeApi::class)
internal fun Modifier.jellyGlass(
    shape: Shape,
    tone: JellyGlassTone = JellyGlassTone.Floating,
    tint: Color,
    shadow: Boolean = true,
    blurBehind: Boolean = true,
    nativeBackdrop: Boolean = false,
): Modifier = composed {
    val colors = FinboyTheme.colors
    val dark = colors.tankMid.luminance() < 0.5f
    val state = LocalJellyHaze.current
    val tier = LocalJellyPerformanceTier.current
    val glassColor = if (tint == Color.Unspecified) colors.glassFill else tint
    val fallback = glassColor.copy(alpha = GlassFallbackAlpha)
    val pigment = glassColor.copy(alpha = tone.tintAlpha)
    val fill = if (blurBehind && state != null && supportsHaze()) {
        val refract = tone == JellyGlassTone.Floating && tier == JellyPerformanceTier.Full
        val effect = remember(tone, shape, glassColor, pigment, fallback, refract) {
            val blur = BlurVisualEffect().apply {
                style = HazeBlurStyle(
                    backgroundColor = glassColor,
                    colorEffect = HazeColorEffect.tint(pigment),
                    blurRadius = if (tone == JellyGlassTone.Dense) 22.dp else 8.dp,
                    noiseFactor = if (tone == JellyGlassTone.Dense) 0.02f else 0f,
                    fallbackColorEffect = HazeColorEffect.tint(fallback),
                )
            }
            if (refract && shape is RoundedCornerShape && Build.VERSION.SDK_INT >= 33) {
                JellyGlassRefraction(blur, shape)
            } else blur
        }
        Modifier.hazeEffect(state) {
            visualEffect = effect
            inputScale = if (tier == JellyPerformanceTier.Reduced) HazeInputScale.Auto else HazeInputScale.None
        }
    } else {
        Modifier.background(if (nativeBackdrop) pigment else fallback)
    }
    val contact = if (shadow) {
        Modifier.jellyShadow(JellyMaterialPalette.shadow, 10.dp, 4.dp, if (dark) 0.38f else 0.16f)
    } else Modifier
    contact.clip(shape).then(fill)
        .glassRim(shape, colors.glassBorderTop, colors.glassBorderBottom, tiltLight = true)
}

/** The rim on a native modal's top edge. */
internal fun Modifier.jellySheetRim(shape: Shape): Modifier = composed {
    val colors = FinboyTheme.colors
    Modifier.glassRim(shape, colors.glassBorderTop, colors.glassBorderBottom, openBottom = true)
}

private fun Modifier.glassRim(
    shape: Shape,
    upper: Color,
    lower: Color,
    openBottom: Boolean = false,
    tiltLight: Boolean = false,
): Modifier = composed {
    val field = LocalJellyField.current
    val tilt = tiltLight && jellyMotionLevel() != JellyMotionLevel.Still && LocalJellyTiltEnabled.current
    Modifier.drawWithCache {
        val bounds = if (openBottom) Size(size.width, size.height + 12.dp.toPx()) else size
        val outline = Path().apply { addOutline(shape.createOutline(bounds, layoutDirection, this@drawWithCache)) }
        val rim = Brush.verticalGradient(0f to upper, 0.58f to upper.copy(alpha = upper.alpha * 0.20f), 1f to lower)
        val drift = 2.dp.toPx()
        val stroke = Stroke(2.dp.toPx())
        val glint = if (tilt) Brush.radialGradient(
            listOf(upper.copy(alpha = upper.alpha * 0.26f), Color.Transparent),
            center = Offset(size.width * 0.22f, 0f), radius = (size.width * 0.23f).coerceAtLeast(1f),
        ) else null
        onDrawBehind {
            clipRect {
                clipPath(outline) {
                    drawPath(outline, rim, style = stroke)
                    if (glint != null) {
                        translate(field.tilt.x * drift, 0f) {
                            drawPath(outline, glint, style = Stroke(stroke.width * 0.7f))
                        }
                    }
                }
            }
        }
    }
}

/** Primary and semantic gels, clear media controls, and quiet matte controls. */
enum class JellyBodyStyle { Primary, Tonal, Transfer, Danger, Success, Clear, Surface }

@Composable
@ReadOnlyComposable
fun jellyBodyContentColor(style: JellyBodyStyle): Color = when (style) {
    JellyBodyStyle.Primary -> FinboyTheme.colors.onJelly
    JellyBodyStyle.Tonal, JellyBodyStyle.Surface -> MaterialTheme.colorScheme.onSurface
    JellyBodyStyle.Clear -> ClearGelInk
    JellyBodyStyle.Transfer -> JellyMaterialPalette.transferInk
    JellyBodyStyle.Danger -> JellyMaterialPalette.dangerInk
    JellyBodyStyle.Success -> JellyMaterialPalette.successInk
}

internal data class GelColors(val top: Color, val mid: Color, val bottom: Color, val glow: Color)

internal fun jellyBodyColors(
    style: JellyBodyStyle,
    colors: FinboyExtendedColors,
    scheme: ColorScheme,
): GelColors = when (style) {
    JellyBodyStyle.Primary -> GelColors(colors.jellyTop, colors.jellyMid, colors.jellyBottom, colors.jellyGlow)
    JellyBodyStyle.Tonal -> scheme.surfaceContainerHigh.let { GelColors(it, it, it, Color.Transparent) }
    JellyBodyStyle.Surface -> scheme.surfaceContainer.let { GelColors(it, it, it, Color.Transparent) }
    JellyBodyStyle.Clear -> GelColors(ClearGelFloor, ClearGelFloor, ClearGelFloor, Color.Transparent)
    JellyBodyStyle.Transfer -> JellyMaterialPalette.transferGel
    JellyBodyStyle.Danger -> JellyMaterialPalette.dangerGel
    JellyBodyStyle.Success -> JellyMaterialPalette.successGel
}

/** The three content materials share a silhouette, with lighting specific to their roles. */
fun Modifier.jellyBody(
    shape: Shape = FinboyShapes.pill,
    style: JellyBodyStyle = JellyBodyStyle.Primary,
    glow: Boolean = true,
): Modifier = composed {
    val scheme = MaterialTheme.colorScheme
    val colors = FinboyTheme.colors
    val palette = jellyBodyColors(style, colors, scheme)
    when (style) {
        JellyBodyStyle.Tonal, JellyBodyStyle.Surface ->
            Modifier.jellySurfaceCard(shape, palette.mid, scheme.outlineVariant)
        JellyBodyStyle.Clear ->
            Modifier.background(ClearGelFloor, shape).glassRim(shape, UpperRim, OrchidExit.copy(alpha = 0.24f))
        else -> Modifier.luminousGel(shape, palette, glow, primary = style == JellyBodyStyle.Primary)
    }
}

private fun Modifier.luminousGel(shape: Shape, palette: GelColors, glow: Boolean, primary: Boolean): Modifier = composed {
    val field = LocalJellyField.current
    val tilt = primary && jellyMotionLevel() != JellyMotionLevel.Still && LocalJellyTiltEnabled.current
    val shadow = if (glow && primary) {
        Modifier.jellyShadow(palette.glow, 10.dp, 4.dp, 0.29f)
            .jellyShadow(JellyMaterialPalette.shadow, 3.dp, 3.dp, 0.49f)
    } else Modifier
    shadow.drawWithCache {
        val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
        val body = Brush.verticalGradient(0f to palette.top, 0.48f to palette.mid, 1f to palette.bottom)
        val glint = Offset(size.width * 0.27f, size.height * 0.107f)
        val glintRadius = (size.width * 0.135f).coerceAtLeast(1f)
        val glintHeight = (size.height * 0.047f / glintRadius).coerceAtLeast(0.001f)
        val reflection = Brush.radialGradient(
            0f to Color.White.copy(alpha = 0.63f),
            0.46f to Color.White.copy(alpha = 0.36f),
            1f to Color.Transparent,
            center = glint, radius = glintRadius,
        )
        val exit = Offset(size.width * 0.79f, size.height * 1.04f)
        val exitRadius = (size.minDimension * 0.23f).coerceAtLeast(1f)
        val exitLight = Brush.radialGradient(
            listOf(OrchidExit.copy(alpha = 0.72f), Color.Transparent), center = exit, radius = exitRadius,
        )
        val drift = 2.5.dp.toPx()
        onDrawBehind {
            drawPath(outline, body)
            if (primary) clipPath(outline) {
                drawCircle(exitLight, exitRadius, exit)
                val vector = if (tilt) field.tilt else Offset.Zero
                translate(vector.x * drift, vector.y * drift * 0.25f) {
                    scale(1f, glintHeight, pivot = glint) { drawCircle(reflection, glintRadius, glint) }
                }
            }
        }
    }
}

/** Soft colored lighting under a surface. Its cached gradient follows layer transforms. */
internal fun Modifier.jellyShadow(color: Color, spread: Dp, drop: Dp, opacity: Float): Modifier = drawWithCache {
    val halo = JellyHalo(color, opacity)
    val spreadPx = spread.toPx()
    val origin = Offset(size.width / 2f, size.height * 0.66f + drop.toPx())
    val radiusX = size.width * 0.52f + spreadPx
    val radiusY = size.height * 0.36f + spreadPx
    onDrawBehind { halo.draw(this, origin, radiusX, radiusY) }
}

/** Quiet content surface with a matte fill and hairline. */
fun Modifier.jellySurfaceCard(shape: Shape = FinboyShapes.card): Modifier = composed {
    val scheme = MaterialTheme.colorScheme
    Modifier.jellySurfaceCard(shape, scheme.surfaceContainer, scheme.outlineVariant)
}

internal fun Modifier.jellySurfaceCard(shape: Shape, fill: Color, border: Color): Modifier =
    background(fill, shape).border(1.dp, border, shape)

/** An inner edge and a small contact shadow leave the artwork itself untinted. */
fun Modifier.posterEdgeHairline(shape: Shape): Modifier =
    jellyShadow(Color(0xFF130A20), 5.dp, 3.dp, 0.29f).border(1.dp, Color(0x1ACDB8FF), shape)

/** Kept for existing artwork callers. Lighting belongs to luminous gels and glass rims. */
@Suppress("UNUSED_PARAMETER")
fun Modifier.tiltSheen(shape: Shape, strength: Float = 1f): Modifier = this
