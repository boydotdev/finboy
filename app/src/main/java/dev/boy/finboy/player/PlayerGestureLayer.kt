package dev.boy.finboy.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import kotlin.math.abs

internal enum class PlayerDragDirection { UNDECIDED, VERTICAL, HORIZONTAL }

internal fun playerDragDirection(delta: Offset, slop: Float): PlayerDragDirection = when {
    delta.getDistance() <= slop -> PlayerDragDirection.UNDECIDED
    abs(delta.y) > abs(delta.x) -> PlayerDragDirection.VERTICAL
    else -> PlayerDragDirection.HORIZONTAL
}

internal fun playerTap(double: Boolean, x: Float, viewportWidth: Int): PlayerGesture =
    if (double) PlayerGesture.DoubleTap(viewportFraction(x, viewportWidth)) else PlayerGesture.Tap

internal fun playerVerticalDrag(startX: Float, deltaY: Float, width: Int, height: Int): PlayerGesture.VerticalDrag =
    PlayerGesture.VerticalDrag(viewportFraction(startX, width), -deltaY / height.coerceAtLeast(1))

internal fun playerPinch(scale: Float): PlayerGesture.Pinch? =
    scale.takeIf { it.isFinite() && it > 0f && it != 1f }?.let { PlayerGesture.Pinch(it) }

private fun viewportFraction(x: Float, width: Int): Float = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)

@Composable
internal fun PlayerGestureLayer(
    enabled: Boolean,
    controlsVisible: Boolean,
    onGesture: (PlayerGesture) -> Unit,
    modifier: Modifier = Modifier,
    onToggleControls: () -> Unit = { onGesture(PlayerGesture.Tap) },
) {
    val send by rememberUpdatedState(onGesture)
    val toggle by rememberUpdatedState(onToggleControls)
    val hold = remember { PlayerHoldGesture() }
    val gestures = if (enabled) {
        Modifier.semantics {
            role = Role.Button
            contentDescription = "Playback controls"
            onClick(if (controlsVisible) "Hide playback controls" else "Show playback controls") {
                toggle()
                true
            }
        }.pointerInput(Unit) {
            detectTapGestures(
                onTap = { send(playerTap(false, it.x, size.width)) },
                onDoubleTap = { send(playerTap(true, it.x, size.width)) },
                onLongPress = {
                    hold.active = true
                    send(PlayerGesture.LongPressStart)
                },
                onPress = {
                    try {
                        tryAwaitRelease()
                    } finally {
                        if (hold.active) {
                            hold.active = false
                            send(PlayerGesture.LongPressEnd)
                        }
                    }
                },
            )
        }.pointerInput(Unit) {
            // Inner detector consumes movement before the tap/hold detector handles the event.
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var direction = PlayerDragDirection.UNDECIDED
                var pinching = false
                var pinchChanged = false
                var previousY = down.position.y
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (hold.active || event.changes.none { it.pressed } || event.changes.any { it.isConsumed }) break
                        if (event.changes.count { it.pressed } >= 2 && !pinching) {
                            if (direction == PlayerDragDirection.VERTICAL) send(PlayerGesture.DragEnd)
                            direction = PlayerDragDirection.UNDECIDED
                            pinching = true
                        }
                        if (pinching) {
                            playerPinch(event.calculateZoom())?.let {
                                pinchChanged = true
                                send(it)
                            }
                            event.changes.forEach { it.consume() }
                        } else {
                            val change = event.changes.firstOrNull { it.id == down.id && it.pressed } ?: break
                            val position = change.position
                            if (direction == PlayerDragDirection.UNDECIDED) {
                                direction = playerDragDirection(position - down.position, viewConfiguration.touchSlop)
                            }
                            when (direction) {
                                PlayerDragDirection.VERTICAL -> {
                                    val deltaY = position.y - previousY
                                    if (deltaY != 0f) {
                                        send(playerVerticalDrag(down.position.x, deltaY, size.width, size.height))
                                        previousY = position.y
                                    }
                                    change.consume()
                                }
                                PlayerDragDirection.HORIZONTAL -> change.consume()
                                PlayerDragDirection.UNDECIDED -> Unit
                            }
                        }
                    }
                } finally {
                    if (pinchChanged) send(PlayerGesture.PinchEnd)
                    if (direction == PlayerDragDirection.VERTICAL) send(PlayerGesture.DragEnd)
                }
            }
        }
    } else Modifier
    Box(modifier.then(gestures))
}

private class PlayerHoldGesture(var active: Boolean = false)
