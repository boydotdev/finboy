package dev.boy.finboy.player

import androidx.media3.common.Player
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

internal class FakePlayerEngine : PlayerEngine {
    data class Load(val plan: PlaybackPlan, val at: Long, val play: Boolean)
    val loads = mutableListOf<Load>()
    var released = false
    val changes = Channel<EngineEvent>(Channel.UNLIMITED)
    override val events = changes.receiveAsFlow()
    override val player: Player? get() = null
    override var position = 0L
    override var duration = 0L
    override val buffered get() = position
    override var playing = false
    override val readyToPlay get() = intent
    private var intent = false
    override var buffering = false
    override var prepared = true
    override var seekable = true
    override var speed = 1f
    override var volume = 1f
    override var audioTracks = emptyList<TrackOption>()
    override var textTracks = emptyList<TrackOption>()
    var subtitle: String? = null
    var audio: String? = null
    override fun load(plan: PlaybackPlan, startMs: Long, playWhenReady: Boolean) {
        loads += Load(plan, startMs, playWhenReady)
        position = startMs
        duration = plan.item.durationMs
        intent = playWhenReady
        playing = playWhenReady && !buffering
        changes.trySend(EngineEvent.State)
    }
    override fun play() { intent = true; playing = !buffering; changes.trySend(EngineEvent.State) }
    override fun pause() { intent = false; playing = false; changes.trySend(EngineEvent.State) }
    override fun seekTo(position: Long) { this.position = position; changes.trySend(EngineEvent.Seek) }
    override fun selectAudio(id: String?) { audio = id }
    override fun selectText(id: String?) { subtitle = id }
    override fun release() { released = true; changes.close() }
}
