package dev.boy.finboy.core.ui.jelly

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyColors
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.R
import kotlin.math.PI
import kotlin.math.pow
import kotlin.random.Random
import kotlin.math.sin

/** Float for a resting Fin, Swim for loading, Droop for a setback and Happy for success. */
enum class FinMood { Float, Swim, Droop, Happy }

/**
 * Fin is decorative by default. Interactive Fin has a 48 dp target even at inline sizes.
 * Set [ambient] to false for a preview whose mascot is outside the viewport.
 */
@Composable
fun Fin(
    mood: FinMood = FinMood.Float,
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
    interactive: Boolean = false,
    ambient: Boolean = true,
) {
    val level = jellyMotionLevel()
    val compact = size < 36.dp
    val lively = level == JellyMotionLevel.Lively && !compact
    val clock = rememberJellyClock(lively && ambient)
    val tilt = LocalJellyTiltEnabled.current && level != JellyMotionLevel.Still && !compact
    val field = LocalJellyField.current
    val dark = FinboyTheme.colors.tankMid.red < 0.5f
    val pop = rememberBubblePop()
    val haptics = rememberJellyHaptics()
    val source = remember { MutableInteractionSource() }
    val action = if (interactive) {
        val description = stringResource(R.string.jelly_fin_play)
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = description }
            .clickable(source, indication = null, role = Role.Button) {
                haptics.tick()
                pop.fire()
                if (lively) field.kick(Offset(0.19f, -0.42f))
            }
    } else Modifier

    Box(modifier.then(action), contentAlignment = Alignment.Center) {
        val squeeze = if (interactive) {
            Modifier
                .bubblePop(pop, scaleContent = false)
                .jellyPress(source, true, JellyDepth.Deep, false, hapticOnRelease = false, spring = JellyMotion.Wobble)
        } else Modifier
        Box(
            Modifier
                .size(size)
                .then(squeeze)
                .jellySlosh(if (compact) 0.dp else 12.dp)
                .graphicsLayer {
                    val vector = if (tilt) field.tilt else Offset.Zero
                    rotationZ = vector.x * 7f
                }
                .then(if (compact) Modifier.finMark() else Modifier.drawWithCache {
                    val fin = FinDrawing(mood, dark)
                    val factor = this.size.minDimension / 280f
                    onDrawBehind {
                        if (factor > 0f) {
                            val time = if (lively) clock.floatValue else 0f
                            translate(center.x - 130f * factor, center.y - 160f * factor) {
                                scale(factor, factor, Offset.Zero) { fin.draw(this, time) }
                            }
                        }
                    }
                }),
        )
    }
}

/** A dedicated small silhouette shared by inline Fin and the wordmark. */
internal fun Modifier.finMark(): Modifier = drawWithCache {
    val factor = size.minDimension / 42f
    onDrawBehind {
        translate(center.x - 24f * factor, center.y - 25f * factor) {
            scale(factor, factor, Offset.Zero) {
                Mark.trails.forEach { drawPath(it, Mark.trail) }
                drawPath(Mark.bell, Mark.body)
                drawPath(Mark.crown, Color(0xCEFFF3FF), style = Stroke(1.6f, cap = StrokeCap.Round))
                drawCircle(FinboyColors.Cyan, 2.18f, Offset(19.1f, 20.6f))
                drawCircle(FinboyColors.Cyan, 2.18f, Offset(28.7f, 20.3f))
            }
        }
    }
}

private object Mark {
    val bell = finPath(
        "M6 25.5C6 15 13.8 8.5 24 8.5s18 6.3 18 16c0 1.8-1.3 2.7-2.9 2.3" +
            "-1.7-.4-2.6-1.5-4.5-1.3-2.1.2-2.7 1.9-5.1 1.9s-3.3-1.6-5.5-1.6" +
            "-3.2 1.7-5.5 1.7c-2.3 0-2.9-1.6-5-1.5-2 .1-2.8 1.2-4.6 1.5C7.3 27.8 6 27.1 6 25.5Z",
    )
    val crown = finPath("M11.2 18.9c1.5-4.2 5.4-7.3 10.6-7.5")
    val body = Brush.linearGradient(
        0f to Color(0xFFF0DAFF), 0.40f to Color(0xFF9965C8), 1f to Color(0xFF502288),
        start = Offset(8f, 5f), end = Offset(30f, 27f),
    )
    val trail = Brush.verticalGradient(
        listOf(Color(0xFFBE8FF5), Color(0x608A45DA)), startY = 26f, endY = 44f,
    )
    val trails = listOf(
        strand(14.6f, 26.5f, 10.5f, 2.6f, 0.2f, 3.2f, 1.1f),
        strand(23.6f, 27f, 15.5f, 3.2f, 0.5f, 3.6f, 1.1f),
        strand(32.4f, 26.5f, 11.5f, 2.8f, 0.9f, 3.2f, 1.1f),
    )
}

