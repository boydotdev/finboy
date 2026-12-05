package dev.boy.finboy.core.ui.jelly

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

/**
 * Clock values belong to the draw phase. A paused host freezes at its last phase.
 * Set [resetWhenInactive] to false for a visual that resumes from its previous phase.
 * [updatesPerSecond] limits draw invalidation on slowly moving surfaces.
 */
@Composable
internal fun rememberJellyClock(
    active: Boolean,
    resetWhenInactive: Boolean = true,
    updatesPerSecond: Int? = null,
): FloatState {
    val clock = remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(active, lifecycle, resetWhenInactive, updatesPerSecond) {
        if (!active) {
            if (resetWhenInactive) clock.floatValue = 0f
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = withInfiniteAnimationFrameNanos { it }
            // A small tolerance absorbs vsync rounding at multiples of the target cadence.
            val step = updatesPerSecond?.let { 1_000_000_000L / it - 1_000_000L } ?: 0L
            while (true) {
                val now = withInfiniteAnimationFrameNanos { it }
                if (now - last >= step) {
                    clock.floatValue += (now - last).coerceAtMost(100_000_000L) / 1_000_000_000f
                    last = now
                }
            }
        }
    }
    return clock
}
