package dev.boy.finboy.browse

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.jelly.JellyBodyStyle
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.JellyGlassTone
import dev.boy.finboy.core.ui.jelly.JellyMenu
import dev.boy.finboy.core.ui.jelly.JellyMenuItem
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.jellyBody
import dev.boy.finboy.core.ui.jelly.jellyBodyContentColor
import dev.boy.finboy.core.ui.jelly.jellyGlass
import dev.boy.finboy.core.ui.jelly.jellyMotionLevel
import dev.boy.finboy.core.ui.jelly.rememberJellyHaptics

private const val ALPHABET = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ"

private val ScrubberDroplet = GenericShape { size, direction ->
    fun x(fraction: Float) = size.width * if (direction == LayoutDirection.Ltr) fraction else 1f - fraction
    val h = size.height
    moveTo(x(1f), h * 0.5f)
    cubicTo(x(0.77f), h * 0.48f, x(0.77f), 0f, x(0.47f), 0f)
    cubicTo(x(0.17f), 0f, x(0.02f), h * 0.23f, x(0.02f), h * 0.5f)
    cubicTo(x(0.02f), h * 0.77f, x(0.17f), h, x(0.47f), h)
    cubicTo(x(0.77f), h, x(0.77f), h * 0.52f, x(1f), h * 0.5f)
    close()
}

/** One continuous 48dp-wide touch control. Accessibility activation opens full-size letter targets. */
@Composable
internal fun AlphaScrubber(onLetter: (Char) -> Unit) {
    val select by rememberUpdatedState(onLetter)
    var menu by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    Column(Modifier.fillMaxHeight().width(48.dp).padding(vertical = FinboySpacing.small)) {
        Box {
            Box(
                Modifier.size(48.dp)
                    .clickable(source, indication = null, role = Role.Button) { menu = true }
                    .semantics { contentDescription = "Choose a letter" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(36.dp)
                        .jelly(source, depth = JellyDepth.Medium, round = true)
                        .jellyBody(style = JellyBodyStyle.Tonal, glow = false)
                        .clip(FinboyShapes.pill),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "A–Z",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = with(LocalDensity.current) { 13.dp.toSp() },
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            JellyMenu(expanded = menu, onDismissRequest = { menu = false }) {
                for (letter in ALPHABET) {
                    JellyMenuItem(
                        text = { Text(letter.toString()) },
                        modifier = Modifier.semantics { contentDescription = "Jump to $letter" },
                        onClick = { menu = false; select(letter) },
                    )
                }
            }
        }
        ScrubberTrack(onLetter = onLetter, onChooseLetter = { menu = true })
    }
}

@Composable
private fun ScrubberTrack(onLetter: (Char) -> Unit, onChooseLetter: () -> Unit) {
    val select by rememberUpdatedState(onLetter)
    var active by remember { mutableStateOf<Char?>(null) }
    var finger by remember { mutableFloatStateOf(0f) }
    val haptics = rememberJellyHaptics()
    val still = jellyMotionLevel() == JellyMotionLevel.Still
    val showing = active != null
    val scale = remember { Animatable(0.72f) }
    LaunchedEffect(showing, still) {
        if (showing && !still) scale.animateTo(1f, JellyMotion.Wobble)
        else scale.snapTo(0.72f)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val railHeight = constraints.maxHeight.toFloat()
        Column(
            Modifier
                .fillMaxSize()
                .clearAndSetSemantics {
                    contentDescription = "Alphabetical index"
                    role = Role.Button
                    onClick("Choose a letter") { onChooseLetter(); true }
                }
                .pointerInput(haptics) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun pick(y: Float) {
                            finger = y
                            val i = (y / size.height.coerceAtLeast(1) * ALPHABET.length).toInt().coerceIn(ALPHABET.indices)
                            if (active != ALPHABET[i]) {
                                haptics.tick()
                                active = ALPHABET[i]
                                select(ALPHABET[i])
                            }
                        }
                        try {
                            pick(down.position.y)
                            down.consume()
                            do {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                pick(change.position.y)
                                change.consume()
                            } while (change.pressed)
                        } finally {
                            active = null
                        }
                    }
                }
                .padding(horizontal = 9.dp)
                .jellyGlass(tone = JellyGlassTone.Dense),
        ) {
            for (letter in ALPHABET) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val font = with(LocalDensity.current) { (maxHeight * 0.81f).coerceAtMost(13.dp).toSp() }
                    Text(
                        text = letter.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = font,
                        lineHeight = font,
                        maxLines = 1,
                        color = if (active == letter) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        active?.let { letter ->
            val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
            Box(
                Modifier.align(Alignment.TopCenter)
                    .requiredSize(width = 66.dp, height = 52.dp)
                    .graphicsLayer {
                        val half = size.height / 2f
                        translationX = 43.dp.toPx() * if (ltr) -1f else 1f
                        translationY = finger.coerceIn(half, (railHeight - half).coerceAtLeast(half)) - half
                        transformOrigin = TransformOrigin(if (ltr) 1f else 0f, 0.5f)
                        scaleX = if (still) 1f else scale.value
                        scaleY = scaleX
                    }
                    .jellyBody(ScrubberDroplet)
                    .padding(start = 4.dp, end = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(letter.toString(), style = MaterialTheme.typography.headlineSmall, color = jellyBodyContentColor(JellyBodyStyle.Primary))
            }
        }
    }
}
