package dev.boy.finboy.player

import dev.boy.finboy.core.api.*
import dev.boy.finboy.core.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackReporterTest {
    @get:Rule val temp = TemporaryFolder()

    private fun TestScope.reporter(g: PlayerGraph, queue: ReportQueue, transcode: Boolean = false): PlaybackReporter {
        val recorder = g.outbox.bindToCurrentAccount()
        val p = PlaybackPlan(movie, if (transcode) PlaybackSourceKind.REMOTE_HLS else PlaybackSourceKind.LOCAL_FILE,
            "media", recorder.accountKey, playSessionId = if (transcode) "session" else null, mediaSourceId = "source",
            playMethod = if (transcode) "Transcode" else "DirectPlay", selectedAudioIndex = 2, selectedSubtitleIndex = -1)
        return PlaybackReporter(p, g.repo(), recorder, queue, { g.outbox.pending.value.any { it.accountKey == recorder.accountKey && it.terminalStatusCode == null } },
            g.outbox::flushPending, g.library::updateLocalProgress, { testScheduler.currentTime })
    }
    private fun TestScope.queue() = ReportQueue(backgroundScope, Dispatchers.IO) { fail("Persistence failure") }
    private suspend fun ReportQueue.drain() {
        val done = CompletableDeferred<Unit>()
        submit { done.complete(Unit) }
        done.await()
    }

    @Test fun liveTickerFieldsFinalStopAndEncodingCleanupAreOrdered() = runTest {
        FixtureServer().use { s -> PlayerGraph(temp.root, s).use { g ->
            g.connect()
            val q = queue()
            val r = reporter(g, q, true)
            s.enqueue(JellyfinJson.encodeToString(movie))
            g.library.itemDetail(movie.id)
            s.request()
            repeat(3) { s.enqueue() }; s.enqueue("{}"); s.enqueue()
            r.started(120, false)
            advanceTimeBy(9999)
            r.tick(9999, true)
            advanceTimeBy(1)
            r.tick(10_000, true)
            r.stopped(90_200, false)
            r.stopped(100_000, true)
            q.drain()
            val calls = List(5) { s.request() }
            assertEquals(listOf("/Sessions/Playing", "/Sessions/Playing/Progress", "/Sessions/Playing/Stopped", "/UserPlayedItems/movie-1", "/Videos/ActiveEncodings"),
                calls.map { it.requestUrl!!.encodedPath })
            val bodies = calls.take(3).map { JellyfinJson.decodeFromString<PlaybackReport>(it.body.readUtf8()) }
            assertEquals(listOf(1_200_000L, 100_000_000L, 902_000_000L), bodies.map { it.positionTicks })
            val start = bodies.first()
            assertEquals("session", start.playSessionId)
            assertEquals("source", start.mediaSourceId)
            assertEquals("Transcode", start.playMethod)
            assertEquals(2, start.audioStreamIndex)
            assertEquals(-1, start.subtitleStreamIndex)
            assertEquals(start.copy(positionTicks = 100_000_000L), bodies[1])
            assertEquals(start.copy(positionTicks = 902_000_000L, isPaused = true), bodies.last())
            assertTrue(g.outbox.pending.value.isEmpty())
            assertTrue(g.library.observeItem(movie.id).first()!!.userData.played)
        } }
    }
    @Test fun renegotiationReleasesOnlyTheOldEncodingAndReportsTheNewSession() = runTest {
        FixtureServer().use { s -> PlayerGraph(temp.root, s).use { g ->
            g.connect()
            val q = queue()
            val r = reporter(g, q, true)
            repeat(5) { s.enqueue() }
            r.started(4000, false)
            r.replace(r.plan.copy(playSessionId = "replacement", selectedAudioIndex = 4))
            r.progress(5000, true)
            r.stopped(6000, false)
            q.drain()
            assertEquals("/Sessions/Playing", s.request().path)
            assertEquals("session", s.request().requestUrl!!.queryParameter("playSessionId"))
            val progress = JellyfinJson.decodeFromString<PlaybackReport>(s.request().body.readUtf8())
            assertTrue(progress.isPaused)
            assertEquals("replacement", progress.playSessionId)
            assertEquals(4, progress.audioStreamIndex)
            assertEquals("/Sessions/Playing/Stopped", s.request().path)
            assertEquals("replacement", s.request().requestUrl!!.queryParameter("playSessionId"))
        } }
    }

    @Test fun encodingCleanupIgnoresTokensAndMalformedSessionIds() = runTest {
        FixtureServer().use { server -> PlayerGraph(temp.root, server).use { g ->
            g.connect()
            val repo = g.repo()
            val token = requireNotNull(g.auth.session.value).accessToken
            val invalid = listOf(token, "", "space inside", "tab\there", "del\u007f", "café", "a".repeat(129))
            repeat(invalid.size + 1) { server.enqueue() }
            for (id in invalid) repo.stopEncoding(id)
            assertEquals(0, server.server.requestCount)

            repo.stopEncoding("valid~session")
            val request = server.request()
            assertEquals("DELETE", request.method)
            assertEquals("/Videos/ActiveEncodings", request.requestUrl!!.encodedPath)
            assertEquals("valid~session", request.requestUrl!!.queryParameter("playSessionId"))
        } }
    }

    @Test fun downloadedPlaybackStartsLiveAndFailedStoppedIsDurable() = runTest {
        FixtureServer().use { s -> PlayerGraph(temp.root, s).use { g ->
            g.connect()
            val q = queue()
            val r = reporter(g, q)
            s.enqueue(); s.enqueue("", 503); s.enqueue("", 503)
            r.started(0, false)
            r.stopped(90_000, false)
            q.drain()
            val start = JellyfinJson.decodeFromString<PlaybackReport>(s.request().body.readUtf8())
            assertNull(start.playSessionId)
            assertEquals("DirectPlay", start.playMethod)
            assertTrue(g.outbox.pending.value.single().completed)
            assertEquals(PlaybackEventKind.STOPPED, g.outbox.pending.value.single().kind)
        } }
    }

    @Test fun firstFailureSwitchesPermanentlyAndNeverReplaysStaleProgressAfterStop() = runTest {
        FixtureServer().use { s -> PlayerGraph(temp.root, s).use { g ->
            g.connect()
            val q = queue()
            val r = reporter(g, q)
            s.enqueue(); s.enqueue("", 503); s.enqueue("", 503)
            r.started(0, false); r.progress(1000, false)
            q.drain()
            assertEquals(10_000_000L, g.outbox.pending.value.single().positionTicks)
            s.enqueue(); s.enqueue(); s.enqueue()
            r.progress(2000, true); r.stopped(3000, false)
            q.drain()
            val calls = List(5) { s.request() }
            assertEquals(listOf("/Sessions/Playing", "/Sessions/Playing/Progress", "/Sessions/Playing/Progress",
                "/Sessions/Playing/Progress", "/Sessions/Playing/Stopped"), calls.map { it.path })
            val liveProgress = JellyfinJson.decodeFromString<PlaybackReport>(calls[1].body.readUtf8())
            val replayedProgress = JellyfinJson.decodeFromString<PlaybackReport>(calls[2].body.readUtf8())
            assertEquals(liveProgress, replayedProgress)
            val last = JellyfinJson.decodeFromString<PlaybackReport>(calls.last().body.readUtf8())
            assertEquals("source", last.mediaSourceId)
            assertEquals(2, last.audioStreamIndex)
            assertEquals(-1, last.subtitleStreamIndex)
            assertEquals(30_000_000L, last.positionTicks)
            assertTrue(g.outbox.pending.value.isEmpty())
            g.outbox.flushPending()
            assertEquals(5, s.server.requestCount)
        } }
    }
    @Test fun preexistingPendingForOwnerForcesOutboxFromStart() = runTest {
        FixtureServer().use { s -> PlayerGraph(temp.root, s).use { g ->
            g.connect()
            g.outbox.recordStopped("old", 1, false)
            val q = queue()
            val r = reporter(g, q)
            repeat(3) { s.enqueue() }
            r.started(5000, false)
            r.stopped(6000, false)
            q.drain()
            assertEquals(listOf("/Sessions/Playing/Stopped", "/Sessions/Playing/Progress", "/Sessions/Playing/Stopped"),
                List(3) { s.request().path })
        } }
    }
    @Test fun offlineEventsRemainBoundAcrossAccountChange() = runTest {
        FixtureServer().use { s -> PlayerGraph(temp.root, s).use { g ->
            g.connect()
            val owner = g.auth.session.value!!.accountKey
            val q = queue()
            val r = reporter(g, q)
            g.connect("second-user")
            assertNotEquals(owner, g.auth.session.value!!.accountKey)
            r.started(1000, false); r.progress(8000, true); r.stopped(90_000, false)
            q.drain()
            val pending = g.outbox.pending.value
            assertEquals(2, pending.size)
            assertTrue(pending.all { it.accountKey == owner })
            assertTrue(pending.last().completed)
            assertEquals(0, s.server.requestCount)
        } }
    }
    @Test fun stalledLiveProgressAndFlushReleaseTheFifoAtTheirDeadlines() = runTest {
        FixtureServer().use { server -> PlayerGraph(temp.root, server).use { g ->
            val owner = g.outbox.bindToCurrentAccount()
            val repo = object : PlayerRepository by g.repo() {
                override fun isOnline() = true
                override suspend fun reportStart(report: PlaybackReport) = true
                override suspend fun reportProgress(report: PlaybackReport): Boolean = awaitCancellation()
            }
            val recorded = mutableListOf<String>()
            val recorder = object : PlaybackProgressRecorder by owner {
                override suspend fun recordProgress(itemId: String, posTicks: Long, isPaused: Boolean, context: PlaybackReportContext?) {
                    recorded += "progress"
                }
                override suspend fun recordStopped(itemId: String, posTicks: Long, completed: Boolean, context: PlaybackReportContext?) {
                    recorded += "stop"
                }
            }
            val q = ReportQueue(backgroundScope, StandardTestDispatcher(testScheduler)) { fail("Failed report") }
            val r = PlaybackReporter(PlaybackPlan(movie, PlaybackSourceKind.LOCAL_FILE, "file", owner.accountKey),
                repo, recorder, q, { false }, { awaitCancellation() }, { _, _, _, _ -> }, { testScheduler.currentTime })
            r.started(0, false); r.progress(20_000, false); r.stopped(30_000, false)
            q.submit { recorded += "done" }
            advanceTimeBy(7999); runCurrent()
            assertTrue(recorded.isEmpty())
            advanceTimeBy(1); runCurrent()
            assertEquals(listOf("progress"), recorded)
            advanceTimeBy(10_000); runCurrent()
            assertEquals(listOf("progress", "stop"), recorded)
            advanceTimeBy(10_000); runCurrent()
            assertEquals(listOf("progress", "stop", "done"), recorded)
        } }
    }

}
