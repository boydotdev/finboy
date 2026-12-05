package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.ApiCredentials
import dev.boy.finboy.core.api.ClientIdentity
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.ServerProfile
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.data.AuthSession
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.QualityProfile
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EncodingSessionRecoveryTest {
    @get:Rule val temp = TemporaryFolder()
    private val owner = AuthSession(ServerProfile("server", "https://fixture.invalid/mount", serverId = "server"),
        "original", "Owner", "fixture-credential")
    private val credentials = ApiCredentials(owner.server.primaryUrl, owner.accessToken, owner.userId)
    private val requests = CopyOnWriteArrayList<Request>()
    private val api = JellyfinApi(OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        requests.add(request)
        val status = if (request.url.queryParameter("playSessionId") == "unreachable") 503 else 200
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("fixture")
            .body("media".toResponseBody()).build()
    }.build(), ClientIdentity("fixture", "original-device", "1"))

    private val store get() = DownloadStore(temp.root)
    private fun row(id: String, status: DownloadStatus = DownloadStatus.DOWNLOADING) =
        DownloadEntry(id, DownloadRequest(MediaItem(id = id, type = "Movie", sizeBytes = 5), QualityProfile.ORIGINAL,
            owner.server.serverId, owner.userId), status)

    private fun marker(row: DownloadEntry, slot: Int, contents: String) {
        val folder = store.folder(row.id).also { it.makeDirectory() }
        File(folder, ".encoding-session-$slot").writeText(contents)
    }

    private fun engine(
        settings: AppSettings = AppSettings(),
        lookup: suspend (String) -> ApiCredentials? = { key -> credentials.takeIf { key == owner.accountKey } },
    ) = EngineDownloadManager(store, MutableStateFlow(owner), MutableStateFlow(settings), MutableStateFlow(emptyList()),
            EngineTransfer(api) { key -> credentials.takeIf { key == owner.accountKey } }::run,
            schedule = { _, _ -> }, observeItem = { emptyFlow() }, beforeRemoval = AbandonedEncodingCleanup(api, lookup)::beforeRemoval)

    private fun assertStops(vararg expected: String) {
        val stops = requests.filter { it.method == "DELETE" }
        assertEquals(expected.sorted(), stops.map { it.url.queryParameter("playSessionId").orEmpty() }.sorted())
        for (stop in stops) {
            assertEquals("/mount/Videos/ActiveEncodings", stop.url.encodedPath)
            assertEquals("original-device", stop.url.queryParameter("deviceId"))
            assertTrue(stop.header("Authorization").orEmpty().contains("Token=\"${owner.accessToken}\""))
        }
    }

    @Test fun retryStopsValidatedDistinctSessionsBeforeFetchingAndStaleCancelPreservesCompletion() = runBlocking {
        val abandoned = row("retry")
        store.write(listOf(abandoned))
        marker(abandoned, 0, "probe")
        marker(abandoned, 1, "probe")
        marker(abandoned, 2, "https://foreign.invalid/?api_key=secret")
        marker(abandoned, 3, "a".repeat(129))
        marker(abandoned, 4, "unreachable")
        File(store.folder(abandoned.id), ".encoding-session.part").writeText("torn")
        engine().use { manager ->
            // The notification accepted this row before the worker committed completion.
            val notified = manager.snapshot.value.queued.single()
            manager.drain {}
            assertEquals(listOf("DELETE", "DELETE", "GET"), requests.map { it.method })
            assertStops("probe", "unreachable")
            assertFalse(store.folder(notified.id).list().orEmpty().any { it.startsWith(".encoding-session") })
            manager.cancel(notified.id)
            assertNotNull(manager.localPlayableFor(notified.id))
            manager.delete(notified.id)
            assertFalse(store.folder(notified.id).exists())
            assertStops("probe", "unreachable")
        }
    }

    @Test fun unavailableOwnerRoutePreservesQueueUntilCredentialsReturn() = runBlocking {
        val rows = listOf(row("first", DownloadStatus.QUEUED), row("second", DownloadStatus.QUEUED))
        store.write(rows)
        var route: ApiCredentials? = null
        val transfer = EngineTransfer(api) { key -> route.takeIf { key == owner.accountKey } }
        EngineDownloadManager(store, MutableStateFlow(owner), MutableStateFlow(AppSettings()), MutableStateFlow(emptyList()),
            transfer::run, { _, _ -> }, { emptyFlow() }).use { manager ->
            manager.drain {}
            assertEquals(rows.map { it.id }, manager.snapshot.value.queued.map { it.id })
            assertEquals("Server unreachable — retrying automatically", store.recover().first().lastRetryReason)
            assertTrue(requests.isEmpty())
            route = credentials
            manager.drain {}
            assertEquals(rows.map { it.id }, manager.snapshot.value.completed.map { it.id })
            assertEquals(listOf("GET", "GET"), requests.map { it.method })
        }
    }

    @Test fun durableCancelReplaysOwnerCleanupBeforeUnlinkingAndReleasingBytes() = runBlocking {
        val canceled = row("committed-cancel", DownloadStatus.CANCELED)
        store.write(listOf(canceled))
        marker(canceled, 0, "encoder-before-death")
        val bundle = store.folder(canceled.id)
        File(bundle, "media.mp4.part").writeBytes(ByteArray(531))
        val lookingUp = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        engine { ownerKey ->
            assertEquals(owner.accountKey, ownerKey)
            lookingUp.complete(Unit)
            release.await()
            credentials
        }.use { manager ->
            withTimeout(5_000L) {
                lookingUp.await()
                assertTrue(manager.snapshot.value.entries.isEmpty())
                assertEquals(store.indexBytes + 531 + "encoder-before-death".length, manager.snapshot.value.totalFinboyBytes)
                release.complete(Unit)
                manager.snapshot.first { it.totalFinboyBytes == 2L }
            }
            assertStops("encoder-before-death")
            assertFalse(bundle.exists())
            assertEquals("[]", File(store.root, "index.json").readText())
        }
        engine().use { assertTrue(it.snapshot.value.entries.isEmpty()) }
        assertStops("encoder-before-death")
    }

    @Test fun failedLiveStopLeavesOwnerMarkerForRemovalRetry() = runBlocking {
        val entry = row("retry-stop")
        val dir = store.folder(entry.id).also { it.makeDirectory() }
        val progress = TransferProgress(entry, dir, {}, {})
        val sessions = EncodingSessions(dir, api, credentials, progress)
        sessions.add("unreachable")
        sessions.add(credentials.accessToken)
        sessions.finish()
        assertStops("unreachable")
        assertEquals("unreachable", File(dir, ".encoding-session-0").readText())
        assertEquals(11L, progress.diskBytes)
        AbandonedEncodingCleanup(api) { credentials }.beforeRemoval(entry, dir)
        assertStops("unreachable", "unreachable")
        assertTrue(dir.list().orEmpty().isEmpty())
    }

    @Test fun retryRejectedByStorageStillStopsTheAbandonedSessionBeforePurging() = runBlocking {
        val abandoned = row("oversized")
        store.write(listOf(abandoned))
        marker(abandoned, 0, "abandoned")
        engine(AppSettings(storageCapBytes = 1L)).use { manager ->
            manager.drain {}
            assertEquals(abandoned.id, manager.snapshot.value.failed.single().id)
            assertFalse(store.folder(abandoned.id).exists())
            assertStops("abandoned")
            assertEquals(1, requests.size)
        }
    }

    @Test fun removalAfterRestartLooksUpOnlyTheBundleOwnerAndAlwaysRemovesLocalData() = runBlocking {
        val cancel = row("cancel")
        val delete = row("delete", DownloadStatus.FAILED)
        val offline = row("offline", DownloadStatus.PAUSED)
        val switched = row("switched")
        val rows = listOf(cancel, delete, offline, switched)
        store.write(rows)
        for (entry in rows) marker(entry, 0, entry.id)
        val lookups = mutableListOf<String>()
        var available: ApiCredentials? = credentials
        engine { key -> lookups.add(key); available }.use { manager ->
            manager.cancel(cancel.id)
            manager.delete(delete.id)
            available = null
            manager.cancel(offline.id)
            available = credentials.copy(userId = "other", accessToken = "other-token")
            manager.delete(switched.id)
            assertEquals(List(rows.size) { owner.accountKey }, lookups)
            assertStops("cancel", "delete")
            assertEquals(2, requests.size)
            assertTrue(manager.snapshot.value.entries.isEmpty())
            assertTrue(rows.none { store.folder(it.id).exists() })
        }
    }

    @Test fun liveCancelJoinsWriterAndStopsItsGeneratedAudioSessionOnlyOnce() = runBlocking {
        val recorded = CompletableDeferred<Unit>()
        engine { error("Live cleanup left a marker for removal to replay") }.use { manager ->
            val id = manager.enqueue(DownloadRequest(MediaItem(id = "audio", type = "Audio"), QualityProfile.COMPACT_AUDIO))
            val drain = launch {
                manager.drain { progress ->
                    if (progress.bytesDownloaded > 0) {
                        recorded.complete(Unit)
                        awaitCancellation()
                    }
                }
            }
            withTimeout(5_000L) {
                recorded.await()
                val session = requireNotNull(requests.single().url.queryParameter("PlaySessionId"))
                assertEquals(session, File(store.folder(id), ".encoding-session-0").readText())
                manager.cancel(id)
                drain.join()
                assertStops(session)
                assertFalse(store.folder(id).exists())
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun stalledRouteLookupUsesOneDeadlineForTheBundle() = runTest {
        val entry = row("timeout")
        marker(entry, 0, "first")
        marker(entry, 1, "second")
        var lookups = 0
        AbandonedEncodingCleanup(api) { lookups++; awaitCancellation() }.beforeRemoval(entry, store.folder(entry.id))
        assertEquals(5_000L, testScheduler.currentTime)
        assertEquals(1, lookups)
        assertTrue(requests.isEmpty())
        assertTrue(store.folder(entry.id).list().orEmpty().isEmpty())
    }
}
