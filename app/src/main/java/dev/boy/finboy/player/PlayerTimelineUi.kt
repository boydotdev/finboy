package dev.boy.finboy.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.jellyMotionLevel
import dev.boy.finboy.core.ui.jelly.rememberJellyHaptics
import dev.boy.finboy.core.ui.tabular
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val LiquidStart = Color(0xFF964EF9).convert(ColorSpaces.Oklab)
private val LiquidMiddle = Color(0xFFC96FFB).convert(ColorSpaces.Oklab)
private val LiquidEnd = Color(0xFFFF93E1).convert(ColorSpaces.Oklab)
private val LensPink = Color(0xFFFF93E1)
private val LiquidStops = List(17) { index ->
    (if (index <= 8) lerp(LiquidStart, LiquidMiddle, index / 8f)
        else lerp(LiquidMiddle, LiquidEnd, (index - 8) / 8f)).convert(ColorSpaces.Srgb)
}

internal fun playbackTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    return if (seconds >= 3_600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
    } else {
        String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
    }
}

internal fun playbackFraction(positionMs: Long, durationMs: Long): Float =
    if (durationMs > 0) (positionMs.toDouble() / durationMs).toFloat().coerceIn(0f, 1f) else 0f

internal fun multiplier(value: Float): String = "${value.toString().removeSuffix(".0")}×"

@Composable
internal fun PlayerTimeText(text: String, color: Color, style: TextStyle = MaterialTheme.typography.labelMedium) {
    Text(text, color = color, style = style.tabular(), maxLines = 1, softWrap = false)
}

private fun crossedSegmentBoundary(
    previousMs: Long,
    currentMs: Long,
    durationMs: Long,
    segments: List<SegmentMarker>,
): Boolean {
    val previous = playbackFraction(previousMs, durationMs)
    val current = playbackFraction(currentMs, durationMs)
    fun crossed(edge: Float) = (previous < edge && current >= edge) || (previous > edge && current <= edge)
    return segments.any { crossed(it.startFraction) || crossed(it.endFraction) }
}

