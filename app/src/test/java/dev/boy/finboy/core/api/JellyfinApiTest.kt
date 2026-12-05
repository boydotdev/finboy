package dev.boy.finboy.core.api

import dev.boy.finboy.core.data.QualityProfile
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test

class JellyfinApiTest {
    private val identity = ClientIdentity("Fixture Phone", "fixture-device", "0.2.0")
    private fun api() = JellyfinApi(identity = identity)

    @Test fun coldPlaybackInfoUsesLongerTimeoutWhileMetadataAndStopEncodingKeepBaseTimeout() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val api = JellyfinApi(MediaHttpTimeouts(playbackInfoMillis = 1_200),
                client = OkHttpClient.Builder().readTimeout(150, TimeUnit.MILLISECONDS).build(), identity = identity)
            val credentials = ApiCredentials(server.url, "fixture-token", "fixture-user")
            fun delayed(body: String) = MockResponse().setBody(body).setBodyDelay(350, TimeUnit.MILLISECONDS)
            server.server.enqueue(delayed(FixtureServer.fixture("playback-info.json")))
            assertEquals("fixture-session", api.playbackInfo(credentials, "movie", PlaybackInfoRequest()).playSessionId)
            server.server.enqueue(delayed("{}"))
            assertThrows(SocketTimeoutException::class.java) { runBlocking { api.item(credentials, "movie") } }
            server.server.enqueue(delayed("{}"))
            assertThrows(SocketTimeoutException::class.java) { runBlocking { api.stopEncoding(credentials, "fixture-session") } }
            assertEquals(listOf("POST", "GET", "DELETE"), List(3) { server.request().method })
        }
    }

    @Test fun fixturesDecodeAllMediaKindsAndFutureFields() {
        val page = JellyfinJson.decodeFromString<ItemPage>(FixtureServer.fixture("items.json"))
        assertEquals(8, page.totalRecordCount)
        val movie = page.items.first()
        assertEquals("Fixture Movie, The", movie.sortName)
        assertEquals("2025-03-12T08:30:00.0000000Z", movie.dateCreated)
        assertEquals("movie-logo", movie.imageTags["Logo"])
        assertEquals("series-1", page.items[3].parentLogoItemId)
        assertEquals("series-logo", page.items[3].parentLogoImageTag)
        assertNull(page.items.last().parentLogoItemId)
        assertNull(page.items.last().parentLogoImageTag)
        assertEquals(14925000000, movie.mediaSources.first().sizeBytes)
        assertEquals("HDR10", movie.mediaSources.first().mediaStreams.first().videoRangeType)
        assertTrue(movie.mediaSources.first().mediaStreams[2].isTextSubtitle)
        assertFalse(movie.mediaSources.first().isDirectlyPlayableOnAndroid())
        assertTrue(page.items[4].mediaSources.first().isDirectlyPlayableOnAndroid())
        assertTrue(page.items[5].isAudio)
        assertEquals(10000, movie.trickplay["source-1"]?.get("320")?.interval)
        assertEquals(emptyList<MediaSourceInfo>(), page.items.last().mediaSources)
        assertEquals(UserData(), page.items.last().userData)
        val playback = JellyfinJson.decodeFromString<PlaybackInfo>(FixtureServer.fixture("playback-info.json"))
        assertEquals("fixture-session", playback.playSessionId)
        assertEquals("External", playback.mediaSources.first().mediaStreams.last().deliveryMethod)
        val segments = JellyfinJson.decodeFromString<MediaSegmentsResult>(FixtureServer.fixture("media-segments.json"))
        assertEquals(listOf("Intro", "Outro", "Recap"), segments.items.map { it.type })
        val quick = JellyfinJson.decodeFromString<QuickConnectResult>(FixtureServer.fixture("quick-connect.json"))
        assertEquals("123456", quick.code)
    }

    @Test fun authHeaderQuotesFieldsAndOmitsPreauthToken() {
        assertEquals("MediaBrowser Client=\"Finboy\", Device=\"Fixture Phone\", DeviceId=\"fixture-device\", Version=\"0.2.0\"", AuthorizationHeader.build(identity))
        assertTrue(AuthorizationHeader.build(identity, "fixture-token").endsWith("Token=\"fixture-token\""))
        assertTrue(AuthorizationHeader.build(identity.copy(device = "A\"B\\C")).contains("A\\\"B\\\\C"))
        assertThrows(IllegalArgumentException::class.java) { AuthorizationHeader.build(identity, "bad\r\nvalue") }
    }

    @Test fun headersPathsQueryAndBodiesMatchContract() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val api = api()
            server.enqueueFixture("authentication.json")
            api.authenticateByName(server.url, "fixture-name", "synthetic-password")
            val login = server.request()
            assertEquals("/Users/AuthenticateByName", login.path)
            assertEquals("POST", login.method)
            assertFalse(login.getHeader("Authorization")!!.contains("Token="))
            assertEquals("synthetic-password", JellyfinJson.parseToJsonElement(login.body.readUtf8()).let { (it as kotlinx.serialization.json.JsonObject)["Pw"] }.let { (it as kotlinx.serialization.json.JsonPrimitive).content })
            val c = ApiCredentials(server.url, "fixture-token", "fixture-user")
            server.enqueueFixture("items.json")
            api.items(c, mapOf("SearchTerm" to "a & b", "StartIndex" to "60"))
            val browse = server.request()
            assertEquals("a & b", browse.requestUrl!!.queryParameter("SearchTerm"))
            assertEquals("60", browse.requestUrl!!.queryParameter("StartIndex"))
            assertEquals("1", browse.requestUrl!!.queryParameter("ImageTypeLimit"))
            assertEquals("Primary,Backdrop,Thumb,Logo", browse.requestUrl!!.queryParameter("EnableImageTypes"))
            val fields = browse.requestUrl!!.queryParameter("Fields")!!.split(',')
            assertTrue(fields.containsAll(listOf("RunTimeTicks", "SortName", "DateCreated")))
            assertTrue(browse.getHeader("Authorization")!!.contains("Token=\"fixture-token\""))
            server.enqueueFixture("playback-info.json")
            val source = api.playbackInfo(c, "movie-1", PlaybackInfoRequest(isPlayback = false, autoOpenLiveStream = false)).mediaSources.single()
            server.request()
            server.enqueueFixture("playback-info.json")
            api.playbackInfo(c, "movie-1", PlaybackProfileBuilder.downloadRequest(QualityProfile.COMPACT, source.id))
            val download = server.request()
            assertEquals("/Items/movie-1/PlaybackInfo", download.path)
            val request = JellyfinJson.decodeFromString<PlaybackInfoRequest>(download.body.readUtf8())
            assertEquals("source-1", request.mediaSourceId)
            assertEquals(-1, request.subtitleStreamIndex)
            server.enqueue()
            api.stopEncoding(c, "fixture-session")
            assertEquals("/Videos/ActiveEncodings?deviceId=fixture-device&playSessionId=fixture-session", server.request().path)
        }
    }

    @Test fun allReadAndWatchEndpointsUseArchitecturePaths() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val api = api(); val c = ApiCredentials(server.url, "fixture-token", "fixture-user")
            suspend fun check(fixture: String, expected: String, block: suspend () -> Unit) {
                server.enqueue(fixture); block(); assertEquals(expected, server.request().requestUrl!!.encodedPath)
            }
            check("true", "/QuickConnect/Enabled") { api.quickConnectEnabled(server.url) }
            check(FixtureServer.fixture("quick-connect.json"), "/QuickConnect/Initiate") { api.initiateQuickConnect(server.url) }
            check(FixtureServer.fixture("quick-connect.json"), "/QuickConnect/Connect") { api.connectQuickConnect(server.url, "fixture-secret") }
            check(FixtureServer.fixture("authentication.json"), "/Users/AuthenticateWithQuickConnect") { api.authenticateWithQuickConnect(server.url, "fixture-secret") }
            check("{}", "/UserViews") { api.userViews(c) }
            check("{}", "/UserItems/Resume") { api.resume(c) }
            check("{}", "/Shows/NextUp") { api.nextUp(c) }
            check("[]", "/Items/Latest") { api.latest(c, "library-1") }
            check("{}", "/Items/movie-1") { api.item(c, "movie-1") }
            check("[]", "/Items/movie-1/LocalTrailers") { api.localTrailers(c, "movie-1") }
            check("{}", "/Shows/series-1/Seasons") { api.seasons(c, "series-1") }
            check("{}", "/Shows/series-1/Episodes") { api.episodes(c, "series-1", "season-1") }
            check("{}", "/Items/movie-1/Similar") { api.similar(c, "movie-1") }
            check(FixtureServer.fixture("media-segments.json"), "/MediaSegments/movie-1") { api.mediaSegments(c, "movie-1") }
            check("", "/Sessions/Playing") { api.reportPlaying(c, PlaybackReport("movie-1")) }
            check("", "/Sessions/Playing/Progress") { api.reportProgress(c, PlaybackReport("movie-1", 123456789)) }
            check("", "/Sessions/Playing/Stopped") { api.reportStopped(c, PlaybackReport("movie-1")) }
            check("{}", "/UserPlayedItems/movie-1") { api.setPlayed(c, "movie-1", false) }
            check("{}", "/UserFavoriteItems/movie-1") { api.setFavorite(c, "movie-1", true) }
        }
    }

    @Test fun cleartextAllowlistAndMediaOriginsAreStrict() {
        val api = api()
        listOf("localhost", "127.0.0.1", "10.0.2.2", "192.168.1.1", "10.20.30.40", "172.20.0.2", "100.64.1.2", "nas.local")
            .forEach { EndpointSecurity.baseUrl("http://$it:8096/jellyfin") }
        assertThrows(IllegalArgumentException::class.java) { EndpointSecurity.baseUrl("http://example.com") }
        assertThrows(IllegalArgumentException::class.java) { EndpointSecurity.baseUrl("http://203.0.113.10") }
        assertThrows(IllegalArgumentException::class.java) { EndpointSecurity.baseUrl("http://100.128.0.1") }
        assertThrows(IllegalArgumentException::class.java) { EndpointSecurity.baseUrl("https://user:secret@example.com") }
        assertThrows(IllegalArgumentException::class.java) { EndpointSecurity.baseUrl("https://example.com?api_key=secret") }
        assertEquals("/jellyfin/System/Info/Public", api.url("https://example.invalid/jellyfin", "System/Info/Public").encodedPath)
        val c = ApiCredentials("https://example.invalid", "fixture-token", "fixture-user")
        assertEquals("/Videos/a/master.m3u8", api.resolveMediaUrl(c, "/Videos/a/master.m3u8").encodedPath)
        assertThrows(IllegalArgumentException::class.java) { api.resolveMediaUrl(c, "https://foreign.invalid/media") }
        assertThrows(IllegalArgumentException::class.java) { api.resolveMediaUrl(c, "http://example.invalid/media") }
    }

    @Test fun redirectsNeverReplayCredentialsOrPasswords() = runBlocking<Unit> {
        FixtureServer().use { origin -> FixtureServer().use { target ->
            origin.server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", target.url + "/stolen"))
            val client = JellyfinApi(OkHttpClient.Builder().followRedirects(true).build(), identity)
            try { client.authenticateByName(origin.url, "fixture", "synthetic-password"); fail("Redirect was accepted") } catch (e: JellyfinApiException) { assertEquals(307, e.statusCode) }
            assertEquals(0, target.server.requestCount)
            assertEquals(1, origin.server.requestCount)
        } }
    }

    @Test fun profilesProvideHevcFallbackFmp4StereoAndExternalSubtitles() {
        val p = PlaybackProfileBuilder.download(QualityProfile.COMPACT)
        assertEquals("hevc,h264", p.transcodingProfiles.single().videoCodec)
        assertEquals("mp4", p.transcodingProfiles.single().container)
        assertEquals("hls", p.transcodingProfiles.single().protocol)
        assertEquals(6, p.transcodingProfiles.single().segmentLength)
        assertEquals("2", p.transcodingProfiles.single().maxAudioChannels)
        assertTrue(p.subtitleProfiles.all { it.method == "External" })
        assertTrue(p.codecProfiles.first().conditions.any { it.property == "VideoBitrate" && it.value == "1200000" })
        assertFalse(PlaybackProfileBuilder.downloadRequest(QualityProfile.COMPACT, "source-1").allowVideoStreamCopy)
        val original = PlaybackProfileBuilder.downloadRequest(QualityProfile.ORIGINAL)
        assertTrue(original.enableDirectPlay)
        assertFalse(original.enableTranscoding)
        assertNull(PlaybackProfileBuilder.downloadRequest(QualityProfile.COMPACT_AUDIO).mediaSourceId)
        assertTrue(PlaybackProfileBuilder.download(QualityProfile.COMPACT, true).subtitleProfiles.any { it.format == "pgssub" && it.method == "Encode" })
        assertEquals(96000, PlaybackProfileBuilder.download(QualityProfile.COMPACT_AUDIO).musicStreamingTranscodingBitrate)
    }
    @Test fun mountedMediaPathsRangeAndSubtitlePolicyAreSafe() {
        val c = ApiCredentials("https://fixture.invalid/jellyfin", "fixture-token", "fixture-user")
        val api = api()
        assertEquals("/jellyfin/Videos/movie-1/master.m3u8", api.resolveMediaUrl(c, "/Videos/movie-1/master.m3u8?x=a%2Fb").encodedPath)
        assertEquals("a/b", api.resolveMediaUrl(c, "/Videos/movie-1/master.m3u8?x=a%2Fb").queryParameter("x"))
        assertEquals("/jellyfin/Videos/movie-1/master.m3u8", api.resolveMediaUrl(c, "/jellyfin/Videos/movie-1/master.m3u8").encodedPath)
        val request = api.mediaRequest(c, "/Items/movie-1/Download", 128)
        assertEquals("bytes=128-", request.header("Range"))
        assertTrue(request.header("Authorization")!!.contains("fixture-token"))
        assertFalse(request.url.toString().contains("fixture-token"))
        assertEquals(-1, PlaybackProfileBuilder.downloadRequest(QualityProfile.COMPACT, "source-1", subtitleStreamIndex = 3).subtitleStreamIndex)
        assertEquals(3, PlaybackProfileBuilder.downloadRequest(QualityProfile.COMPACT, "source-1", subtitleStreamIndex = 3, burnInBitmapSubtitles = true).subtitleStreamIndex)
        assertThrows(IllegalArgumentException::class.java) { PlaybackProfileBuilder.downloadRequest(QualityProfile.COMPACT, subtitleStreamIndex = 3, burnInBitmapSubtitles = true) }
        assertThrows(IllegalArgumentException::class.java) { PlaybackProfileBuilder.downloadRequest(QualityProfile.COMPACT) }
        assertThrows(IllegalArgumentException::class.java) { PlaybackProfileBuilder.downloadRequest(QualityProfile.COMPACT, " ") }
        val hevc = PlaybackProfileBuilder.download(QualityProfile.COMPACT, serverSupportsHevc = true)
        val h264 = PlaybackProfileBuilder.download(QualityProfile.COMPACT, serverSupportsHevc = false)
        assertEquals("hevc", hevc.transcodingProfiles.single().videoCodec)
        assertEquals("h264", h264.transcodingProfiles.single().videoCodec)
        assertTrue(hevc.codecProfiles.first().conditions.any { it.property == "VideoBitrate" && it.value == "850000" })
        assertTrue(h264.codecProfiles.first().conditions.any { it.property == "VideoBitrate" && it.value == "1200000" })
        assertEquals("/jellyfin/Audio/set-1/stream.m4a", api.audioStreamUrl(c, "set-1").encodedPath)
        assertEquals("false", api.audioStreamUrl(c, "set-1").queryParameter("Static"))
    }

}
