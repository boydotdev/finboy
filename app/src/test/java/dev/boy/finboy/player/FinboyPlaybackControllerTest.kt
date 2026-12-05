package dev.boy.finboy.player

import android.app.Application
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.AudioPositionRepository
import dev.boy.finboy.core.data.PlaybackEventKind
import dev.boy.finboy.core.data.PlaybackSyncOutbox
import dev.boy.finboy.core.data.SettingsRepository
import dev.boy.finboy.core.data.VideoTrackSelection
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class FinboyPlaybackControllerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val set = JellyfinJson.decodeFromString<MediaItem>(FixtureServer.fixture("audio-set.json"))

    private fun controllerTest(
        configureEngine: FakePlayerEngine.() -> Unit = {},
        block: suspend TestScope.(FinboyPlaybackController, PlayerGraph, List<FakePlayerEngine>, AudioPositionRepository) -> Unit,
    ) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val previous = PlayerRuntime.current
        try {
            FixtureServer().use { server -> PlayerGraph(tmp.root, server).use { graph ->
                val engines = mutableListOf<FakePlayerEngine>()
                val positions = AudioPositionRepository(tmp.root.resolve("audio-positions.json"), graph.auth.session,
                    { testScheduler.currentTime }, backgroundScope)
                val playback = FinboyPlaybackController(RuntimeEnvironment.getApplication(), graph.api, graph.auth,
                    graph.library, graph.downloads, SettingsRepository(tmp.root.resolve("settings")), graph.outbox,
                    null, backgroundScope, dispatcher, positions, { testScheduler.currentTime }) { _, _ ->
                    FakePlayerEngine().apply(configureEngine).also(engines::add)
                }
                val file = tmp.newFile("bundle.mp4").apply { writeText("fixture") }
                graph.downloads.add(movie, file)
                graph.downloads.add(movie.copy(id = "song", type = "Audio"), file)
                graph.downloads.add(set, file)
                graph.downloads.media[set.id] = graph.downloads.media.getValue(set.id).copy(downloadId = "different-copy-id")
                block(playback, graph, engines, positions)
            } }
        } finally {
            PlayerRuntime.current = previous
            Dispatchers.resetMain()
        }
    }

    @Test fun handoffStopsThePreviousReporterAndCloseRequestsSurviveLateSubscription() = controllerTest { c, g, engines, _ ->
        val owner = g.auth.session.value!!.accountKey
        val app = RuntimeEnvironment.getApplication()
        c.playAudio("song")
        runCurrent()
        assertEquals("song", c.nowPlayingAudio.value?.item?.id)
        c.setSleepTimer(1)
        runCurrent()
        val selection = VideoTrackSelection("source", 0, -1)
        c.openVideo(movie.id, 5_000, selection)
        runCurrent()
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(owner, intent.getStringExtra("dev.boy.finboy.player.OWNER"))
        assertEquals(selection, readVideoRequest(intent)?.selection)
        assertTrue(engines.single().released)
        assertNull(c.nowPlayingAudio.value)
        val h = c.openVideoSession(movie.id, 5_000, false, owner)!!
        runCurrent()
        assertFalse(engines.last().readyToPlay)
        c.playAudio("song")
        runCurrent()
        assertEquals(Unit, h.closeRequests.first())
        assertTrue(engines[1].released)
        assertNull(c.nowPlayingAudio.value!!.sleepTimerEndsAtMillis)
        c.stopAudio(); runCurrent()
        val final = g.outbox.pending.first { it.count { e -> e.kind == PlaybackEventKind.STOPPED } == 3 }
        assertEquals(listOf("song", movie.id, "song"), final.filter { it.kind == PlaybackEventKind.STOPPED }.map { it.itemId })
        assertEquals(0, g.server.server.requestCount)
    }

    @Test fun ownerSwitchHidesAudioImmediatelyAndSignOutClosesVideo() = controllerTest { c, g, engines, _ ->
        val owner = g.auth.session.value!!.accountKey
        c.playAudio("song"); runCurrent()
        assertNotNull(c.nowPlayingAudio.value)
        val app = RuntimeEnvironment.getApplication()
        // Bind loopback credentials only for the artwork request. No image fetch is needed.
        runBlocking { g.connect() }
        val art = c.artworkRequest(app, g.server.url + "/art?api_key=fixture")
        assertFalse(art.data.toString().contains("api_key"))
        assertNotNull(art.headers["Authorization"])
        assertNull(c.artworkRequest(app, "https://other.invalid/art").headers["Authorization"])
        assertNull(c.artworkRequest(app, "file:///cover.jpg").headers["Authorization"])
        runBlocking { g.auth.switchAccount("fixture-server:second-user") }
        // The controller observer has not run on its StandardTestDispatcher yet.
        assertNull(c.nowPlayingAudio.value)
        assertNull(c.nowPlayingAudio.first())
        assertNull(c.artworkRequest(app, g.server.url + "/art").headers["Authorization"])
        runCurrent()
        assertTrue(engines.first().released)
        assertNull(c.openVideoSession(movie.id, 0, true, owner))
        val h = c.openVideoSession(movie.id, null)!!
        runCurrent()
        runBlocking { g.auth.signOut() }
        runCurrent()
        assertEquals(Unit, h.closeRequests.first())
        assertTrue(engines.last().released)
        assertNull(c.openVideoSession(movie.id, null))
        val stops = g.outbox.pending.first { it.count { e -> e.kind == PlaybackEventKind.STOPPED } == 2 }
            .filter { it.kind == PlaybackEventKind.STOPPED }
        assertEquals(listOf(owner, "fixture-server:second-user"), stops.map { it.accountKey })
    }

    @Test fun localResumeWinsAfterAZeroPlayedRefreshAndForTheOfflineCopy() = controllerTest { c, g, engines, positions ->
        val owner = g.auth.session.value!!.accountKey
        val fixture = FixtureServer.fixture("audio-set.json")
        val response = AtomicReference(fixture.replace("PlaybackPositionTicks\": 0", "PlaybackPositionTicks\": 440000000"))
        g.server.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.requestUrl?.encodedPath) {
                "/Items/${set.id}" -> MockResponse().setBody(response.get())
                "/Items/${set.id}/PlaybackInfo" -> MockResponse().setBody("{}")
                else -> MockResponse().setResponseCode(204)
            }
        }
        g.connect()
        assertEquals(440_000_000L, g.library.itemDetail(set.id).userData.playbackPositionTicks)
        val listening = positions.begin(owner, set, null)
        listening.capture(90_000, set.durationMs, closing = true)
        positions.positions.first { set.id in it }
        response.set(fixture)
        g.library.itemDetail(set.id)
        val refreshed = g.library.observeItem(set.id).first { it?.userData?.playbackPositionTicks == 0L }
        assertTrue(refreshed!!.userData.played)

        val bundle = g.downloads.media.remove(set.id)!!
        c.playAudio(set.id)
        assertEquals(90_000L, c.nowPlayingAudio.first { it != null }!!.positionMs)
        val online = c.nowPlayingAudio.value!!
        assertFalse(online.isOffline)
        assertTrue(online.artworkUri!!.contains("/Items/${set.albumId}/Images/Primary"))
        assertEquals("$owner|${set.albumId}|Primary|${set.albumPrimaryImageTag}|600", c.artworkRequest(online)?.diskCacheKey)
        c.stopAudio()
        runCurrent()
        assertEquals(Route.OFFLINE, g.auth.resolveEndpoint().route)
        g.downloads.media[set.id] = bundle
        c.playAudio(set.id)
        val offline = c.nowPlayingAudio.first { it != null }!!
        assertTrue(offline.isOffline)
        assertEquals(90_000L, offline.positionMs)
        assertEquals(90_000L, engines.last().loads.single().at)
    }

    @Test fun checkpointsFollowActivePlaybackAndFlushPauseSeekSleepAndError() = controllerTest { c, g, engines, positions ->
        val bundle = g.downloads.media.getValue(set.id)
        g.downloads.media[set.id] = bundle.copy(item = set.copy(runTimeTicks = null))
        c.playAudio(set.id)
        c.nowPlayingAudio.first { it != null }
        val engine = engines.single()
        engine.duration = set.durationMs
        engine.position = 14_000
        advanceTimeBy(9_999); runCurrent()
        assertTrue(positions.positions.value.isEmpty())
        advanceTimeBy(1); runCurrent()
        assertEquals(10_000L, positions.positions.first { it.isNotEmpty() }.getValue(set.id).updatedAt)

        engine.position = 25_000
        c.toggleAudioPlayPause()
        positions.positions.first { it[set.id]?.positionMs == 25_000L }
        advanceTimeBy(12_000); runCurrent()
        assertFalse(engine.playing)
        c.seekAudioTo(60_000)
        positions.positions.first { it[set.id]?.positionMs == 60_000L }
        c.toggleAudioPlayPause()
        c.setSleepTimer(1)
        runCurrent()
        advanceTimeBy(59_999); runCurrent()
        engine.position = 66_000
        advanceTimeBy(1); runCurrent()
        positions.positions.first { it[set.id]?.positionMs == 66_000L }
        assertFalse(engine.playing)

        engine.position = 0
        engine.changes.trySend(EngineEvent.Error)
        runCurrent()
        assertNull(c.nowPlayingAudio.value)
        c.playAudio(set.id)
        assertEquals(66_000L, c.nowPlayingAudio.first { it != null }!!.positionMs)
    }

    @Test fun replacesAndRestartsInOrderAndClearsOnEndOrNearEnd() = controllerTest { c, _, engines, positions ->
        suspend fun play(expected: Long, start: Long? = null) {
            c.playAudio(set.id, start)
            runCurrent()
            assertEquals(expected, c.nowPlayingAudio.first { it != null }!!.positionMs)
            assertEquals(expected, engines.last().loads.single().at)
        }

        play(0)
        engines.last().position = 31_000
        c.playAudio("song")
        c.nowPlayingAudio.first { it?.item?.id == "song" }
        play(31_000)
        engines.last().position = 57_000
        c.stopAudio()
        play(57_000)
        engines.last().position = 73_000
        c.playAudio("song")
        c.nowPlayingAudio.first { it?.item?.id == "song" }
        play(73_000)
        engines.last().position = 89_000
        c.openVideo(movie.id, null)
        play(89_000)
        engines.last().position = 95_000
        play(0, start = 0)
        assertTrue(positions.positions.value.isEmpty())

        c.seekAudioTo(100_000)
        positions.positions.first { it[set.id]?.positionMs == 100_000L }
        engines.last().changes.trySend(EngineEvent.Ended)
        runCurrent()
        play(0)
        c.seekAudioTo(set.durationMs - 16_000)
        positions.positions.first { set.id in it }
        c.seekAudioTo(set.durationMs - 15_000)
        positions.positions.first { it.isEmpty() }
        c.stopAudio()
        play(0)
    }

    @Test fun automaticRetapKeepsTheActiveEngineAndResumesItWhenPaused() = controllerTest { c, _, engines, _ ->
        c.playAudio(set.id)
        c.nowPlayingAudio.first { it != null }
        val active = engines.single()
        active.position = 43_000
        c.playAudio(set.id)
        runCurrent()
        assertFalse(active.released)
        assertEquals(1, active.loads.size)
        assertEquals(1, engines.size)
        assertEquals(43_000L, active.position)
        c.toggleAudioPlayPause()
        runCurrent()
        assertFalse(active.readyToPlay)
        c.playAudio(set.id)
        runCurrent()
        assertTrue(active.readyToPlay)
        assertEquals(1, engines.size)
        c.playAudio(set.id, 0L)
        c.nowPlayingAudio.first { it?.positionMs == 0L }
        assertTrue(active.released)
        assertEquals(0L, engines[1].loads.single().at)
    }

    @Test fun committedClearsSurviveReopenAndBeatOlderQueuedProgress() = controllerTest { c, g, engines, positions ->
        val owner = g.auth.session.value!!.accountKey
        val file = tmp.root.resolve("audio-positions.json")
        val legacyMs = 47 * 60_000L + 12_000L
        val legacyOutbox = PlaybackSyncOutbox(tmp.root.resolve("legacy-outbox"), g.api, g.auth)
        legacyOutbox.recordProgress(set.id, legacyMs * 10_000, true)
        val save = positions.begin(owner, set, null)
        save.capture(44_000, set.durationMs, closing = true)
        positions.positions.first { set.id in it }
        c.playAudio(set.id, 0L)
        c.nowPlayingAudio.first { it != null }
        suspend fun assertReopensCleared() {
            val legacy = g.repo().localProgress(set, legacyOutbox)
            assertEquals(legacyMs, resumePosition(legacy))
            val reopened = AudioPositionRepository(file, g.auth.session, scope = backgroundScope)
            assertTrue(reopened.entries.value.getValue(set.id).cleared)
            assertFalse(set.id in reopened.positions.value)
            val start = reopened.begin(owner, legacy, null).start.await()
            assertEquals(0L, start.positionMs ?: resumePosition(legacy))
        }
        assertReopensCleared()
        c.seekAudioTo(74_000)
        positions.positions.first { it[set.id]?.positionMs == 74_000L }
        c.seekAudioTo(set.durationMs - 15_000)
        positions.positions.first { it.isEmpty() }
        assertReopensCleared()
        c.seekAudioTo(82_000)
        positions.positions.first { it[set.id]?.positionMs == 82_000L }
        c.stopAudio()
        c.playAudio(set.id)
        c.nowPlayingAudio.first { it?.positionMs == 82_000L }
        c.seekAudioTo(90_000)
        positions.positions.first { it[set.id]?.positionMs == 90_000L }
        // Simulate Media3 ending even when the final timeline position is imprecise.
        engines.last().changes.trySend(EngineEvent.Ended)
        positions.positions.first { it.isEmpty() }
        assertReopensCleared()
    }

    @Test fun launchProtectsTheCopyBeforeSourceLookupAndReleasesItAfterFailureOrStop() =
        controllerTest { c, g, _, positions ->
            val gate = CompletableDeferred<Unit>()
            g.downloads.beforePlaybackLookup = { id ->
                assertTrue(id in positions.protectedItemIds.value)
                gate.await()
            }
            val copy = g.downloads.media.remove(set.id)!!
            val error = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { c.playbackErrors.first() }
            c.playAudio(set.id)
            runCurrent()
            assertEquals(setOf(set.id), positions.protectedItemIds.value)
            assertNull(c.nowPlayingAudio.value)
            gate.complete(Unit)
            error.await()
            assertTrue(positions.protectedItemIds.value.isEmpty())
            g.downloads.media[set.id] = copy
            c.playAudio(set.id)
            c.nowPlayingAudio.first { it != null }
            assertEquals(setOf(set.id), positions.protectedItemIds.value)
            c.stopAudio()
            positions.protectedItemIds.first { it.isEmpty() }
        }

    @Test fun unseekableMediaCannotReplaceOrFinishTheSavedBookmark() =
        controllerTest(configureEngine = { seekable = false }) { c, g, engines, positions ->
            val owner = g.auth.session.value!!.accountKey
            positions.begin(owner, set, null).capture(60_000, set.durationMs, closing = true)
            positions.positions.first { set.id in it }
            c.playAudio(set.id)
            c.nowPlayingAudio.first { it != null }
            val engine = engines.single()
            c.seekAudioTo(80_000)
            engine.changes.trySend(EngineEvent.Ended)
            runCurrent()
            positions.begin(owner, set, null).start.await().also { assertEquals(60_000L, it.positionMs) }
        }

    @Test fun aPreparedPlayheadThatMissesTheRequestedOffsetCannotSaveProgress() =
        controllerTest(configureEngine = { prepared = false }) { c, g, engines, positions ->
            val owner = g.auth.session.value!!.accountKey
            positions.begin(owner, set, null).capture(60_000, set.durationMs, closing = true)
            positions.positions.first { set.id in it }
            c.playAudio(set.id)
            assertEquals(60_000L, c.nowPlayingAudio.first { it != null }!!.positionMs)
            val engine = engines.single()
            engine.position = 0L
            engine.prepared = true
            engine.changes.trySend(EngineEvent.State)
            runCurrent()
            c.seekAudioTo(80_000)
            c.stopAudio()
            runCurrent()
            positions.begin(owner, set, null).start.await().also { assertEquals(60_000L, it.positionMs) }
        }

    @Test fun aFailedCheckpointCanRetryTheSamePlayhead() = controllerTest { c, g, engines, positions ->
        val owner = g.auth.session.value!!.accountKey
        val file = tmp.root.resolve("audio-positions.json")
        assertTrue(file.mkdir()) // Atomic rename cannot replace a directory with a file.
        c.playAudio(set.id)
        c.nowPlayingAudio.first { it != null }
        engines.single().position = 41_000
        c.toggleAudioPlayPause()
        runCurrent()
        positions.begin(owner, set.copy(id = "barrier"), null).start.await()
        assertTrue(positions.positions.value.isEmpty())
        assertTrue(file.delete())
        c.toggleAudioPlayPause()
        c.toggleAudioPlayPause()
        assertEquals(41_000L, positions.positions.first { set.id in it }.getValue(set.id).positionMs)
    }

    @Test fun aFailedStartOverKeepsZeroEffectiveAndRetriesTheReset() = controllerTest { c, g, _, positions ->
        val owner = g.auth.session.value!!.accountKey
        val file = tmp.root.resolve("audio-positions.json")
        val backup = tmp.root.resolve("saved-positions.json")
        positions.begin(owner, set, null).capture(60_000, set.durationMs, closing = true)
        positions.positions.first { set.id in it }
        assertTrue(file.renameTo(backup))
        assertTrue(file.mkdir())
        val error = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { c.playbackErrors.first() }
        c.playAudio(set.id, 0L)
        assertEquals(0L, c.nowPlayingAudio.first { it != null }!!.positionMs)
        assertEquals("The listening reset couldn't be saved.", error.await())
        c.stopAudio()
        c.playAudio(set.id)
        runCurrent()
        assertEquals(0L, c.nowPlayingAudio.first { it != null }!!.positionMs)
        c.stopAudio()
        runCurrent()
        positions.begin(owner, set.copy(id = "barrier"), null).start.await()
        assertTrue(file.delete())
        assertTrue(backup.renameTo(file))
        c.playAudio(set.id)
        assertEquals(0L, c.nowPlayingAudio.first { it != null }!!.positionMs)
        val reopened = AudioPositionRepository(file, g.auth.session, scope = backgroundScope)
        assertEquals(0L, reopened.begin(owner, set, null).start.await().positionMs)
    }

    @Test fun overdueCheckpointSavesAsSoonAsDurationIsKnown() = controllerTest { c, g, engines, positions ->
        val bundle = g.downloads.media.getValue(set.id)
        g.downloads.media[set.id] = bundle.copy(item = set.copy(runTimeTicks = null))
        c.playAudio(set.id)
        c.nowPlayingAudio.first { it != null }
        val engine = engines.single()
        engine.position = 11_000
        advanceTimeBy(10_500)
        runCurrent()
        assertTrue(positions.positions.value.isEmpty())
        engine.duration = set.durationMs
        engine.changes.trySend(EngineEvent.State)
        runCurrent()
        val saved = positions.positions.first { set.id in it }.getValue(set.id)
        assertEquals(10_500L, saved.updatedAt)
        assertEquals(11_000L, saved.positionMs)
    }

    @Test fun accountSwitchFlushesTheOriginalOwnerAndUsesTheNewOwnersPosition() = controllerTest { c, g, engines, positions ->
        c.playAudio(set.id)
        c.nowPlayingAudio.first { it != null }
        engines.single().position = 120_000

        g.auth.switchAccount("fixture-server:second-user")
        assertNull(c.nowPlayingAudio.value)
        assertTrue(positions.positions.value.isEmpty())
        runCurrent()
        assertTrue(engines.first().released)
        c.playAudio(set.id)
        assertEquals(0L, c.nowPlayingAudio.first { it != null }!!.positionMs)
        engines.last().position = 40_000

        g.auth.switchAccount("fixture-server:fixture-user")
        c.playAudio(set.id)
        runCurrent()
        assertEquals(120_000L, c.nowPlayingAudio.first { it != null }!!.positionMs)
    }
}
