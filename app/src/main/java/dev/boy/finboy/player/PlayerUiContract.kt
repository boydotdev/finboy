package dev.boy.finboy.player

import dev.boy.finboy.core.data.ArtworkRef
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntRect
import androidx.media3.common.Player
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.AudioNowPlaying
import dev.boy.finboy.core.data.VideoTrackSelection
import kotlinx.coroutines.flow.StateFlow

/** Live streaming quality choices. AUTO = full-quality negotiation (DirectPlay when possible). */
enum class StreamQuality(val label: String, val maxHeight: Int?, val maxBitrate: Int?) {
    AUTO("Auto", null, null),
    P1080("1080p", 1080, 8_000_000),
    P720("720p", 720, 4_000_000),
    P480("480p", 480, 1_800_000),
    P360("360p", 360, 900_000);

    internal val maxWidth: Int? get() = maxHeight?.let { height ->
        val width = height * 16 / 9
        width + width % 2
    }
}

enum class ZoomMode(val label: String) { FIT("Fit"), FILL("Fill"), ZOOM("Zoom") }
enum class PlayerSheet { NONE, AUDIO, SUBTITLES, SPEED, QUALITY, TRACKS, SETTINGS }
enum class SkipKind(val label: String) {
    INTRO("Skip Intro"), RECAP("Skip Recap"), CREDITS("Skip Credits"), PREVIEW("Skip Preview"), COMMERCIAL("Skip Ad"),
}

val PLAYBACK_SPEEDS: List<Float> = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
val SUBTITLE_SCALES: List<Float> = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
val SLEEP_TIMER_MINUTES: List<Int> = listOf(15, 30, 45, 60, 90)

@Immutable data class TrackOption(val id: String, val label: String, val detail: String? = null, val selected: Boolean = false)

sealed interface GestureFeedback {
    /** level in 0f..1f */
    data class Brightness(val level: Float) : GestureFeedback
    data class Volume(val level: Float) : GestureFeedback
    /** Accumulated signed seconds for repeated double taps, e.g. -20 or +30. */
    data class Seek(val deltaSeconds: Int) : GestureFeedback
    data class HoldSpeed(val speed: Float = 2f) : GestureFeedback
    data class Zoom(val mode: ZoomMode) : GestureFeedback
}

/** One Trickplay thumbnail: a crop of a decoded tile sheet. */
@Immutable data class TrickplayFrame(val sheet: ImageBitmap, val src: IntRect)
@Immutable data class ScrubPreview(val positionMs: Long, val frame: TrickplayFrame? = null)
/** Scrubber marker in 0f..1f of the duration (intro/credits ranges). */
@Immutable data class SegmentMarker(val kind: SkipKind, val startFraction: Float, val endFraction: Float)
/** A point on the timeline supplied by Jellyfin chapter metadata. */
@Immutable data class ChapterMarker(val positionMs: Long, val name: String?)

internal fun MediaItem.chapterMarkers(durationMs: Long): List<ChapterMarker> =
    chapters.mapNotNull { chapter ->
        val position = chapter.startPositionTicks / 10_000L
        if (position > 0L && position < durationMs) ChapterMarker(position, chapter.name) else null
    }.sortedBy(ChapterMarker::positionMs)

@Immutable data class SkipPrompt(val kind: SkipKind, val endMs: Long)
/** secondsRemaining == null → auto-play is off; the card stays until the user acts. */
@Immutable data class NextUpState(
    val title: String, val subtitle: String? = null, val secondsRemaining: Int? = 10,
    val totalSeconds: Int = 10, val offline: Boolean = false,
    val episodeId: String? = null, val artwork: ArtworkRef? = null,
)
@Immutable data class PlayerError(val message: String, val canRetry: Boolean = true)

@Immutable data class VideoHudState(
    val title: String = "", val subtitle: String? = null,
    val isLoading: Boolean = false, val isPlaying: Boolean = false, val isBuffering: Boolean = false,
    /** User intent: true while playback is requested even when stalled (buffering). Drives Play/Pause labels, PiP action and keep-screen-on. */
    val playWhenReady: Boolean = false,
    val hasEnded: Boolean = false,
    val positionMs: Long = 0, val durationMs: Long = 0, val bufferedMs: Long = 0,
    val controlsVisible: Boolean = true,
    /** True when the source is a local download: shows the Offline badge, disables Quality. */
    val isOffline: Boolean = false,
    val quality: StreamQuality = StreamQuality.AUTO,
    /** Short live description, e.g. "Direct play", "Transcoding · 720p", "Downloaded · 480p". */
    val qualityDetail: String? = null,
    val speed: Float = 1f, val zoomMode: ZoomMode = ZoomMode.FIT, val skipSeconds: Int = 10,
    val gesture: GestureFeedback? = null,
    val scrub: ScrubPreview? = null,
    val segments: List<SegmentMarker> = emptyList(),
    val skipPrompt: SkipPrompt? = null, val nextUp: NextUpState? = null,
    val sheet: PlayerSheet = PlayerSheet.NONE,
    val audioTracks: List<TrackOption> = emptyList(),
    /** Does not include "Off"; the UI renders Off itself (selected when no track is selected). */
    val subtitleTracks: List<TrackOption> = emptyList(),
    val subtitleScale: Float = 1f,
    val error: PlayerError? = null,
    val isInPictureInPicture: Boolean = false, val canEnterPictureInPicture: Boolean = true,
    val chapters: List<ChapterMarker> = emptyList(),
    val controlsLocked: Boolean = false,
)

