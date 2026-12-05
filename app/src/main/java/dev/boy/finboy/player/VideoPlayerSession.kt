package dev.boy.finboy.player

import androidx.media3.common.Player
import dev.boy.finboy.core.data.SettingsRepository
import dev.boy.finboy.core.data.VideoTrackSelection
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class VideoPlayerSession internal constructor(
    itemId: String, startMs: Long?, private val engine: PlayerEngine, private val resolver: PlaybackSourceResolver,
    private val repository: PlayerRepository, private val nextResolver: NextEpisodeResolver,
    private val makeReporter: (PlaybackPlan) -> PlaybackReporter, private val settings: SettingsRepository,
    private val volumeControl: VolumeControl, private val now: () -> Long,
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    startPlaying: Boolean = true, selection: VideoTrackSelection? = null,
    streamQuality: StreamQuality? = null,
    private val onClosed: (VideoPlayerSession) -> Unit = {},
) : VideoSessionHandle {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val hud = MutableStateFlow(VideoHudState(isLoading = true, playWhenReady = startPlaying, skipSeconds = settings.settings.value.skipSeconds,
        subtitleScale = settings.settings.value.subtitleScale))
    override val state = hud.asStateFlow()
    private val surface = MutableStateFlow<Player?>(null)
    override val player = surface.asStateFlow()
    private val aspect = MutableStateFlow<Float?>(null)
    override val videoAspectRatio = aspect.asStateFlow()
    private val extraScale = MutableStateFlow(1f)
    override val zoomScale = extraScale.asStateFlow()
    private val brightness = MutableStateFlow<Float?>(null)
    override val brightnessOverride = brightness.asStateFlow()
    private val exit = MutableSharedFlow<Unit>(replay = 1)
    override val closeRequests = exit.asSharedFlow()
    private var id = itemId
    private var plan: PlaybackPlan? = null
    private var reporter: PlaybackReporter? = null
    private var segments = SkipSegments(emptyList())
    private val dismissed = mutableSetOf<Long>()
    private var candidate: NextCandidate? = null
    private var trickplay: TrickplayLoader? = null
    private var metadataScope: CoroutineScope? = null
    private val countdown = NextUpCountdown(scope, { card ->
        hud.update { it.copy(nextUp = card, controlsVisible = it.controlsVisible || card != null) }
        scheduleHide()
    }, ::playNext)
    private val gestures = GestureReducer()
    private val zoom = ZoomState()
    private var hostBrightness = .5f
    private var dragVolume: Float? = null
    private var closed = false
    private var hostActive = true
    internal val accountKey get() = repository.accountKey
    private var wantPlay = startPlaying
    private var hostPaused = false
    private var controlsTimeout = 3500L
    private var nativeAudioId: String? = null
    private var windowOnline: Boolean? = null
    private var windowCheck: Job? = null
    private var nextJob: Job? = null
    private val shouldPlay get() = wantPlay && !hostPaused
    private var lastPosition = startMs ?: 0L
    private var retryPosition: Long? = startMs
    private var selectedQuality = streamQuality ?: settings.settings.value.defaultStreamQuality.toStreamQuality()
    private var launchSelection = selection
    private var selectedAudio = selection?.audioStreamIndex
    private var selectedText = selection?.subtitleStreamIndex
    private var localTextId: String? = null
    private var burnIn = false
    private var loadJob: Job? = null
    private var hide: Job? = null
    private var feedback: Job? = null
    private var preview: Job? = null
    private var previousIntent: Boolean? = null

    override val actions = VideoHudActions(
        onBack = ::requestClose, onTogglePlay = ::toggle,
        onSeekBack = { seek(engine.position - state.value.skipSeconds * 1000L) },
        onSeekForward = { seek(engine.position + state.value.skipSeconds * 1000L) },
        onScrubStart = ::scrub, onScrub = ::scrub,
        onScrubEnd = { cancelScrub(); seek(it) }, onScrubCancel = ::cancelScrub,
        onToggleControls = ::toggleControls, onOpenSheet = ::sheet, onDismissSheet = { sheet(PlayerSheet.NONE) },
        onSelectAudio = ::audio, onSelectSubtitle = ::text, onSubtitleScale = ::subtitleScale,
        onSelectSpeed = { if (it in PLAYBACK_SPEEDS) { speed(it); sheet(PlayerSheet.NONE) } },
        onSelectQuality = { if (plan?.isOffline == false) { selectedQuality = it; reload() }; sheet(PlayerSheet.NONE) },
        onCycleZoom = { zoom.cycle(); updateZoom() }, onSkipSegment = ::skip, onPlayNext = ::playNext,
        onDismissNext = { countdown.dismiss() }, onRetry = { load(retryPosition) },
        onToggleLock = ::toggleLock,
    )
    init {
        scope.launch { engine.events.collect(::event) }
        scope.launch {
            settings.settings.collect { value -> hud.update { it.copy(skipSeconds = value.skipSeconds, subtitleScale = value.subtitleScale) } }
        }
        scope.launch {
            while (isActive) {
                delay(500)
                if (plan != null && !hud.value.isLoading && hud.value.error == null && (engine.playing || hud.value.controlsVisible)) {
                    if (hostActive || hud.value.isInPictureInPicture || engine.playing) position()
                    reporter?.tick(lastPosition, engine.playing)
                }
            }
        }
        load(startMs)
    }

    private fun load(at: Long?) {
        if (closed) return
        loadJob?.cancel()
        retryPosition = at
        if (at != null) lastPosition = at.coerceAtLeast(0)
        hud.update { it.copy(isLoading = true, error = null, sheet = PlayerSheet.NONE, controlsVisible = true) }
        loadJob = scope.launch {
            try {
                val next = resolver.resolve(id, effectiveSelection(), selectedQuality, burnIn)
                if (!repository.ownerActive()) { requestClose(); return@launch }
                val start = boundedPosition(at ?: resumePosition(next.item), next.item.durationMs)
                reporter = reporter?.also { it.replace(next) } ?: makeReporter(next)
                plan = next
                lastPosition = start
                selectedAudio = next.selectedAudioIndex
                selectedText = next.selectedSubtitleIndex ?: -1
                burnIn = next.burnedInSubtitle
                previousIntent = shouldPlay
                engine.load(next, start, shouldPlay)
                engine.speed = hud.value.speed
                surface.value = engine.player
                val series = next.item.seriesName?.takeIf { it.isNotBlank() && next.item.type.equals("Episode", true) }
                val episode = listOfNotNull(
                    next.item.parentIndexNumber?.let { "S$it" },
                    next.item.indexNumber?.let { "E$it" },
                ).joinToString(" · ")
                val subtitle = if (series != null) {
                    listOf(episode, next.item.name).filter(String::isNotBlank).joinToString(" ")
                } else next.item.playerSubtitle()

                hud.update { it.copy(title = series ?: next.item.name, subtitle = subtitle, isLoading = false, hasEnded = false,
                    isPlaying = engine.playing, playWhenReady = engine.readyToPlay, isBuffering = engine.buffering, positionMs = start, durationMs = next.item.durationMs,
                    audioTracks = next.audioOptions, subtitleTracks = next.subtitleOptions, quality = next.quality,
                    qualityDetail = next.qualityDetail, isOffline = next.isOffline,
                    chapters = next.item.chapterMarkers(next.item.durationMs)) }
                if (reporter?.hasStarted == true) reporter?.progress(start, !shouldPlay) else reporter?.started(start, !shouldPlay)
                metadata(next)
                scheduleHide()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail((e as? PlaybackUnavailableException)?.userMessage ?: REFUSED_MESSAGE) }
        }
    }
    private fun metadata(p: PlaybackPlan) {
        metadataScope?.cancel()
        val child = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        metadataScope = child
        trickplay = TrickplayLoader(p, repository, child)
        child.launch {
            segments = SkipSegments(if (repository.isOnline()) repository.mediaSegments(id) else emptyList())
            position()
        }
        child.launch { candidate = nextResolver.next(p.item, p); windowOnline = null; position() }
    }
    private fun reload() {
        if (closed) return
        val at = currentPositionMs()
        if (!hostPaused && plan != null && !hud.value.isLoading) wantPlay = engine.readyToPlay
        engine.pause()
        load(at)
    }
    private fun fail(message: String) {
        engine.pause()
        countdown.reset()
        hud.update { it.copy(isLoading = false, isBuffering = false, isPlaying = false, playWhenReady = false, controlsVisible = true,
            error = PlayerError(message)) }
    }
    private fun event(e: EngineEvent) {
        if (closed || plan == null || hud.value.isLoading || hud.value.error != null) return
        when (e) {
            EngineEvent.Idle -> Unit
            EngineEvent.Error -> {
                lastPosition = engine.position.takeIf { it > 0 } ?: lastPosition
                retryPosition = lastPosition
                if (plan?.selectedSidecar != null) selectSubtitle(null, lastPosition, shouldPlay)
                else fail("This media couldn't be played. Try again.")
                return
            }
            EngineEvent.Ended -> {
                position()
                hud.update { it.copy(hasEnded = true, isPlaying = false, playWhenReady = false, controlsVisible = true) }
                reporter?.stopped(lastPosition, true, hud.value.durationMs)
                updateWindow()
            }
            EngineEvent.State -> {
                val wasPlaying = hud.value.isPlaying
                hud.update { it.copy(isPlaying = engine.playing, playWhenReady = engine.readyToPlay && !it.hasEnded, isBuffering = engine.buffering,
                    controlsVisible = if (!engine.readyToPlay) true else it.controlsVisible) }
                if (previousIntent != engine.readyToPlay) {
                    previousIntent = engine.readyToPlay
                    if (!hostPaused) wantPlay = engine.readyToPlay
                    reporter?.progress(engine.position, !engine.readyToPlay)
                }
                if (wasPlaying != engine.playing) { updateWindow(); scheduleHide() }
            }
            EngineEvent.Seek -> { position(); reporter?.progress(lastPosition, !engine.readyToPlay) }
            is EngineEvent.Size -> { aspect.value = e.aspect; zoom.videoAspect = e.aspect; extraScale.value = zoom.extraScale }
            EngineEvent.Tracks -> {
                val p = plan ?: return
                engine.selectAudio(nativeAudioId ?: selectedAudio?.toString())
                val textId = localTextId ?: selectedText?.takeIf { it >= 0 && !burnIn }?.toString()
                engine.selectText(textId)
                val audio = engine.audioTracks
                val negotiatedOutput = p.playMethod == "Transcode" && audio.size == 1 && p.selectedAudioIndex != null
                val actualAudio = audio.isNotEmpty() && !negotiatedOutput
                val subtitles = (p.subtitleOptions + engine.textTracks).distinctBy { it.id }
                hud.update { it.copy(audioTracks = if (actualAudio) audio else p.audioOptions,
                    subtitleTracks = subtitles.map { option -> option.copy(selected = option.id == (if (burnIn) selectedText.toString() else textId)) }) }
            }
        }
    }
    private fun position() {
        val item = plan?.item ?: return
        if (closed || hud.value.error != null || hud.value.isLoading) return
        lastPosition = engine.position.coerceAtLeast(0)
        val duration = engine.duration.takeIf { it > 0 } ?: item.durationMs
        hud.update { it.copy(positionMs = lastPosition, bufferedMs = engine.buffered, durationMs = duration,
            skipPrompt = segments.promptAt(lastPosition, dismissed), segments = segments.markers(duration),
            chapters = if (duration == it.durationMs) it.chapters else item.chapterMarkers(duration)) }
        updateWindow()
    }
    private fun updateWindow() {
        val h = hud.value
        val window = h.hasEnded || segments.creditsAt(lastPosition) || h.durationMs > 0 && h.durationMs - lastPosition <= 10_000
        val item = plan?.item
        if (!window || !hostActive || item?.seriesId == null) {
            windowCheck?.cancel()
            windowOnline = null
            countdown.update(null, false, false)
            return
        }
        val online = repository.isOnline()
        if (windowOnline != online) {
            windowCheck?.cancel()
            windowOnline = online
            val before = candidate
            windowCheck = scope.launch {
                val checked = nextResolver.revalidate(item, before)
                if (id == item.id && hostActive && windowOnline == online) {
                    if (checked != before) countdown.reset()
                    candidate = checked
                    showCandidate()
                }
            }
        } else if (windowCheck?.isActive != true) showCandidate()
    }
    private fun showCandidate() {
        countdown.update(candidate, true, settings.settings.value.autoPlayNext && (engine.readyToPlay || hud.value.hasEnded))
    }
    private fun scheduleHide() {
        hide?.cancel()
        val h = hud.value
        if (h.controlsVisible && h.isPlaying && !h.isLoading && h.scrub == null && h.sheet == PlayerSheet.NONE && h.nextUp == null && h.error == null)
            hide = scope.launch { delay(controlsTimeout); hud.update { it.copy(controlsVisible = false) } }
    }
    private fun toggleControls() { hud.update { it.copy(controlsVisible = !it.controlsVisible) }; scheduleHide() }
    private fun toggleLock() {
        gestures.release()?.let(::speed)
        dragVolume = null
        cancelScrub()
        hud.update { it.copy(controlsLocked = !it.controlsLocked, sheet = PlayerSheet.NONE, controlsVisible = true, gesture = null) }
        scheduleHide()
    }
    private fun sheet(which: PlayerSheet) { hud.update { it.copy(sheet = which, controlsVisible = true) }; scheduleHide() }
    private fun toggle() {
        if (closed || hud.value.isLoading) return
        if (hud.value.hasEnded) {
            reporter = null
            hostPaused = false
            wantPlay = true
            countdown.reset()
            load(0)
        } else {
            hostPaused = false
            wantPlay = !engine.readyToPlay
            if (wantPlay) engine.play() else engine.pause()
        }
        scheduleHide()
    }
    private fun seek(at: Long) {
        if (closed || plan == null) return
        val position = boundedPosition(at, hud.value.durationMs)
        if (hud.value.hasEnded && position < hud.value.durationMs) {
            countdown.reset()
            windowOnline = null
            hud.update { it.copy(hasEnded = false) }
            reporter = null
            load(position)
            return
        }
        engine.seekTo(position)
        position()
        scheduleHide()
    }
    private fun cancelScrub() {
        preview?.cancel()
        hud.update { it.copy(scrub = null) }
        scheduleHide()
    }
    private fun scrub(at: Long) {
        val pos = boundedPosition(at, hud.value.durationMs)
        preview?.cancel()
        hud.update { it.copy(scrub = ScrubPreview(pos), controlsVisible = true) }
        scheduleHide()
        preview = scope.launch {
            val frame = trickplay?.frameAt(pos)
            hud.update { if (it.scrub?.positionMs == pos) it.copy(scrub = ScrubPreview(pos, frame)) else it }
        }
    }
    private fun audio(id: String) {
        if (closed || hud.value.audioTracks.none { it.id == id }) return
        selectedAudio = id.toIntOrNull()
        nativeAudioId = id.takeIf { it.startsWith("native-audio-") }
        if (plan?.isOffline == true || nativeAudioId != null) {
            engine.selectAudio(id)
            val options = hud.value.audioTracks.map { it.copy(selected = it.id == id) }
            hud.update { it.copy(audioTracks = options) }
            plan = plan?.copy(selectedAudioIndex = selectedAudio, audioOptions = options)
            plan?.let { reporter?.replace(it) }
        } else reload()
        sheet(PlayerSheet.NONE)
    }
    private fun text(id: String?) {
        if (closed) return
        val p = plan ?: return
        if (id != null && hud.value.subtitleTracks.none { it.id == id }) return
        selectedText = id?.toIntOrNull() ?: -1
        localTextId = id.takeIf { p.isOffline || it?.startsWith("native-subtitle-") == true }
        val newBurn = !p.isOffline && id != null && localTextId == null && p.sidecarSubtitles.none { it.id == id }
        if (newBurn || burnIn) { burnIn = newBurn; reload() } else {
            selectSubtitle(id, engine.position, engine.readyToPlay)
        }
        sheet(PlayerSheet.NONE)
    }
    private fun selectSubtitle(id: String?, position: Long, play: Boolean) {
        val previous = plan ?: return
        selectedText = id?.toIntOrNull() ?: -1
        if (id == null) localTextId = null
        val options = hud.value.subtitleTracks.map { it.copy(selected = it.id == id) }
        val next = previous.copy(selectedSubtitleIndex = selectedText, subtitleOptions = options)
        plan = next
        reporter?.replace(next)
        if (previous.selectedSidecar != next.selectedSidecar) {
            engine.load(next, position, play)
            engine.speed = hud.value.speed
        }
        engine.selectText(id)
        hud.update { it.copy(subtitleTracks = options) }
    }
    private fun subtitleScale(scale: Float) {
        if (scale in SUBTITLE_SCALES) scope.launch { bestEffort(Unit) { settings.update { it.copy(subtitleScale = scale) } } }
    }
    private fun speed(value: Float) { if (closed) return; engine.speed = value; hud.update { it.copy(speed = value) } }
    private fun skip() {
        val prompt = hud.value.skipPrompt ?: return
        dismissed += prompt.endMs
        if (prompt.kind == SkipKind.CREDITS && candidate != null) {
            updateWindow()
            hud.update { it.copy(skipPrompt = null) }
        } else seek(prompt.endMs)
    }
    private fun playNext() {
        val old = plan ?: return
        if (closed || nextJob?.isActive == true || !hostActive) return
        nextJob = scope.launch {
            val next = nextResolver.revalidate(old.item, candidate)
            if (id != old.item.id || closed || !hostActive) return@launch
            if (next == null || !repository.ownerActive()) {
                candidate = null
                countdown.reset()
                return@launch
            }
            advance(next)
        }
    }
    private fun advance(next: NextCandidate) {
        reporter?.stopped(currentPositionMs(), true, hud.value.durationMs)
        reporter = null
        engine.pause()
        metadataScope?.cancel()
        candidate = null
        windowCheck?.cancel(); windowOnline = null
        countdown.reset()
        segments = SkipSegments(emptyList()); dismissed.clear()
        hud.update { it.copy(skipPrompt = null, segments = emptyList(), chapters = emptyList(), hasEnded = false, positionMs = 0, scrub = null) }
        id = next.item.id; lastPosition = 0; plan = null; selectedAudio = null; selectedText = null; localTextId = null; nativeAudioId = null; burnIn = false
        launchSelection = null
        wantPlay = true
        load(null)
    }
    private fun gesture(value: GestureFeedback?) {
        feedback?.cancel()
        hud.update { it.copy(gesture = value) }
        if (value != null && value !is GestureFeedback.HoldSpeed) feedback = scope.launch {
            delay(850); hud.update { it.copy(gesture = null) }
        }
    }
    private fun updateZoom() { extraScale.value = zoom.extraScale; hud.update { it.copy(zoomMode = zoom.mode) }; gesture(GestureFeedback.Zoom(zoom.mode)) }
    override fun onGesture(gesture: PlayerGesture) {
        if (hud.value.controlsLocked && gesture != PlayerGesture.Tap) return
        if (closed || hud.value.sheet != PlayerSheet.NONE && gesture != PlayerGesture.LongPressEnd) return
        when (gesture) {
            PlayerGesture.Tap -> toggleControls()
            is PlayerGesture.DoubleTap -> {
                val skip = hud.value.skipSeconds
                seek(engine.position + (if (gesture.xFraction < .5f) -skip else skip) * 1000L)
                gesture(gestures.tap(now(), gesture.xFraction, skip))
            }
            is PlayerGesture.VerticalDrag -> if (gesture.startXFraction < .5f) {
                val level = gestures.drag(brightness.value ?: hostBrightness, gesture.deltaFraction, true)
                brightness.value = level; gesture(GestureFeedback.Brightness(level))
            } else {
                val level = gestures.drag(dragVolume ?: volumeControl.level, gesture.deltaFraction, false)
                dragVolume = level; volumeControl.level = level; gesture(GestureFeedback.Volume(level))
            }
            PlayerGesture.DragEnd -> dragVolume = null
            PlayerGesture.LongPressStart -> gestures.hold(engine.speed, engine.playing, hud.value.sheet)?.let { speed(it); gesture(GestureFeedback.HoldSpeed()) }
            PlayerGesture.LongPressEnd -> gestures.release()?.let { speed(it); gesture(null) }
            is PlayerGesture.Pinch -> { zoom.pinch(gesture.scaleFactor); updateZoom() }
            PlayerGesture.PinchEnd -> { zoom.snap(); updateZoom() }
        }
    }
    override fun onViewport(widthPx: Int, heightPx: Int) {
        if (widthPx > 0 && heightPx > 0) { zoom.viewAspect = widthPx.toFloat() / heightPx; extraScale.value = zoom.extraScale }
    }
    override fun onHostBrightness(level: Float) { hostBrightness = level.coerceIn(0f, 1f) }
    override fun onPictureInPictureChanged(inPictureInPicture: Boolean) { hud.update { it.copy(isInPictureInPicture = inPictureInPicture) } }
    override fun onHostStart() { if (closed) return; hostActive = true; updateWindow(); scheduleHide() }
    override fun onHostStop() {
        if (closed) return
        hostActive = false
        updateWindow()
        hostPaused = true
        previousIntent = false
        engine.pause()
        hud.update { it.copy(playWhenReady = false, isPlaying = false) }
        reporter?.progress(currentPositionMs(), !engine.readyToPlay)
    }
    override fun currentPositionMs() = if (closed || plan == null || hud.value.error != null || hud.value.isLoading) lastPosition else engine.position
    override fun currentItemId() = id
    private fun effectiveSelection() = VideoTrackSelection(
        selectedAudio, selectedText, launchSelection?.downloadId, launchSelection?.localOnly ?: false,
    ).also { it.mediaSourceId = plan?.mediaSourceId ?: launchSelection?.mediaSourceId }

    override fun restoreState() = VideoRestoreState(id, if (plan == null) retryPosition else currentPositionMs(),
        wantPlay, accountKey, effectiveSelection().takeIf { plan != null || launchSelection != null }, selectedQuality)
    override fun onControlsTimeout(millis: Long) {
        val timeout = millis.coerceAtLeast(3500L)
        if (timeout != controlsTimeout) { controlsTimeout = timeout; scheduleHide() }
    }
    internal fun requestClose() {
        if (closed) return
        engine.pause()
        close()
        exit.tryEmit(Unit)
    }
    override fun close() {
        if (closed) return
        lastPosition = currentPositionMs()
        closed = true
        scope.cancel()
        reporter?.stopped(lastPosition, hud.value.hasEnded, hud.value.durationMs)
        engine.release()
        surface.value = null
        onClosed(this)
    }
}
