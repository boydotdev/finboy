package dev.boy.finboy.player

import dev.boy.finboy.core.api.MediaSegment
import org.junit.Assert.*
import org.junit.Test

class SkipSegmentsTest {
    @Test fun ticksVisibilityDismissalAndMarkers() {
        val kinds = listOf("Intro", "Recap", "Outro", "Preview", "Commercial")
        for ((i, type) in kinds.withIndex()) {
            val s = SkipSegments(listOf(MediaSegment(type = type, startTicks = 10_000_000, endTicks = 80_000_000),
                MediaSegment(type = "Intro", startTicks = 100_000_000, endTicks = 110_000_000)))
            assertNull(s.promptAt(999))
            assertEquals(SkipPrompt(SkipKind.entries[i], 8000), s.promptAt(1000))
            assertNull(s.promptAt(7000))
            assertNull(s.promptAt(11000))
            assertNull(s.promptAt(1000, setOf(8000)))
            assertEquals(SegmentMarker(SkipKind.entries[i], .1f, .8f), s.markers(10000).single())
        }
    }
}
