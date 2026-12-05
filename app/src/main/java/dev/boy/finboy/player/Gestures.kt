package dev.boy.finboy.player

import android.content.Context
import android.media.AudioManager
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal interface VolumeControl { var level: Float }
internal class MusicVolume(context: Context) : VolumeControl {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val max get() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    override var level: Float
        get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        set(value) { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value.coerceIn(0f, 1f) * max).roundToInt(), 0) }
}
internal class GestureReducer {
    private var lastTap: Long? = null
    private var accumulated = 0
    private var previousSpeed: Float? = null
    fun drag(level: Float, delta: Float, brightness: Boolean) = (level + delta).coerceIn(if (brightness) 0.01f else 0f, 1f)
    fun tap(now: Long, x: Float, skip: Int): GestureFeedback.Seek {
        val delta = if (x < 0.5f) -skip else skip
        accumulated = if (lastTap?.let { now - it in 0..800 } == true) accumulated + delta else delta
        lastTap = now
        return GestureFeedback.Seek(accumulated)
    }
    fun hold(speed: Float, playing: Boolean, sheet: PlayerSheet): Float? {
        if (!playing || sheet != PlayerSheet.NONE || previousSpeed != null) return null
        previousSpeed = speed
        return 2f
    }
    fun release(): Float? = previousSpeed.also { previousSpeed = null }
}
internal class ZoomState {
    var videoAspect = 1f
    var viewAspect = 1f
    var mode = ZoomMode.FIT
        private set
    private val fill get() = max(videoAspect / viewAspect, viewAspect / videoAspect)
    var scale = 1f
        private set
    val extraScale get() = if (mode == ZoomMode.ZOOM) scale / fill else 1f
    fun pinch(factor: Float) {
        if (!factor.isFinite() || factor <= 0f) return
        scale = ((if (mode == ZoomMode.FILL) fill else scale) * factor).coerceIn(1f, 4f)
        mode = ZoomMode.ZOOM
    }
    fun snap() {
        when {
            scale <= 1.05f -> set(ZoomMode.FIT)
            abs(scale / fill - 1f) <= 0.06f -> set(ZoomMode.FILL)
            else -> mode = ZoomMode.ZOOM
        }
    }
    fun cycle() = set(ZoomMode.entries[(mode.ordinal + 1) % ZoomMode.entries.size])
    private fun set(next: ZoomMode) {
        mode = next
        scale = when (next) { ZoomMode.FIT -> 1f; ZoomMode.FILL -> fill; ZoomMode.ZOOM -> (1.5f * fill).coerceAtMost(4f) }
    }
}
