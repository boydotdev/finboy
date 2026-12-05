package dev.boy.finboy.player

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test

class PlayerGestureLayerTest {
    @Test fun singleTapAndDoubleTapResolveViewportSide() {
        assertEquals(PlayerGesture.Tap, playerTap(false, 80f, 400))
        assertEquals(PlayerGesture.DoubleTap(0.25f), playerTap(true, 100f, 400))
        assertEquals(PlayerGesture.DoubleTap(0.75f), playerTap(true, 300f, 400))
        assertEquals(PlayerGesture.DoubleTap(1f), playerTap(true, 500f, 400))
    }

    @Test fun verticalDragKeepsStartingSideAndNormalizesDirection() {
        assertEquals(PlayerDragDirection.UNDECIDED, playerDragDirection(Offset(3f, -4f), 8f))
        assertEquals(PlayerDragDirection.VERTICAL, playerDragDirection(Offset(3f, -15f), 8f))
        assertEquals(PlayerDragDirection.HORIZONTAL, playerDragDirection(Offset(15f, -3f), 8f))
        assertEquals(PlayerGesture.VerticalDrag(0.25f, 0.2f), playerVerticalDrag(100f, -160f, 400, 800))
        assertEquals(PlayerGesture.VerticalDrag(0.75f, -0.2f), playerVerticalDrag(300f, 160f, 400, 800))
    }

    @Test fun wideContentAutoRotatesAndAToggleRemainsManualForThatSession() {
        val landscape = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val portrait = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        val user = ActivityInfo.SCREEN_ORIENTATION_USER
        assertEquals(user, playerVideoOrientation(null))
        assertEquals(user, playerVideoOrientation(1.19f))
        assertEquals(landscape, playerVideoOrientation(1.2f))
        assertEquals(portrait, rotatedVideoOrientation(landscape, Configuration.ORIENTATION_LANDSCAPE))
        assertEquals(landscape, rotatedVideoOrientation(portrait, Configuration.ORIENTATION_LANDSCAPE))
        assertEquals(landscape, rotatedVideoOrientation(user, Configuration.ORIENTATION_PORTRAIT))
        assertEquals(portrait, rotatedVideoOrientation(user, Configuration.ORIENTATION_LANDSCAPE))
        assertEquals(portrait, playerVideoOrientation(1.8f, portrait))
    }

    @Test fun pinchEmitsIncrementalScaleAndIgnoresInvalidOrStationaryInput() {
        assertEquals(PlayerGesture.Pinch(1.25f), playerPinch(1.25f))
        assertEquals(PlayerGesture.Pinch(0.8f), playerPinch(0.8f))
        assertNull(playerPinch(1f))
        assertNull(playerPinch(Float.NaN))
        assertNull(playerPinch(0f))
    }
}
