package dev.boy.finboy.core.ui.jelly

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/** Fixed-step integration and pose adaptation without Android or Compose dependencies. */
internal class JellyPhysics(private val level: JellyMotionLevel) {
    var tiltX = 0f
        private set
    var tiltY = 0f
        private set
    var sloshX = 0f
        private set
    var sloshY = 0f
        private set

    private var seeded = false
    private var gravityX = 0f
    private var gravityY = 0f
    private var restX = 0f
    private var restY = 0f
    private var velocityX = 0f
    private var velocityY = 0f
    private var accelerationX = 0f
    private var accelerationY = 0f

    val atRest: Boolean
        get() = abs(tiltX) < Epsilon && abs(tiltY) < Epsilon &&
            abs(gravityX - restX) < Epsilon && abs(gravityY - restY) < Epsilon &&
            abs(sloshX) < Epsilon && abs(sloshY) < Epsilon &&
            abs(velocityX) < Epsilon && abs(velocityY) < Epsilon &&
            abs(accelerationX) < Epsilon && abs(accelerationY) < Epsilon

    /** Axes are in display coordinates, in fractions of Earth's gravity. */
    fun gravity(x: Float, y: Float) {
        if (level == JellyMotionLevel.Still || !x.isFinite() || !y.isFinite()) return
        val nextX = asin(x.coerceIn(-1f, 1f))
        val nextY = asin(y.coerceIn(-1f, 1f))
        // Use a wider wake threshold than the settle threshold to reject gravity jitter.
        if (seeded && atRest && abs(nextX - restX) < WakeTilt && abs(nextY - restY) < WakeTilt) return
        gravityX = nextX
        gravityY = nextY
        if (!seeded) {
            restX = gravityX
            restY = gravityY
            seeded = true
        }
    }

    /** Axes are in display coordinates, in m/s². */
    fun acceleration(x: Float, y: Float) {
        if (level != JellyMotionLevel.Lively || !x.isFinite() || !y.isFinite()) return
        accelerationX = sensorForce(x)
        accelerationY = sensorForce(y)
    }

    /** An impulse of 1 is a visible but restrained flick. */
    fun kick(x: Float, y: Float) {
        if (level != JellyMotionLevel.Lively || !x.isFinite() || !y.isFinite()) return
        velocityX = (velocityX + x.coerceIn(-1f, 1f) * 8f).coerceIn(-16f, 16f)
        velocityY = (velocityY + y.coerceIn(-1f, 1f) * 8f).coerceIn(-16f, 16f)
    }

    fun step(seconds: Float) {
        if (!seconds.isFinite() || seconds <= 0f) return
        var remaining = min(seconds, 0.064f)
        while (remaining > 0f) {
            val dt = min(remaining, 1f / 120f)
            remaining -= dt
            val restBlend = 1f - exp(-dt / 2.4f)
            val tiltBlend = 1f - exp(-dt / 0.09f)
            restX += (gravityX - restX) * restBlend
            restY += (gravityY - restY) * restBlend
            tiltX += (((gravityX - restX) / FullTilt).coerceIn(-1f, 1f) - tiltX) * tiltBlend
            tiltY += (((gravityY - restY) / FullTilt).coerceIn(-1f, 1f) - tiltY) * tiltBlend

            // Fresh sensor samples maintain the force. Stale input fades if events stop.
            val inputDecay = exp(-dt / 0.045f)
            accelerationX *= inputDecay
            accelerationY *= inputDecay
            velocityX += (-Stiffness * sloshX - Damping * velocityX + accelerationX) * dt
            velocityY += (-Stiffness * sloshY - Damping * velocityY + accelerationY) * dt
            sloshX = (sloshX + velocityX * dt).coerceIn(-1f, 1f)
            sloshY = (sloshY + velocityY * dt).coerceIn(-1f, 1f)
        }
        if (atRest) settle()
    }

    fun reset() {
        seeded = false
        settle()
    }

    private fun sensorForce(value: Float): Float {
        // Ignore sensor noise when the phone is resting on a table or held at a steady angle.
        val magnitude = (abs(value).coerceAtMost(18f) - 0.14f).coerceAtLeast(0f)
        return magnitude * if (value < 0f) -6f else 6f
    }

    private fun settle() {
        restX = gravityX
        restY = gravityY
        tiltX = 0f
        tiltY = 0f
        sloshX = 0f
        sloshY = 0f
        velocityX = 0f
        velocityY = 0f
        accelerationX = 0f
        accelerationY = 0f
    }

    private companion object {
        const val Epsilon = 0.002f
        const val WakeTilt = 0.008f
        const val FullTilt = 0.4363323f // 25 degrees
        const val Stiffness = 110f
        val Damping = 2f * 0.32f * sqrt(Stiffness)
    }
}
