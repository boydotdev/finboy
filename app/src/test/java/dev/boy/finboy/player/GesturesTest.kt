package dev.boy.finboy.player

import org.junit.Assert.*
import org.junit.Test

class GesturesTest {
    @Test fun dragTapAndHoldBoundaries() {
        val g = GestureReducer()
        assertEquals(.01f, g.drag(.25f, -1f, true), 0f)
        assertEquals(1f, g.drag(.6f, .6f, false), 0f)
        assertEquals(0f, g.drag(.1f, -.6f, false), 0f)
        assertEquals(-10, g.tap(0, .1f, 10).deltaSeconds)
        assertEquals(-20, g.tap(800, .1f, 10).deltaSeconds)
        assertEquals(10, g.tap(1601, .5f, 10).deltaSeconds)
        assertNull(g.hold(1.5f, false, PlayerSheet.NONE))
        assertNull(g.hold(1.5f, true, PlayerSheet.SPEED))
        assertEquals(2f, g.hold(1.5f, true, PlayerSheet.NONE))
        assertEquals(1.5f, g.release())
        assertNull(g.release())
    }
    @Test fun zoomCyclesAndSnapsRelativeToViewport() {
        val z = ZoomState().apply { videoAspect = 2f; viewAspect = 1f }
        z.cycle()
        assertEquals(2f, z.scale, 0f)
        z.cycle()
        assertEquals(1.5f, z.extraScale, 0f)
        z.cycle()
        z.pinch(1.04f); z.snap()
        assertEquals(ZoomMode.FIT, z.mode)
        z.pinch(2.08f); z.snap()
        assertEquals(ZoomMode.FILL, z.mode)
        z.pinch(3f); z.snap()
        assertEquals(ZoomMode.ZOOM, z.mode)
        assertEquals(4f, z.scale, 0f)
    }
}