private class FinDrawing(private val mood: FinMood, dark: Boolean) {
    private val droop = mood == FinMood.Droop
    private val happy = mood == FinMood.Happy
    private val drift = if (droop) 2.6f else 1f
    private val aqua = FinboyColors.Cyan
    private val orchid = Color(0xFFF482D6)
    private val pale = Color(0xFFF1DAFF)
    private val bell = finPath(
        "M34 148C34 92 77 52 132 52c54 0 96 38 96 90 0 9-8 13-16 10" +
            "-8-3-13-7-22-5-10 2-13 11-25 11-11 0-15-8-26-8s-15 9-27 9" +
            "c-11 0-15-8-25-8-9 0-12 6-21 8-13 3-32-1-32-11Z",
    )
    private val crown = finPath("M34 148C34 92 77 52 132 52c54 0 96 38 96 90")
    private val reflection = finPath("M62 100c9-19 25-32 44-36")
    private val body = Brush.radialGradient(
        0f to pigment(0xFF211135, 0.38f),
        0.46f to pigment(0xFF361860, 0.44f),
        0.73f to pigment(0xFF6735A9, 0.60f),
        0.90f to pigment(0xFFAE79E9, 0.84f),
        1f to pigment(0xFFF1DAFF, 0.95f),
        center = Offset(130f, 174f), radius = 134f,
    )
    private val lobe = Brush.radialGradient(
        listOf(pigment(0xFFF092D3, 0.56f), orchid.copy(alpha = 0f)), center = Offset(178f, 163f), radius = 75f,
    )
    private val haloCenter = Offset(132f, 121f)
    private val halo = Brush.radialGradient(
        0f to pigment(0xFF984CF1, if (dark) 0.33f else 0.16f),
        0.46f to pigment(0xFF702CBA, if (dark) 0.17f else 0.06f),
        1f to Color.Transparent,
        center = haloCenter, radius = 142f,
    )
    private val aquaHalo = Brush.radialGradient(
        listOf(aqua.copy(alpha = if (dark && !droop) 0.16f else 0f), Color.Transparent),
        center = Offset(131f, 137f), radius = 79f,
    )
    private val crownLight = Brush.horizontalGradient(
        0f to pale.copy(alpha = 0f), 0.20f to Color.White.copy(alpha = if (droop) 0.62f else 0.97f),
        0.60f to pale.copy(alpha = if (droop) 0.34f else 0.80f), 1f to pale.copy(alpha = 0f),
        startX = 34f, endX = 228f,
    )
    private val lip = Brush.horizontalGradient(
        listOf(pigment(0xFFE4C3FF, 0.27f), pigment(0xFFF097CE, 0.72f)), startX = 34f, endX = 228f,
    )
    private val interiorGlint = Brush.radialGradient(
        listOf(Color.White.copy(alpha = if (droop) 0.09f else 0.21f), Color.Transparent),
        center = Offset(94f, 83f), radius = 45f,
    )
    private val fringe = makeFringe()
    private val fringeLight = Brush.verticalGradient(
        listOf(pigment(0xFFDFC3FF, 0.55f), Color.Transparent), startY = 147f, endY = 197f,
    )
    private val trails = listOf(
        strand(70f, 150f, if (droop) 61f else 70f, 9f * drift, 0.2f, 2.8f, 0.5f),
        strand(127f, 156f, if (droop) 106f else 138f, 12f * drift, 0.7f, 3f, 0.5f),
        strand(189f, 148f, if (droop) 76f else 100f, 10f * drift, 1.3f, 2.8f, 0.5f),
    )
    private val trailLight = Brush.verticalGradient(
        0f to pigment(0xFFDFC3FF, 0.76f), 0.67f to pigment(0xFFAD76EF, 0.29f),
        1f to Color.Transparent, startY = 150f, endY = if (droop) 262f else 296f,
    )
    private val arms = listOf(arm(104f, 78f, 1f, 7.5f), arm(131f, 104f, 1.15f, 8f), arm(157f, 86f, 0.8f, 7f))
    private val armLight = Brush.verticalGradient(
        0f to pigment(0xFFE4A4E7, 0.67f), 0.60f to pigment(0xFFBA6DF3, 0.32f),
        1f to Color.Transparent, startY = 150f, endY = 258f,
    )
    private val organs = listOf(
        shoe(131f, 85f, 12.5f, 5.5f, 90f, 40f, 0.41f),
        shoe(108f, 99f, 10.5f, 9.5f, 0f, 42f, 0.59f),
        shoe(154f, 97f, 10.5f, 9.5f, 180f, 42f, 0.59f),
        shoe(131f, 112f, 15.5f, 7.5f, -90f, 40f, 0.64f),
    )
    private val eyes = listOf(Offset(110f, 131f), Offset(152f, 129f))
    private val eyesGlow = eyes.map { center ->
        Brush.radialGradient(listOf(aqua.copy(alpha = 0.67f), Color.Transparent), center = center, radius = 14f)
    }
    private val expressions = eyes.mapIndexed { index, eye ->
        val slope = if (index == 0) 2.2f else -2.2f
        Path().apply {
            if (droop) {
                moveTo(eye.x - 5.5f, eye.y + slope)
                lineTo(eye.x + 5.5f, eye.y - slope)
            } else {
                moveTo(eye.x - 6.5f, eye.y + 2.5f)
                quadraticTo(eye.x, eye.y - 7f, eye.x + 6.5f, eye.y + 2.5f)
            }
        }
    }
    private val mouth = when {
        happy -> finPath("M122 139.5q9 8.5 18 0")
        droop -> finPath("M125.5 145q5.5-3.5 11 0")
        else -> finPath("M125 141.5q6 4.2 12 0")
    }
    private val dots = List(9) { i ->
        val t = (i + 0.5f) / 9f
        Offset(40f + t * 182f, 155f + sin(t * PI * 4.5).toFloat() * 3.5f - t * 6f)
    }
    private val bubbles = listOf(
        Offset(28f, 94f) to 4.5f, Offset(240f, 58f) to 3f,
        Offset(246f, 116f) to 5.5f, Offset(16f, 60f) to 2.2f,
    )
    private val pivot = Offset(130f, 150f)
    private val organGlowStroke = roundStroke(7f)
    private val organStroke = roundStroke(2.9f)
    private val fringeStroke = roundStroke(1.03f)
    private val lipStroke = Stroke(1.3f)
    private val crownStroke = roundStroke(2.2f)
    private val reflectionStroke = roundStroke(3.2f)
    private val expressionStroke = roundStroke(3.6f)
    private val smileStroke = roundStroke(2.5f)
    private val bubbleStroke = Stroke(1.6f)

