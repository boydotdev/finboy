package dev.boy.finboy.player

import dev.boy.finboy.core.api.*
import dev.boy.finboy.core.data.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class VideoPlayerSessionTest {
    @get:Rule val tmp = TemporaryFolder()

    internal class Remote(private val base: PlayerRepository) : PlayerRepository by base {
        var refused = false
        val requests = mutableListOf<PlaybackInfoRequest>()
        override fun isOnline() = true
        override fun ownerActive() = true
        override suspend fun item(itemId: String) = movie.copy(userData = UserData(playbackPositionTicks = 70_000_000))
        override suspend fun playbackInfo(itemId: String, request: PlaybackInfoRequest): PlaybackInfo {
            requests += request
            if (refused) return PlaybackInfo(errorCode = "Unavailable")
            return PlaybackInfo(listOf(MediaSourceInfo("source", supportsDirectPlay = true, transcodingUrl = "/master.m3u8",
                mediaStreams = listOf(MediaStream(1, "Audio", "aac"), MediaStream(2, "Subtitle", "webvtt"),
                    MediaStream(3, "Audio", "aac")))), "session")
        }
        override fun stream(item: MediaItem, sourceId: String?, session: String?) = "https://fixture.invalid/direct"
        override fun resolveUrl(path: String) = "https://fixture.invalid$path"
        override fun subtitle(itemId: String, source: String, index: Int) = "https://fixture.invalid/captions.vtt"
        override fun artwork(item: MediaItem): String? = null
        override suspend fun mediaSegments(itemId: String) = listOf(MediaSegment(type = "Intro", startTicks = 0, endTicks = 150_000_000))
        override suspend fun reportStart(report: PlaybackReport) = true
        override suspend fun reportProgress(report: PlaybackReport) = true
        override suspend fun reportStopped(report: PlaybackReport) = true
        override suspend fun stopEncoding(playSessionId: String) = Unit
    }
    private fun TestScope.session(g: PlayerGraph, repo: PlayerRepository, recorder: PlaybackProgressRecorder,
        e: FakePlayerEngine, q: ReportQueue, id: String = movie.id, at: Long? = null, startPlaying: Boolean = true,
        selection: VideoTrackSelection? = null, streamQuality: StreamQuality? = null): VideoPlayerSession {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return VideoPlayerSession(id, at, e, PlaybackSourceResolver(repo, g.downloads, dispatcher), repo,
            NextEpisodeResolver(repo, g.downloads, dispatcher), { p -> PlaybackReporter(p, repo, recorder, q,
                { g.outbox.pending.value.any { it.accountKey == recorder.accountKey && it.terminalStatusCode == null } },
                g.outbox::flushPending, g.library::updateLocalProgress, { testScheduler.currentTime }) },
            SettingsRepository(File(tmp.root, "settings")), object : VolumeControl { override var level = .5f },
            { testScheduler.currentTime }, dispatcher, startPlaying, selection, streamQuality)
    }
    private fun TestScope.queue() = ReportQueue(backgroundScope, StandardTestDispatcher(testScheduler)) { fail("Report failed") }
    private suspend fun ReportQueue.drain() {
        val done = CompletableDeferred<Unit>()
        submit { done.complete(Unit) }
        done.await()
    }
    @Test fun resumeQualityAndTextControlsPreserveStateAndHoldRestoresSpeed() = runTest {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            g.connect()
            val e = FakePlayerEngine()
            val q = queue()
            val repo = Remote(g.repo())
            SettingsRepository(File(tmp.root, "settings")).update { it.copy(defaultStreamQuality = StreamingQuality.HD_720) }
            val session = session(g, repo, g.outbox.bindToCurrentAccount(), e, q)
            try {
                runCurrent()
                assertEquals(StreamQuality.P720, e.loads.single().plan.quality)
                assertEquals(4_000_000, repo.requests.single().maxStreamingBitrate)
                assertEquals(7000L, e.position)
                session.actions.onSkipSegment()
                assertEquals(15000L, e.position)
                session.actions.onSelectSpeed(1.5f)
                session.onGesture(PlayerGesture.LongPressStart)
                assertEquals(2f, e.speed, 0f)
                session.onGesture(PlayerGesture.LongPressEnd)
                assertEquals(1.5f, e.speed, 0f)
                session.onGesture(PlayerGesture.DoubleTap(.8f)); session.onGesture(PlayerGesture.DoubleTap(.8f))
                assertEquals(GestureFeedback.Seek(20), session.state.value.gesture)
                assertEquals(35000L, e.position)
                session.actions.onSelectSubtitle("2")
                assertEquals("2", e.subtitle)
                session.actions.onSelectSubtitle(null)
                assertNull(e.subtitle)
                assertEquals(3, e.loads.size)
                assertEquals(1, repo.requests.size)
                assertTrue(e.loads.drop(1).all { it.at == 35_000L && it.play })
                session.actions.onTogglePlay()
                runCurrent()
                session.actions.onSelectQuality(StreamQuality.P480)
                runCurrent()
                assertEquals(35000L, e.loads.last().at)
                assertFalse(e.loads.last().play)
                session.actions.onSubtitleScale(1.5f)
                session.state.first { it.subtitleScale == 1.5f }
                assertEquals(1.5f, SettingsRepository(File(tmp.root, "settings")).settings.value.subtitleScale, 0f)
                assertEquals(1_800_000, repo.requests.last().maxStreamingBitrate)
                assertEquals(StreamQuality.P480, e.loads.last().plan.quality)
                assertEquals(PlaybackSourceKind.REMOTE_HLS, e.loads.last().plan.kind)
                session.actions.onTogglePlay()
                runCurrent()
                session.actions.onSelectQuality(StreamQuality.AUTO)
                runCurrent()
                assertTrue(e.loads.last().play)
                assertEquals(35_000L, e.loads.last().at)
                session.onHostBrightness(.4f)
                session.onGesture(PlayerGesture.VerticalDrag(.25f, .2f))
                assertEquals(.6f, session.brightnessOverride.value!!, .0001f)
                session.onGesture(PlayerGesture.VerticalDrag(.75f, -.3f))
                assertEquals(GestureFeedback.Volume(.5f - .3f), session.state.value.gesture)
                session.onGesture(PlayerGesture.DragEnd)
            } finally { session.close() }
            q.drain()
            assertTrue(e.released)
        } }
    }

    @Test fun publishesSortedChapterPointsWithinThePlaybackDuration() = runTest {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { graph ->
            graph.connect()
            val repository = object : PlayerRepository by Remote(graph.repo()) {
                override suspend fun item(itemId: String) = movie.copy(
                    chapters = listOf(
                        ChapterInfo("Later", 600_009_999), ChapterInfo("Opening", 0),
                        ChapterInfo("At end", movie.runTimeTicks!!), ChapterInfo("Invalid", -10_000),
                        ChapterInfo(null, 250_000_000), ChapterInfo("Beyond end", 1_100_000_000),
                    ),
                )
            }
            val engine = FakePlayerEngine()
            val reports = queue()
            val player = session(graph, repository, graph.outbox.bindToCurrentAccount(), engine, reports)
            try {
                runCurrent()
                assertEquals(listOf(ChapterMarker(25_000, null), ChapterMarker(60_000, "Later")), player.state.value.chapters)
                assertEquals(SkipKind.INTRO, player.state.value.segments.single().kind)

                engine.duration = 50_000
                engine.changes.send(EngineEvent.Seek)
                runCurrent()
                assertEquals(listOf(ChapterMarker(25_000, null)), player.state.value.chapters)
                player.actions.onToggleLock()
                assertTrue(player.state.value.controlsLocked)
                val position = engine.position
                player.onGesture(PlayerGesture.DoubleTap(0.75f))
                assertEquals(position, engine.position)
                player.actions.onToggleLock()
                assertFalse(player.state.value.controlsLocked)
            } finally {
                player.close()
            }
            reports.drain()
        } }
    }

    @Test fun launchTrackSelectionIsUsedInTheFirstNegotiation() = runTest {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            val repo = Remote(g.repo())
            val engine = FakePlayerEngine()
            val queue = queue()
            val selection = VideoTrackSelection("source", audioStreamIndex = 1, subtitleStreamIndex = -1)
            val handle = session(g, repo, g.outbox.bindToCurrentAccount(), engine, queue, selection = selection)
            try {
                runCurrent()
                val request = repo.requests.single()
                assertEquals(selection.mediaSourceId, request.mediaSourceId)
                assertEquals(selection.audioStreamIndex, request.audioStreamIndex)
                assertEquals(selection.subtitleStreamIndex, request.subtitleStreamIndex)
                val plan = engine.loads.single().plan
                assertEquals(-1, plan.selectedSubtitleIndex)
                assertNull(plan.selectedSidecar)
                assertEquals(selection, handle.restoreState().selection)
                assertEquals("source", handle.restoreState().selection?.mediaSourceId)
            } finally { handle.close() }
            queue.drain()
        } }
    }

    @Test fun hudTrackAndQualityChangesSurviveSessionRecreationIncludingSubtitlesOff() = runTest {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            val repo = Remote(g.repo())
            val recorder = g.outbox.bindToCurrentAccount()
            val queue = queue()
            val initial = session(g, repo, recorder, FakePlayerEngine(), queue)
            val chosen = try {
                runCurrent()
                initial.actions.onSelectAudio("3")
                runCurrent()
                initial.actions.onSelectSubtitle("2")
                initial.actions.onSelectQuality(StreamQuality.P480)
                runCurrent()
                initial.restoreState()
            } finally { initial.close() }
            assertEquals(VideoTrackSelection(audioStreamIndex = 3, subtitleStreamIndex = 2), chosen.selection)
            assertEquals(StreamQuality.P480, chosen.streamQuality)

            fun reopen(restore: VideoRestoreState, engine: FakePlayerEngine) = session(
                g, repo, recorder, engine, queue, restore.itemId, restore.positionMs, restore.playWhenReady,
                restore.selection, restore.streamQuality,
            )
            val withCaptions = FakePlayerEngine()
            val restored = reopen(chosen, withCaptions)
            val off = try {
                runCurrent()
                assertEquals(2, withCaptions.loads.single().plan.selectedSidecar?.streamIndex)
                restored.actions.onSelectSubtitle(null)
                restored.restoreState()
            } finally { restored.close() }
            assertEquals(-1, off.selection?.subtitleStreamIndex)

            val withoutCaptions = FakePlayerEngine()
            val restoredOff = reopen(off, withoutCaptions)
            try {
                runCurrent()
                val request = repo.requests.last()
                assertEquals(3, request.audioStreamIndex)
                assertEquals(-1, request.subtitleStreamIndex)
                assertEquals(StreamQuality.P480.maxBitrate, request.maxStreamingBitrate)
                assertNull(withoutCaptions.loads.single().plan.selectedSidecar)
                assertEquals(StreamQuality.P480, restoredOff.state.value.quality)
            } finally { restoredOff.close() }
            queue.drain()
        } }
    }

    @Test fun downloadedEpisodeKeepsDesiredQualityAndDropsItsTrackSelectionForTheNextStream() = runTest {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            val first = episode("first", 1, 1)
            val next = episode("next", 1, 2)
            g.downloads.add(first, tmp.newFile("episode.mp4").apply { writeText("fixture") })
            val remote = Remote(g.repo())
            val repo = object : PlayerRepository by remote {
                override suspend fun seasonEpisodes(seriesId: String, seasonId: String) = listOf(first, next)
                override suspend fun item(itemId: String) = next
            }
            SettingsRepository(File(tmp.root, "settings")).update { it.copy(defaultStreamQuality = StreamingQuality.SD_480) }
            val engine = FakePlayerEngine()
            val queue = queue()
            val handle = session(g, repo, g.outbox.bindToCurrentAccount(), engine, queue, first.id, 94_000,
                selection = VideoTrackSelection("download-source", audioStreamIndex = 3, subtitleStreamIndex = -1))
            try {
                runCurrent()
                assertTrue(engine.loads.single().plan.isOffline)
                assertTrue(remote.requests.isEmpty())
                assertEquals(next.name, handle.state.value.nextUp?.title)
                handle.actions.onPlayNext()
                runCurrent()
                assertEquals(next.id, handle.currentItemId())
                assertEquals(StreamQuality.P480, engine.loads.last().plan.quality)
                assertEquals(1_800_000, remote.requests.single().maxStreamingBitrate)
                assertNull(remote.requests.single().mediaSourceId)
                assertNull(remote.requests.single().audioStreamIndex)
                assertNull(remote.requests.single().subtitleStreamIndex)
                assertEquals(VideoTrackSelection(audioStreamIndex = 1, subtitleStreamIndex = -1), handle.restoreState().selection)
            } finally { handle.close() }
            queue.drain()
        } }
    }
    @Test fun hideDeadlineSheetsPausePipAndErrorRetry() = runTest {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            g.connect()
            val repo = Remote(g.repo()).apply { refused = true }
            val e = FakePlayerEngine()
            val q = queue()
            val session = session(g, repo, g.outbox.bindToCurrentAccount(), e, q)
            try {
                runCurrent()
                assertNotNull(session.state.value.error)
                repo.refused = false
                session.actions.onRetry()
                runCurrent()
                assertNull(session.state.value.error)
                advanceTimeBy(3499); runCurrent()
                assertTrue(session.state.value.controlsVisible)
                advanceTimeBy(1); runCurrent()
                assertFalse(session.state.value.controlsVisible)
                session.actions.onOpenSheet(PlayerSheet.SPEED)
                advanceTimeBy(8000); runCurrent()
                assertTrue(session.state.value.controlsVisible)
                session.actions.onDismissSheet()
                session.onPictureInPictureChanged(true); session.onHostStop()
                assertFalse(e.playing)
                assertTrue(session.restoreState().playWhenReady)
                session.onPictureInPictureChanged(false); session.onHostStop(); session.onHostStart()
                runCurrent() // Finish the cache-only validation before inspecting the returned card.
                assertFalse(e.playing)
                session.actions.onScrubEnd(52_000)
                runCurrent()
                e.changes.send(EngineEvent.Error)
                runCurrent()
                session.actions.onRetry()
                runCurrent()
                assertEquals(52_000L, e.loads.last().at)
            } finally { session.close() }
            q.drain()
        } }
    }

    @Test fun downloadedAutoAdvancePersistsCompletedStopWithZeroHttpRequests() = runTest {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            val first = episode("ep1", 1, 1)
            val next = episode("ep2", 1, 2)
            val file = tmp.newFile("index.m3u8").apply { writeText("#EXTM3U") }
            g.downloads.add(first, file); g.downloads.add(next, file)
            val q = queue()
            val e = FakePlayerEngine()
            val session = session(g, g.repo(), g.outbox.bindToCurrentAccount(), e, q, first.id, 90_000)
            try {
                runCurrent()
                assertEquals(10, session.state.value.nextUp?.secondsRemaining)
                assertTrue(session.state.value.nextUp!!.offline)
                session.onHostStop()
                advanceTimeBy(12_000); runCurrent()
                assertEquals(first.id, session.currentItemId())
                session.onHostStart()
                runCurrent() // Finish the cache-only validation before inspecting the returned card.
                assertFalse(e.playing)
                assertNull(session.state.value.nextUp!!.secondsRemaining)
                session.actions.onTogglePlay()
                runCurrent()
                advanceTimeBy(10_000); runCurrent()
                assertEquals(next.id, session.currentItemId())
                assertEquals(listOf(first.id, next.id), e.loads.map { it.plan.item.id })
                assertTrue(e.loads.all { it.plan.kind == PlaybackSourceKind.LOCAL_HLS })
            } finally { session.close(); session.close() }
            q.drain()
            assertTrue(g.outbox.pending.value.single { it.itemId == first.id && it.kind == PlaybackEventKind.STOPPED }.completed)
            assertEquals(0, s.server.requestCount)
        } }
    }
    @Test fun shortAndNearFinishedResumeStartAtZero() {
        assertEquals(0L, resumePosition(movie.copy(userData = UserData(49_990_000))))
        assertEquals(0L, resumePosition(movie.copy(userData = UserData(951_000_000))))
        assertEquals(95_000L, resumePosition(movie.copy(userData = UserData(950_000_000))))
    }
    @Test fun restoreIntentScrubCancellationAndCaptionRecoveryKeepThePlayhead() = runTest {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            val repo = Remote(g.repo())
            val q = queue()
            val e = FakePlayerEngine().apply { buffering = true }
            val handle = session(g, repo, g.outbox.bindToCurrentAccount(), e, q, startPlaying = false)
            try {
                assertEquals(VideoRestoreState(movie.id, null, false, repo.accountKey, streamQuality = StreamQuality.AUTO),
                    handle.restoreState())
                runCurrent()
                assertFalse(e.loads.single().play)
                handle.actions.onTogglePlay(); runCurrent()
                assertTrue(handle.state.value.playWhenReady)
                assertFalse(handle.state.value.isPlaying)
                handle.actions.onScrub(80_000)
                handle.actions.onScrubCancel()
                assertNull(handle.state.value.scrub)
                assertEquals(7000L, e.position)
                handle.actions.onSelectSubtitle("2")
                assertEquals("2", e.loads.last().plan.selectedSidecar?.id)
                e.position = 12345L
                e.changes.send(EngineEvent.Error); runCurrent()
                assertNull(handle.state.value.error)
                assertNull(e.loads.last().plan.selectedSidecar)
                assertFalse(handle.state.value.subtitleTracks.any { it.selected })
                assertEquals(12345L, e.loads.last().at)
                assertTrue(e.loads.last().play)
                assertEquals(1, repo.requests.size)
                e.audioTracks = listOf(TrackOption("native-audio-0", "eng"))
                e.textTracks = listOf(TrackOption("native-subtitle-0", "spa"))
                e.changes.send(EngineEvent.Tracks); runCurrent()
                handle.actions.onSelectAudio("native-audio-0")
                handle.actions.onSelectSubtitle("native-subtitle-0")
                assertEquals("native-audio-0", e.audio)
                assertEquals("native-subtitle-0", e.subtitle)
                assertEquals(1, repo.requests.size)
                e.changes.send(EngineEvent.Error); runCurrent()
                assertNotNull(handle.state.value.error)
            } finally { handle.close() }
            q.drain()
        } }
    }

    @Test fun hostStopDuringNegotiationPreservesExplicitStartAndIntentWithoutResuming() = runTest {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            val e = FakePlayerEngine()
            val q = queue()
            val repo = Remote(g.repo())
            val handle = session(g, repo, g.outbox.bindToCurrentAccount(), e, q, at = 23_000)
            try {
                handle.onHostStop(); handle.onHostStart()
                assertEquals(VideoRestoreState(movie.id, 23_000, true, repo.accountKey, streamQuality = StreamQuality.AUTO),
                    handle.restoreState())
                runCurrent()
                assertFalse(e.loads.single().play)
                assertTrue(handle.restoreState().playWhenReady)
                handle.actions.onTogglePlay(); runCurrent()
                handle.onControlsTimeout(8000)
                advanceTimeBy(7999); runCurrent(); assertTrue(handle.state.value.controlsVisible)
                advanceTimeBy(1); runCurrent(); assertFalse(handle.state.value.controlsVisible)
                handle.actions.onToggleControls()
                handle.onControlsTimeout(50)
                advanceTimeBy(3499); runCurrent(); assertTrue(handle.state.value.controlsVisible)
                advanceTimeBy(1); runCurrent(); assertFalse(handle.state.value.controlsVisible)
            } finally { handle.close() }
            q.drain()
        } }
    }

    @Test fun seekAfterEndStartsFreshReportingLifetimeAtChosenPosition() = runTest {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            g.downloads.add(movie, tmp.newFile("end.mp4").apply { writeText("media") })
            val q = queue()
            val e = FakePlayerEngine()
            val handle = session(g, g.repo(), g.outbox.bindToCurrentAccount(), e, q, startPlaying = false)
            try {
                runCurrent()
                e.position = movie.durationMs
                e.changes.send(EngineEvent.Ended); runCurrent()
                assertTrue(handle.state.value.hasEnded)
                handle.onGesture(PlayerGesture.DoubleTap(.25f)); runCurrent()
                assertFalse(handle.state.value.hasEnded)
                assertEquals(90_000L, e.position)
                assertFalse(e.loads.last().play)
                handle.actions.onScrubEnd(25_000)
                handle.actions.onTogglePlay(); runCurrent()
                assertTrue(e.readyToPlay)
                assertEquals(25_000L, e.position)
            } finally { handle.close() }
            q.drain()
            val stops = g.outbox.pending.value.filter { it.kind == PlaybackEventKind.STOPPED }
            assertEquals(listOf(true, false), stops.map { it.completed })
            assertEquals(250_000_000L, stops.last().positionTicks)
        } }
    }

    @Test fun remoteNextIsRevalidatedAtWindowEntryAndAgainBeforeAdvancing() = runTest {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            val one = episode("ep1", 1, 1).copy(seriesName = "Series")
            val two = episode("ep2", 1, 2).copy(seriesName = "Series")
            val three = episode("ep3", 1, 3).copy(seriesName = "Series")
            val file = tmp.newFile("show.mp4").apply { writeText("media") }
            g.downloads.add(one, file); g.downloads.add(three, file)
            var online = true
            val repo = object : PlayerRepository by Remote(g.repo()) {
                override fun isOnline() = online
                override suspend fun seasonEpisodes(seriesId: String, seasonId: String) = listOf(one, two, three)
                override suspend fun seriesSeasons(seriesId: String) = emptyList<MediaItem>()
            }
            val q = queue()
            val e = FakePlayerEngine()
            val h = session(g, repo, g.outbox.bindToCurrentAccount(), e, q, one.id)
            try {
                runCurrent()
                assertEquals("Series", h.state.value.title)
                assertEquals("S1 · E1 ${one.name}", h.state.value.subtitle)
                online = false
                h.actions.onScrubEnd(91_000); runCurrent()
                assertEquals("S1 E3 · Series", h.state.value.nextUp?.subtitle)
                g.downloads.media.remove(three.id)
                h.actions.onPlayNext(); runCurrent()
                assertNull(h.state.value.nextUp)
                assertEquals(one.id, h.currentItemId())
                g.downloads.add(three, file)
                h.actions.onScrubEnd(3000); runCurrent()
                h.actions.onScrubEnd(91_000); runCurrent()
                h.actions.onPlayNext(); runCurrent()
                assertEquals(three.id, h.currentItemId())
                assertEquals(0, server.server.requestCount)
            } finally { h.close() }
            q.drain()
        } }
    }

    @Test fun playNowRechecksDisplayedRemoteEpisodeBeforeItFinalizesTheCurrentItem() = runTest {
        FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { g ->
            val first = episode("one", 1, 1)
            val remote = episode("two", 1, 2)
            val local = episode("three", 1, 3)
            val file = tmp.newFile("episodes.mp4").apply { writeText("media") }
            g.downloads.add(first, file); g.downloads.add(local, file)
            var online = true
            val repo = object : PlayerRepository by Remote(g.repo()) {
                override fun isOnline() = online
                override suspend fun seasonEpisodes(seriesId: String, seasonId: String) = listOf(first, remote, local)
                override suspend fun seriesSeasons(seriesId: String) = emptyList<MediaItem>()
            }
            val queue = queue()
            val h = session(g, repo, g.outbox.bindToCurrentAccount(), FakePlayerEngine(), queue, first.id, 94_000)
            try {
                runCurrent()
                assertEquals(remote.name, h.state.value.nextUp?.title)
                online = false
                h.actions.onPlayNext(); runCurrent()
                assertEquals(local.id, h.currentItemId())
            } finally { h.close() }
            queue.drain()
            assertEquals(0, server.server.requestCount)
        } }
    }

    @Test fun nativeTracksUseNegotiatedIndexOnlyForTranscodesAndOrdinalOnlyForExactCounts() {
        val audio = listOf(MediaStream(8, "Audio"), MediaStream(2, "Audio", isExternal = true))
        val plan = PlaybackPlan(movie, PlaybackSourceKind.REMOTE_DIRECT, "url", "owner", mediaStreams = audio, selectedAudioIndex = 2)
        assertEquals("8", plan.nativeTrackId(true, 0, 1))
        assertEquals("native-audio-0", plan.nativeTrackId(true, 0, 2))
        assertEquals("native-audio-1", plan.nativeTrackId(true, 1, 2))
        assertEquals("native-subtitle-0", plan.nativeTrackId(false, 0, 1))
        assertEquals("2", plan.copy(playMethod = "Transcode").nativeTrackId(true, 0, 1))
        assertEquals("1984", movie.copy(productionYear = 1984).playerSubtitle())
    }

}
