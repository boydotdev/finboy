package dev.boy.finboy.journey

import dev.boy.finboy.core.api.*
import dev.boy.finboy.core.data.*
import dev.boy.finboy.downloads.engine.DownloadPlanner
import dev.boy.finboy.downloads.engine.EngineTransfer
import java.io.File
import java.io.StringWriter
import java.net.Proxy
import java.net.URI
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JourneyFixtureServerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun signInBrowseAndDownloadCompactMovie() = runBlocking<Unit> {
        val ledger = StringWriter()
        JourneyFixtureServer(0, ledger).use { server ->
            // Stand in for the emulator's host mapping; every socket goes straight to loopback.
            val primary = "http://10.0.2.2:${server.port}"
            val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).addInterceptor { chain ->
                val original = chain.request()
                check(original.url.host == "10.0.2.2" && original.url.port == server.port)
                val local = original.url.newBuilder().scheme("http").host("127.0.0.1").build()
                chain.proceed(original.newBuilder().url(local).build())
            }.build()
            val api = JellyfinApi(client)
            val auth = AuthRepository(File(temporary.root, "auth.json"), api, ServerEndpointResolver(api))
            val profile = auth.discover(primary)
            assertEquals("Fixture Fin", profile.name)
            assertEquals(SERVER_ID, profile.serverId)
            assertFalse(auth.quickConnectEnabled(profile))
            val session = auth.authenticateWithPassword(profile, "journey", "journey")
            assertEquals(USER_ID, session.userId)
            val c = auth.credentials()

            LibraryRepository(File(temporary.root, "library.json"), api, auth).use { library ->
                val movie = library.itemDetail(MOVIE_ID)
                assertEquals("Harbor Lights", movie.name)
                assertEquals(10_500L, movie.durationMs)
                library.refreshHome()
                val home = library.home.value
                assertNull(home.error)
                assertEquals(listOf("movies", "tvshows", "music"), home.libraries.map { it.collectionType })
                assertEquals(listOf("journey-episode-1"), home.nextUp.map { it.id })
                assertTrue(home.continueWatching.isEmpty())
                assertEquals(setOf(MOVIE_ID, SERIES_ID, AUDIO_ID), home.recentlyAdded.values.flatten().map { it.id }.toSet())
                for ((view, type) in home.libraries.zip(listOf("Movie", "Series", "Audio"))) {
                    val item = library.browseLibrary(BrowseQuery(parentId = view.id, includeItemTypes = listOf(type))).items.single()
                    assertEquals(home.recentlyAdded.getValue(view.id).single().id, item.id)
                }
                val season = library.seriesSeasons(SERIES_ID).single()
                assertEquals(SEASON_ID, season.id)
                assertEquals(listOf(1, 2), library.seasonEpisodes(SERIES_ID, season.id).map { it.indexNumber })
                assertEquals(MOVIE_ID, library.search("harBOR").single().id)
                assertTrue(library.similarItems(MOVIE_ID).isEmpty())
                assertTrue(api.mediaSegments(c, MOVIE_ID).items.isEmpty())

                val source = movie.mediaSources.single()
                val request = DownloadRequest(movie, QualityProfile.COMPACT, SERVER_ID, USER_ID,
                    mediaSourceId = source.id, selectedSubtitleStreamIndices = listOf(source.defaultSubtitleStreamIndex!!))
                val estimate = DownloadPlanner.estimate(request)
                assertEquals(TransferMode.HLS, estimate.transferMode)
                assertTrue(estimate.available && estimate.minEstimatedBytes > 0)
                val info = api.playbackInfo(c, MOVIE_ID, PlaybackInfoRequest(mediaSourceId = source.id))
                val master = requireNotNull(info.mediaSources.single().transcodingUrl)
                api.httpClient.newCall(api.mediaRequest(c, master)).execute().use {
                    assertEquals(200, it.code)
                    assertEquals("application/vnd.apple.mpegurl", it.header("Content-Type"))
                    assertArrayEquals(fixtureBytes("downloads/master.m3u8"), it.body!!.bytes())
                }
                val folder = temporary.newFolder()
                val transfer = EngineTransfer(api, auth::credentialsFor)
                val result = transfer.run(DownloadEntry("journey-download", request), folder) {}
                assertEquals(DownloadStatus.COMPLETED, result.status)
                assertEquals(2, result.completedSegments)
                val media = requireNotNull(result.localMedia)
                val manifest = File(URI(media.uri))
                assertTrue(manifest.readText().contains("#EXT-X-ENDLIST"))
                for ((actual, fixture) in listOf("init.mp4" to "init.mp4", "seg_00000.m4s" to "segment-0.m4s",
                    "seg_00001.m4s" to "segment-1.m4s")) {
                    assertArrayEquals(fixtureBytes("downloads/$fixture"), File(manifest.parentFile, actual).readBytes())
                }
                assertArrayEquals(fixtureBytes("downloads/english.vtt"), File(media.subtitles.single().path).readBytes())
                assertArrayEquals(fixtureBytes("downloads/poster.jpg"), File(URI(media.posterUri)).readBytes())
            }
            assertFalse(ledger.toString().contains("UNHANDLED"))
        }
    }

    @Test fun audioRangesResumeStateAndRedactedLedger() = runBlocking<Unit> {
        val ledger = StringWriter()
        JourneyFixtureServer(0, ledger).use { server ->
            val api = JellyfinApi(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build())
            val c = ApiCredentials("http://127.0.0.1:${server.port}", "header-secret", USER_ID)
            val tone = fixtureBytes("journey/tone.m4a")
            assertTrue(tone.size in 1 until 100_000)
            assertEquals("Night Set", api.item(c, AUDIO_ID).name)
            assertTrue(api.playbackInfo(c, AUDIO_ID, PlaybackInfoRequest()).mediaSources.single().supportsDirectPlay)
            val paths = listOf("/Audio/$AUDIO_ID/stream", "/Audio/$AUDIO_ID/stream.m4a",
                "/Audio/$AUDIO_ID/universal", "/Items/$AUDIO_ID/Download")
            for (path in paths) {
                val req = api.mediaRequest(c, path)
                api.httpClient.newCall(req).execute().use {
                    assertEquals(200, it.code)
                    assertEquals("audio/mp4", it.header("Content-Type"))
                    assertArrayEquals(tone, it.body!!.bytes())
                }
                api.httpClient.newCall(req.newBuilder().header("Range", "bytes=10-24").build()).execute().use {
                    assertEquals(206, it.code)
                    assertEquals("bytes 10-24/${tone.size}", it.header("Content-Range"))
                    assertArrayEquals(tone.copyOfRange(10, 25), it.body!!.bytes())
                }
            }
            val unsatisfiable = api.mediaRequest(c, paths.first(), rangeStart = tone.size.toLong())
            api.httpClient.newCall(unsatisfiable).execute().use { assertEquals(416, it.code) }
            val video = api.mediaRequest(c, "/Videos/$MOVIE_ID/stream")
            api.httpClient.newCall(video.newBuilder().header("Range", "bytes=-32").build()).execute().use {
                assertEquals(206, it.code)
                val last = fixtureBytes("downloads/segment-1.m4s")
                assertArrayEquals(last.copyOfRange(last.size - 32, last.size), it.body!!.bytes())
            }

            val report = PlaybackReport(MOVIE_ID, positionTicks = 24_000_000)
            api.reportPlaying(c, report)
            api.reportProgress(c, report)
            api.reportStopped(c, report)
            val resumed = api.item(c, MOVIE_ID).userData
            assertEquals(report.positionTicks, resumed.playbackPositionTicks)
            assertEquals(MOVIE_ID, api.resume(c).items.single().id)
            api.stopEncoding(c, "cleanup")
            val favorited = resumed.copy(isFavorite = true)
            assertEquals(favorited, api.setFavorite(c, MOVIE_ID, true))
            val played = favorited.copy(played = true, playbackPositionTicks = 0)
            assertEquals(played, api.setPlayed(c, MOVIE_ID, true))
            assertEquals(played, api.item(c, MOVIE_ID).userData)
            assertTrue(api.resume(c).items.isEmpty())
            val unplayed = played.copy(played = false)
            assertEquals(unplayed, api.setPlayed(c, MOVIE_ID, false))
            val cleared = unplayed.copy(isFavorite = false)
            assertEquals(cleared, api.setFavorite(c, MOVIE_ID, false))
            assertEquals(cleared, api.item(c, MOVIE_ID).userData)

            val wrongPassword = assertThrows(JellyfinApiException::class.java) {
                runBlocking { api.authenticateByName(c.baseUrl, "journey", "wrong-secret") }
            }
            assertEquals(401, wrongPassword.statusCode)
            val unknown = api.mediaRequest(c, "/missing?probe=1")
            api.httpClient.newCall(unknown).execute().use { assertEquals(404, it.code) }
            val long = unknown.newBuilder().post(("x".repeat(2048) + "truncated-tail").toRequestBody()).build()
            api.httpClient.newCall(long).execute().use { assertEquals(404, it.code) }
            val log = ledger.toString()
            for (path in listOf("Sessions/Playing", "Sessions/Playing/Progress", "Sessions/Playing/Stopped",
                "UserPlayedItems/$MOVIE_ID", "UserFavoriteItems/$MOVIE_ID")) assertTrue("POST /$path" in log)
            assertTrue("PositionTicks\":24000000" in log)
            assertTrue("DELETE /Videos/ActiveEncodings?deviceId=" in log && "playSessionId=cleanup" in log)
            assertTrue("UNHANDLED GET /missing?probe=1" in log)
            assertTrue("Authorization=REDACTED" in log)
            assertTrue("x".repeat(2048) in log)
            assertFalse("truncated-tail" in log || "header-secret" in log || "wrong-secret" in log)
        }
    }
}