/** All callbacks are main-thread and cheap; the session does the work asynchronously. */
@Immutable data class VideoHudActions(
    val onBack: () -> Unit = {}, val onTogglePlay: () -> Unit = {},
    val onSeekBack: () -> Unit = {}, val onSeekForward: () -> Unit = {},
    val onScrubStart: (Long) -> Unit = {}, val onScrub: (Long) -> Unit = {}, val onScrubEnd: (Long) -> Unit = {},
    val onToggleControls: () -> Unit = {},
    val onOpenSheet: (PlayerSheet) -> Unit = {}, val onDismissSheet: () -> Unit = {},
    val onSelectAudio: (String) -> Unit = {},
    /** null = subtitles off */
    val onSelectSubtitle: (String?) -> Unit = {}, val onSubtitleScale: (Float) -> Unit = {},
    val onSelectSpeed: (Float) -> Unit = {}, val onSelectQuality: (StreamQuality) -> Unit = {},
    val onCycleZoom: () -> Unit = {},
    val onSkipSegment: () -> Unit = {}, val onPlayNext: () -> Unit = {}, val onDismissNext: () -> Unit = {},
    val onRetry: () -> Unit = {}, val onEnterPictureInPicture: () -> Unit = {},
    val onScrubCancel: () -> Unit = {},
    /** Handled by the host Activity (orientation toggle); the session leaves it as a no-op. */
    val onRotate: () -> Unit = {},
    val onToggleLock: () -> Unit = {},
    val onCast: (() -> Unit)? = null,
)

/** Raw gestures from the Compose gesture layer; fractions are relative to the player viewport. */
sealed interface PlayerGesture {
    data object Tap : PlayerGesture
    /** xFraction < 0.5 seeks back, otherwise forward. */
    data class DoubleTap(val xFraction: Float) : PlayerGesture
    /** Vertical drag; deltaFraction = -dy / viewportHeight (up is positive). Left half = brightness, right half = volume. */
    data class VerticalDrag(val startXFraction: Float, val deltaFraction: Float) : PlayerGesture
    data object DragEnd : PlayerGesture
    data object LongPressStart : PlayerGesture
    data object LongPressEnd : PlayerGesture
    /** Incremental pinch scale factor since the previous event (1f = no change). */
    data class Pinch(val scaleFactor: Float) : PlayerGesture
    data object PinchEnd : PlayerGesture
}

/** Everything the host must persist to restore a session safely. */
data class VideoRestoreState(
    val itemId: String,
    /** null until a real playhead exists (negotiation still running and no explicit start was requested). */
    val positionMs: Long?,
    val playWhenReady: Boolean,
    /** Owner captured when the session was opened; a restore under another account must be refused. */
    val accountKey: String?,
    val selection: VideoTrackSelection? = null,
    val streamQuality: StreamQuality? = null,
)

/** What VideoPlayerScreen/VideoPlayerActivity need from the session (implemented by Stream A). */
interface VideoSessionHandle {
    /** Emits when the session must be closed by the host (owner signed out/switched, or onBack). */
    val closeRequests: kotlinx.coroutines.flow.SharedFlow<Unit>
    fun restoreState(): VideoRestoreState
    /** Controls auto-hide delay recommended by the platform accessibility manager (default 3500). */
    fun onControlsTimeout(millis: Long)
    val state: StateFlow<VideoHudState>
    val actions: VideoHudActions
    /** The Media3 player to bind to PlayerView; null until prepared / after release. */
    val player: StateFlow<Player?>
    /** Width / height of the decoded video, for PiP params and zoom math; null until known. */
    val videoAspectRatio: StateFlow<Float?>
    /** Extra scale applied on top of the resize mode (1f for FIT/FILL; pinch scale for ZOOM). */
    val zoomScale: StateFlow<Float>
    /** Window brightness override in 0.01f..1f, or null to follow the system. Applied by the Activity. */
    val brightnessOverride: StateFlow<Float?>
    fun onGesture(gesture: PlayerGesture)
    /** Viewport aspect (width / height) so FILL/ZOOM snapping can be computed. */
    fun onViewport(widthPx: Int, heightPx: Int)
    /** Current system brightness 0f..1f supplied by the host before the first brightness drag. */
    fun onHostBrightness(level: Float)
    fun onPictureInPictureChanged(inPictureInPicture: Boolean)
    /** Host lifecycle: stop() pauses playback and flushes a progress report; start() does not auto-resume. */
    fun onHostStart()
    fun onHostStop()
    /** Position for saved-instance-state; safe on main thread. */
    fun currentPositionMs(): Long
    fun currentItemId(): String
    /** Final Stopped report / outbox record, transcode cleanup, engine release. Idempotent. */
    fun close()
}

/** Extra audio transport offered by FinboyPlaybackController beyond core.data.PlaybackController. */
interface AudioTransport {
    val nowPlayingAudio: StateFlow<AudioNowPlaying?>
    val audioBuffering: StateFlow<Boolean>
    fun toggleAudioPlayPause()
    fun stopAudio()
    fun seekAudioBy(deltaMs: Long)
    fun seekAudioTo(positionMs: Long)
    /** null cancels the timer. */
    fun setSleepTimer(minutes: Int?)
}

@Immutable data class AudioBarActions(
    val onTogglePlay: () -> Unit = {}, val onSeekBy: (Long) -> Unit = {}, val onSeekTo: (Long) -> Unit = {},
    val onStop: () -> Unit = {}, val onExpand: () -> Unit = {}, val onCollapse: () -> Unit = {},
    val onSetSleepTimer: (Int?) -> Unit = {},
)
