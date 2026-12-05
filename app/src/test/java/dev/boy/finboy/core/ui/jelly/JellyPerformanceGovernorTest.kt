package dev.boy.finboy.core.ui.jelly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyPerformanceGovernorTest {
    @Test fun resumeDiscardsWarmupAndPartialHistoryButKeepsTheTier() {
        val frames = Frames()
        frames.warmUp()
        frames.window(24)
        repeat(89) { assertFalse(frames.frame(24)) }

        frames.governor.resume()
        frames.warmUp()
        frames.window(24)
        assertEquals(JellyPerformanceTier.Full, frames.governor.tier)
        frames.window(24)
        assertEquals(JellyPerformanceTier.Reduced, frames.governor.tier)

        frames.governor.resume()
        frames.warmUp()
        repeat(4) { frames.window(8) }
        assertEquals(JellyPerformanceTier.Reduced, frames.governor.tier)
    }

    @Test fun quietPeriodsClearBothPartialSamplesAndTheSlowWindowStreak() {
        val frames = Frames()
        frames.warmUp()
        frames.window(30)
        repeat(89) { assertFalse(frames.frame(30)) }

        assertFalse(frames.frame(30, spacingMs = 101))
        repeat(88) { assertFalse(frames.frame(30)) }
        assertTrue(frames.frame(30))
        assertEquals(JellyPerformanceTier.Full, frames.governor.tier)
        frames.window(30)
        assertEquals(JellyPerformanceTier.Reduced, frames.governor.tier)
    }

    @Test fun lateJankCanDowngradeEitherTierAfterLongQuietPeriods() {
        val frames = Frames(refreshRate = 60f)
        frames.warmUp()
        repeat(10) { frames.window(9) }
        frames.pause(90_000)
        repeat(2) { frames.window(40) }
        assertEquals(JellyPerformanceTier.Reduced, frames.governor.tier)

        repeat(10) { frames.window(9) }
        frames.pause(90_000)
        repeat(2) { frames.window(40) }
        assertEquals(JellyPerformanceTier.Minimal, frames.governor.tier)
        frames.governor.resume()
        repeat(400) { assertFalse(frames.frame(9)) }
        assertEquals(JellyPerformanceTier.Minimal, frames.governor.tier)
    }

    @Test fun sparseButOnTimeRendersAndPipelinedFramesDoNotCountAsJank() {
        val frames = Frames(refreshRate = 120f)
        frames.warmUp()
        repeat(4) {
            repeat(89) { assertFalse(frames.frame(renderMs = 6, spacingMs = 33, deadlineMs = 8)) }
            assertTrue(frames.frame(renderMs = 6, spacingMs = 33, deadlineMs = 8))
            repeat(89) { assertFalse(frames.frame(renderMs = 17, spacingMs = 33, deadlineMs = 18)) }
            assertTrue(frames.frame(renderMs = 17, spacingMs = 33, deadlineMs = 18))
        }
        assertEquals(JellyPerformanceTier.Full, frames.governor.tier)
    }

    @Test fun slowTailNeedsMoreThanAQuarterAndMoreThanTwiceTheRefreshInterval() {
        val frames = Frames()
        frames.warmUp()
        repeat(2) {
            repeat(68) { frames.frame(10) }
            repeat(22) { frames.frame(30) }
        }
        repeat(2) {
            repeat(67) { frames.frame(10) }
            repeat(23) { frames.frame(20) }
        }
        assertEquals(JellyPerformanceTier.Full, frames.governor.tier)
        repeat(2) {
            repeat(67) { frames.frame(10) }
            repeat(23) { frames.frame(21) }
        }
        assertEquals(JellyPerformanceTier.Reduced, frames.governor.tier)
    }

    @Test fun displayModeSwitchStartsFreshWindowsAndUsesTheNewFrameBudget() {
        val frames = Frames(refreshRate = 120f)
        frames.warmUp()
        frames.window(17)
        frames.refreshRate = 60f
        repeat(2) { frames.window(17) }
        assertEquals(JellyPerformanceTier.Full, frames.governor.tier)
        frames.refreshRate = 120f
        frames.window(17)
        assertEquals(JellyPerformanceTier.Full, frames.governor.tier)
        frames.window(17)
        assertEquals(JellyPerformanceTier.Reduced, frames.governor.tier)
    }

    private class Frames(var refreshRate: Float = 100f) {
        val governor = JellyPerformanceGovernor()
        private var timeMs = 0L

        fun pause(ms: Long) {
            timeMs += ms
        }

        fun warmUp() {
            assertFalse(frame(renderMs = 30, spacingMs = 0))
            repeat(19) { assertFalse(frame(renderMs = 30, spacingMs = 100)) }
            assertFalse(frame(renderMs = 30, spacingMs = 99))
        }

        fun frame(renderMs: Long, spacingMs: Long = 32, deadlineMs: Long = -1): Boolean {
            pause(spacingMs)
            return governor.recordFrame(timeMs * 1_000_000L, renderMs * 1_000_000L, deadlineMs * 1_000_000L, refreshRate)
        }

        fun window(renderMs: Long) {
            repeat(89) { assertFalse(frame(renderMs)) }
            assertTrue(frame(renderMs))
        }
    }
}