@Composable
internal fun PlayerTimeline(
    positionMs: Long,
    durationMs: Long,
    modifier: Modifier = Modifier,
    bufferedMs: Long = 0L,
    segments: List<SegmentMarker> = emptyList(),
    chapters: List<ChapterMarker> = emptyList(),
    showScrubTime: Boolean = false,
    onStart: (Long) -> Unit = {},
    onMove: (Long) -> Unit = {},
    onCancel: () -> Unit = {},
    onFinish: (Long) -> Unit,
) {
    val currentStart by rememberUpdatedState(onStart)
    val currentMove by rememberUpdatedState(onMove)
    val currentFinish by rememberUpdatedState(onFinish)
    val currentCancel by rememberUpdatedState(onCancel)
    val currentSegments by rememberUpdatedState(segments)
    val currentChapters by rememberUpdatedState(chapters)
    val haptics by rememberUpdatedState(rememberJellyHaptics())
    val still = jellyMotionLevel() == JellyMotionLevel.Still
    var dragPosition by remember(durationMs) { mutableStateOf<Long?>(null) }
    var pulseChapter by remember(durationMs) { mutableStateOf<ChapterMarker?>(null) }
    var pulseCount by remember(durationMs) { mutableStateOf(0) }
    val pulse = remember(durationMs) { Animatable(1f) }
    LaunchedEffect(pulseCount, still) {
        if (pulseChapter != null && !still) {
            pulse.snapTo(0f)
            pulse.animateTo(1f, tween(270))
        } else {
            pulse.snapTo(1f)
        }
    }
    val swell = animateFloatAsState(
        if (dragPosition != null) 1f else 0f,
        spring(dampingRatio = 0.62f, stiffness = 520f),
        label = "Scrub lens",
    )
    val fraction = playbackFraction(positionMs, durationMs)
    val drawnFraction = rememberUpdatedState(fraction)
    val drawnBuffered = rememberUpdatedState(playbackFraction(bufferedMs, durationMs))
    val gesturable = if (durationMs > 0) {
        Modifier.progressSemantics(fraction).semantics {
            contentDescription = "Playback position"
            stateDescription = playbackTime(positionMs)
            setProgress { value ->
                val target = (value.coerceIn(0f, 1f).toDouble() * durationMs).roundToLong()
                currentStart(target)
                currentMove(target)
                currentFinish(target)
                true
            }
        }.pointerInput(durationMs) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val inset = FinboySpacing.small.toPx()
                val railWidth = (size.width - inset * 2).coerceAtLeast(1f)
                val captureRadius = 6.dp.toPx()
                val releaseRadius = 10.dp.toPx()
                val captureSpeed = 160.dp.toPx()
                fun positionAt(x: Float): Long {
                    val progress = ((x - inset) / railWidth).coerceIn(0f, 1f)
                    return (progress.toDouble() * durationMs).roundToLong()
                }
                fun distanceTo(chapter: ChapterMarker, x: Float) =
                    abs(inset + playbackFraction(chapter.positionMs, durationMs) * railWidth - x)

                var target = positionAt(down.position.x)
                var lastX = down.position.x
                var lastTime = down.uptimeMillis
                var detent: ChapterMarker? = null
                var passedChapter: ChapterMarker? = null
                var started = false
                var committed = false
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                        val direction = playerDragDirection(change.position - down.position, viewConfiguration.touchSlop)
                        if (!started && direction == PlayerDragDirection.VERTICAL) break
                        val x = change.position.x
                        if (!change.pressed) {
                            if (!started) {
                                if (direction != PlayerDragDirection.UNDECIDED ||
                                    x !in 0f..size.width.toFloat() ||
                                    change.position.y !in 0f..size.height.toFloat()
                                ) break
                                target = positionAt(x)
                                haptics.tick()
                                currentStart(target)
                                started = true
                            }
                            change.consume()
                            committed = true
                            currentFinish(target)
                            break
                        }
                        if (started || direction == PlayerDragDirection.HORIZONTAL) {
                            if (!started) {
                                haptics.tick()
                                currentStart(target)
                                started = true
                            }
                            val speed = abs(x - lastX) * 1000f / (change.uptimeMillis - lastTime).coerceAtLeast(1L)
                            lastX = x
                            lastTime = change.uptimeMillis
                            if (passedChapter?.let { distanceTo(it, x) > releaseRadius } == true) passedChapter = null
                            val held = detent
                            if (held != null && (distanceTo(held, x) > releaseRadius || speed > captureSpeed * 2)) {
                                passedChapter = held
                                detent = null
                            }
                            var captured = false
                            if (detent == null && speed <= captureSpeed) {
                                detent = currentChapters.asSequence()
                                    .filter { it != passedChapter && distanceTo(it, x) <= captureRadius }
                                    .minByOrNull { distanceTo(it, x) }
                                if (detent != null) {
                                    captured = true
                                    pulseChapter = detent
                                    pulseCount++
                                    haptics.chapterDetent()
                                }
                            }
                            val next = detent?.positionMs ?: positionAt(x)
                            dragPosition = next
                            if (next != target) {
                                if (!captured && crossedSegmentBoundary(target, next, durationMs, currentSegments)) haptics.tick()
                                target = next
                                currentMove(next)
                            }
                            change.consume()
                        } else {
                            val final = awaitPointerEvent(PointerEventPass.Final)
                            if (final.changes.any { it.isConsumed }) break
                        }
                    }
                } finally {
                    dragPosition = null
                    pulseChapter = null
                    if (started && !committed) currentCancel()
                }
            }
        }
    } else Modifier

    Box(
        modifier.fillMaxWidth().height(48.dp).then(gesturable)
            .padding(horizontal = FinboySpacing.small)
            .drawWithCache {
                val track = Color.White.copy(alpha = 0.22f)
                // Layering this over the 22% rail gives a combined opacity of 32%.
                val buffered = Color.White.copy(alpha = (0.32f - 0.22f) / (1f - 0.22f))
                val tick = Color(0xFF08050D).copy(alpha = 0.76f)
                val shoulders = Path()
                val glow = Brush.radialGradient(listOf(LensPink.copy(alpha = 0.46f), Color.Transparent), center = Offset.Zero, radius = 1f)
                val lens = Brush.radialGradient(listOf(Color.White, Color(0xFFFFE1F7), LensPink), center = Offset(-0.26f, -0.33f), radius = 1.48f)
                val markers = chapters.map { playbackFraction(it.positionMs, durationMs) * size.width }
                onDrawBehind {
                    val drag = dragPosition
                    val expansion = if (still) (if (drag != null) 1f else 0f) else swell.value.coerceIn(0f, 1.13f)
                    val thickness = (3.5f + 2.5f * expansion).dp.toPx()
                    val half = thickness / 2f
                    val y = center.y
                    val top = Offset(0f, y - half)
                    val corner = CornerRadius(half)
                    val played = (drag?.let { playbackFraction(it, durationMs) } ?: drawnFraction.value) * size.width
                    val bufferEnd = drawnBuffered.value * size.width
                    segments.forEach { segment ->
                        val start = segment.startFraction.coerceIn(0f, 1f) * size.width
                        val end = segment.endFraction.coerceIn(0f, 1f) * size.width
                        if (end > start) drawLine(
                            color = if (segment.kind == SkipKind.CREDITS) Color(0xFFD4B8FF) else Color(0xFFA9DAD7),
                            start = Offset(start, y + half + 2.dp.toPx()),
                            end = Offset(end, y + half + 2.dp.toPx()),
                            strokeWidth = 1.dp.toPx(), alpha = 0.65f,
                        )
                    }
                    drawRoundRect(track, top, Size(size.width, thickness), corner)
                    if (bufferEnd > played) {
                        drawRoundRect(buffered, top, Size(bufferEnd, thickness), corner)
                    }
                    if (played > 0f) {
                        val gradient = Brush.horizontalGradient(LiquidStops, endX = played)
                        drawRoundRect(gradient, top, Size(played, thickness), corner)
                    }
                    markers.forEach { x ->
                        drawLine(tick, Offset(x, y - half), Offset(x, y + half), 1.5.dp.toPx(), StrokeCap.Butt)
                    }
                    if (durationMs > 0) {
                        val radius = (4.5f + 4.5f * expansion).dp.toPx()
                        val leading = Offset(played, y)
                        if (expansion > 0f) {
                            val left = played - radius * 2.7f
                            val right = played + radius * 1.65f
                            val crest = (radius * 0.84f - half) * expansion
                            shoulders.rewind()
                            shoulders.moveTo(left, y - half)
                            shoulders.cubicTo(played - radius, y - half, played - radius, y - half - crest, played, y - half - crest)
                            shoulders.cubicTo(played + radius, y - half - crest, played + radius, y - half, right, y)
                            shoulders.cubicTo(played + radius, y + half, played + radius, y + half + crest, played, y + half + crest)
                            shoulders.cubicTo(played - radius, y + half + crest, played - radius, y + half, left, y + half)
                            shoulders.close()
                            drawPath(shoulders, LensPink)
                        }
                        withTransform({
                            translate(leading.x, leading.y)
                            scale(radius, radius, Offset.Zero)
                        }) {
                            withTransform({ scale(2f, 2f, Offset.Zero) }) {
                                drawCircle(glow, radius = 1f, center = Offset.Zero)
                            }
                            drawCircle(lens, radius = 1f, center = Offset.Zero)
                        }
                        val pulsing = pulseChapter
                        val phase = pulse.value
                        if (pulsing != null && phase < 1f) {
                            drawCircle(
                                LensPink.copy(alpha = 0.66f * (1f - phase)),
                                radius = (10f + 8f * phase).dp.toPx(),
                                center = Offset(playbackFraction(pulsing.positionMs, durationMs) * size.width, y),
                                style = Stroke(1.dp.toPx()),
                            )
                        }
                    }
                }
            },
    ) {
        val drag = dragPosition
        if (showScrubTime && drag != null) {
            ScrubTimePill(
                playbackTime(drag), playbackFraction(drag, durationMs),
                chapters.lastOrNull { it.positionMs <= drag }?.name,
            )
        }
    }
}

@Composable
private fun ScrubTimePill(time: String, fraction: Float, chapter: String?) {
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            Column(
                Modifier.background(Color(0xF0211829), FinboyShapes.card).padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PlayerTimeText(time, HudInk)
                if (!chapter.isNullOrBlank()) {
                    Text(chapter, color = HudMuted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val pill = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Int.MAX_VALUE))
        layout(width, constraints.maxHeight) {
            val x = (width * fraction - pill.width / 2f).roundToInt().coerceIn(0, width - pill.width)
            pill.place(x, constraints.maxHeight / 2 - 17.dp.roundToPx() - pill.height)
        }
    }
}
