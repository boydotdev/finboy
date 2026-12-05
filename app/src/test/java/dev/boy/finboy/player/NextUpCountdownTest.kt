package dev.boy.finboy.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NextUpCountdownTest {
    @Test fun tenSecondWindowRearmsAfterSeekAndDismissalLastsForItem() = runTest {
        val shown = mutableListOf<NextUpState?>()
        var advances = 0
        val timer = NextUpCountdown(this, { shown += it }, { advances++ })
        val c = NextCandidate(movie, true)
        timer.update(c, true, true)
        advanceTimeBy(5000); runCurrent()
        assertEquals(5, shown.last()?.secondsRemaining)
        timer.update(c, false, true)
        advanceTimeBy(10000); runCurrent()
        assertNull(shown.last())
        timer.update(c, true, true)
        advanceTimeBy(10000); runCurrent()
        assertEquals((10 downTo 0).toList(), shown.takeLast(11).map { it?.secondsRemaining })
        assertEquals(1, advances)
        timer.dismiss()
        timer.update(c, true, true)
        assertNull(shown.last())
        timer.reset()
        timer.update(c, true, false)
        assertNull(shown.last()!!.secondsRemaining)
        advanceTimeBy(20000)
        assertEquals(1, advances)
    }
}
