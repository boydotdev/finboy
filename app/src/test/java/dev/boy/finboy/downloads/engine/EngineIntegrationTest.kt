package dev.boy.finboy.downloads.engine

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.core.api.ApiCredentials
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.api.ServerProfile
import dev.boy.finboy.core.data.AuthSession
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.core.data.TransferMode
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class EngineIntegrationTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun directCopyAccountingDeletionAndChunkedWriteCap() = runTest {
        FixtureServer().use { fixture ->
            val store = DownloadStore(temporary.newFolder("downloads"))
            val owner = AuthSession(ServerProfile("fixture", fixture.url, serverId = "server"), "user", "Fixture", "token")
            val credentials = ApiCredentials(fixture.url, owner.accessToken, owner.userId)
            var rejectedPartBytes = -1L
            val container = AppContainer(ApplicationProvider.getApplicationContext(), downloadFactory = { app ->
                val transfer = EngineTransfer(app.api) { key -> credentials.takeIf { key == owner.accountKey } }
                EngineDownloadManager(
                    store, MutableStateFlow<AuthSession?>(owner), app.settings.settings, app.playbackSyncOutbox.pending,
                    transfer = { entry, folder, progress ->
                        try {
                            transfer.run(entry, folder, progress)
                        } catch (failure: DownloadStorageException) {
                            // Measure the file before the manager purges the rejected bundle.
                            rejectedPartBytes = File(folder, "media.mp4.part").length()
                            throw failure
                        }
                    },
                    schedule = { _, _ -> }, observeItem = app.library::observeItem, io = StandardTestDispatcher(testScheduler),
                )
            })
            val downloads = container.downloads
            val engine = downloads as EngineDownloadManager
            try {
                val clip = Random(0).nextBytes(14 * 1024 * 1024)
                val clipBytes = clip.size.toLong()
                val source = MediaSourceInfo(id = "source", container = "mp4", sizeBytes = clipBytes,
                    mediaStreams = listOf(MediaStream(0, "Video", "h264"), MediaStream(1, "Audio", "aac")))
                val item = MediaItem(id = "clip", serverId = owner.server.serverId, type = "Movie",
                    runTimeTicks = 1_200_000_000L, mediaSources = listOf(source))
                val plan = downloads.estimate(item, QualityProfile.COMPACT)
                assertEquals(TransferMode.DIRECT_NO_BLOAT, plan.transferMode)
                assertEquals(clipBytes, plan.estimatedBytes)

                fixture.server.enqueue(MockResponse().setBody(Buffer().write(clip)))
                val id = downloads.enqueue(DownloadRequest(item, QualityProfile.COMPACT))
                engine.drain {}
                assertEquals("GET /Items/clip/Download HTTP/1.1", fixture.request().requestLine)
                val bundle = store.folder(id)
                val media = File(bundle, "media.mp4")
                val metadata = File(bundle, "meta.json")
                val journal = File(bundle, ".direct-resume")
                val index = File(store.root, "index.json")
                val completed = downloads.snapshot.value.completed.single()
                val local = requireNotNull(downloads.localPlayableFor(item.id))
                assertEquals(id, completed.id)
                assertEquals(TransferMode.DIRECT_NO_BLOAT, completed.transferMode)
                assertEquals(completed.localMedia?.copy(downloadId = completed.id), local)
                assertEquals(media.toURI().toASCIIString(), local.uri)
                assertEquals("video/mp4", local.mimeType)
                assertEquals(source.id, local.mediaSourceId)
                assertArrayEquals(clip, media.readBytes())
                assertEquals(item, container.api.json.decodeFromString<MediaItem>(metadata.readText()))
                assertTrue(journal.length() > 0)
                assertEquals(setOf(media.name, metadata.name, journal.name), bundle.list().orEmpty().toSet())
                val bundleBytes = clipBytes + metadata.length() + journal.length()
                assertEquals(clipBytes, completed.bytesDownloaded)
                assertEquals(bundleBytes, completed.onDiskBytes)
                assertTrue(index.length() > 0)
                assertEquals(bundleBytes + index.length(), downloads.snapshot.value.totalFinboyBytes)

                downloads.delete(id)
                assertNull(downloads.localPlayableFor(item.id))
                assertTrue(downloads.snapshot.value.entries.isEmpty())
                assertEquals(setOf(index.name), store.root.list().orEmpty().toSet())
                assertEquals("[]", index.readText())
                assertEquals(index.length(), downloads.snapshot.value.totalFinboyBytes)

                val cap = WRITE_INTERVAL * 3L / 2
                container.settings.update { it.copy(storageCapBytes = cap) }
                // Supply a bitrate estimate while leaving the exact source and response sizes unknown.
                val oversized = item.copy(id = "oversized", runTimeTicks = 10_000_000L,
                    mediaSources = listOf(source.copy(sizeBytes = null, bitrate = 8_192)))
                val smallPlan = downloads.estimate(oversized, QualityProfile.ORIGINAL)
                assertEquals(1_024L, smallPlan.estimatedBytes)
                assertTrue(smallPlan.fitsBudget)
                fixture.server.enqueue(MockResponse().setChunkedBody(Buffer().write(ByteArray(3 * WRITE_INTERVAL)), 8192))
                val cappedId = downloads.enqueue(DownloadRequest(oversized, QualityProfile.ORIGINAL))
                engine.drain {}
                assertEquals("GET /Items/oversized/Download HTTP/1.1", fixture.request().requestLine)
                assertEquals(2, fixture.server.requestCount)
                val failed = downloads.snapshot.value.failed.single()
                assertEquals(cappedId, failed.id)
                assertEquals("Download storage cap reached", failed.error)
                assertEquals(WRITE_INTERVAL.toLong(), rejectedPartBytes)
                assertEquals(0L, failed.bytesDownloaded)
                assertEquals(0L, failed.onDiskBytes)
                assertNull(downloads.localPlayableFor(oversized.id))
                assertEquals(setOf(index.name), store.root.list().orEmpty().toSet())
                assertEquals(index.length(), downloads.snapshot.value.totalFinboyBytes)
                assertFalse(downloads.snapshot.value.isOverStorageCap)
            } finally {
                engine.close()
                container.library.close()
                container.imageLoader.shutdown()
            }
        }
    }
}