    fun draw(scope: DrawScope, time: Float) = with(scope) {
        val stroke = if (mood == FinMood.Swim && time > 0f) (sin(time * 5.4f) + 1f) * 0.5f else 0f
        val float = sin(time * 2.1f) * if (droop) 1.4f else 4f
        val angle = when (mood) {
            FinMood.Droop -> 10f
            FinMood.Happy -> -9f
            FinMood.Swim -> -12f
            FinMood.Float -> -6f
        }
        val width = (if (droop) 0.90f else if (happy) 1.035f else 1f) - stroke * 0.045f
        val height = (if (droop) 1.07f else if (happy) 0.965f else 1f) + stroke * 0.055f
        translate(0f, float + if (droop) 12f else -stroke * 14f) {
            drawCircle(halo, 142f, haloCenter)
            drawCircle(aquaHalo, 79f, Offset(131f, 137f))
            rotate(angle + sin(time * 1.9f) * 2f, pivot) {
                scale(width, height, pivot) {
                    drawPath(fringe, fringeLight, style = fringeStroke)
                    trails.forEach { drawPath(it, trailLight) }
                    arms.forEach { drawPath(it, armLight) }
                    drawPath(bell, body)
                    clipPath(bell) {
                        organs.forEach { (path, opacity) ->
                            drawPath(path, pigment(0xFFF48DDB, opacity * 0.28f), style = organGlowStroke)
                            drawPath(path, pigment(0xFFF6A7E2, opacity), style = organStroke)
                        }
                        drawRect(lobe, Offset(34f, 52f), Size(194f, 108f))
                        rotate(-26f, Offset(94f, 83f)) {
                            scale(1f, 0.43f, Offset(94f, 83f)) {
                                drawCircle(interiorGlint, 45f, Offset(94f, 83f))
                            }
                        }
                    }
                    drawPath(bell, lip, style = lipStroke)
                    drawPath(crown, crownLight, style = crownStroke)
                    drawPath(reflection, Color.White.copy(alpha = if (droop) 0.40f else 0.89f), style = reflectionStroke)
                    dots.forEachIndexed { i, center ->
                        drawCircle(aqua, if (i % 2 == 0) 1.6f else 1.1f, center, alpha = if (droop) 0.28f else 0.84f)
                    }
                    drawFace()
                }
            }
        }
        if (happy) bubbles.forEach { (point, radius) ->
            drawCircle(pale.copy(alpha = 0.73f), radius, point.copy(y = point.y - sin(time * 2f) * 4f), style = bubbleStroke)
        }
    }

