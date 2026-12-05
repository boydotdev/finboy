package dev.boy.finboy.core.data

import dev.boy.finboy.core.api.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.serialization.builtins.serializer
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RepositoriesTest {
    @get:Rule val folder = TemporaryFolder()
    private fun file(name: String) = File(folder.root, name)
    private suspend fun login(server: FixtureServer, fileName: String = "auth.json"): Pair<JellyfinApi, AuthRepository> {
        val api = JellyfinApi(identity = ClientIdentity("Fixture Phone", "fixture-device", "0.2.0"))
        val auth = AuthRepository(file(fileName), api, ServerEndpointResolver(api))
        server.enqueueFixture("public-info.json"); server.enqueueFixture("authentication.json")
        auth.authenticateWithPassword(ServerProfile("fixture-server", "https://fixture.invalid", server.url, "fixture-server"), "fixture", "synthetic-password")
        server.request(); server.request()
        return api to auth
    }

    @Test fun atomicStoreSurvivesPartialTempAndCorruptCommittedFile() = runBlocking<Unit> {
        val path = file("value.json")
        val store = DiskStore(path, String.serializer(), "default")
        store.write("committed")
        file(".value.json.crashed.tmp").writeText("truncated")
        assertEquals("committed", DiskStore(path, String.serializer(), "default").read())
        store.write("replacement")
        assertEquals("replacement", store.read())
        assertEquals(0, folder.root.listFiles()!!.count { it.name.endsWith(".tmp") && it.name != ".value.json.crashed.tmp" })
        path.writeText("{")
        assertEquals("default", store.read())
        assertEquals("{", path.readText())
        store.write("recovered")
        assertEquals("{", folder.root.listFiles()!!.single { it.name.contains(".recovery-") }.readText())
        assertEquals("recovered", store.read())
    }

    @Test fun failedAtomicReplacementKeepsExistingState() = runBlocking<Unit> {
        val target = file("cannot-replace").apply { mkdirs() }
        File(target, "child").writeText("preserve")
        val store = DiskStore(target, String.serializer(), "default")
        try { store.write("replacement"); fail("Expected write failure") } catch (_: java.io.IOException) { }
        assertEquals("preserve", File(target, "child").readText())
        assertFalse(folder.root.listFiles()!!.any { it.name.endsWith(".tmp") })
    }

    @Test fun concurrentSettingsUpdatesPersistWithoutLostWrites() = runBlocking<Unit> {
        val settings = SettingsRepository(file("settings.json"))
        coroutineScope { (1..10).map { async(Dispatchers.Default) { settings.update { it.copy(skipSeconds = it.skipSeconds + 1) } } }.awaitAll() }
        settings.update { it.copy(theme = ThemeMode.LIGHT, storageCapBytes = 5_000_000_000, defaultAudioProfile = QualityProfile.BALANCED_AUDIO) }
        val reloaded = SettingsRepository(file("settings.json"))
        assertEquals(20, reloaded.settings.value.skipSeconds)
        assertEquals(ThemeMode.LIGHT, reloaded.settings.value.theme)
        assertEquals(5_000_000_000, reloaded.settings.value.storageCapBytes)
        try { settings.update { it.copy(defaultVideoProfile = QualityProfile.COMPACT_AUDIO) }; fail("Invalid profile") } catch (_: IllegalArgumentException) { }
        assertEquals(QualityProfile.COMPACT, settings.settings.value.defaultVideoProfile)
    }

    @Test fun motionAndTiltSurviveARepositoryReload() = runBlocking<Unit> {
        val file = file("appearance.json")
        SettingsRepository(file).update { it.copy(motionLevel = JellyMotionLevel.Calm, tiltEffects = false) }
        val settings = SettingsRepository(file).settings.value
        assertEquals(JellyMotionLevel.Calm, settings.motionLevel)
        assertFalse(settings.tiltEffects)
    }

    @Test fun authenticationPersistsSessionAndSignOutRetainsServer() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            assertEquals(Route.DIRECT, auth.routeState.value.route)
            assertEquals("fixture-user", auth.session.value!!.userId)
            assertFalse(auth.session.value.toString().contains("fixture-token-not-a-credential"))
            val restored = AuthRepository(file("auth.json"), api, ServerEndpointResolver(api))
            assertEquals(auth.session.value, restored.session.value)
            assertEquals(Route.OFFLINE, restored.routeState.value.route)
            restored.signOut()
            assertNull(AuthRepository(file("auth.json"), api, ServerEndpointResolver(api)).session.value)
            assertEquals(1, restored.servers.value.size)
        }
    }

    @Test fun authenticationRejectsIdentityMismatchAndPersistsNoToken() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val api = JellyfinApi(); val auth = AuthRepository(file("auth.json"), api, ServerEndpointResolver(api))
            server.enqueueFixture("public-info.json")
            server.enqueue(FixtureServer.fixture("authentication.json").replace("fixture-server", "wrong-server"))
            try { auth.authenticateWithPassword(ServerProfile("fixture-server", "https://fixture.invalid", server.url, "fixture-server"), "fixture", "synthetic"); fail("Wrong identity accepted") } catch (_: IllegalArgumentException) { }
            assertNull(auth.session.value)
            assertFalse(file("auth.json").exists())
        }
    }

    @Test fun outboxPersistsExactTicksCoalescesAndFlushesOnReconnect() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val outbox = PlaybackSyncOutbox(file("outbox.json"), api, auth)
            outbox.recordProgress("movie-1", 123456789, false)
            outbox.recordProgress("movie-1", 234567891, true)
            outbox.recordStopped("movie-1", 345678912, true)
            assertEquals(2, outbox.pending.value.size)
            val restoredAuth = AuthRepository(file("auth.json"), api, ServerEndpointResolver(api))
            val restored = PlaybackSyncOutbox(file("outbox.json"), api, restoredAuth)
            restored.flushPending()
            assertEquals(2, restored.pending.value.size)
            server.enqueueFixture("public-info.json")
            restoredAuth.resolveEndpoint(); server.request()
            server.enqueue(); server.enqueue(); server.enqueue("{\"Played\":true}")
            restored.flushPending()
            val progress = server.request()
            assertEquals("/Sessions/Playing/Progress", progress.path)
            assertTrue(progress.body.readUtf8().contains("234567891"))
            assertEquals("/Sessions/Playing/Stopped", server.request().path)
            assertEquals("/UserPlayedItems/movie-1", server.request().requestUrl!!.encodedPath)
            assertTrue(restored.pending.value.isEmpty())
            assertTrue(PlaybackSyncOutbox(file("outbox.json"), api, restoredAuth).pending.value.isEmpty())
        }
    }

    @Test fun failedOutboxRequestRemainsForRetryAndNeverCrossesAccounts() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val outbox = PlaybackSyncOutbox(file("outbox.json"), api, auth)
            outbox.recordStopped("movie-1", 999, true)
            server.enqueue(); server.enqueue("", 503)
            outbox.flushPending()
            server.request(); server.request()
            assertEquals(1, outbox.pending.value.size)
            server.enqueueFixture("public-info.json")
            server.enqueue(FixtureServer.fixture("authentication.json").replace("fixture-user", "other-user"))
            auth.authenticateWithPassword(auth.session.value!!.server, "other", "synthetic")
            server.request(); server.request()
            val count = server.server.requestCount
            outbox.flushPending()
            assertEquals(count, server.server.requestCount)
            assertEquals(1, outbox.pending.value.size)
        }
    }

    @Test fun homeAndBrowseCacheSurviveOfflineRestartAndSearchLocally() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val items = FixtureServer.fixture("items.json")
            val page = JellyfinJson.decodeFromString<ItemPage>(items)
            server.server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setHeader("Content-Type", "application/json").setBody(when (request.requestUrl!!.encodedPath) {
                    "/UserViews" -> "{\"Items\":[{\"Id\":\"library-1\",\"Name\":\"Movies\",\"Type\":\"CollectionFolder\"}]}"
                    "/Items/Latest" -> "[${JellyfinJson.encodeToString(MediaItem.serializer(), page.items.first())}]"
                    else -> items
                })
            }
            LibraryRepository(file("library.json"), api, auth).use { library ->
                library.refreshHome()
                assertEquals("Fixture Movie", library.home.value.continueWatching.first().name)
                assertEquals(1, library.home.value.libraries.size)
                assertEquals(1, library.home.value.recentlyAdded.size)
                assertEquals(8, library.browseLibrary(BrowseQuery()).items.size)
            }
            val offlineAuth = AuthRepository(file("auth.json"), api, ServerEndpointResolver(api))
            val count = server.server.requestCount
            LibraryRepository(file("library.json"), api, offlineAuth).use { restored ->
                assertEquals("Fixture Movie", restored.home.value.continueWatching.first().name)
                assertEquals("Fixture Movie", restored.itemDetail("movie-1").name)
                assertEquals(8, restored.browseLibrary(BrowseQuery()).items.size)
                assertEquals(1, restored.search("DJ Set", offlineOnly = true).size)
                restored.refreshHome()
                assertNotNull(restored.home.value.error)
                assertEquals("Fixture Movie", restored.home.value.continueWatching.first().name)
                assertEquals(count, server.server.requestCount)
            }
        }
    }

    @Test fun noOpContractsExposeStableEmptyState() = runBlocking<Unit> {
        val downloads: DownloadManager = NoOpDownloadManager()
        assertTrue(downloads.snapshot.value.entries.isEmpty())
        assertFalse(downloads.estimate(MediaItem(id = "fixture"), QualityProfile.COMPACT).available)
        assertNull(downloads.localPlayableFor("fixture"))
        val playback: PlaybackController = NoOpPlaybackController()
        playback.playAudio("fixture"); playback.openVideo("fixture"); playback.stopAudio()
        playback.openVideo("fixture", 0, VideoTrackSelection("source", 1, -1))
        assertNull(playback.nowPlayingAudio.value)
        assertTrue(playback.playbackErrors.toList().isEmpty())
    }
    @Test fun delayedPlaybackCallbackKeepsOriginalAccountAndDeletedItemDoesNotBlockQueue() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val outbox = PlaybackSyncOutbox(file("outbox.json"), api, auth)
            val recorder = outbox.bindToCurrentAccount()
            server.enqueueFixture("public-info.json")
            server.enqueue(FixtureServer.fixture("authentication.json").replace("fixture-user", "other-user"))
            auth.authenticateWithPassword(auth.session.value!!.server, "other", "synthetic")
            server.request(); server.request()
            recorder.recordStopped("deleted-item", 100, true)
            recorder.recordStopped("movie-1", 200, false)
            assertTrue(outbox.pending.value.all { it.accountKey == recorder.accountKey })
            assertEquals(2, auth.accounts.value.size)
            assertNull(auth.credentialsFor(recorder.accountKey))
            outbox.flushPending()
            assertEquals(2, outbox.pending.value.size)
            server.enqueueFixture("public-info.json")
            auth.switchServer(recorder.accountKey); server.request()
            server.enqueue("", 404); server.enqueue()
            outbox.flushPending()
            assertEquals("/Sessions/Playing/Stopped", server.request().path)
            assertEquals("/Sessions/Playing/Stopped", server.request().path)
            assertEquals(1, outbox.pending.value.size)
            assertEquals(404, outbox.pending.value.single().terminalStatusCode)
            assertEquals("deleted-item", outbox.pending.value.single().itemId)
        }
    }

    @Test fun pendingOfflineProgressOverlaysStaleServerHome() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val outbox = PlaybackSyncOutbox(file("outbox.json"), api, auth)
            outbox.recordProgress("movie-1", 9876543210, true)
            outbox.recordStopped("episode-1", 24000000000, true)
            server.server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setBody(when (request.requestUrl!!.encodedPath) {
                    "/UserViews" -> "{\"Items\":[]}"
                    else -> FixtureServer.fixture("items.json")
                })
            }
            LibraryRepository(file("library.json"), api, auth, playbackSyncOutbox = outbox).use { library ->
                library.refreshHome()
                assertEquals(9876543210, library.home.value.continueWatching.first { it.id == "movie-1" }.userData.playbackPositionTicks)
                assertFalse(library.home.value.continueWatching.any { it.id == "episode-1" })
                assertFalse(library.home.value.nextUp.any { it.id == "episode-1" })
                assertEquals(auth.session.value!!.accountKey, library.home.value.accountKey)
            }
        }
    }

    @Test fun firstOfflineWatchFromRecentlyAddedSurvivesFailedReplayAndCacheReopen() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val outbox = PlaybackSyncOutbox(file("outbox.json"), api, auth)
            val cacheFile = file("library.json")
            server.server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.encodedPath) {
                    "/UserViews" -> MockResponse().setBody("""{"Items":[{"Id":"movies"}]}""")
                    "/Items/Latest" -> MockResponse().setBody("""[{"Id":"movie-1","Name":"First Watch","RunTimeTicks":1000}]""")
                    "/Sessions/Playing/Progress" -> MockResponse().setResponseCode(503)
                    else -> MockResponse().setBody("""{"Items":[]}""")
                }
            }
            LibraryRepository(cacheFile, api, auth, playbackSyncOutbox = outbox).use { library ->
                library.refreshHome()
                assertTrue(library.home.value.continueWatching.isEmpty())
                outbox.recordProgress("movie-1", 250, true)
                outbox.flushPending()
                assertEquals(1, outbox.pending.value.size)
                library.refreshHome()
                library.refreshHome()
                assertEquals(250L, library.home.value.continueWatching.single().userData.playbackPositionTicks)
            }
            val offlineAuth = AuthRepository(file("auth.json"), api, ServerEndpointResolver(api))
            LibraryRepository(cacheFile, api, offlineAuth).use { restored ->
                val resume = restored.home.value.continueWatching.single()
                assertEquals("First Watch", resume.name)
                assertEquals(250L, resume.userData.playbackPositionTicks)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun preReplayDetailAndBrowseCannotOverwriteAcknowledgedPlayback() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val outbox = PlaybackSyncOutbox(file("outbox.json"), api, auth)
            val cacheFile = file("library.json")
            val scheduler = TestCoroutineScheduler()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
            val query = BrowseQuery()
            val release = CountDownLatch(1)
            LibraryRepository(cacheFile, api, auth, scope, playbackSyncOutbox = outbox).use { library ->
                server.enqueue("""{"Id":"movie-1","Name":"Cached detail"}""")
                server.enqueue("""{"Items":[{"Id":"movie-2","Name":"Cached page"}]}""")
                library.itemDetail("movie-1")
                library.browseLibrary(query)
                server.request()
                server.request()
                server.server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        return when (request.requestUrl!!.encodedPath) {
                            "/Items/movie-1" -> {
                                check(release.await(5, TimeUnit.SECONDS))
                                MockResponse().setBody("""{"Id":"movie-1","Name":"Updated detail","UserData":{"IsFavorite":true,"PlaybackPositionTicks":10}}""")
                            }
                            "/Items" -> {
                                check(release.await(5, TimeUnit.SECONDS))
                                MockResponse().setBody("""{"Items":[{"Id":"movie-2","Name":"Updated page","UserData":{"PlaybackPositionTicks":20}}]}""")
                            }
                            "/UserItems/Resume" -> MockResponse().setBody("""{"Items":[{"Id":"movie-1","UserData":{"PlaybackPositionTicks":300}}]}""")
                            "/UserPlayedItems/movie-2" -> MockResponse().setBody("""{"Played":true}""")
                            "/UserViews", "/Shows/NextUp" -> MockResponse().setBody("""{"Items":[]}""")
                            else -> MockResponse()
                        }
                    }
                }
                try {
                    assertEquals("Cached detail", library.itemDetail("movie-1").name)
                    assertEquals("Cached page", library.browseLibrary(query).items.single().name)
                    scheduler.runCurrent()
                    assertEquals(setOf("/Items/movie-1", "/Items"), List(2) { server.request().requestUrl!!.encodedPath }.toSet())

                    // Hold the library collector until the pending flow has returned to empty.
                    outbox.recordProgress("movie-1", 300, false)
                    outbox.recordStopped("movie-2", 400, true)
                    outbox.flushPending()
                    assertTrue(outbox.pending.value.isEmpty())
                    library.refreshHome()
                } finally {
                    release.countDown()
                }
                val detail = async { library.observeItem("movie-1").filterNotNull().first { it.name == "Updated detail" } }
                val page = async { library.observeBrowse(query).filterNotNull().first { it.items.single().name == "Updated page" } }
                withTimeout(3000) {
                    while (!detail.isCompleted || !page.isCompleted) { scheduler.runCurrent(); delay(5) }
                }
                assertEquals(300L, detail.await().userData.playbackPositionTicks)
                assertTrue(detail.await().userData.isFavorite)
                assertEquals(400L, page.await().items.single().userData.playbackPositionTicks)
                assertTrue(page.await().items.single().userData.played)
            }
            val offlineAuth = AuthRepository(file("auth.json"), api, ServerEndpointResolver(api))
            LibraryRepository(cacheFile, api, offlineAuth).use { restored ->
                assertEquals(300L, restored.itemDetail("movie-1").userData.playbackPositionTicks)
                assertTrue(restored.browseLibrary(query).items.single().userData.played)
            }
        }
    }

    @Test fun coldDetailAndBrowseReturnCommittedPendingOverlay() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val outbox = PlaybackSyncOutbox(file("outbox.json"), api, auth)
            outbox.recordProgress("movie-1", 300, true)
            outbox.recordStopped("movie-2", 400, true)
            LibraryRepository(file("library.json"), api, auth, playbackSyncOutbox = outbox).use { library ->
                server.enqueue("""{"Id":"movie-1"}""")
                val detail = library.itemDetail("movie-1")
                assertEquals(300L, detail.userData.playbackPositionTicks)
                assertEquals(detail, library.observeItem("movie-1").first())
                server.enqueue("""{"Items":[{"Id":"movie-2"}]}""")
                val page = library.browseLibrary(BrowseQuery())
                assertTrue(page.items.single().userData.played)
                assertEquals(400L, page.items.single().userData.playbackPositionTicks)
                assertEquals(page, library.observeBrowse(BrowseQuery()).first())
            }
        }
    }

    @Test fun derivedCacheWriteFailureKeepsPlaybackVisibleAndRecoversOnNextWrite() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val outboxFile = file("outbox.json")
            val outbox = PlaybackSyncOutbox(outboxFile, api, auth)
            val cacheFile = file("library.json")
            LibraryRepository(cacheFile, api, auth, playbackSyncOutbox = outbox).use { library ->
                server.enqueue("""{"Id":"movie-1"}""")
                library.itemDetail("movie-1")
                val originalCache = file("original-cache.json")
                Files.move(cacheFile.toPath(), originalCache.toPath())
                val blocker = File(cacheFile, "preserve").apply { parentFile.mkdirs(); writeText("block replacement") }

                outbox.recordProgress("movie-1", 300, true)
                withTimeout(3000) {
                    library.cacheStorageError.filterNotNull().first()
                    library.observeItem("movie-1").first { it?.userData?.playbackPositionTicks == 300L }
                }
                assertEquals(300L, PlaybackSyncOutbox(outboxFile, api, auth).pending.value.single().positionTicks)
                server.enqueue()
                outbox.flushPending()
                assertTrue(outbox.pending.value.isEmpty())
                assertEquals(300L, library.observeItem("movie-1").first()!!.userData.playbackPositionTicks)
                assertEquals("block replacement", blocker.readText())

                Files.move(cacheFile.toPath(), file("blocked-cache").toPath())
                Files.move(originalCache.toPath(), cacheFile.toPath())
                outbox.recordProgress("movie-1", 450, true)
                withTimeout(3000) { library.cacheStorageError.first { it == null } }
                LibraryRepository(cacheFile, api, auth).use { reopened ->
                    assertEquals(450L, reopened.observeItem("movie-1").first()!!.userData.playbackPositionTicks)
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun cancellationAfterRenameCannotEraseCommittedOutboxEntry() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val target = file("cancel-outbox.json")
            val outbox = PlaybackSyncOutbox(target, api, auth)
            val scheduler = TestCoroutineScheduler()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
            val writer = scope.launch { outbox.recordStopped("movie-1", 111, false) }
            scheduler.runCurrent() // Execute through IO write; this scheduler does not auto-drain returns.
            withContext(Dispatchers.IO) {
                withTimeout(3000) { while (!target.isFile) delay(5) }
                writer.cancel() // Cancellation occurs after atomic replacement, before publication.
            }
            withTimeout(3000) { while (!writer.isCompleted) { scheduler.runCurrent(); delay(5) } }
            scope.cancel()
            outbox.recordStopped("episode-1", 222, false)
            val restored = PlaybackSyncOutbox(target, api, auth)
            assertEquals(listOf("movie-1", "episode-1"), restored.pending.value.map { it.itemId })
        }
    }

    @Test fun inFlightHomeRefreshStaysWithItsOriginalAccount() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val original = auth.session.value!!
            val started = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val usedTokens = java.util.concurrent.ConcurrentLinkedQueue<String>()
            server.server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl!!.encodedPath
                    if (path == "/System/Info/Public") return MockResponse().setBody(FixtureServer.fixture("public-info.json"))
                    if (path == "/Users/AuthenticateByName") return MockResponse().setBody(FixtureServer.fixture("authentication.json").replace("fixture-user", "other-user").replace("fixture-token", "other-token"))
                    usedTokens.add(request.getHeader("Authorization"))
                    if (path == "/UserViews") {
                        started.countDown()
                        check(release.await(3, TimeUnit.SECONDS))
                        return MockResponse().setBody("{\"Items\":[]}")
                    }
                    return MockResponse().setBody("{\"Items\":[{\"Id\":\"a-movie\",\"Name\":\"Account A movie\"}]}")
                }
            }
            LibraryRepository(file("library.json"), api, auth).use { library ->
                val refresh = async(Dispatchers.Default) { library.refreshHome() }
                withContext(Dispatchers.IO) { check(started.await(3, TimeUnit.SECONDS)) }
                try { auth.authenticateWithPassword(original.server, "other", "synthetic") } finally { release.countDown() }
                refresh.await()
                assertTrue(usedTokens.isNotEmpty())
                assertTrue(usedTokens.all { it.contains("fixture-token-not-a-credential") })
                LibraryRepository(file("library.json"), api, auth).use { accountB -> assertTrue(accountB.home.value.continueWatching.isEmpty()) }
                auth.switchAccount(original.accountKey)
                LibraryRepository(file("library.json"), api, auth).use { accountA -> assertEquals("Account A movie", accountA.home.value.continueWatching.single().name) }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun homeLibrariesRequireTheActiveAccountEvenBeforeCollectorCatchesUp() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val scheduler = TestCoroutineScheduler()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
            LibraryRepository(file("library.json"), api, auth, scope).use { library ->
                server.server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setBody(when (request.requestUrl!!.encodedPath) {
                        "/UserViews" -> """{"Items":[{"Id":"a-library","Name":"Account A library"}]}"""
                        "/Items/Latest" -> "[]"
                        "/System/Info/Public" -> FixtureServer.fixture("public-info.json")
                        "/Users/AuthenticateByName" -> FixtureServer.fixture("authentication.json").replace("fixture-user", "other-user")
                        else -> """{"Items":[]}"""
                    })
                }
                library.refreshHome()
                val owner = auth.session.value!!.accountKey
                assertEquals("a-library", library.home.value.librariesFor(owner).single().id)
                auth.authenticateWithPassword(auth.session.value!!.server, "other", "synthetic")
                assertEquals(owner, library.home.value.accountKey)
                assertTrue(library.home.first().librariesFor(auth.session.value?.accountKey).isEmpty())
                assertTrue(library.home.value.librariesFor(null).isEmpty())
                scheduler.runCurrent()
                assertEquals(auth.session.value!!.accountKey, library.home.value.accountKey)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun viewsStayAccountGatedWhileHomeCollectorIsDelayed() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val (api, auth) = login(server)
            val original = auth.session.value!!
            server.server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    return MockResponse().setBody(when (url.encodedPath) {
                        "/UserViews" -> """{"Items":[{"Id":"library-${url.queryParameter("UserId")}"}]}"""
                        "/Items/Latest" -> "[]"
                        "/System/Info/Public" -> FixtureServer.fixture("public-info.json")
                        "/Users/AuthenticateByName" -> FixtureServer.fixture("authentication.json").replace("fixture-user", "other-user")
                        else -> """{"Items":[]}"""
                    })
                }
            }
            val scheduler = TestCoroutineScheduler()
            val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
            LibraryRepository(file("library.json"), api, auth, scope).use { library ->
                library.refreshHome()
                auth.authenticateWithPassword(original.server, "other", "synthetic")
                library.refreshHome()
                scheduler.runCurrent()
                val views: StateFlow<List<LibraryView>> = library.views
                assertSame(views, library.views)
                assertEquals("library-other-user", views.value.single().id)

                val emissions = Channel<List<String>>(Channel.UNLIMITED)
                val collector = launch { views.collect { emissions.send(it.map(LibraryView::id)) } }
                try {
                    withTimeout(3000) {
                        assertEquals(listOf("library-other-user"), emissions.receive())

                        auth.switchAccount(original.accountKey)
                        assertEquals("library-other-user", library.home.value.libraries.single().id)
                        assertTrue(views.value.isEmpty())
                        assertEquals(listOf(emptyList<LibraryView>()), views.replayCache)
                        assertTrue(views.first().isEmpty())
                        assertTrue(emissions.receive().isEmpty())

                        scheduler.runCurrent()
                        assertEquals(listOf("library-fixture-user"), emissions.receive())
                        assertEquals("library-fixture-user", views.value.single().id)

                        auth.signOut()
                        assertEquals(original.accountKey, library.home.value.accountKey)
                        assertTrue(views.value.isEmpty())
                        assertTrue(emissions.receive().isEmpty())
                    }
                } finally {
                    collector.cancelAndJoin()
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun primaryDiscoveryDeadlineIncludesDispatcherQueueTime() = runTest {
        FixtureServer().use { server ->
            val dispatcher = okhttp3.Dispatcher().apply { maxRequests = 1 }
            val client = okhttp3.OkHttpClient.Builder().dispatcher(dispatcher).readTimeout(0, TimeUnit.SECONDS).addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(request.newBuilder().url(server.server.url(request.url.encodedPath)).build())
            }.build()
            server.server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
            val occupying = client.newCall(okhttp3.Request.Builder().url(server.url + "/occupied").build())
            occupying.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: IOException) = Unit
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) { response.close() }
            })
            server.request()
            val api = JellyfinApi(client)
            val auth = AuthRepository(file("auth.json"), api, ServerEndpointResolver(api))
            try {
                withTimeout(11_000) { auth.discover("https://fixture.invalid") }
                fail("Queued discovery should time out")
            } catch (_: IOException) {
                assertEquals(10_000L, currentTime)
                assertEquals(1, server.server.requestCount)
            } finally {
                occupying.cancel()
            }
        }
    }

    @Test fun discoverySucceedsWhenPrimaryAnswersAfterTwoSeconds() = runBlocking<Unit> {
        FixtureServer().use { primary ->
            val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(request.newBuilder().url(primary.server.url(request.url.encodedPath)).build())
            }.build()
            val api = JellyfinApi(client)
            val auth = AuthRepository(file("auth.json"), api, ServerEndpointResolver(api))
            primary.server.enqueue(MockResponse().setBody(FixtureServer.fixture("public-info.json"))
                .setHeadersDelay(2, TimeUnit.SECONDS))
            assertEquals("fixture-server", auth.discover("https://fixture.invalid").serverId)
            assertEquals(1, primary.server.requestCount)
        }
    }

    @Test fun optionalUnreachableDirectDoesNotBlockPrimaryDiscovery() = runBlocking<Unit> {
        FixtureServer().use { primary -> FixtureServer().use { direct ->
            val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(if (request.url.host == "fixture.invalid") request.newBuilder().url(primary.server.url(request.url.encodedPath)).build() else request)
            }.build()
            val api = JellyfinApi(client)
            val auth = AuthRepository(file("auth.json"), api, ServerEndpointResolver(api))
            primary.enqueueFixture("public-info.json")
            direct.enqueue("", 503)
            val result = auth.discover("https://fixture.invalid", direct.url)
            assertEquals("fixture-server", result.serverId)
            primary.enqueueFixture("public-info.json")
            direct.enqueue("{\"Id\":\"wrong-server\"}")
            try { auth.discover("https://fixture.invalid", direct.url); fail("Identity mismatch was ignored") } catch (_: IllegalArgumentException) { }
        } }
    }

}
