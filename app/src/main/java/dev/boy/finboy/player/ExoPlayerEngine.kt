package dev.boy.finboy.player

import android.content.Context
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class ExoPlayerEngine(context: Context, private val sources: MediaSourceBuilder, audio: Boolean = false) : PlayerEngine {
    override val player = ExoPlayer.Builder(context)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(if (audio) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .setSeekBackIncrementMs(if (audio) 30_000 else 10_000)
        .setSeekForwardIncrementMs(if (audio) 30_000 else 10_000).build()
    private val notifications = Channel<EngineEvent>(Channel.UNLIMITED)
    override val events = notifications.receiveAsFlow()
    private var plan: PlaybackPlan? = null
    init {
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                    notifications.trySend(EngineEvent.State)
                    if (player.playbackState == Player.STATE_ENDED) notifications.trySend(EngineEvent.Ended)
                    if (player.playbackState == Player.STATE_IDLE && player.playerError == null) notifications.trySend(EngineEvent.Idle)
                } else if (audio && events.contains(Player.EVENT_TIMELINE_CHANGED)) notifications.trySend(EngineEvent.State)
            }
            override fun onPlayerError(error: PlaybackException) { notifications.trySend(EngineEvent.Error) }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0)
                    notifications.trySend(EngineEvent.Size(videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height))
            }
            override fun onTracksChanged(tracks: Tracks) { notifications.trySend(EngineEvent.Tracks) }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT)
                    notifications.trySend(EngineEvent.Seek)
            }
        })
    }
    override val position get() = player.currentPosition.coerceAtLeast(0)
    override val duration get() = player.duration.coerceAtLeast(0)
    override val buffered get() = player.bufferedPosition.coerceAtLeast(0)
    override val playing get() = player.isPlaying
    override val readyToPlay get() = player.playWhenReady
    override val buffering get() = player.playbackState == Player.STATE_BUFFERING
    override val prepared get() = player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED
    override val seekable get() = player.isCurrentMediaItemSeekable
    override var speed: Float
        get() = player.playbackParameters.speed
        set(value) { player.setPlaybackSpeed(value) }
    override var volume: Float
        get() = player.volume
        set(value) { player.volume = value }
    override fun load(plan: PlaybackPlan, startMs: Long, playWhenReady: Boolean) {
        this.plan = plan
        player.setWakeMode(if (plan.isOffline) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NETWORK)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, plan.selectedSubtitleIndex == null || plan.selectedSubtitleIndex < 0 || plan.burnedInSubtitle).build()
        player.setMediaSource(sources.build(plan), startMs)
        player.prepare()
        player.playWhenReady = playWhenReady
    }
    override fun play() = player.play()
    override fun pause() = player.pause()
    override fun seekTo(position: Long) = player.seekTo(position)
    private data class NativeTrack(val option: TrackOption, val group: Tracks.Group, val index: Int)

    private fun nativeTracks(type: Int): List<NativeTrack> {
        val p = plan ?: return emptyList()
        val audio = type == C.TRACK_TYPE_AUDIO
        val available = tracks(type)
        fun sidecar(group: Tracks.Group, index: Int) = group.getTrackFormat(index).id
            ?.takeIf { it.startsWith("finboy-sub-") }?.removePrefix("finboy-sub-")
        val count = available.count { (group, index) -> sidecar(group, index) == null }
        var ordinal = 0
        return available.map { (group, index) ->
            val format = group.getTrackFormat(index)
            val id = sidecar(group, index) ?: p.nativeTrackId(audio, ordinal++, count)
            val option = (if (audio) p.audioOptions else p.subtitleOptions).firstOrNull { it.id == id }
            val label = option?.label ?: format.label ?: format.language ?: if (audio) "Audio $ordinal" else "Subtitle $ordinal"
            NativeTrack(TrackOption(id, label, format.language, group.isTrackSelected(index)), group, index)
        }
    }
    override val audioTracks get() = nativeTracks(C.TRACK_TYPE_AUDIO).map { it.option }
    override val textTracks get() = nativeTracks(C.TRACK_TYPE_TEXT).map { it.option }
    override fun selectAudio(id: String?) {
        val track = nativeTracks(C.TRACK_TYPE_AUDIO).firstOrNull { it.option.id == id } ?: return
        select(C.TRACK_TYPE_AUDIO, track.group to track.index)
    }
    override fun selectText(id: String?) {
        val matches = nativeTracks(C.TRACK_TYPE_TEXT).filter { it.option.id == id }
        val track = matches.firstOrNull { it.group.getTrackFormat(it.index).id == "finboy-sub-$id" } ?: matches.firstOrNull()
        if (id == null || track != null) select(C.TRACK_TYPE_TEXT, track?.let { it.group to it.index })
    }
    private fun tracks(type: Int) = player.currentTracks.groups.filter { it.type == type }.flatMap { group ->
        (0 until group.length).map { group to it }
    }
    private fun select(type: Int, track: Pair<Tracks.Group, Int>?) {
        val builder = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            .setTrackTypeDisabled(type, track == null)
        if (track != null) builder.setOverrideForType(TrackSelectionOverride(track.first.mediaTrackGroup, track.second))
        val next = builder.build()
        if (player.trackSelectionParameters != next) player.trackSelectionParameters = next
    }
    override fun release() { player.release(); notifications.close() }
}

internal fun PlaybackPlan.nativeTrackId(audio: Boolean, ordinal: Int, count: Int): String {
    if (audio && playMethod == "Transcode" && count == 1 && selectedAudioIndex != null) return selectedAudioIndex.toString()
    val type = if (audio) "audio" else "subtitle"
    val embedded = mediaStreams.filter { !it.isExternal && it.type.equals(type, true) }
    return if (count == embedded.size) embedded[ordinal].index.toString() else "native-$type-$ordinal"
}
