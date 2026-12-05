package dev.boy.finboy.core.ui.jelly

enum class JellyPerformanceTier { Full, Reduced, Minimal }

/** Process-scoped downgrade policy. Frame times and the display's refresh rate come from the host. */
class JellyPerformanceGovernor {
    var tier: JellyPerformanceTier = JellyPerformanceTier.Full
        private set

    private val samples = LongArray(90)
    private var count = 0
    private var slowWindows = 0
    private var firstFrame = -1L
    private var previousFrame = -1L
    private var refreshInterval = 0.0

    /** Discard pause gaps and partial windows while retaining the process tier. */
    fun resume() {
        firstFrame = -1L
        previousFrame = -1L
        resetHistory()
    }

    internal fun resetHistory() {
        count = 0
        slowWindows = 0
    }

    /** Evaluates batches of rendered frames and discards history across idle or refresh-mode changes. */
    fun recordFrame(frameNanos: Long, renderNanos: Long, deadlineNanos: Long, refreshRateHz: Float): Boolean {
        if (tier == JellyPerformanceTier.Minimal || !refreshRateHz.isFinite() || refreshRateHz <= 0f ||
            frameNanos <= previousFrame || renderNanos <= 0
        ) return false
        if (firstFrame < 0) firstFrame = frameNanos
        val from = previousFrame
        previousFrame = frameNanos
        if (frameNanos - firstFrame < 2_000_000_000L) return false

        val expected = 1_000_000_000.0 / refreshRateHz
        if (frameNanos - from > 100_000_000L || expected != refreshInterval) {
            resetHistory()
            refreshInterval = expected
        }
        // The tank intentionally draws at 30 fps. Count render cost, even when actual vsyncs
        // are farther apart, and honor the compositor's budget for pipelined frames.
        samples[count++] = if (deadlineNanos > renderNanos) 0L else renderNanos
        if (count < samples.size) return false

        samples.sort()
        val middle = samples.size / 2
        val median = (samples[middle - 1].toDouble() + samples[middle]) * 0.5
        val missed = samples.count { it > expected * 2.0 }
        val slow = median > expected * 1.6 || missed * 4 > samples.size
        slowWindows = if (slow) slowWindows + 1 else 0
        if (slowWindows == 2) {
            tier = when (tier) {
                JellyPerformanceTier.Full -> JellyPerformanceTier.Reduced
                JellyPerformanceTier.Reduced, JellyPerformanceTier.Minimal -> JellyPerformanceTier.Minimal
            }
            slowWindows = 0
        }
        count = 0
        return true
    }
}
