package dev.boy.finboy.core.ui.jelly

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import dev.boy.finboy.core.ui.LocalReduceMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Lively adds ambient animation and slosh. Calm keeps direct feedback and tilt lighting. */
@kotlinx.serialization.Serializable
enum class JellyMotionLevel { Lively, Calm, Still }

val LocalJellyMotionLevel = compositionLocalOf { JellyMotionLevel.Lively }
val LocalJellyTiltEnabled = compositionLocalOf { true }

/** The system accessibility preference takes precedence over the selected motion level. */
fun resolveJellyMotionLevel(level: JellyMotionLevel, reduceMotion: Boolean): JellyMotionLevel =
    if (reduceMotion) JellyMotionLevel.Still else level

@Composable
@ReadOnlyComposable
internal fun jellyMotionLevel(): JellyMotionLevel =
    resolveJellyMotionLevel(LocalJellyMotionLevel.current, LocalReduceMotion.current)

/** Shared spring curves. Generic forms support sizes and positions as well as floats. */
object JellyMotion {
    val Wobble: SpringSpec<Float> = wobble()
    val Bounce: SpringSpec<Float> = bounce()
    val Snap: SpringSpec<Float> = snap()
    val Goo: SpringSpec<Float> = goo()
    val Float: SpringSpec<Float> = floating()

    fun <T> wobble(): SpringSpec<T> = spring(dampingRatio = 0.50f, stiffness = 260f)
    fun <T> bounce(): SpringSpec<T> = spring(dampingRatio = 0.65f, stiffness = 500f)
    fun <T> snap(): SpringSpec<T> = spring(dampingRatio = 0.88f, stiffness = 950f)
    fun <T> goo(): SpringSpec<T> = spring(dampingRatio = 0.85f, stiffness = 280f)
    fun <T> floating(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 40f)
}

/** Soft suits rows, Medium suits posters and chips, and Deep suits action buttons. */
enum class JellyDepth(internal val spread: Float, internal val squash: Float) {
    Soft(0.009f, 0.015f),
    Medium(0.016f, 0.025f),
    Deep(0.025f, 0.04f),
}

/** Deforms a layer around the press position reported by the control's own interaction source. */
fun Modifier.jelly(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    depth: JellyDepth = JellyDepth.Medium,
    round: Boolean = false,
): Modifier = jellyPress(interactionSource, enabled, depth, round)

internal fun Modifier.jellyPress(
    source: InteractionSource,
    enabled: Boolean,
    depth: JellyDepth,
    round: Boolean,
    squash: Float = depth.squash,
    hapticOnRelease: Boolean = depth == JellyDepth.Deep,
    spring: SpringSpec<Float> = if (depth == JellyDepth.Deep) JellyMotion.Bounce else JellyMotion.Snap,
): Modifier = composed {
    if (!enabled) return@composed Modifier
    val haptics = rememberJellyHaptics()
    if (jellyMotionLevel() == JellyMotionLevel.Still) {
        if (hapticOnRelease) {
            LaunchedEffect(source, haptics) {
                source.interactions.collect { if (it is PressInteraction.Release) haptics.tick() }
            }
        }
        return@composed Modifier
    }
    val horizontal = remember { Animatable(1f, visibilityThreshold = 0.0005f) }
    val vertical = remember { Animatable(1f, visibilityThreshold = 0.0005f) }
    val origin = remember { mutableStateOf(Offset.Unspecified) }
    LaunchedEffect(source, depth, round, squash, haptics, hapticOnRelease, spring) {
        horizontal.snapTo(1f)
        vertical.snapTo(1f)
        val presses = mutableListOf<PressInteraction.Press>()
        var xJob: Job? = null
        var yJob: Job? = null
        val circleScale = 1f - squash
        val pressedX = if (round) circleScale else 1f + depth.spread
        val pressedY = if (round) circleScale else 1f - squash
        fun deform(
            x: Float, y: Float,
            velocityX: Float = horizontal.velocity,
            velocityY: Float = vertical.velocity,
        ) {
            xJob?.cancel()
            yJob?.cancel()
            xJob = launch { horizontal.animateTo(x, spring, initialVelocity = velocityX) }
            yJob = launch { vertical.animateTo(y, spring, initialVelocity = velocityY) }
        }
        source.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    presses.add(interaction)
                    if (presses.size == 1) {
                        origin.value = interaction.pressPosition
                        deform(pressedX, pressedY)
                    }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    val press = when (interaction) {
                        is PressInteraction.Release -> interaction.press
                        is PressInteraction.Cancel -> interaction.press
                        else -> error("Expected a terminal press interaction")
                    }
                    if (presses.remove(press) && presses.isEmpty()) {
                        val released = interaction is PressInteraction.Release
                        if (hapticOnRelease && released) haptics.tick()
                        // A quick tap may send down and up before the first spring frame.
                        val quickTap = released && abs(vertical.value - 1f) < 0.004f
                        deform(
                            1f, 1f,
                            if (quickTap) (pressedX - 1f) * 18f else horizontal.velocity,
                            if (quickTap) (pressedY - 1f) * 18f else vertical.velocity,
                        )
                    }
                }
            }
        }
    }
    Modifier.graphicsLayer {
        val point = origin.value
        transformOrigin = if (point == Offset.Unspecified || size.width == 0f || size.height == 0f) {
            TransformOrigin.Center
        } else {
            TransformOrigin(
                (point.x / size.width).coerceIn(0f, 1f),
                (point.y / size.height).coerceIn(0f, 1f),
            )
        }
        scaleX = horizontal.value
        scaleY = vertical.value
    }
}

