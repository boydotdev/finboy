package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.ApiCredentials
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.QualityProfile
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URI
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DirectFileDownloaderTest {
    @get:Rule val temporary = TemporaryFolder()
    private val data = ByteArray(4 * WRITE_INTERVAL) { (it * 17 + it / WRITE_INTERVAL).toByte() }
    private val source = MediaSourceInfo(id = "src", container = "mp4", sizeBytes = data.size.toLong(), eTag = "version1")
    private val item = MediaItem(id = "film", mediaSources = listOf(source))
    private val entry = DownloadEntry("id", DownloadRequest(item, QualityProfile.ORIGINAL, "server", "user"))
    private val api = JellyfinApi()
    private fun transfer(server: FixtureServer) = EngineTransfer(api) { ApiCredentials(server.url, "fixture", "user") }
    private fun response(from: Int = 0) = MockResponse().setBody(Buffer().write(data, from, data.size - from)).setHeader("ETag", "\"v1\"")

    private fun interrupted(server: FixtureServer, dir: File): Int {
        server.server.enqueue(response().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        assertThrows(IOException::class.java) { runBlocking { transfer(server).run(entry, dir) {} } }
        assertNull(server.request().getHeader("Range"))
        assertFalse(File(dir, "media.mp4").exists())
        return File(dir, "media.mp4.part").length().toInt().also { assertTrue(it in 1 until data.size) }
    }

    @Test fun writesVerifiedSuffixAfterNetworkDrop() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val dir = temporary.newFolder()
            val offset = interrupted(server, dir)
            server.server.enqueue(response(offset).setResponseCode(206)
                .setHeader("Content-Range", "bytes $offset-${data.lastIndex}/${data.size}"))
            val result = transfer(server).run(entry, dir) {}
            val request = server.request()
            assertEquals("/Items/film/Download", request.path)
            assertEquals("bytes=$offset-", request.getHeader("Range"))
            assertEquals("\"v1\"", request.getHeader("If-Range"))
            assertEquals("identity", request.getHeader("Accept-Encoding"))
            assertEquals(DownloadStatus.COMPLETED, result.status)
            assertArrayEquals(data, File(URI(result.localMedia!!.uri)).readBytes())
            assertFalse(File(dir, "media.mp4.part").exists())
        }
    }

    @Test fun serverIgnoringRangeReplacesPartialWithoutDuplicatingPrefix() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val dir = temporary.newFolder()
            val offset = interrupted(server, dir)
            server.server.enqueue(response())
            val result = transfer(server).run(entry, dir) {}
            assertEquals("bytes=$offset-", server.request().getHeader("Range"))
            assertArrayEquals(data, File(URI(result.localMedia!!.uri)).readBytes())
        }
    }

    @Test fun mismatchedContentRangeDiscardsResponseAndRetriesFromZero() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val dir = temporary.newFolder()
            val offset = interrupted(server, dir)
            server.server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-2/3").setBody("BAD"))
            server.server.enqueue(response())
            val result = transfer(server).run(entry, dir) {}
            assertEquals("bytes=$offset-", server.request().getHeader("Range"))
            assertNull(server.request().getHeader("Range"))
            assertArrayEquals(data, File(URI(result.localMedia!!.uri)).readBytes())
        }
    }

    @Test fun corruptedReceiptOrMediaCannotPublishCorruptedBytes() = runBlocking<Unit> {
        FixtureServer().use { server ->
            for (damage in listOf("receipt", "prefix")) {
                val dir = temporary.newFolder()
                interrupted(server, dir)
                if (damage == "receipt") File(dir, ".direct-resume").writeBytes(byteArrayOf(0, 40, 2))
                else RandomAccessFile(File(dir, "media.mp4.part"), "rw").use { it.write(0xff) }
                server.server.enqueue(response())
                val result = transfer(server).run(entry, dir) {}
                assertNull(server.request().getHeader("Range"))
                assertArrayEquals(data, File(URI(result.localMedia!!.uri)).readBytes())
            }
        }
    }

    @Test fun satisfiableCompletedPartialPromotesOn416OnlyWithMatchingLength() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val dir = temporary.newFolder()
            server.server.enqueue(response())
            assertThrows(IOException::class.java) {
                runBlocking { transfer(server).run(entry, dir) { if (it.bytesDownloaded == data.size.toLong()) throw IOException("paused") } }
            }
            server.request()
            server.server.enqueue(MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */${data.size}"))
            val result = transfer(server).run(entry, dir) {}
            assertEquals("bytes=${data.size}-", server.request().getHeader("Range"))
            assertArrayEquals(data, File(URI(result.localMedia!!.uri)).readBytes())
        }
    }

    @Test fun storageDenialPrecedesNextPayloadWriteAndProgressIsBounded() = runBlocking<Unit> {
        FixtureServer().use { server ->
            val dir = temporary.newFolder()
            server.server.enqueue(response())
            val updates = mutableListOf<Long>()
            val limit = WRITE_INTERVAL + 1024L
            var approved = 0L
            val budget = DownloadWriteBudget { _, extra ->
                if (approved + extra > limit) throw DownloadStorageException("test quota")
                approved += extra
            }
            assertThrows(DownloadStorageException::class.java) {
                runBlocking { withContext(budget) { transfer(server).run(entry, dir) { updates.add(it.bytesDownloaded) } } }
            }
            assertEquals(WRITE_INTERVAL.toLong(), File(dir, "media.mp4.part").length())
            assertTrue(dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } <= limit)
            assertTrue(updates.zipWithNext().all { (a, b) -> b - a <= WRITE_INTERVAL })
            assertFalse(File(dir, "media.mp4").exists())
        }
    }
}
