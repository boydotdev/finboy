package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.*
import dev.boy.finboy.core.data.*
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineTransferFixtureTest {
    @get:Rule val temporary = TemporaryFolder()
    private val owner = AuthSession(ServerProfile("fixture", "https://fixture.invalid", serverId = "s"), "u", "U", "token")
    private val store get() = DownloadStore(temporary.root)

    private fun fixture(name: String) = requireNotNull(javaClass.getResource("/fixtures/downloads/$name")).readBytes()

    // The application interceptor supplies every response before DNS or a socket is involved.
    private fun manager(reply: (Request) -> Response): EngineDownloadManager {
        val api = JellyfinApi(OkHttpClient.Builder().addInterceptor { reply(it.request()) }.build())
        val transfer = EngineTransfer(api) { key ->
            if (key == owner.accountKey) ApiCredentials(owner.server.primaryUrl, owner.accessToken, owner.userId) else null
        }
        return EngineDownloadManager(store, MutableStateFlow(owner), MutableStateFlow(AppSettings()),
            MutableStateFlow(emptyList()), transfer::run, { _, _ -> }, { emptyFlow() })
    }

    private fun Request.reply(body: ResponseBody, code: Int = 200) =
        Response.Builder().request(this).protocol(Protocol.HTTP_1_1).message("fixture").code(code).body(body)

    private fun dropped(data: ByteArray, after: Int, failure: IOException = IOException("fixture premature EOF")) = object : ResponseBody() {
        override fun contentLength() = data.size.toLong()
        override fun contentType(): MediaType? = null
        private val input = object : ForwardingSource(Buffer().write(data, 0, after)) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val count = super.read(sink, byteCount)
                if (count == -1L) throw failure
                return count
            }
        }.buffer()
        override fun source(): BufferedSource = input
    }

    @Test fun sameLengthReplacementAfterDropRestartsThenRangesFromExactValidatedByte() = runBlocking {
        val media = fixture("init.mp4") + fixture("segment-0.m4s") + fixture("segment-1.m4s")
        assertEquals(7_788, media.size)
        val old = ByteArray(media.size) { 0x61 }
        val ranges = mutableListOf<Pair<String?, String?>>()
        fun open() = manager { request ->
            ranges += request.header("Range") to request.header("If-Range")
            when (ranges.size) {
                1 -> request.reply(dropped(old, 3001)).build()
                2 -> request.reply(dropped(media, 5003)).header("ETag", "\"v2\"").build()
                3 -> request.reply(media.copyOfRange(5003, media.size).toResponseBody(), 206)
                    .header("ETag", "\"v2\"").header("Content-Range", "bytes 5003-7787/7788").build()
                else -> error("Unexpected request")
            }
        }
        val item = MediaItem(id = "clip", type = "Video", container = "mp4", sizeBytes = media.size.toLong())
        val id = open().use { first ->
            val id = first.enqueue(DownloadRequest(item, QualityProfile.ORIGINAL))
            first.drain {}
            assertEquals(3001L, first.snapshot.value.failed.single().bytesDownloaded)
            assertArrayEquals(old.copyOf(3001), File(store.folder(id), "media.mp4.part").readBytes())
            id
        }
        open().use { second ->
            second.resume(id)
            second.drain {}
            assertEquals(5003L, second.snapshot.value.failed.single().bytesDownloaded)
            assertArrayEquals(media.copyOf(5003), File(store.folder(id), "media.mp4.part").readBytes())
        }
        open().use { third ->
            third.resume(id)
            third.drain {}
            assertEquals(listOf(null to null, null to null, "bytes=5003-" to "\"v2\""), ranges)
            val row = third.snapshot.value.completed.single()
            assertArrayEquals(media, File(URI(row.localMedia!!.uri)).readBytes())
            assertEquals(7_788L, row.bytesDownloaded)
            assertEquals(store.bytesIn(store.folder(id)) + store.indexBytes, third.snapshot.value.totalFinboyBytes)
        }
    }

    @Test fun connectionResetDefersWholeBatchAndNextDrainUsesVerifiedSuffix() = runBlocking {
        val media = fixture("init.mp4") + fixture("segment-0.m4s")
        val paths = mutableListOf<String>()
        val ranges = mutableListOf<String?>()
        val modified = "Mon, 30 Nov 2026 09:00:00 GMT"
        manager { request ->
            paths += request.url.encodedPath
            ranges += request.header("Range")
            when (paths.size) {
                1 -> request.reply(dropped(media, 3073, SocketException("connection reset")))
                2 -> {
                    assertEquals(modified, request.header("If-Range"))
                    request.reply(media.copyOfRange(3073, media.size).toResponseBody(), 206)
                        .header("Content-Range", "bytes 3073-5016/5017")
                }
                3 -> request.reply(media.toResponseBody())
                else -> error("Unexpected fixture request")
            }.header("Last-Modified", modified).header("Date", "Mon, 30 Nov 2026 09:10:00 GMT").build()
        }.use { engine ->
            val requests = listOf("pilot", "finale").map {
                DownloadRequest(MediaItem(id = it, type = "Episode", container = "mp4", sizeBytes = 5_017), QualityProfile.ORIGINAL)
            }
            val ids = engine.enqueueBatch(requests)
            engine.drain {}
            assertEquals(ids, engine.snapshot.value.queued.map { it.id })
            assertEquals(listOf(3073L, 0L), engine.snapshot.value.queued.map { it.bytesDownloaded })
            assertEquals("Connection interrupted — retrying automatically", store.recover().first().lastRetryReason)
            assertNull(engine.snapshot.value.preparingDownloadId)
            assertEquals(listOf("/Items/pilot/Download"), paths)
            engine.drain {}
            assertEquals(listOf("/Items/pilot/Download", "/Items/pilot/Download", "/Items/finale/Download"), paths)
            assertEquals(listOf(null, "bytes=3073-", null), ranges)
            assertEquals(ids, engine.snapshot.value.completed.map { it.id })
            for (row in engine.snapshot.value.completed) {
                assertArrayEquals(media, File(URI(row.localMedia!!.uri)).readBytes())
                assertNull(row.lastRetryReason)
            }
        }
    }

    @Test fun queuedHlsRetryClearsItsNoteOnFirstByteAndKeepsProgressDuringReinspection() = runBlocking<Unit> {
        val playlist = fixture("video.m3u8")
        val init = "fixture init".toByteArray()
        val first = fixture("segment-0.m4s")
        var attempt = 0
        manager { request ->
            val path = request.url.encodedPath
            when {
                request.method == "DELETE" -> request.reply("".toResponseBody(), 204)
                request.method == "POST" -> {
                    attempt++
                    if (attempt == 1) request.reply("".toResponseBody(), 504) else request.reply(
                        """{"PlaySessionId":"encode","MediaSources":[{"Id":"src","TranscodingUrl":"/movie/main.m3u8?VideoCodec=h264"}]}"""
                            .toResponseBody())
                }
                path.endsWith(".m3u8") -> request.reply(if (attempt == 3) dropped(playlist, 0, SocketTimeoutException()) else playlist.toResponseBody())
                path.endsWith("init.mp4") -> request.reply(init.toResponseBody())
                path.endsWith("first.m4s") -> request.reply(first.toResponseBody())
                path.endsWith("last.m4s") -> request.reply("".toResponseBody(), 524)
                else -> error("Unexpected fixture path")
            }.build()
        }.use { engine ->
            val item = MediaItem(id = "movie", type = "Movie", runTimeTicks = 105_000_000L,
                mediaSources = listOf(MediaSourceInfo(id = "src", container = "mkv", sizeBytes = 14_925_000_000L)))
            val id = engine.enqueue(DownloadRequest(item))
            engine.drain {}
            val reason = "Server took too long to prepare — retrying automatically"
            assertEquals(reason, store.recover().single().lastRetryReason)

            val preparing = mutableListOf<String?>()
            engine.drain { row ->
                val phase = engine.snapshot.value.preparingDownloadId
                if (preparing.isEmpty() || preparing.last() != phase) {
                    preparing += phase
                    assertEquals(0L, row.bytesDownloaded)
                    assertEquals(if (phase == null) null else reason, store.recover().single().lastRetryReason)
                }
            }
            assertEquals(listOf(id, null), preparing)
            val partial = store.recover().single()
            assertEquals(1, partial.completedSegments)
            assertEquals(2, partial.totalSegments)
            assertEquals((init.size + first.size).toLong(), partial.bytesDownloaded)
            assertEquals(reason, partial.lastRetryReason)

            engine.drain { assertEquals(partial.bytesDownloaded, it.bytesDownloaded) }
            assertEquals(partial, store.recover().single())
            assertEquals(partial, engine.snapshot.value.queued.single())
            assertNull(engine.snapshot.value.preparingDownloadId)
        }
    }

    @Test fun fragmentedMovieRecoversTornReceiptAndPublishesExactOfflineBundle() = runBlocking {
        val init = fixture("init.mp4")
        val first = fixture("segment-0.m4s")
        // A valid BMFF free box makes this fragment cross the production progress interval.
        val padding = ByteBuffer.allocate(256 * 1024).apply { putInt(capacity()); put("free".toByteArray()) }
        val last = fixture("segment-1.m4s") + padding.array()
        val segmentRequests = mutableListOf<String>()
        fun open() = manager { request ->
            val path = request.url.encodedPath
            val body = when {
                request.method == "DELETE" -> byteArrayOf().toResponseBody()
                request.method == "POST" -> """{"PlaySessionId":"encode","MediaSources":[{"Id":"src","TranscodingUrl":"/movie/main.m3u8?VideoCodec=hevc"}]}""".toResponseBody()
                path.endsWith(".m3u8") -> fixture("video.m3u8").toResponseBody()
                path.endsWith("init.mp4") -> init.toResponseBody()
                path.endsWith(".m4s") -> {
                    segmentRequests += path.substringAfterLast('/')
                    when {
                        path.endsWith("first.m4s") -> first.toResponseBody()
                        segmentRequests.size == 2 -> dropped(last, 263_877)
                        else -> last.toResponseBody()
                    }
                }
                else -> error("Unexpected fixture path")
            }
            request.reply(body).build()
        }
        val item = MediaItem(id = "movie", type = "Movie", runTimeTicks = 105_000_000L,
            mediaSources = listOf(MediaSourceInfo(id = "src", container = "mkv", sizeBytes = 14_925_000_000L)))
        val id = open().use { engine ->
            val id = engine.enqueue(DownloadRequest(item))
            var peak = 0L
            engine.drain { peak = maxOf(peak, it.bytesDownloaded) }
            assertEquals(267_161L, peak)
            val failed = engine.snapshot.value.failed.single()
            assertEquals(1, failed.completedSegments)
            assertEquals(5_017L, failed.bytesDownloaded)
            assertEquals(5_081L, failed.onDiskBytes) // init + first fragment + signature and one digest
            id
        }
        val dir = File(store.folder(id), "hls")
        // A subsequent process got as far as renaming the last segment and writing
        // eleven bytes of its 32-byte receipt. The catalog still has the first checkpoint.
        val checkpoint = store.recover().single().copy(status = DownloadStatus.DOWNLOADING, error = null)
        store.write(listOf(checkpoint))
        File(dir, "seg_00001.m4s").writeBytes(last)
        File(dir, ".segments").appendBytes(ByteArray(11))
        open().use { engine ->
            val queued = engine.snapshot.value.queued.single()
            assertEquals(5_017L, queued.bytesDownloaded)
            assertEquals(1, queued.completedSegments)
            assertEquals(270_007L, queued.onDiskBytes)
            engine.drain {}
            val row = engine.snapshot.value.completed.single()
            assertEquals(listOf("first.m4s", "last.m4s", "last.m4s"), segmentRequests)
            assertEquals(269_932L, row.bytesDownloaded)
            assertEquals(2, row.completedSegments)
            assertArrayEquals(init, File(dir, "init.mp4").readBytes())
            assertArrayEquals(first, File(dir, "seg_00000.m4s").readBytes())
            assertArrayEquals(last, File(dir, "seg_00001.m4s").readBytes())
            assertEquals(96L, File(dir, ".segments").length())
            val manifest = """
                #EXTM3U
                #EXT-X-VERSION:7
                #EXT-X-TARGETDURATION:6
                #EXT-X-MEDIA-SEQUENCE:10
                #EXT-X-MAP:URI="init.mp4"
                #EXTINF:6.000,
                seg_00000.m4s
                #EXTINF:4.500,
                seg_00001.m4s
                #EXT-X-ENDLIST
            """.trimIndent() + "\n"
            assertArrayEquals(manifest.toByteArray(), File(URI(row.localMedia!!.uri)).readBytes())
            val bytes = 269_932L + 96 + manifest.toByteArray().size + File(store.folder(id), "meta.json").length()
            assertEquals(bytes, row.onDiskBytes)
            assertEquals(bytes + store.indexBytes, engine.snapshot.value.totalFinboyBytes)
        }
        File(dir, "seg_00000.m4s").delete()
        open().use { engine ->
            assertNull(engine.localPlayableFor(item.id))
            assertEquals(id, engine.snapshot.value.failed.single().id)
            engine.resume(id)
            engine.drain {}
            assertEquals(listOf("first.m4s", "last.m4s", "last.m4s", "first.m4s"), segmentRequests)
            assertArrayEquals(first, File(dir, "seg_00000.m4s").readBytes())
            engine.delete(id)
            assertEquals(2L, engine.snapshot.value.totalFinboyBytes)
        }
    }
}
