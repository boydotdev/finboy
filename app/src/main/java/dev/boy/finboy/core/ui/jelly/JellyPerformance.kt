package dev.boy.finboy.core.ui.jelly

import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation

val LocalJellyPerformanceTier = compositionLocalOf { JellyPerformanceTier.Full }

private object ProcessJellyPerformance {
    val governor = JellyPerformanceGovernor()
    var tier by mutableStateOf(JellyPerformanceTier.Full)
}

/** Only the main shell samples frames. Other activities consume its process tier. */
@Composable
internal fun ProvideJellyPerformance(monitor: Boolean, content: @Composable () -> Unit) {
    val window = LocalActivity.current?.window
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val performance = ProcessJellyPerformance
    if (monitor && window != null && !isRobolectric && performance.tier != JellyPerformanceTier.Minimal) {
        LaunchedEffect(lifecycle, view, window) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val governor = performance.governor
                governor.resume()
                var listening = true
                val listener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
                    if (listening) {
                        // Dropped reports mean the observer was busy. They say nothing about the renderer.
                        if (dropped > 0) governor.resetHistory()
                        governor.recordFrame(
                            frameNanos = metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP),
                            renderNanos = metrics.getMetric(FrameMetrics.TOTAL_DURATION),
                            deadlineNanos = metrics.getMetric(FrameMetrics.DEADLINE),
                            refreshRateHz = view.display?.refreshRate ?: 60f,
                        )
                        if (performance.tier != governor.tier) performance.tier = governor.tier
                    }
                }
                window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
                try {
                    awaitCancellation()
                } finally {
                    listening = false
                    window.removeOnFrameMetricsAvailableListener(listener)
                }
            }
        }
    }
    CompositionLocalProvider(LocalJellyPerformanceTier provides performance.tier, content = content)
}
