package dev.boy.finboy.core.ui.jelly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class JellyPhysicsTest {
    @Test
    fun shakeStaysBoundedAndSettlesAtZero() {
        val field = JellyPhysics(JellyMotionLevel.Lively)
        repeat(75) {
            field.acceleration(160f, -150f)
            field.step(Frame)
            assertTrue(abs(field.sloshX) <= 1f && abs(field.sloshY) <= 1f)
        }
        assertFalse(field.atRest)
        assertTrue(field.sloshX > 0.4f)
        assertTrue(field.sloshY < -0.4f)
        repeat(210) { field.step(Frame) }
        assertTrue(field.atRest)
        assertEquals(0f, field.sloshX)
        assertEquals(0f, field.sloshY)
    }

    @Test
    fun startsNeutralAtAnySteadyPoseAndAdaptsAfterTilting() {
        val field = JellyPhysics(JellyMotionLevel.Lively)
        field.gravity(-0.72f, 0.42f)
        assertTrue(field.atRest)
        field.gravity(0.62f, -0.47f)
        repeat(15) { field.step(Frame) }
        assertTrue(field.tiltX > 0.75f)
        assertTrue(field.tiltY < -0.75f)
        assertTrue(abs(field.tiltX) <= 1f && abs(field.tiltY) <= 1f)
        repeat(1300) { field.step(Frame) }
        assertTrue(field.atRest)
        assertEquals(0f, field.tiltX)
        assertEquals(0f, field.tiltY)
    }

    @Test
    fun kickOvershootsAndDecays() {
        val field = JellyPhysics(JellyMotionLevel.Lively)
        field.kick(1f, 0.5f)
        repeat(9) { field.step(Frame) }
        assertTrue(field.sloshX > 0.35f)
        assertTrue(field.sloshY > 0.15f)
        repeat(15) { field.step(Frame) }
        assertTrue(field.sloshX < 0f)
        repeat(175) { field.step(Frame) }
        assertTrue(field.atRest)
        assertEquals(0f, field.sloshX)
        assertEquals(0f, field.sloshY)
    }

    @Test
    fun stillIgnoresInputsAndCalmKeepsTilt() {
        for (level in listOf(JellyMotionLevel.Still, JellyMotionLevel.Calm)) {
            val field = JellyPhysics(level)
            field.gravity(0f, 0f)
            field.gravity(0.55f, -0.54f)
            field.acceleration(18f, 3f)
            field.kick(1f, 1f)
            repeat(20) { field.step(Frame) }
            assertEquals(0f, field.sloshX)
            assertEquals(0f, field.sloshY)
            if (level == JellyMotionLevel.Still) {
                assertTrue(field.atRest)
                assertEquals(0f, field.tiltX)
                assertEquals(0f, field.tiltY)
            } else {
                assertTrue(field.tiltX > 0.7f)
                assertTrue(field.tiltY < -0.7f)
            }
        }
    }

    @Test
    fun sensorNoiseAtAStablePoseDoesNotWakeTheSpring() {
        val field = JellyPhysics(JellyMotionLevel.Lively)
        field.gravity(0.31f, 0.48f)
        repeat(20) { sample ->
            val noise = if (sample % 2 == 0) 0.004f else -0.004f
            field.gravity(0.31f + noise, 0.48f - noise)
            field.acceleration(0.09f, -0.12f)
            assertTrue(field.atRest)
        }
        field.gravity(0.34f, 0.48f)
        assertFalse(field.atRest)
    }

    private companion object {
        const val Frame = 1f / 60f
    }
}
