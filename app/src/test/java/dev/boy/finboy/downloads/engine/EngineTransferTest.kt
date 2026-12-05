package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.ApiCredentials
import dev.boy.finboy.core.api.ClientIdentity
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.api.PlaybackInfo
import dev.boy.finboy.core.api.PlaybackInfoRequest
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.core.data.TransferMode
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EngineTransferTest {
    @get:Rule val temporary = TemporaryFolder()
    private val api = JellyfinApi(identity = ClientIdentity("fixture", "test-device", "1"))
    private val source = MediaSourceInfo(id = "source-two", container = "mkv", sizeBytes = 9_000_000_000,
        mediaStreams = listOf(MediaStream(0, "Video", "vc1"), MediaStream(1, "Audio", "dts"),
            MediaStream(2, "Subtitle", "subrip", language = "eng", isDefault = true), MediaStream(3, "Subtitle", "pgssub")))
    private val item = MediaItem(id = "film", serverId = "server", name = "Fixture film", runTimeTicks = 105_000_000,
        mediaSources = listOf(source))
    private fun entry(item: MediaItem = this.item, profile: QualityProfile = QualityProfile.COMPACT) =
        DownloadEntry("bundle", DownloadRequest(item, profile, "server", "user"))
    private fun engine(server: FixtureServer) = EngineTransfer(api) { owner ->
        if (owner == "server:user") ApiCredentials(server.url + "/mount", "fixture-header-token", "user") else null
    }
    private fun fixture(name: String) = FixtureServer.fixture("downloads/$name")
    private fun fixtureBytes(name: String) = requireNotNull(javaClass.getResource("/fixtures/downloads/$name")).readBytes()
    private fun FixtureServer.serve(handler: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = handler(request)
        }
    }
    private fun playback(session: String, path: String) = MockResponse().setBody(JellyfinJson.encodeToString(
        PlaybackInfo(listOf(source.copy(transcodingUrl = path)), session)))
    private fun binary(bytes: ByteArray) = MockResponse().setBody(Buffer().write(bytes))
    private fun diskBytes(dir: File) = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    @Test fun discoversSelectedSourceAndNegotiatesHevcFromMasterWithExternalTextAndExplicitBurnIn() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            val negotiation = CopyOnWriteArrayList<PlaybackInfoRequest>()
            server.serve { r ->
                requests.add(r)
                when (r.requestUrl!!.encodedPath) {
                    "/mount/Items/film/PlaybackInfo" -> {
                        negotiation += JellyfinJson.decodeFromString<PlaybackInfoRequest>(r.body.clone().readUtf8())
                        when (negotiation.size) {
                            1 -> MockResponse().setBody(JellyfinJson.encodeToString(PlaybackInfo(listOf(source.copy(id = "other"), source))))
                            2 -> playback("probe", "/Videos/film/master.m3u8?api_key=fixture-query-secret")
                            else -> playback("precise", "/Videos/film/master.m3u8?VideoCodec=hevc")
                        }
                    }
                    "/mount/Videos/film/master.m3u8" -> MockResponse().setBody(fixture("master.m3u8"))
                    "/mount/Videos/film/variants/main.m3u8" -> MockResponse().setBody(fixture("video.m3u8"))
                    "/mount/Videos/film/init.mp4" -> binary(fixtureBytes("init.mp4"))
                    "/mount/Videos/film/variants/parts/first.m4s" -> binary(fixtureBytes("segment-0.m4s"))
                    "/mount/Videos/film/variants/parts/last.m4s" -> binary(fixtureBytes("segment-1.m4s"))
                    "/mount/Videos/film/source-two/Subtitles/2/Stream.vtt" -> MockResponse().setBody(fixture("english.vtt"))
                    "/mount/Items/film/Images/Primary" -> binary(fixtureBytes("poster.jpg"))
                    "/mount/Items/film/Images/Backdrop" -> binary(ByteArray(150_001))
                    "/mount/Videos/ActiveEncodings" -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val start = entry(item.copy(mediaSources = emptyList(), imageTags = mapOf("Primary" to "poster"),
                backdropImageTags = listOf("backdrop")))
            val request = start.request.copy(mediaSourceId = source.id, selectedAudioStreamIndex = 1,
                selectedSubtitleStreamIndices = listOf(2, 3), burnInBitmapSubtitles = true)
            val folder = temporary.newFolder()
            val result = engine(server).run(start.copy(request = request), folder) {}
            assertEquals(listOf(null, source.id, source.id), negotiation.map { it.mediaSourceId })
            assertFalse(negotiation.first().isPlayback)
            assertFalse(negotiation.first().autoOpenLiveStream)
            assertEquals(listOf("hevc,h264", "hevc"), negotiation.drop(1).map { it.deviceProfile.transcodingProfiles.single().videoCodec })
            assertEquals(listOf(1_296_000, 946_000), negotiation.drop(1).map { it.maxStreamingBitrate })
            assertTrue(negotiation.drop(1).all { it.audioStreamIndex == 1 && it.subtitleStreamIndex == 3 && it.userId == "user" })
            assertEquals("hevc", result.codec)
            assertEquals(854, result.width)
            assertEquals(480, result.height)
            assertEquals(DownloadStatus.COMPLETED, result.status)
            val local = requireNotNull(result.localMedia)
            val playlist = File(URI(local.uri)).readText()
            assertTrue("init.mp4" in playlist && "seg_00001.m4s" in playlist && "#EXTINF:4.500," in playlist)
            assertFalse("?" in playlist || "http" in playlist)
            assertArrayEquals(fixtureBytes("segment-1.m4s"), File(folder, "hls/seg_00001.m4s").readBytes())
            assertEquals(fixture("english.vtt"), File(local.subtitles.single().path).readText())
            assertTrue(local.subtitles.single().isDefault)
            assertTrue(result.hasBurnedInSubtitles)
            assertEquals("hevc", dev.boy.finboy.core.data.DownloadSnapshot(listOf(result)).lastServedVideoCodec)
            assertEquals(File(folder, "poster.jpg").toURI().toASCIIString(), local.posterUri)
            assertNull(local.backdropUri)
            assertArrayEquals(fixtureBytes("poster.jpg"), File(folder, "poster.jpg").readBytes())
            assertFalse(File(folder, "backdrop.jpg").exists())
            assertFalse("fixture-query-secret" in File(folder, "meta.json").readText())
            assertEquals(diskBytes(folder), result.onDiskBytes)
            assertTrue(requests.all { it.getHeader("Authorization")!!.contains("Token=\"fixture-header-token\"") })
            assertTrue(requests.none { "api_key" in it.path.orEmpty() })
            assertEquals(listOf("probe", "precise"), requests.filter { it.method == "DELETE" }.map { it.requestUrl!!.queryParameter("playSessionId") })
        }
    }

    @Test fun ambiguousCodecQueryUsesInitSampleDescriptionEvenWhenSourceIsH264() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val negotiation = CopyOnWriteArrayList<PlaybackInfoRequest>()
            server.serve { r ->
                when {
                    r.method == "POST" -> {
                        negotiation += JellyfinJson.decodeFromString<PlaybackInfoRequest>(r.body.clone().readUtf8())
                        playback("video-${negotiation.size}", "/Videos/main.m3u8?VideoCodec=hevc,h264")
                    }
                    r.method == "DELETE" -> MockResponse().setResponseCode(204)
                    r.path!!.contains("main.m3u8") -> MockResponse().setBody(fixture("video.m3u8"))
                    r.path!!.contains("init.mp4") -> binary(fixtureBytes("init.mp4"))
                    r.path!!.contains("first.m4s") -> binary(fixtureBytes("segment-0.m4s"))
                    else -> binary(fixtureBytes("segment-1.m4s"))
                }
            }
            val original = source.copy(mediaStreams = listOf(MediaStream(0, "Video", "h264")))
            val result = engine(server).run(entry(item.copy(mediaSources = listOf(original))), temporary.newFolder()) {}
            assertEquals("hevc", result.codec)
            assertEquals(listOf(1_296_000, 946_000), negotiation.map { it.maxStreamingBitrate })
            assertTrue(negotiation.all { it.subtitleStreamIndex == -1 })
        }
    }

    @Test fun droppedSegmentResumesWithOnlyVerifiedSegmentsAndDiscardsDamagedPart() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val first = AtomicInteger()
            val last = AtomicInteger()
            val stops = AtomicInteger()
            server.serve { r ->
                when {
                    r.method == "DELETE" -> { stops.incrementAndGet(); MockResponse().setResponseCode(204) }
                    r.method == "POST" -> playback("session", "/Videos/variants/main.m3u8?VideoCodec=h264")
                    r.path!!.contains("main.m3u8") -> MockResponse().setBody(fixture("video.m3u8"))
                    r.path!!.contains("init.mp4") -> MockResponse().setBody("init")
                    r.path!!.contains("first.m4s") -> { first.incrementAndGet(); MockResponse().setBody("segment one") }
                    last.incrementAndGet() == 1 -> binary(ByteArray(2 * WRITE_INTERVAL)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                    else -> MockResponse().setBody("segment two")
                }
            }
            val folder = temporary.newFolder()
            val engine = engine(server)
            assertThrows(IOException::class.java) { runBlocking { engine.run(entry(), folder) {} } }
            assertEquals(1, stops.get())
            assertTrue(File(folder, "hls/seg_00000.m4s").isFile)
            assertFalse(File(folder, "hls/index.m3u8").exists())
            assertFalse(File(folder, "hls/seg_00001.m4s.part").exists())
            File(folder, "hls/seg_00001.m4s.part").writeText("torn process write")
            File(folder, "hls/seg_00000.m4s.part").writeText("stale temp beside verified segment")
            val result = engine.run(entry(), folder) {}
            assertEquals(1, first.get())
            assertEquals(2, last.get())
            assertEquals(2, stops.get())
            assertEquals(2, result.completedSegments)
            assertFalse(folder.walkTopDown().any { it.name.endsWith(".part") })
            assertEquals("h264", result.codec)
            assertEquals("segment two", File(folder, "hls/seg_00001.m4s").readText())
            File(folder, "hls/seg_00000.m4s").writeText("segment bad")
            engine.run(entry(), folder) {}
            assertEquals(2, first.get())
            assertEquals("segment one", File(folder, "hls/seg_00000.m4s").readText())
        }
    }

    @Test fun storageCheckCanInterruptAnUnknownLengthSegmentBeforePublication() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val dir = temporary.newFolder()
            val stops = AtomicInteger()
            server.serve { r ->
                when {
                    r.method == "POST" -> playback("quota-session", "/Videos/variants/main.m3u8?VideoCodec=h264")
                    r.method == "DELETE" -> { stops.incrementAndGet(); MockResponse().setResponseCode(204) }
                    r.path!!.contains("main.m3u8") -> MockResponse().setBody(fixture("video.m3u8"))
                    r.path!!.contains("init.mp4") -> MockResponse().setBody("init")
                    else -> MockResponse().setChunkedBody(Buffer().write(ByteArray(3 * WRITE_INTERVAL)), 8192)
                }
            }
            var observed = 0L
            val part = File(dir, "hls/seg_00000.m4s.part")
            assertThrows(DownloadStorageException::class.java) {
                runBlocking {
                    engine(server).run(entry(), dir) {
                        if (part.length() >= WRITE_INTERVAL) {
                            observed = part.length()
                            throw DownloadStorageException("test quota")
                        }
                    }
                }
            }
            assertEquals(WRITE_INTERVAL.toLong(), observed)
            assertFalse(part.exists())
            assertFalse(File(dir, "hls/index.m3u8").exists())
            assertEquals(1, stops.get())
        }
    }

    @Test fun cancellationClosesStalledSegmentAndStopsItsSession() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val reading = CompletableDeferred<Unit>()
            val stopped = CopyOnWriteArrayList<String?>()
            server.serve { r ->
                when {
                    r.method == "DELETE" -> { stopped.add(r.requestUrl!!.queryParameter("playSessionId")); MockResponse().setResponseCode(204) }
                    r.method == "POST" -> playback("cancel-me", "/Videos/variants/main.m3u8?VideoCodec=h264&PlaySessionId=url-session&api_key=query-secret")
                    r.path!!.contains("main.m3u8") -> MockResponse().setBody(fixture("video.m3u8"))
                    r.path!!.contains("init.mp4") -> MockResponse().setBody("init")
                    else -> { reading.complete(Unit); MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }
                }
            }
            val dir = temporary.newFolder()
            val job = launch { engine(server).run(entry(), dir) {} }
            withTimeout(5_000) {
                reading.await()
                assertEquals(setOf("cancel-me", "url-session"), dir.listFiles().orEmpty()
                    .filter { it.name.startsWith(".encoding-session") }.map { it.readText() }.toSet())
                job.cancelAndJoin()
                assertEquals(listOf("cancel-me", "url-session"), stopped.toList())
                assertFalse(dir.list().orEmpty().any { it.startsWith(".encoding-session") })
            }
            assertFalse(File(dir, "hls/index.m3u8").exists())
            assertFalse(dir.walkTopDown().any { it.name.endsWith(".part") })
        }
    }

    @Test fun accountAndOriginAreCheckedBeforeSendingMediaRequests() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val transfer = engine(server)
            val wrong = entry().let { it.copy(request = it.request.copy(userId = "another-user")) }
            assertThrows(IOException::class.java) { runBlocking { transfer.run(wrong, temporary.newFolder()) {} } }
            assertEquals(0, server.server.requestCount)
            FixtureServer().use { foreign ->
                server.serve { r ->
                    when {
                        r.method == "POST" -> playback("refused", "/master.m3u8?VideoCodec=h264")
                        r.method == "DELETE" -> MockResponse().setResponseCode(204)
                        else -> MockResponse().setBody(fixture("video.m3u8").replace("parts/last.m4s", foreign.url + "/media"))
                    }
                }
                assertThrows(IllegalArgumentException::class.java) { runBlocking { transfer.run(entry(), temporary.newFolder()) {} } }
                assertEquals(0, foreign.server.requestCount)
                assertEquals(3, server.server.requestCount)
            }
        }
    }

    @Test fun compactAudioCarriesSelectionAndStopsNamedSession() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val audio = JellyfinJson.decodeFromString<MediaItem>(FixtureServer.fixture("audio-set.json")).copy(
                mediaSources = listOf(MediaSourceInfo(id = "track", container = "mp3", sizeBytes = 12_000_000)),
            )
            server.serve { request ->
                when (request.requestUrl?.encodedPath) {
                    "/mount/Audio/${audio.id}/stream.m4a" -> MockResponse().setBody("encoded m4a")
                    "/mount/Items/${audio.albumId}/Images/Primary" -> binary(fixtureBytes("poster.jpg"))
                    "/mount/Videos/ActiveEncodings" -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val start = entry(audio, QualityProfile.COMPACT_AUDIO)
            val result = engine(server).run(start.copy(request = start.request.copy(selectedAudioStreamIndex = 1)), temporary.newFolder()) {}
            val request = server.request().requestUrl!!
            assertEquals("/mount/Audio/${audio.id}/stream.m4a", request.encodedPath)
            assertEquals("false", request.queryParameter("Static"))
            assertEquals("96000", request.queryParameter("AudioBitRate"))
            assertEquals("1", request.queryParameter("AudioStreamIndex"))
            val id = requireNotNull(request.queryParameter("PlaySessionId"))
            val artRequest = server.request()
            assertEquals("/mount/Items/${audio.albumId}/Images/Primary", artRequest.requestUrl!!.encodedPath)
            assertEquals(audio.albumPrimaryImageTag, artRequest.requestUrl!!.queryParameter("tag"))
            assertTrue(artRequest.getHeader("Authorization")!!.contains("fixture-header-token"))
            assertFalse(artRequest.path!!.contains("fixture-header-token"))
            assertEquals(id, server.request().requestUrl!!.queryParameter("playSessionId"))
            assertEquals(TransferMode.AUDIO, result.transferMode)
            assertEquals("audio/mp4", result.localMedia!!.mimeType)
            assertEquals("encoded m4a", File(URI(result.localMedia!!.uri)).readText())
            assertArrayEquals(fixtureBytes("poster.jpg"), File(URI(result.localMedia.posterUri!!)).readBytes())
            assertNull(result.localMedia.backdropUri)
        }
    }
}
