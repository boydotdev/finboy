package dev.boy.finboy.core.ui.jelly

import android.view.View
import android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import java.util.function.Consumer

/** Lets the compositor blur the screen behind a native modal window. */
@Composable
internal fun JellyWindowBackdrop(onBlurAvailable: (Boolean) -> Unit) {
    val view = LocalView.current
    val tier = LocalJellyPerformanceTier.current
    val onAvailability by rememberUpdatedState(onBlurAvailable)
    val window = generateSequence<View>(view) { it.parent as? View }
        .filterIsInstance<DialogWindowProvider>().firstOrNull()?.window
    val radius = with(LocalDensity.current) {
        (if (tier == JellyPerformanceTier.Full) 24.dp else 16.dp).roundToPx()
    }
    if (window != null && tier != JellyPerformanceTier.Minimal && !isRobolectric) {
        DisposableEffect(window, radius) {
            val manager = window.windowManager
            val listener = Consumer<Boolean> { available ->
                if (available) {
                    window.attributes = window.attributes.apply { setBlurBehindRadius(radius) }
                    window.addFlags(FLAG_BLUR_BEHIND)
                } else {
                    window.clearFlags(FLAG_BLUR_BEHIND)
                }
                onAvailability(available)
            }
            manager.addCrossWindowBlurEnabledListener(listener)
            onDispose {
                manager.removeCrossWindowBlurEnabledListener(listener)
                window.clearFlags(FLAG_BLUR_BEHIND)
                onAvailability(false)
            }
        }
    }
}