/** Observes an existing tap gesture without consuming pointer input. Scroll drags cancel the press. */
fun Modifier.jelly(
    enabled: Boolean = true,
    depth: JellyDepth = JellyDepth.Medium,
    round: Boolean = false,
): Modifier = pointerJellyPress(enabled, depth, round)

internal fun Modifier.pointerJellyPress(
    enabled: Boolean,
    depth: JellyDepth,
    round: Boolean = false,
    squash: Float = depth.squash,
): Modifier = composed {
    if (!enabled || jellyMotionLevel() == JellyMotionLevel.Still) return@composed Modifier
    val source = remember { MutableInteractionSource() }
    Modifier
        .jellyPress(source, enabled, depth, round, squash, hapticOnRelease = false)
        .pointerInput(source) {
            val scope = this
            coroutineScope {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val press = PressInteraction.Press(down.position)
                    var sent = false
                    var release = false
                    val delayJob = launch {
                        delay(80L)
                        sent = source.tryEmit(press)
                    }
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Final)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                release = true
                                break
                            }
                            if (change.isConsumed || (change.position - down.position).getDistance() >
                                scope.viewConfiguration.touchSlop
                            ) break
                        }
                    } finally {
                        delayJob.cancel()
                        if (release && !sent) sent = source.tryEmit(press)
                        if (sent) {
                            source.tryEmit(if (release) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                        }
                    }
                }
            }
        }
}

/** Tactile cues use device-tuned primitives when Android can play them as touch feedback. */
@Stable
class JellyHaptics internal constructor(
    private val feedback: HapticFeedback,
    private val view: View,
    private val vibrator: Vibrator?,
) {
    fun tick() = play(Tick, if (Build.VERSION.SDK_INT >= 34) HapticFeedbackType.SegmentTick else HapticFeedbackType.TextHandleMove)

    fun chapterDetent() = play(
        Detent,
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackType.SegmentFrequentTick else HapticFeedbackType.TextHandleMove,
    )

    fun toggle(on: Boolean) = play(
        if (on) Threshold else Tick,
        when {
            Build.VERSION.SDK_INT < 34 -> HapticFeedbackType.TextHandleMove
            on -> HapticFeedbackType.ToggleOn
            else -> HapticFeedbackType.ToggleOff
        },
    )

    fun confirm() = play(Thud, HapticFeedbackType.Confirm)

    fun threshold() = play(
        Threshold,
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackType.GestureThresholdActivate else HapticFeedbackType.LongPress,
    )

    fun reject() = feedback.performHapticFeedback(HapticFeedbackType.Reject)

    @Suppress("DEPRECATION") // Direct vibration must observe the user preference on older Android.
    private fun play(cue: Cue, fallback: HapticFeedbackType) {
        if (!view.isHapticFeedbackEnabled) return
        val device = vibrator
        if (device != null &&
            Settings.System.getInt(view.context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
        ) {
            val played = runCatching {
                if (!device.areAllPrimitivesSupported(cue.primitive)) return@runCatching false
                val effect = VibrationEffect.startComposition().addPrimitive(cue.primitive, cue.scale).compose()
                if (Build.VERSION.SDK_INT >= 33) {
                    device.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
                } else {
                    val sound = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .build()
                    device.vibrate(effect, sound)
                }
                true
            }.getOrDefault(false)
            if (played) return
        }
        feedback.performHapticFeedback(fallback)
    }

    private data class Cue(val primitive: Int, val scale: Float)

    private companion object {
        val Tick = Cue(Composition.PRIMITIVE_TICK, 0.35f)
        val Detent = Cue(Composition.PRIMITIVE_LOW_TICK, 0.52f)
        val Threshold = Cue(Composition.PRIMITIVE_CLICK, 0.62f)
        val Thud = Cue(Composition.PRIMITIVE_THUD, 0.72f)
    }
}

/** Returns haptics for deliberate gestures and state changes. */
@Composable
fun rememberJellyHaptics(): JellyHaptics {
    val feedback = LocalHapticFeedback.current
    val view = LocalView.current
    return remember(feedback, view) {
        val context = view.context
        val vibrator = if (!isRobolectric &&
            context.checkSelfPermission(Manifest.permission.VIBRATE) == PackageManager.PERMISSION_GRANTED
        ) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else null
        JellyHaptics(feedback, view, vibrator)
    }
}
