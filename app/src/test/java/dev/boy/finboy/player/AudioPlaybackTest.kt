package dev.boy.finboy.player

import dev.boy.finboy.core.api.*
import dev.boy.finboy.core.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlaybackTest {
    @get:Rule val tmp = TemporaryFolder()
    @Test fun sleepSeeksMetadataAndIdempotentStop() = runTest {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            val e = FakePlayerEngine()
            val services = mutableListOf<Boolean>()
            val playback = AudioPlayback(backgroundScope, { e }, { testScheduler.currentTime },
                { services += it }, { fail(it) })
            val owner = g.outbox.bindToCurrentAccount()
            val q = ReportQueue(backgroundScope, StandardTestDispatcher(testScheduler)) { fail("Report failed") }
            val song = movie.copy(type = "Audio", artists = listOf("Synthetic artist"), userData = UserData(90_000_000))
            val p = PlaybackPlan(song, PlaybackSourceKind.LOCAL_FILE, "local", owner.accountKey, artworkUri = "file:///cover")
            playback.play({ p }) { plan -> PlaybackReporter(plan, g.repo(), owner, q, { false }, g.outbox::flushPending,
                g.library::updateLocalProgress, { testScheduler.currentTime }) }
            runCurrent()
            val first = playback.nowPlayingAudio.value!!
            assertEquals(song, first.item)
            assertEquals(9000L, first.positionMs)
            assertTrue(first.isOffline && first.isPlaying)
            assertEquals(p.artworkUri, first.artworkUri)
            playback.seekAudioBy(-30_000)
            assertEquals(0L, e.position)
            playback.seekAudioBy(30_000)
            assertEquals(30_000L, e.position)
            playback.seekAudioTo(200_000)
            assertEquals(100_000L, e.position)
            playback.setSleepTimer(15)
            playback.setSleepTimer(null)
            assertNull(playback.nowPlayingAudio.value!!.sleepTimerEndsAtMillis)
            playback.setSleepTimer(1)
            assertEquals(60_000L, playback.nowPlayingAudio.value!!.sleepTimerEndsAtMillis)
            e.position = 40_000
            advanceTimeBy(1000); runCurrent()
            assertEquals(40_000L, playback.nowPlayingAudio.value!!.positionMs)
            advanceTimeBy(58_999); runCurrent()
            assertTrue(e.playing)
            advanceTimeBy(1); runCurrent()
            assertFalse(e.playing)
            assertNull(playback.nowPlayingAudio.value!!.sleepTimerEndsAtMillis)
            playback.toggleAudioPlayPause(); runCurrent()
            assertTrue(e.playing)
            playback.stopAudio(); playback.stopAudio()
            assertTrue(e.released)
            assertNull(playback.nowPlayingAudio.value)
            assertEquals(listOf(true, true, false), services)
            val done = CompletableDeferred<Unit>()
            q.submit { done.complete(Unit) }
            done.await()
            assertEquals(PlaybackEventKind.STOPPED, g.outbox.pending.value.last().kind)
            assertEquals(0, s.server.requestCount)
        } }
    }
    @Test fun replacingPendingAudioAndErrorsLeaveNoStalePlayer() = runTest {
        val errors = mutableListOf<String>()
        val gate = CompletableDeferred<PlaybackPlan>()
        val playback = AudioPlayback(backgroundScope, { error("Unexpected engine") }, { 0 }, {}, { errors += it })
        playback.play({ gate.await() }) { error("Unexpected reporter") }
        runCurrent()
        assertTrue(playback.audioBuffering.value)
        playback.play({ throw PlaybackUnavailableException(OFFLINE_MESSAGE) }) { error("Unexpected reporter") }
        runCurrent()
        assertEquals(listOf(OFFLINE_MESSAGE), errors)
        assertFalse(playback.audioBuffering.value)
        assertNull(playback.nowPlayingAudio.value)
    }
    @Test fun serviceStartsBeforeNegotiationAndDeniedStartLeavesNoPlayer() = runTest {
        val sequence = mutableListOf<String>()
        val playback = AudioPlayback(backgroundScope, { error("No engine before negotiation") }, { 0L },
            { sequence += if (it) "start" else "stop" }, { sequence += "error" })
        playback.play({ sequence += "resolve"; awaitCancellation() }) { error("No reporter") }
        assertEquals(listOf("start"), sequence)
        runCurrent()
        assertEquals(listOf("start", "resolve"), sequence)
        playback.stopAudio()
        assertEquals("stop", sequence.last())
        val denied = AudioPlayback(backgroundScope, { error("Denied") }, { 0L }, { throw IllegalStateException("denied") },
            { sequence += "denied" })
        denied.play({ error("Denied negotiation") }) { error("Denied reporter") }
        assertEquals("denied", sequence.last())
        assertFalse(denied.serviceStarted)
        assertNull(denied.nowPlayingAudio.value)
        assertFalse(denied.audioBuffering.value)
    }

    @Test fun resolvedAudioForAFormerOwnerNeverCreatesAnEngine() = runTest {
        var active = true
        val gate = CompletableDeferred<PlaybackPlan>()
        val services = mutableListOf<Boolean>()
        val playback = AudioPlayback(backgroundScope, { error("Former owner reached engine") }, { 0 }, services::add, { fail(it) })
        playback.play({ gate.await() }, "one", { active }) { error("Former owner reached reporter") }
        runCurrent()
        active = false
        gate.complete(PlaybackPlan(movie, PlaybackSourceKind.LOCAL_FILE, "file", "one"))
        runCurrent()
        assertEquals(listOf(true, false), services)
        assertNull(playback.nowPlayingAudio.value)
        assertNull(playback.owner)
    }

}
