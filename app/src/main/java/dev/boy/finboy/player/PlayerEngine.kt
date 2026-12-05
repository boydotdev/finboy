package dev.boy.finboy.player

import androidx.media3.common.Player
import kotlinx.coroutines.flow.Flow

internal sealed interface EngineEvent {
    data object State : EngineEvent
    data object Idle : EngineEvent
    data object Seek : EngineEvent
    data object Ended : EngineEvent
    data object Error : EngineEvent
    data class Size(val aspect: Float) : EngineEvent
    data object Tracks : EngineEvent
}
internal interface PlayerEngine {
    val player: Player?
    val events: Flow<EngineEvent>
    val position: Long
    val duration: Long
    val buffered: Long
    val playing: Boolean
    val readyToPlay: Boolean
    val buffering: Boolean
    val prepared: Boolean
    val seekable: Boolean
    val audioTracks: List<TrackOption> get() = emptyList()
    val textTracks: List<TrackOption> get() = emptyList()
    var speed: Float
    var volume: Float
    fun load(plan: PlaybackPlan, startMs: Long, playWhenReady: Boolean)
    fun play()
    fun pause()
    fun seekTo(position: Long)
    fun selectAudio(id: String?)
    fun selectText(id: String?)
    fun release()
}
