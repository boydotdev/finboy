package dev.boy.finboy.player

import androidx.media3.common.Player
import dev.boy.finboy.core.data.AuthSession
import dev.boy.finboy.core.data.AudioNowPlaying
import dev.boy.finboy.core.data.AudioPositionRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** All engine operations execute on the controller dispatcher. Each play owns a child scope, so
 * replacing or stopping a loading title also cancels its negotiation and sleep timer. */
internal class AudioPlayback(
    private val scope: CoroutineScope, private val engineFactory: () -> PlayerEngine,
    private val wallTime: () -> Long, private val service: (Boolean) -> Unit,
    private val onError: (String) -> Unit, private val session: StateFlow<AuthSession?>? = null,
    private val positions: AudioPositionRepository? = null, private val elapsedTime: () -> Long = wallTime,
) : AudioTransport {
    private data class Published(val owner: String, val item: AudioNowPlaying)
    private val playing = MutableStateFlow<Published?>(null)
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    override val nowPlayingAudio = object : StateFlow<AudioNowPlaying?> {
        override val value get() = playing.value?.takeIf { session == null || it.owner == session.value?.accountKey }?.item
        override val replayCache get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<AudioNowPlaying?>): Nothing {
            val changes = if (session == null) playing.map { value } else combine(playing, session) { _, _ -> value }
            changes.distinctUntilChanged().collect { collector.emit(value) }
            error("Audio state flow never completes")
        }
    }
    private fun updatePlaying(change: (AudioNowPlaying) -> AudioNowPlaying) {
        playing.update { published -> published?.copy(item = change(published.item)) }
    }
    private val buffering = MutableStateFlow(false)
    override val audioBuffering = buffering.asStateFlow()
    val servicePlayer = MutableStateFlow<Player?>(null)
    var activePlan: PlaybackPlan? = null
        private set
    private var engine: PlayerEngine? = null
    private var reporter: PlaybackReporter? = null
    private var playback: Job? = null
    private var timer: Job? = null
    private var wantPlay = false
    private var previousIntent = false
    private data class Playhead(val position: Long, val duration: Long)
    private var protection: AudioPositionRepository.PlaybackProtection? = null
    private var listening: AudioPositionRepository.ListeningSession? = null
    private var initialPlayhead: Playhead? = null
    private var lastGood: Playhead? = null
    private var reachedStart: Boolean? = null
    private var activeSince: Long? = null
    private var activeElapsed = 0L
    var serviceStarted = false
        private set
    var owner: String? = null
        private set

    fun play(
        resolve: suspend () -> PlaybackPlan,
        ownerKey: String? = null,
        ownerActive: () -> Boolean = { true },
        startPositionMs: Long? = null,
        itemId: String? = null,
        report: (PlaybackPlan) -> PlaybackReporter,
    ) {
        stopAudio()
        owner = ownerKey
        if (!ownerActive()) { owner = null; return }
        if (ownerKey != null && itemId != null) protection = positions?.protectPlayback(ownerKey, itemId)
        if (!startService()) return
        wantPlay = true
        buffering.value = true
        playback = scope.launch {
            try {
                val plan = resolve()
                ensureActive()
                if (!ownerActive()) { stopAudio(); return@launch }
                val start = if (plan.isAudio && !plan.item.isFolder && plan.item.type != "MusicAlbum") {
                    positions?.begin(plan.accountKey, plan.item, startPositionMs)?.also { listening = it }?.start?.await()
                } else null
                ensureActive()
                if (!ownerActive()) { stopAudio(); return@launch }
                if (start?.resetFailed == true && startPositionMs == 0L) onError("The listening reset couldn't be saved.")
                val duration = start?.durationMs ?: plan.item.durationMs
                val fallback = resumePosition(plan.item).takeIf {
                    !AudioPositionRepository.isEligible(plan.item, duration) || AudioPositionRepository.isResumable(it, duration)
                } ?: 0L
                val position = boundedPosition(startPositionMs ?: start?.positionMs ?: fallback, duration)
                val e = engineFactory()
                engine = e
                val r = report(plan)
                reporter = r
                e.load(plan, position, wantPlay)
                val head = Playhead(position, duration)
                initialPlayhead = head
                lastGood = head
                canCapture(e)
                updateActiveTime(e.playing)
                previousIntent = wantPlay
                activePlan = plan
                playing.value = Published(plan.accountKey, AudioNowPlaying(plan.item, e.playing, position, duration,
                    plan.isOffline, plan.artworkUri))
                buffering.value = e.buffering
                r.started(position, !wantPlay)
                servicePlayer.value = e.player
                launch {
                    while (isActive) {
                        delay(1000)
                        if (e.playing) {
                            refresh()
                            checkpointIfDue()
                            r.tick(e.position, true)
                        }
                    }
                }
                e.events.collect { event ->
                    when (event) {
                        EngineEvent.Error -> { onError("This audio couldn't be played."); closeAudio(lastGoodOnly = true) }
                        EngineEvent.Ended -> { r.stopped(e.position, true); closeAudio(ended = true) }
                        EngineEvent.Idle -> closeAudio(lastGoodOnly = true)
                        EngineEvent.State -> {
                            refresh()
                            checkpointIfDue()
                            if (previousIntent != e.readyToPlay) {
                                previousIntent = e.readyToPlay
                                wantPlay = e.readyToPlay
                                if (!wantPlay) checkpoint()
                                r.progress(e.position, !wantPlay)
                            }
                        }
                        EngineEvent.Seek -> { refresh(); checkpoint(); r.progress(e.position, !e.readyToPlay) }
                        EngineEvent.Tracks -> { e.selectAudio(plan.selectedAudioIndex?.toString()) }
                        is EngineEvent.Size -> Unit
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                onError((e as? PlaybackUnavailableException)?.userMessage ?: "This audio couldn't be played.")
                closeAudio(lastGoodOnly = true)
            }
        }
    }

    fun keepPlaying(ownerKey: String, itemId: String): Boolean {
        val e = engine ?: return false
        val plan = activePlan ?: return false
        if (!plan.isAudio || plan.accountKey != ownerKey || plan.item.id != itemId) return false
        if (!e.readyToPlay) toggleAudioPlayPause()
        return true
    }
    private fun startService(): Boolean = try {
        service(true)
        serviceStarted = true
        true
    } catch (_: IllegalStateException) {
        onError("Audio playback couldn't start in the background.")
        stopAudio()
        false
    }
    private fun refresh() {
        val e = engine ?: return
        buffering.value = e.buffering
        updateActiveTime(e.playing)
        canCapture(e)
        val playhead = readPlayhead() ?: return
        if (e.playing) lastGood = playhead
        updatePlaying { it.copy(isPlaying = e.playing, positionMs = playhead.position, durationMs = playhead.duration) }
    }

    private fun readPlayhead(): Playhead? {
        val e = engine ?: return null
        val previous = lastGood ?: return null
        if (e.player?.playerError != null) return previous
        val duration = e.duration.takeIf { it > 0 } ?: previous.duration
        return Playhead(boundedPosition(e.position, duration), duration)
    }

    private fun updateActiveTime(isPlaying: Boolean) {
        val now = elapsedTime()
        activeSince?.let { activeElapsed += (now - it).coerceAtLeast(0) }
        activeSince = now.takeIf { isPlaying }
    }

    fun checkpoint() = capture()

    private fun checkpointIfDue() {
        if (activeElapsed >= CHECKPOINT_INTERVAL_MS && readPlayhead() != initialPlayhead) checkpoint()
    }

    private fun canCapture(e: PlayerEngine): Boolean {
        if (reachedStart == null && e.prepared) {
            val requested = initialPlayhead?.position ?: return false
            val actual = e.position
            reachedStart = e.seekable && (requested == 0L ||
                actual > 0L && kotlin.math.abs(actual - requested) <= START_TOLERANCE_MS)
        }
        return reachedStart == true && e.seekable
    }

    private fun capture(ended: Boolean = false, closing: Boolean = false, lastGoodOnly: Boolean = false) {
        val handle = listening ?: return
        val head = if (lastGoodOnly) lastGood else readPlayhead()
        val e = engine
        if (head == null || e == null || !canCapture(e) || !AudioPositionRepository.isEligible(handle.item, head.duration)) {
            if (closing) handle.close()
            return
        }
        val finished = ended || e.player?.playbackState == Player.STATE_ENDED
        handle.capture(head.position, head.duration, finished, closing)
        lastGood = head
        updateActiveTime(e.playing)
        activeElapsed = 0
    }

    fun pause() { wantPlay = false; engine?.pause(); refresh(); checkpoint() }
    override fun toggleAudioPlayPause() {
        val e = engine ?: return
        if (e.readyToPlay) pause() else if (startService()) { wantPlay = true; e.play(); refresh() }
    }
    override fun seekAudioBy(deltaMs: Long) {
        val e = engine ?: return
        seekAudioTo(if (deltaMs > Long.MAX_VALUE - e.position) Long.MAX_VALUE else e.position + deltaMs)
    }
    override fun seekAudioTo(positionMs: Long) {
        val e = engine ?: return
        canCapture(e)
        e.seekTo(boundedPosition(positionMs, playing.value?.item?.durationMs ?: 0))
        refresh()
        checkpoint()
    }
    override fun setSleepTimer(minutes: Int?) {
        timer?.cancel()
        val duration = minutes?.takeIf { it > 0 }?.times(60_000L)
        if (playing.value == null) return
        updatePlaying { it.copy(sleepTimerEndsAtMillis = duration?.plus(wallTime())) }
        if (duration != null) timer = scope.launch {
            delay(duration)
            pause()
            previousIntent = false
            engine?.let { reporter?.progress(it.position, true) }
            updatePlaying { it.copy(sleepTimerEndsAtMillis = null) }
        }
    }
    override fun stopAudio() = closeAudio()

    private fun closeAudio(ended: Boolean = false, lastGoodOnly: Boolean = false) {
        capture(ended, closing = true, lastGoodOnly = lastGoodOnly)
        val waitForCapture = listening != null
        listening = null
        initialPlayhead = null
        lastGood = null
        reachedStart = null
        activeSince = null
        activeElapsed = 0
        playback?.cancel(); playback = null
        timer?.cancel(); timer = null
        engine?.let { reporter?.stopped(it.position, false, playing.value?.item?.durationMs ?: it.duration) }
        reporter = null
        activePlan = null
        servicePlayer.value = null
        if (serviceStarted) { serviceStarted = false; service(false) }
        engine?.release(); engine = null
        protection?.release(afterCapture = waitForCapture)
        protection = null
        playing.value = null
        owner = null
        buffering.value = false
        wantPlay = false
    }

    private companion object {
        const val CHECKPOINT_INTERVAL_MS = 10_000L
        // The extractor may round the initial seek to a nearby frame.
        const val START_TOLERANCE_MS = 1_000L
    }
}
