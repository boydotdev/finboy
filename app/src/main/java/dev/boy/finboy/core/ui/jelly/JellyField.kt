package dev.boy.finboy.core.ui.jelly

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.channels.Channel

/** Shared, normalized tilt and slosh. Read these values during drawing or layer placement. */
@Stable
class JellyField internal constructor(
    private val level: JellyMotionLevel,
    tilt: Offset = Offset.Zero,
    slosh: Offset = Offset.Zero,
) {
    var tilt by mutableStateOf(tilt)
        private set
    var slosh by mutableStateOf(slosh)
        private set

    internal val physics = JellyPhysics(level)
    internal val wake = Channel<Unit>(Channel.CONFLATED)
    internal var resumed = false

    /** Nudges the shared slosh spring. Each component is clamped to −1…1. */
    fun kick(impulse: Offset) {
        if (!resumed || level != JellyMotionLevel.Lively) return
        physics.kick(impulse.x, impulse.y)
        wakeIfMoving()
    }

    internal fun wakeIfMoving() {
        if (!physics.atRest) wake.trySend(Unit)
    }

    internal fun publish() {
        tilt = Offset(physics.tiltX, physics.tiltY)
        slosh = Offset(physics.sloshX, physics.sloshY)
    }

    /** Creates a deterministic, sensor-free field for previews, screenshots and tests. */
    companion object {
        fun fixed(tilt: Offset = Offset.Zero, slosh: Offset = Offset.Zero): JellyField =
            JellyField(JellyMotionLevel.Still, tilt.normalized(), slosh.normalized())

        private fun Offset.normalized() =
            if (x.isFinite() && y.isFinite()) Offset(x.coerceIn(-1f, 1f), y.coerceIn(-1f, 1f))
            else Offset.Zero
    }
}

val LocalJellyField = compositionLocalOf { JellyField.fixed() }

internal val isRobolectric: Boolean get() = Build.FINGERPRINT == "robolectric"

/** Creates one field for the host. Provide it through [LocalJellyField] above the app's surfaces. */
@Composable
fun rememberJellyField(tiltEnabled: Boolean = LocalJellyTiltEnabled.current): JellyField {
    val level = jellyMotionLevel()
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val field = remember(level, tiltEnabled, lifecycle, view) { JellyField(level) }
    LaunchedEffect(field, context) {
        if (level == JellyMotionLevel.Still) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            field.resumed = true
            val sensors = if (tiltEnabled && !isRobolectric) {
                registerFieldSensors(context, field, level) { view.display?.rotation ?: Surface.ROTATION_0 }
            } else null
            try {
                while (true) {
                    field.wake.receive()
                    if (field.physics.atRest) continue
                    var last = withFrameNanos { it }
                    while (!field.physics.atRest) {
                        val now = withFrameNanos { it }
                        field.physics.step((now - last) / 1_000_000_000f)
                        field.publish()
                        last = now
                    }
                }
            } finally {
                sensors?.close()
                field.resumed = false
                field.physics.reset()
                field.publish()
            }
        }
    }
    return field
}

private fun registerFieldSensors(
    context: Context,
    field: JellyField,
    level: JellyMotionLevel,
    rotation: () -> Int,
): AutoCloseable? {
    val manager = context.getSystemService(SensorManager::class.java) ?: return null
    val gravitySensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
    val linearSensor = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    val physics = field.physics
    val listener = object : SensorEventListener {
        private var lastRotation = -1
        private var lastSample = 0L
        private var gravityX = 0f
        private var gravityY = 0f

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

        override fun onSensorChanged(event: SensorEvent) {
            val x = event.values[0]
            val y = event.values[1]
            val displayRotation = rotation()
            val screenX: Float
            val screenY: Float
            when (displayRotation) {
                Surface.ROTATION_90 -> { screenX = -y; screenY = -x }
                Surface.ROTATION_180 -> { screenX = -x; screenY = y }
                Surface.ROTATION_270 -> { screenX = y; screenY = x }
                else -> { screenX = x; screenY = -y }
            }
            if (lastRotation != displayRotation) {
                physics.reset()
                field.publish()
                lastSample = 0L
                lastRotation = displayRotation
            }
            when (event.sensor.type) {
                Sensor.TYPE_GRAVITY -> physics.gravity(screenX / EarthGravity, screenY / EarthGravity)
                Sensor.TYPE_LINEAR_ACCELERATION -> physics.acceleration(-screenX, -screenY)
                Sensor.TYPE_ACCELEROMETER -> {
                    val dt = ((event.timestamp - lastSample) / 1_000_000_000f).coerceIn(0f, 0.12f)
                    val weight = if (lastSample == 0L) 1f else dt / (0.24f + dt)
                    gravityX += weight * (screenX - gravityX)
                    gravityY += weight * (screenY - gravityY)
                    lastSample = event.timestamp
                    physics.gravity(gravityX / EarthGravity, gravityY / EarthGravity)
                    physics.acceleration(gravityX - screenX, gravityY - screenY)
                }
            }
            field.wakeIfMoving()
        }
    }

    fun register(sensor: Sensor?): Boolean = sensor != null && runCatching {
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
    }.getOrDefault(false)

    val gravityReady = register(gravitySensor)
    val linearReady = level == JellyMotionLevel.Calm || (gravityReady && register(linearSensor))
    if (!gravityReady || !linearReady) {
        manager.unregisterListener(listener)
        if (!register(manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER))) return null
    }
    return AutoCloseable { manager.unregisterListener(listener) }
}

private const val EarthGravity = SensorManager.GRAVITY_EARTH

/** Translates the whole element with the field's slosh, leaving its measured bounds intact. */
fun Modifier.jellySlosh(amplitude: Dp, rotationDegrees: Float = 0f): Modifier = composed {
    if (jellyMotionLevel() != JellyMotionLevel.Lively) return@composed Modifier
    val field = LocalJellyField.current
    Modifier.graphicsLayer {
        val slosh = field.slosh
        translationX = slosh.x * amplitude.toPx()
        translationY = slosh.y * amplitude.toPx()
        rotationZ = slosh.x * rotationDegrees
    }
}

/** Translates a decorative layer in response to tilt. */
fun Modifier.tiltParallax(amplitude: Dp): Modifier = composed {
    if (jellyMotionLevel() == JellyMotionLevel.Still || !LocalJellyTiltEnabled.current) return@composed Modifier
    val field = LocalJellyField.current
    Modifier.graphicsLayer {
        val tilt = field.tilt
        translationX = tilt.x * amplitude.toPx()
        translationY = tilt.y * amplitude.toPx()
    }
}
