package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.ApiCredentials
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.MediaHttpTimeouts
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.api.PlaybackInfo
import dev.boy.finboy.core.api.ServerProfile
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.data.AuthSession
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadStatus
import java.io.File
import java.util.concurrent.TimeUnit.MILLISECONDS
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadTimeoutTest {
    @get:Rule val temporary = TemporaryFolder()
    private val store get() = DownloadStore(temporary.root)
    private val source = MediaSourceInfo(id = "source", container = "mkv", sizeBytes = 9_000_000_000,
        mediaStreams = listOf(MediaStream(0, "Video", "vc1"), MediaStream(1, "Audio", "dts")))
    private val movie = MediaItem(id = "film", name = "Fixture film", type = "Movie", runTimeTicks = 105_000_000,
        mediaSources = listOf(source))
    private val firstSegment = fixtureBytes("segment-0.m4s")
    private val lastSegment = fixtureBytes("segment-1.m4s")
    private val init = "fixture init"

    private fun manager(server: FixtureServer, mediaTimeoutMillis: Long): EngineDownloadManager {
        val owner = AuthSession(ServerProfile("fixture", server.url, serverId = "server"), "user", "Fixture", "test-token")
        val api = JellyfinApi(MediaHttpTimeouts(remoteTranscodeMillis = mediaTimeoutMillis),
            client = OkHttpClient.Builder().readTimeout(150, MILLISECONDS).build())
        val transfer = EngineTransfer(api) { key ->
            if (key == owner.accountKey) ApiCredentials(server.url, owner.accessToken, owner.userId) else null
        }
        return EngineDownloadManager(store, MutableStateFlow(owner), MutableStateFlow(AppSettings()),
            MutableStateFlow(emptyList()), transfer::run, { _, _ -> }, { emptyFlow() })
    }

    private fun fixtureBytes(file: String) = requireNotNull(javaClass.getResource("/fixtures/downloads/$file")).readBytes()
    private fun binary(bytes: ByteArray) = MockResponse().setBody(Buffer().write(bytes))
    private fun playlist() = MockResponse().setBody(FixtureServer.fixture("downloads/video.m3u8"))
    private fun FixtureServer.negotiate(master: Boolean = false) {
        val path = if (master) "/Videos/master.m3u8" else "/Videos/variants/main.m3u8"
        val response = PlaybackInfo(listOf(source.copy(transcodingUrl = "$path?VideoCodec=h264")), "fixture-session")
        enqueue(JellyfinJson.encodeToString(response))
    }
    private fun FixtureServer.prepareHls() {
        negotiate()
        server.enqueue(playlist())
        enqueue(init)
    }

    private fun FixtureServer.stopEncoding() = enqueue(status = 204)
    private fun FixtureServer.assertRequests(vararg expected: String) {
        assertEquals(expected.size, server.requestCount)
        assertEquals(expected.toList(), expected.map {
            val request = request()
            "${request.method} ${request.requestUrl!!.encodedPath}"
        })
    }

    @Test fun delayedHlsResourcesCompleteBeforeEncodingIsStopped() = runBlocking<Unit> {
        FixtureServer().use { server ->
            manager(server, mediaTimeoutMillis = 1_200).use { engine ->
                val id = engine.enqueue(DownloadRequest(movie))
                server.negotiate(master = true)
                val master = FixtureServer.fixture("downloads/master.m3u8").replace("hvc1.1.6.L93.B0", "avc1.64001f")
                server.server.enqueue(MockResponse().setBody(master).setHeadersDelay(300, MILLISECONDS))
                server.server.enqueue(playlist().setBodyDelay(300, MILLISECONDS))
                server.server.enqueue(MockResponse().setBody(init).setBodyDelay(300, MILLISECONDS))
                server.server.enqueue(binary(firstSegment).setHeadersDelay(300, MILLISECONDS))
                server.server.enqueue(binary(lastSegment).setBodyDelay(300, MILLISECONDS))
                server.stopEncoding()

                engine.drain {}

                val completed = engine.snapshot.value.completed.single()
                assertEquals(2, completed.completedSegments)
                assertEquals((init.length + firstSegment.size + lastSegment.size).toLong(), completed.bytesDownloaded)
                assertNull(completed.lastRetryReason)
                assertArrayEquals(firstSegment, File(store.folder(id), "hls/seg_00000.m4s").readBytes())
                assertArrayEquals(lastSegment, File(store.folder(id), "hls/seg_00001.m4s").readBytes())
                server.assertRequests(PLAYBACK, "GET /Videos/master.m3u8", PLAYLIST, INIT, FIRST, LAST, STOP)
            }
        }
    }

    @Test fun firstPayloadByteEndsPreparingBeforeAWriteAndBodyStallRequeues() = runBlocking<Unit> {
        FixtureServer().use { server ->
            manager(server, mediaTimeoutMillis = 400).use { engine ->
                val id = engine.enqueue(DownloadRequest(movie))
                server.enqueue(status = 524)
                engine.drain {}
                assertEquals(RETRY_TIMEOUT, store.recover().single().lastRetryReason)
                server.assertRequests(PLAYBACK)

                server.prepareHls()
                server.server.enqueue(MockResponse().setBody("ab").throttleBody(1, 3_000, MILLISECONDS))
                server.stopEncoding()
                val changes = mutableListOf<Pair<String?, DownloadEntry>>()
                engine.drain { row ->
                    val preparing = engine.snapshot.value.preparingDownloadId
                    if (changes.isEmpty() || changes.last().first != preparing) {
                        changes += preparing to row
                        if (preparing == null) assertNull(store.recover().single().lastRetryReason)
                    }
                }

                assertEquals(listOf(id, null), changes.map { it.first })
                assertEquals(RETRY_TIMEOUT, changes.first().second.lastRetryReason)
                val firstByte = changes.last().second
                assertEquals(DownloadStatus.DOWNLOADING, firstByte.status)
                assertEquals(0L, firstByte.bytesDownloaded)
                assertEquals(0, firstByte.completedSegments)
                assertNull(firstByte.lastRetryReason)
                assertNull(engine.snapshot.value.preparingDownloadId)
                assertEquals(RETRY_TIMEOUT, engine.snapshot.value.queued.single().lastRetryReason)
                assertEquals(RETRY_TIMEOUT, store.recover().single().lastRetryReason)
                assertFalse(File(store.folder(id), "hls/seg_00000.m4s.part").exists())
                assertEquals(listOf(PLAYBACK, PLAYLIST, INIT, FIRST, STOP), List(5) {
                    val request = server.request()
                    "${request.method} ${request.requestUrl!!.encodedPath}"
                })
            }
        }
    }

    @Test fun gatewayTimeoutsPersistRetryReasonAndEndPreparingWithoutFailingQueue() = runBlocking<Unit> {
        for (status in listOf(504, 524)) FixtureServer().use { server ->
            manager(server, mediaTimeoutMillis = 1_200).use { engine ->
                val id = engine.enqueue(DownloadRequest(movie))
                val next = engine.enqueue(DownloadRequest(movie.copy(id = "second")))
                server.negotiate()
                server.enqueue(status = status)
                server.stopEncoding()
                val preparingStates = mutableListOf<String?>()
                engine.drain { preparingStates += engine.snapshot.value.preparingDownloadId }

                assertTrue(engine.snapshot.value.failed.isEmpty())
                assertEquals(listOf(id, next), engine.snapshot.value.queued.map { it.id })
                assertEquals(RETRY_TIMEOUT, store.recover().first().lastRetryReason)
                assertNull(engine.snapshot.value.queued.last().lastRetryReason)
                assertEquals(listOf(id, null), preparingStates.distinct())
                server.assertRequests(PLAYBACK, PLAYLIST, STOP)

                engine.pause(id)
                assertNull(engine.snapshot.value.paused.single().lastRetryReason)
                assertNull(store.recover().first().lastRetryReason)
                engine.cancel(id)
                engine.cancel(next)
            }
        }
    }

    @Test fun timedOutHlsReinspectionKeepsPublishedSegmentsAndCatalogProgress() = runBlocking<Unit> {
        FixtureServer().use { server ->
            manager(server, mediaTimeoutMillis = 450).use { engine ->
                val id = engine.enqueue(DownloadRequest(movie))
                server.prepareHls()
                server.server.enqueue(binary(firstSegment))
                server.enqueue(status = 504)
                server.stopEncoding()
                engine.drain {}
                val partial = store.recover().single()
                assertEquals(1, partial.completedSegments)
                assertEquals(2, partial.totalSegments)
                assertEquals((init.length + firstSegment.size).toLong(), partial.bytesDownloaded)

                server.negotiate()
                server.server.enqueue(playlist().setBodyDelay(900, MILLISECONDS))
                server.stopEncoding()
                engine.drain { row ->
                    assertEquals(partial.completedSegments, row.completedSegments)
                    assertEquals(partial.totalSegments, row.totalSegments)
                    assertEquals(partial.bytesDownloaded, row.bytesDownloaded)
                }
                val requeued = store.recover().single()
                assertEquals(partial, requeued)
                assertArrayEquals(firstSegment, File(store.folder(id), "hls/seg_00000.m4s").readBytes())

                server.prepareHls()
                server.server.enqueue(binary(lastSegment))
                server.stopEncoding()
                engine.drain { row ->
                    assertTrue(row.bytesDownloaded >= partial.bytesDownloaded)
                    assertTrue(row.completedSegments >= partial.completedSegments)
                }
                assertEquals(2, engine.snapshot.value.completed.single().completedSegments)
                assertNull(engine.snapshot.value.completed.single().lastRetryReason)
                server.assertRequests(PLAYBACK, PLAYLIST, INIT, FIRST, LAST, STOP,
                    PLAYBACK, PLAYLIST, STOP, PLAYBACK, PLAYLIST, INIT, LAST, STOP)
            }
        }
    }

    @Test fun fullyCachedHlsClearsPreparingBeforeRetryingSubtitles() = runBlocking<Unit> {
        FixtureServer().use { server ->
            manager(server, mediaTimeoutMillis = 1_200).use { engine ->
                val item = movie.copy(mediaSources = listOf(source.copy(
                    mediaStreams = source.mediaStreams + MediaStream(2, "Subtitle", "srt"))))
                val id = engine.enqueue(DownloadRequest(item, selectedSubtitleStreamIndices = listOf(2)))
                server.prepareHls()
                server.server.enqueue(binary(firstSegment))
                server.server.enqueue(binary(lastSegment))
                server.enqueue(status = 504)
                server.stopEncoding()
                engine.drain {}
                val cached = store.recover().single()
                assertEquals(2, cached.completedSegments)
                assertEquals(RETRY_TIMEOUT, cached.lastRetryReason)
                val requestsBeforeRetry = server.server.requestCount

                server.prepareHls()
                server.enqueue(FixtureServer.fixture("downloads/english.vtt"))
                server.stopEncoding()
                val phases = mutableListOf<String?>()
                engine.drain { row ->
                    assertEquals(cached.bytesDownloaded, row.bytesDownloaded)
                    assertEquals(cached.completedSegments, row.completedSegments)
                    val preparing = engine.snapshot.value.preparingDownloadId
                    if (phases.isEmpty() || preparing != phases.last()) {
                        phases += preparing
                        if (preparing == null) {
                            assertEquals(DownloadStatus.DOWNLOADING, row.status)
                            assertNull(row.lastRetryReason)
                            assertNull(store.recover().single().lastRetryReason)
                            assertEquals(requestsBeforeRetry + 3, server.server.requestCount)
                        }
                    }
                }

                assertEquals(listOf(id, null), phases)
                assertEquals(1, engine.snapshot.value.completed.single().localMedia!!.subtitles.size)
                server.assertRequests(PLAYBACK, PLAYLIST, INIT, FIRST, LAST, SUBTITLE, STOP,
                    PLAYBACK, PLAYLIST, INIT, SUBTITLE, STOP)
            }
        }
    }

    private companion object {
        const val PLAYBACK = "POST /Items/film/PlaybackInfo"
        const val PLAYLIST = "GET /Videos/variants/main.m3u8"
        const val INIT = "GET /Videos/init.mp4"
        const val FIRST = "GET /Videos/variants/parts/first.m4s"
        const val LAST = "GET /Videos/variants/parts/last.m4s"
        const val SUBTITLE = "GET /Videos/film/source/Subtitles/2/Stream.vtt"
        const val STOP = "DELETE /Videos/ActiveEncodings"
        const val RETRY_TIMEOUT = "Server took too long to prepare — retrying automatically"
    }
}
