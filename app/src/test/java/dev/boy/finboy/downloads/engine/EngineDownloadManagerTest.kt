package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.JellyfinApiException
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.ServerProfile
import dev.boy.finboy.core.data.*
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class EngineDownloadManagerTest {
    @get:Rule val temp = TemporaryFolder()
    private val a = AuthSession(ServerProfile("server", "https://fixture.invalid", serverId = "server"), "a", "A", "fixture")
    private val b = a.copy(userId = "b", userName = "B")
    private val session = MutableStateFlow<AuthSession?>(a)
    private val settings = MutableStateFlow(AppSettings())
    private val pending = MutableStateFlow<List<PendingPlaybackEvent>>(emptyList())
    private val libraryItem = MutableStateFlow<MediaItem?>(null)
    private val store get() = DownloadStore(File(temp.root, "finboy-downloads"))

    private fun request(id: String, size: Long = 32) =
        DownloadRequest(MediaItem(id = id, name = id, type = "Movie", sizeBytes = size), QualityProfile.ORIGINAL)

    private fun manager(io: CoroutineDispatcher = Dispatchers.IO, now: () -> Long = { 10_000L },
                        schedule: (Boolean, Boolean) -> Unit = { _, _ -> },
                        protectedAudio: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
                        runner: TransferRunner = { row, folder, _ -> finish(row, folder) }) =
        EngineDownloadManager(store, session, settings, pending, runner, schedule, { libraryItem },
            io = io, now = now, protectedAudio = protectedAudio)

    private suspend fun finish(row: DownloadEntry, folder: File): DownloadEntry {
        folder.mkdirs()
        checkDownloadGrowth(folder, 32)
        val file = File(folder, "media.mp4").apply { writeBytes(ByteArray(32)) }
        return row.copy(localMedia = LocalPlayableMedia(row.item.id, row.request.serverId, file.toURI().toString(), row.item),
            bytesDownloaded = 32, onDiskBytes = 32)
    }

    @Test fun explicitlyResumingQueuedWorkClearsRetryReasonAndForcesScheduling() = runTest {
        val disk = store
        val row = DownloadEntry("queued", request("movie").copy(serverId = a.server.serverId, userId = a.userId),
            lastRetryReason = "Server unreachable — retrying automatically")
        disk.write(listOf(row))
        val calls = mutableListOf<Pair<Boolean, Boolean>>()
        manager(io = StandardTestDispatcher(testScheduler), schedule = { wifiOnly, forceRetry -> calls.add(wifiOnly to forceRetry) }).use { engine ->
            runCurrent()
            assertEquals(listOf(true to false), calls)
            engine.resume(row.id)
            assertEquals(listOf(true to false, true to true), calls)
            assertNull(engine.snapshot.value.queued.single().lastRetryReason)
            assertNull(disk.recover().single().lastRetryReason)

            val id = engine.enqueue(request("second"))
            assertEquals(true to true, calls.last())
            assertEquals(listOf(row.id, id), engine.snapshot.value.queued.map { it.id })
        }
    }

    @Test fun legacyIndexWithoutRetryReasonRecoversQueuedEntries() {
        val disk = store
        disk.root.mkdirs()
        File(disk.root, "index.json").writeText("""
            [{"id":"legacy","request":{"item":{"Id":"movie","Type":"Movie"},"serverId":"server","userId":"a"}}]
        """.trimIndent())
        val row = disk.recover().single()
        assertEquals("legacy", row.id)
        assertEquals("movie", row.item.id)
        assertEquals(DownloadStatus.QUEUED, row.status)
        assertNull(row.lastRetryReason)
    }

    @Test fun retryReasonGrowthAtTheStorageCapKeepsPartialMedia() = runBlocking {
        val disk = store
        val payload = ByteArray(128) { it.toByte() }
        val row = DownloadEntry("partial", request("movie", payload.size.toLong()).copy(serverId = a.server.serverId, userId = a.userId),
            estimatedBytes = payload.size.toLong(), onDiskBytes = payload.size.toLong(), bytesDownloaded = payload.size.toLong())
        val part = File(disk.folder(row.id).apply { mkdirs() }, "media.mp4.part").apply { writeBytes(payload) }
        disk.write(listOf(row))
        val cap = disk.encodedBytes(listOf(row.copy(status = DownloadStatus.DOWNLOADING))) + payload.size
        settings.value = AppSettings(storageCapBytes = cap)
        var attempts = 0

        repeat(2) {
            manager { started, folder, progress ->
                attempts++
                assertArrayEquals(payload, part.readBytes())
                // Verification can report no verified bytes while the prefix is still on disk.
                progress(started.copy(bytesDownloaded = 0))
                checkDownloadGrowth(folder, 0)
                throw JellyfinApiException(504)
            }.use { engine ->
                engine.drain {}
                assertEquals(payload.size.toLong(), engine.snapshot.value.queued.single().bytesDownloaded)
                assertTrue(engine.snapshot.value.totalFinboyBytes > cap)
                assertNotNull(disk.recover().single().lastRetryReason)
            }
        }
        assertEquals(2, attempts)
        assertArrayEquals(payload, part.readBytes())
    }

    @Test fun restartMeasuresPartialFilesKeepsPausedWorkAndSweepsOnlyOrphans() = runBlocking {
        val disk = store
        val rows = listOf(DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED, DownloadStatus.CANCELED, DownloadStatus.COMPLETED)
            .mapIndexed { index, status -> DownloadEntry("row-$index", request("movie-$index").copy(serverId = "server", userId = "a"),
                status, estimatedBytes = 32, bytesPerSecond = 99, completedSegments = 1) }
        val partial = File(disk.folder("row-0").apply { mkdirs() }, "media.mp4.part").apply { writeBytes(ByteArray(12)) }
        listOf("row-1", "row-2", "orphan").forEach { disk.folder(it).mkdirs() }
        disk.write(rows)
        manager().use { engine ->
            val state = engine.snapshot.value
            assertEquals("row-0", state.queued.single().id)
            assertEquals(12L, state.queued.single().onDiskBytes)
            assertEquals(12L, state.queued.single().bytesDownloaded)
            assertEquals(0, state.queued.single().completedSegments)
            assertEquals(0L, state.queued.single().bytesPerSecond)
            assertEquals("row-1", state.paused.single().id)
            assertEquals("row-3", state.failed.single().id)
            assertTrue(partial.isFile)
            assertFalse(disk.folder("row-2").exists())
            assertFalse(disk.folder("orphan").exists())
            assertEquals(disk.indexBytes + 12L, state.totalFinboyBytes)
            engine.drain {}
            assertNotNull(engine.localPlayableFor("movie-0"))
        }
        manager().use { restarted ->
            assertNotNull(restarted.localPlayableFor("movie-0"))
            assertEquals("row-1", restarted.snapshot.value.paused.single().id)
        }
    }

    @Test fun invalidIndexPreservesPotentiallyRecoverableMedia() {
        val disk = store
        val original = File(disk.folder("valuable").apply { mkdirs() }, "media.mp4").apply { writeText("offline") }
        File(disk.root, "index.json").writeText("[{")
        assertThrows(IOException::class.java) { disk.recover() }
        assertEquals("offline", original.readText())
    }

    @Test fun requestsAreOwnerBoundAndRepeatedBatchIsAtomicAndIdempotent() = runBlocking {
        manager().use { engine ->
            val one = request("same")
            val item = one.item.copy(mediaSources = listOf(MediaSourceInfo(id = "source", sizeBytes = 32,
                directStreamUrl = "/media?api_key=secret-on-server", requiredHttpHeaders = mapOf("X-Key" to "secret-on-server"))))
            val idA = engine.enqueue(one.copy(item = item))
            assertEquals(listOf(idA, idA), engine.enqueueBatch(listOf(one.copy(item = item), one.copy(item = item))))
            assertFalse(File(store.root, "index.json").readText().contains("secret-on-server"))
            engine.drain {}
            val localA = engine.localPlayableFor("same")
            assertEquals(idA, localA?.downloadId)
            assertEquals(localA, engine.localPlayableByDownloadId(idA))
            session.value = b
            assertTrue(engine.snapshot.replayCache.single().entries.isEmpty())
            assertNull(engine.localPlayableFor("same"))
            assertNull(engine.localPlayableByDownloadId(idA))
            engine.cancel(idA)
            engine.delete(idA)
            assertTrue(store.folder(idA).isDirectory)
            try {
                engine.enqueueBatch(listOf(request("safe"), one.copy(userId = "a")))
                fail("Cross-owner batch accepted")
            } catch (_: IllegalArgumentException) { }
            assertTrue(engine.snapshot.value.entries.isEmpty())
            val idB = engine.enqueue(one)
            assertNotEquals(idA, idB)
            engine.drain {}
            assertNotEquals(localA?.uri, engine.localPlayableFor("same")?.uri)
            assertEquals(idB, engine.localPlayableByDownloadId(idB)?.downloadId)
            assertNull(engine.localPlayableByDownloadId(idA))
            session.value = null
            assertTrue(engine.snapshot.value.entries.isEmpty())
            assertNull(engine.localPlayableFor("same"))
            session.value = a
            assertEquals(localA, engine.localPlayableFor("same"))
        }
    }

    @Test fun newestValidCompletedCopySuppliesItsDownloadId() = runBlocking {
        manager().use { engine ->
            val original = request("same")
            val older = engine.enqueue(original)
            val newer = engine.enqueue(original.copy(selectedAudioStreamIndex = 2))
            engine.drain {}
            val local = requireNotNull(engine.localPlayableFor("same"))
            assertEquals(newer, local.downloadId)
            assertEquals(local, engine.localPlayableByDownloadId(newer))
            assertEquals(older, engine.localPlayableByDownloadId(older)?.downloadId)
            assertTrue(File(java.net.URI(local.uri)).delete())
            assertNull(engine.localPlayableByDownloadId(newer))
            assertEquals(older, engine.localPlayableFor("same")?.downloadId)
        }
    }

    @Test fun accountSwitchStopsActiveWriterAndLeavesItsQueueWithOriginalOwner() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        manager { _, _, _ ->
            try { entered.complete(Unit); awaitCancellation() }
            finally { stopped.complete(Unit) }
        }.use { engine ->
            val id = engine.enqueue(request("same"))
            val worker = launch { engine.drain {} }
            withTimeout(5_000) {
                entered.await()
                session.value = b
                assertTrue(engine.snapshot.value.active.isEmpty())
                stopped.await()
                worker.join()
            }
            assertTrue(engine.snapshot.value.entries.isEmpty())
            session.value = a
            assertEquals(id, engine.snapshot.value.queued.single().id)
        }
    }

    @Test fun pauseAndCancelWaitForWriterAndItsCleanupBeforeReturning() = runBlocking {
        for (remove in listOf(false, true)) {
            val entered = CompletableDeferred<Unit>()
            val cleanupStarted = CompletableDeferred<Unit>()
            val finishCleanup = CompletableDeferred<Unit>()
            manager { _, folder, _ ->
                folder.mkdirs()
                val part = File(folder, "media.mp4.part").apply { writeText("partial") }
                try { entered.complete(Unit); awaitCancellation() }
                finally {
                    withContext(NonCancellable) {
                        cleanupStarted.complete(Unit)
                        finishCleanup.await()
                        part.appendText("!")
                    }
                }
            }.use { engine ->
                val id = engine.enqueue(request("movie-$remove"))
                val worker = launch { engine.drain {} }
                withTimeout(5_000) {
                    entered.await()
                    val stop = async { if (remove) engine.cancel(id) else engine.pause(id) }
                    cleanupStarted.await()
                    assertFalse(stop.isCompleted)
                    assertTrue(store.folder(id).isDirectory)
                    finishCleanup.complete(Unit)
                    stop.await()
                    worker.join()
                }
                if (remove) {
                    assertFalse(store.folder(id).exists())
                    assertTrue(engine.snapshot.value.entries.none { it.id == id })
                } else {
                    assertEquals(8L, engine.snapshot.value.paused.single().onDiskBytes)
                    assertEquals("partial!", File(store.folder(id), "media.mp4.part").readText())
                    engine.resume(id)
                    assertEquals(id, engine.snapshot.value.queued.single().id)
                    engine.delete(id)
                }
            }
        }
    }

    @Test fun capReservesOtherAccountsQueueRejectsWholeBatchAndStopsOversizedWrite() = runBlocking {
        settings.value = AppSettings(storageCapBytes = 90_000)
        var attemptedOversizeWrite = false
        manager { row, folder, _ ->
            folder.mkdirs()
            if (row.item.id == "underestimated") {
                val part = File(folder, "media.mp4.part")
                checkDownloadGrowth(folder, 4_000)
                part.writeBytes(ByteArray(4_000))
                checkDownloadGrowth(folder, 30_000)
                attemptedOversizeWrite = true
                part.appendBytes(ByteArray(30_000))
            }
            finish(row, folder)
        }.use { engine ->
            val other = engine.enqueue(request("reserved", 65_000))
            session.value = b
            val extra = request("extra", 20_000)
            assertTrue(engine.estimate(extra.item, extra.profile).fitsBudget)
            try {
                engine.enqueueBatch(listOf(extra, request("also-extra", 20_000)))
                fail("Batch exceeded remaining budget")
            } catch (_: DownloadStorageException) { }
            assertTrue(engine.snapshot.value.entries.isEmpty())
            val id = engine.enqueue(request("underestimated"))
            engine.drain {}
            assertFalse(attemptedOversizeWrite)
            assertEquals(id, engine.snapshot.value.failed.single().id)
            assertEquals(0L, engine.snapshot.value.failed.single().onDiskBytes)
            assertFalse(store.folder(id).exists())
            session.value = a
            assertEquals(other, engine.snapshot.value.queued.single().id)
            engine.drain {}
            assertNotNull(engine.localPlayableFor("reserved"))
        }
    }

    @Test fun workerCancellationRequeuesAfterCleanupAndResumeReusesPartialFile() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        var attempts = 0
        manager { row, folder, progress ->
            folder.mkdirs()
            val part = File(folder, "media.mp4.part")
            if (++attempts == 1) {
                part.writeBytes(ByteArray(8))
                progress(row.copy(onDiskBytes = 8, bytesDownloaded = 8))
                entered.complete(Unit)
                awaitCancellation()
            }
            assertEquals(8L, part.length())
            assertEquals(8L, row.bytesDownloaded)
            part.delete()
            finish(row, folder)
        }.use { engine ->
            val id = engine.enqueue(request("movie"))
            val worker = launch { engine.drain {} }
            withTimeout(5_000) { entered.await(); worker.cancelAndJoin() }
            assertEquals(id, engine.snapshot.value.queued.single().id)
            assertEquals(8L, engine.snapshot.value.queued.single().onDiskBytes)
            engine.drain {}
            assertEquals(2, attempts)
            assertNotNull(engine.localPlayableFor("movie"))
        }
    }

    @Test fun watchedCleanupSkipsUnfinishedAudioThenReconsidersItOnFinish() = runBlocking<Unit> {
        val protected = MutableStateFlow(setOf("set"))
        manager(protectedAudio = protected).use { engine ->
            val original = request("set")
            engine.enqueue(original.copy(profile = QualityProfile.ORIGINAL_AUDIO, item = original.item.copy(
                type = "Audio", runTimeTicks = 36_000_000_000L, userData = original.item.userData.copy(played = true),
            )))
            val movie = request("movie")
            engine.enqueue(movie.copy(item = movie.item.copy(userData = movie.item.userData.copy(played = true))))
            engine.drain {}
            assertEquals(2, engine.snapshot.value.completed.count { it.watchedAtMillis != null })

            engine.deleteWatched()
            assertEquals("set", engine.snapshot.value.completed.single().item.id)
            settings.value = AppSettings(autoDeleteWatched = AutoDeleteWatched.IMMEDIATELY)
            engine.deleteWatched()
            assertEquals("set", engine.snapshot.value.completed.single().item.id)
            protected.value = emptySet()
            withTimeout(5_000) { engine.snapshot.first { it.completed.isEmpty() } }
        }
    }

    @Test fun immediatePolicyReclaimsWatchedBytesBeforeAcceptingNextBatch() = runBlocking {
        manager { row, folder, _ ->
            folder.mkdirs()
            checkDownloadGrowth(folder, 40_000)
            val file = File(folder, "media.mp4").apply { writeBytes(ByteArray(40_000)) }
            row.copy(localMedia = LocalPlayableMedia(row.item.id, row.request.serverId, file.toURI().toString(), row.item))
        }.use { engine ->
            val first = engine.enqueue(request("first", 40_000))
            engine.drain {}
            settings.value = AppSettings(storageCapBytes = 60_000, autoDeleteWatched = AutoDeleteWatched.IMMEDIATELY)
            pending.value = listOf(PendingPlaybackEvent("stop", a.accountKey, "first", 10,
                true, true, PlaybackEventKind.STOPPED, 42))
            val next = engine.enqueue(request("second", 40_000))
            assertEquals(next, engine.snapshot.value.queued.single().id)
            assertFalse(store.folder(first).exists())
            assertNull(engine.localPlayableFor("first"))
        }
    }

    @Test fun watchedCompletionIsDurableAndOnlyDeletesFromCorrectAccount() = runBlocking {
        manager().use { engine ->
            engine.enqueue(request("same"))
            engine.drain {}
            session.value = b
            engine.enqueue(request("same"))
            engine.drain {}
            pending.value = listOf(PendingPlaybackEvent("event", a.accountKey, "same", 10,
                true, true, PlaybackEventKind.STOPPED, 42))
            session.value = a
            withTimeout(5_000) { engine.snapshot.first { it.completed.singleOrNull()?.watchedAtMillis == 42L } }
            assertTrue(engine.localPlayableFor("same")!!.item.userData.played)
        }
        pending.value = emptyList()
        manager().use { restarted ->
            assertEquals(42L, restarted.snapshot.value.completed.single().watchedAtMillis)
            restarted.deleteWatched()
            assertNull(restarted.localPlayableFor("same"))
            session.value = b
            assertNotNull(restarted.localPlayableFor("same"))
            assertNull(restarted.snapshot.value.completed.single().watchedAtMillis)
        }
    }

    @Test fun deleteAfter24HoursUsesWatchTimeAndCancelsDeadlineWhenMarkedUnplayed() = runTest {
        settings.value = AppSettings(autoDeleteWatched = AutoDeleteWatched.AFTER_24_HOURS)
        val day = 86_400_000L
        // DiskStore uses the IO dispatcher for atomic fsync. Wait for its publications explicitly.
        manager(StandardTestDispatcher(testScheduler), now = { currentTime }).use { engine ->
            engine.enqueue(request("movie"))
            engine.drain {}
            val item = request("movie").item
            libraryItem.value = item.copy(userData = item.userData.copy(played = true))
            engine.snapshot.first { it.completed.singleOrNull()?.watchedAtMillis != null }
            libraryItem.value = item
            engine.snapshot.first { it.completed.single().watchedAtMillis == null }
            advanceTimeBy(day + 1)
            runCurrent()
            assertNotNull(engine.localPlayableFor("movie"))
            libraryItem.value = item.copy(userData = item.userData.copy(played = true))
            val watchedAt = engine.snapshot.first { it.completed.single().watchedAtMillis != null }.completed.single().watchedAtMillis!!
            advanceTimeBy(day - 1)
            runCurrent()
            assertEquals(watchedAt, engine.snapshot.value.completed.single().watchedAtMillis)
            advanceTimeBy(1)
            engine.snapshot.first { it.entries.isEmpty() }
            assertNull(engine.localPlayableFor("movie"))
        }
    }
}