    private fun DrawScope.drawFace() {
        eyes.forEachIndexed { index, eye ->
            if (!droop) drawCircle(eyesGlow[index], 14f, eye)
            if (happy || droop) {
                drawPath(expressions[index], aqua.copy(alpha = if (droop) 0.48f else 1f), style = expressionStroke)
            } else {
                drawOval(aqua, eye - Offset(5.9f, 7f), Size(11.8f, 14f))
                drawCircle(Color.White, 1.65f, eye - Offset(1.7f, 2.4f))
            }
        }
        drawPath(mouth, aqua.copy(alpha = if (droop) 0.40f else 0.85f), style = smileStroke)
    }

    private fun pigment(argb: Long, alpha: Float): Color {
        val color = Color(argb)
        if (!droop) return color.copy(alpha = alpha)
        val gray = color.red * 0.22f + color.green * 0.53f + color.blue * 0.25f
        return Color(
            red = (gray + (color.red - gray) * 0.42f) * 0.88f,
            green = (gray + (color.green - gray) * 0.42f) * 0.88f,
            blue = (gray + (color.blue - gray) * 0.42f) * 0.88f,
            alpha = alpha * 0.77f,
        )
    }

    private fun makeFringe(): Path {
        val random = Random(23)
        return Path().apply {
            repeat(26) { i ->
                val t = (i + 0.5f) / 26f
                val x = 42f + t * 180f + (random.nextFloat() - 0.5f) * 3f
                val y = 152f - t * 5f + (sin(t * PI * 4.5) * 3f).toFloat()
                val length = (if (droop) 10f else 13f) + random.nextFloat() * if (droop) 14f else 24f
                val bend = (3f + random.nextFloat() * 5f) * drift
                moveTo(x, y)
                quadraticTo(x + bend * 0.2f, y + length * 0.5f, x + bend, y + length)
            }
        }
    }

    private fun arm(x: Float, length: Float, phase: Float, width: Float) = taperedPath(16) { fraction ->
        val bend = 12f * drift * if (phase > 1.05f) 1.1f else 0.9f
        val cx = x + bend * (1.5f * fraction + 0.5f * sin(fraction * PI * 1.7).toFloat())
        val half = width * (1f - fraction).pow(0.75f) *
            (0.70f + 0.44f * sin(fraction * PI * 3.3 + phase * 2).toFloat())
        val y = 150f + length * fraction
        Offset(cx - half, y) to Offset(cx + half * 0.88f, y)
    }
}

private fun finPath(data: String): Path = PathParser().parsePathString(data).toPath()

private fun roundStroke(width: Float) = Stroke(width, cap = StrokeCap.Round)

private fun shoe(x: Float, y: Float, rx: Float, ry: Float, open: Float, gap: Float, opacity: Float) =
    Path().apply {
        arcTo(Rect(x - rx, y - ry, x + rx, y + ry), open + gap, 360f - 2f * gap, true)
    } to opacity

private fun strand(x: Float, y: Float, length: Float, bend: Float, phase: Float, root: Float, tip: Float) =
    taperedPath(18) { fraction ->
        val cx = x + bend * (1.1f * fraction + 0.55f * (sin(fraction * PI * 1.6 + phase).toFloat() - sin(phase)))
        val half = (root + (tip - root) * fraction.pow(0.8f)) / 2f
        val cy = y + length * fraction
        Offset(cx - half, cy) to Offset(cx + half, cy)
    }

private fun taperedPath(steps: Int, edges: (Float) -> Pair<Offset, Offset>): Path {
    val samples = List(steps + 1) { edges(it.toFloat() / steps) }
    return Path().apply {
        val start = samples.first().first
        moveTo(start.x, start.y)
        samples.drop(1).forEach { (left, _) -> lineTo(left.x, left.y) }
        samples.asReversed().forEach { (_, right) -> lineTo(right.x, right.y) }
        close()
    }
}
