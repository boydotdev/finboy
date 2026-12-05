package dev.boy.finboy.player

import dev.boy.finboy.core.api.PlaybackReport
import dev.boy.finboy.core.data.PlaybackProgressRecorder
import dev.boy.finboy.core.data.PlaybackReportContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** One FIFO for the controller lifetime. Closing/replacing an Activity cannot cancel its final write,
 * and the next playback sees any pending events left by its predecessor. */
internal class ReportQueue(scope: CoroutineScope, dispatcher: CoroutineDispatcher, onFailure: () -> Unit) {
    private val work = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    init {
        scope.launch(dispatcher) {
            for (event in work) {
                try { withContext(NonCancellable) { event() } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { onFailure() }
            }
        }
    }
    fun submit(event: suspend () -> Unit) { work.trySend(event).getOrThrow() }
}

internal class PlaybackReporter(
    var plan: PlaybackPlan, private val repository: PlayerRepository,
    private val recorder: PlaybackProgressRecorder, private val queue: ReportQueue,
    private val hasPending: () -> Boolean, private val flush: suspend () -> Unit,
    private val mirror: suspend (String, Long, Boolean, String) -> Unit,
    private val now: () -> Long,
) {
    private enum class Event { START, PROGRESS, STOP }
    private var queued = false // accessed only by the queue consumer
    var hasStarted = false
        private set
    private var stopped = false
    private var lastEvent = 0L
    fun started(positionMs: Long, paused: Boolean) {
        if (hasStarted || stopped) return
        hasStarted = true
        submit(Event.START, positionMs, paused, false)
    }
    fun tick(positionMs: Long, playing: Boolean) {
        if (playing && now() - lastEvent >= 10_000) progress(positionMs, false)
    }
    fun progress(positionMs: Long, isPaused: Boolean) {
        if (hasStarted && !stopped) submit(Event.PROGRESS, positionMs, isPaused, false)
    }
    fun stopped(positionMs: Long, ended: Boolean, durationMs: Long = plan.item.durationMs) {
        if (stopped) return
        stopped = true
        if (!hasStarted) {
            val sessionId = plan.playSessionId
            if (plan.playMethod == "Transcode" && sessionId != null) queue.submit { withTimeoutOrNull(8_000L) { repository.stopEncoding(sessionId) } }
            return
        }
        submit(Event.STOP, positionMs, true, ended || durationMs > 0 && positionMs >= durationMs * 0.9)
    }
    fun replace(next: PlaybackPlan) {
        val old = plan
        if (old.playMethod == "Transcode" && old.playSessionId != null &&
            (next.playMethod != "Transcode" || old.playSessionId != next.playSessionId)) {
            queue.submit { withTimeoutOrNull(8_000L) { repository.stopEncoding(old.playSessionId) } }
        }
        plan = next
    }

    private fun submit(event: Event, ms: Long, paused: Boolean, completed: Boolean) {
        val p = plan
        val ticks = ms.coerceIn(0L, Long.MAX_VALUE / 10_000) * 10_000
        val report = PlaybackReport(p.item.id, ticks, paused, p.playSessionId, p.mediaSourceId, p.playMethod,
            audioStreamIndex = p.selectedAudioIndex, subtitleStreamIndex = p.selectedSubtitleIndex)
        val outboxAtEvent = !repository.isOnline() || hasPending()
        lastEvent = now()
        queue.submit {
            if (completed || outboxAtEvent || !repository.isOnline() || hasPending()) queued = true
            if (!queued) queued = withTimeoutOrNull(8_000L) { when (event) {
                Event.START -> repository.reportStart(report)
                Event.PROGRESS -> repository.reportProgress(report)
                Event.STOP -> repository.reportStopped(report)
            } } != true
            try {
                try {
                    if (queued) {
                        val context = PlaybackReportContext(report.playSessionId, report.mediaSourceId, report.playMethod,
                            report.audioStreamIndex, report.subtitleStreamIndex)
                        if (event == Event.STOP) recorder.recordStopped(p.item.id, ticks, completed, context)
                        else recorder.recordProgress(p.item.id, ticks, paused, context)
                    }
                } finally {
                    mirror(p.item.id, ticks, completed, recorder.accountKey)
                }
                if (queued && repository.isOnline()) withTimeoutOrNull(10_000L) { bestEffort(Unit) { flush() } }
            } finally {
                if (event == Event.STOP && p.playMethod == "Transcode") p.playSessionId?.let { withTimeoutOrNull(8_000L) { repository.stopEncoding(it) } }
            }
        }
    }
}
