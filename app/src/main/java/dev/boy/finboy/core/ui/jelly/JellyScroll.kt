package dev.boy.finboy.core.ui.jelly

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs

/** One velocity field per scrolling shelf. Attach [connection] to the parent with nestedScroll. */
@Stable
class JellyScrollState internal constructor() {
    var velocity by mutableStateOf(Offset.Zero)
        private set

    private var pending = Offset.Zero
    private var active = false
    private val updates = Channel<Unit>(Channel.CONFLATED)

    /** Observes consumed deltas and leaves all scroll and overscroll behavior to the child. */
    val connection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (active && consumed != Offset.Zero) {
                pending += consumed
                updates.trySend(Unit)
            }
            return Offset.Zero
        }
    }

    internal suspend fun run(pixelsPerSecond: Float) {
        val x = AxisSpring()
        val y = AxisSpring()
        active = true
        try {
            while (true) {
                updates.receive()
                var previous = withFrameNanos { it } - 16_666_667L
                do {
                    val now = withFrameNanos { it }
                    val dt = ((now - previous) / 1_000_000_000f).coerceIn(1f / 240f, 0.034f)
                    val divisor = pixelsPerSecond * dt
                    x.advance((pending.x / divisor).coerceIn(-1f, 1f), dt)
                    y.advance((pending.y / divisor).coerceIn(-1f, 1f), dt)
                    pending = Offset.Zero
                    previous = now
                    velocity = if (x.moving || y.moving) Offset(x.value, y.value) else Offset.Zero
                } while (velocity != Offset.Zero || pending != Offset.Zero)
            }
        } finally {
            pending = Offset.Zero
            velocity = Offset.Zero
            active = false
        }
    }

    private class AxisSpring {
        var value = 0f
            private set
        private var speed = 0f
        val moving: Boolean get() = abs(value) > 0.001f || abs(speed) > 0.006f

        fun advance(target: Float, dt: Float) {
            // Two substeps bound the integration step when a frame is late.
            val step = dt / 2f
            repeat(2) {
                speed += (260f * (target - value) - 11.61f * speed) * step
                value += speed * step
            }
            if (!moving && target == 0f) {
                value = 0f
                speed = 0f
            }
        }
    }
}

/** Remembers a scroll velocity field. The integrator sleeps between gestures and when paused. */
@Composable
fun rememberJellyScrollState(): JellyScrollState {
    val level = jellyMotionLevel()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val pixelsPerSecond = 1600f * LocalDensity.current.density
    val state = remember { JellyScrollState() }
    LaunchedEffect(level, lifecycle, pixelsPerSecond) {
        if (level != JellyMotionLevel.Still) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { state.run(pixelsPerSecond) }
        }
    }
    return state
}

/** Put this on each shelf item to squash along its scroll axis and bulge across it. */
fun Modifier.jellyScroll(state: JellyScrollState, orientation: Orientation, strength: Float = 1f): Modifier = composed {
    if (jellyMotionLevel() == JellyMotionLevel.Still) return@composed Modifier
    Modifier.graphicsLayer {
        val horizontal = orientation == Orientation.Horizontal
        val speed = (if (horizontal) state.velocity.x else state.velocity.y).coerceIn(-1f, 1f)
        val compression = abs(speed) * strength.coerceIn(0f, 1f)
        val along = 1f - 0.05f * compression
        val across = 1f + 0.025f * compression
        scaleX = if (horizontal) along else across
        scaleY = if (horizontal) across else along
    }
}
