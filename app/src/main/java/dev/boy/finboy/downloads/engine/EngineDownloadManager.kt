package dev.boy.finboy.downloads.engine

import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.*
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal typealias TransferRunner = suspend (DownloadEntry, File, suspend (DownloadEntry) -> Unit) -> DownloadEntry

class EngineDownloadManager internal constructor(
    private val store: DownloadStore,
    private val session: StateFlow<AuthSession?>,
    private val settings: StateFlow<AppSettings>,
    private val pending: StateFlow<List<PendingPlaybackEvent>>,
    private val transfer: TransferRunner,
    private val schedule: (wifiOnly: Boolean, forceRetry: Boolean) -> Unit,
    private val observeItem: (String) -> Flow<MediaItem?>,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    private val beforeRemoval: suspend (DownloadEntry, File) -> Unit = { _, _ -> },
    private val protectedAudio: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
) : DownloadManager, Closeable {
    constructor(container: AppContainer) : this(
        DownloadStore(container.appContext), container.auth.session, container.settings.settings,
        container.playbackSyncOutbox.pending, EngineTransfer(container)::run,
        { wifiOnly, forceRetry -> DownloadWorker.schedule(container.appContext, wifiOnly, forceRetry) }, container.library::observeItem,
        beforeRemoval = AbandonedEncodingCleanup(container)::beforeRemoval,
        protectedAudio = container.audioPositions.protectedItemIds,
    ) {
        acknowledgement = container.playbackSyncOutbox.onAcknowledged { event ->
            if (event.completed) recordWatched(event.accountKey, event.itemId, event.recordedAtMillis)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + io)
    private val mutex = Mutex()
    private val drainMutex = Mutex()
    private val controls = Mutex()
    private var acknowledgement: Closeable? = null
    private val catalog = MutableStateFlow(DownloadSnapshot())
    private var entries = store.recover()
    private var retryReasonBytes = store.retryReasonBytes(entries)
    private class Active(val entry: DownloadEntry, val job: Job, var approvedBytes: Long, var preparing: Boolean = true)
    private var active: Active? = null

    private fun DownloadEntry.ownedBy(owner: AuthSession?): Boolean = owner != null &&
        request.serverId == owner.server.serverId && request.userId == owner.userId

    private fun visible(): DownloadSnapshot {
        val state = catalog.value
        val owner = session.value
        val cap = settings.value.storageCapBytes
        val entries = state.entries.filter { it.ownedBy(owner) && it.status != DownloadStatus.CANCELED }
        return state.copy(entries = entries, storageCapBytes = cap, isOverStorageCap = cap != null && state.totalFinboyBytes > cap,
            preparingDownloadId = state.preparingDownloadId?.takeIf { id -> entries.any { it.id == id } })
    }

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    override val snapshot: StateFlow<DownloadSnapshot> = object : StateFlow<DownloadSnapshot> {
        override val value get() = visible()
        override val replayCache get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<DownloadSnapshot>): Nothing {
            combine(catalog, session, settings) { _, _, _ -> visible() }.distinctUntilChanged().collect {
                collector.emit(visible())
            }
            error("Download state flows never complete")
        }
    }

    init {
        publish()
        observe {
            catalog.map { state -> state.entries.filter { it.status == DownloadStatus.CANCELED }.map { it.id } }
                .distinctUntilChanged().collect { ids ->
                    if (ids.isNotEmpty()) controls.withLock { finishRemovals(ids.toSet()) }
                }
        }
        observe {
            combine(session.map { it?.accountKey }, settings.map { it.wifiOnly }) { owner, wifi -> owner to wifi }
                .distinctUntilChanged().collect { (_, wifi) ->
                    mutex.withLock {
                        val owner = session.value
                        active?.takeUnless { it.entry.ownedBy(owner) }?.job?.cancel()
                        if (entries.any { it.ownedBy(owner) && it.status in runningStatuses }) schedule(wifi, false)
                    }
                }
        }
        observe {
            pending.collect { events ->
                for (event in events) if (event.completed) recordWatched(event.accountKey, event.itemId, event.recordedAtMillis)
            }
        }
        observe { observePlayedChanges() }
        observe {
            combine(snapshot, settings, protectedAudio) { state, policy, listening ->
                val dates = state.completed.filterNot { it.item.isAudio && it.item.id in listening }
                    .mapNotNull { it.watchedAtMillis }
                when (policy.autoDeleteWatched) {
                    AutoDeleteWatched.NEVER -> null
                    AutoDeleteWatched.IMMEDIATELY -> dates.minOrNull()
                    AutoDeleteWatched.AFTER_24_HOURS -> dates.minOrNull()?.plusBytes(DAY)
                }?.let { session.value?.accountKey to it }
            }.distinctUntilChanged().collectLatest { due ->
                if (due != null) {
                    delay((due.second - now()).coerceAtLeast(0))
                    cleanWatched(due.first, automatic = true)
                }
            }
        }
    }

    // External storage can be temporarily unavailable. A failed background policy update
    // must leave its durable input intact and reattach the observer when the volume recovers.
    private fun observe(block: suspend () -> Unit) = scope.launch {
        while (isActive) {
            try {
                block()
                return@launch
            } catch (_: IOException) {
                delay(5_000)
            }
        }
    }

    private fun publish() {
        val preparingId = active?.takeIf { it.preparing }?.entry?.id
            ?.takeIf { id -> entries.any { it.id == id && it.status == DownloadStatus.DOWNLOADING } }
        catalog.value = DownloadSnapshot(entries, entries.fold(store.indexBytes) { bytes, e -> bytes.plusBytes(e.onDiskBytes) },
            store.root.usableSpace, store.root.totalSpace, preparingDownloadId = preparingId)
    }

    // Caller holds mutex. Publish only after the atomic replacement succeeds, even on cancellation.
    private suspend fun commit(next: List<DownloadEntry>) = withContext(NonCancellable) {
        val retryBytes = store.retryReasonBytes(next)
        store.write(next)
        retryReasonBytes = retryBytes
        entries = next
        publish()
    }

    private fun replace(entry: DownloadEntry) = entries.map { if (it.id == entry.id) entry else it }

    private fun capacity(next: List<DownloadEntry>, indexEntries: List<DownloadEntry>? = null,
                         approved: Long = active?.approvedBytes ?: 0L, admitting: Boolean = false): StorageManager {
        val indexBytes = indexEntries?.let(store::encodedBytes) ?: store.indexBytes
        val retryBytes = indexEntries?.let(store::retryReasonBytes) ?: retryReasonBytes
        val activeId = active?.entry?.id
        // Between approval and FileOutputStream.write the free-space reading can still include
        // these bytes. A concurrent enqueue must leave them available to the writer.
        val inFlight = if (admitting && activeId != null)
            (approved - (entries.find { it.id == activeId }?.onDiskBytes ?: 0L)).coerceAtLeast(0L) else 0L
        // Retry diagnostics can grow while no media is written. Charge them to device space
        // for the atomic index replacement, but keep them out of the configured download cap.
        return StorageManager(next, (indexBytes - retryBytes).coerceAtLeast(0), indexBytes,
            (store.root.usableSpace - inFlight).coerceAtLeast(0L), settings.value.storageCapBytes, activeId, approved,
            active?.entry?.bytesDownloaded ?: 0L)
    }

    override suspend fun estimate(item: MediaItem, profile: QualityProfile): DownloadEstimate = withContext(io) {
        mutex.withLock {
            val owner = session.value
            val request = DownloadRequest(item.offlineMetadata(), profile,
                serverId = owner?.server?.serverId ?: item.serverId.orEmpty(), userId = owner?.userId)
            val plan = DownloadPlanner.estimate(request)
            // Include the catalog record the picker would add along with the media reservation.
            val candidate = DownloadEntry("00000000-0000-0000-0000-000000000000", request,
                estimatedBytes = plan.maxEstimatedBytes, transferMode = plan.transferMode, createdAtMillis = now(),
                watchedAtMillis = if (item.userData.played) watchTime(item) else null)
            capacity(entries, indexEntries = entries + candidate, admitting = true).estimate(plan)
        }
    }

    override suspend fun enqueue(request: DownloadRequest): String = enqueueBatch(listOf(request)).single()

    override suspend fun enqueueBatch(requests: List<DownloadRequest>): List<String> {
        if (requests.isEmpty()) return emptyList()
        val owner = requireNotNull(session.value) { "Sign in to download" }
        cleanWatched(owner.accountKey, automatic = true)
        return withContext(io) {
            mutex.withLock {
                val next = entries.toMutableList()
                val ids = requests.map { request ->
                    require(request.item.id.isNotBlank() && !request.item.isFolder) { "Select a playable item" }
                    require(request.serverId.isBlank() || request.serverId == owner.server.serverId)
                    require(request.item.serverId.isNullOrBlank() || request.item.serverId == owner.server.serverId)
                    require(request.userId == null || request.userId == owner.userId)
                    require(request.profile.isAudio == request.item.isAudio) { "Profile does not match media type" }
                    require(!request.burnInBitmapSubtitles || (!request.profile.isAudio && !request.profile.isOriginal &&
                        request.selectedSubtitleStreamIndices.isNotEmpty())) { "Burn-in requires a video encode and a subtitle track" }
                    val bound = request.copy(serverId = owner.server.serverId, userId = owner.userId,
                        item = request.item.offlineMetadata())
                    // Keep repeated taps and overlapping season batches idempotent.
                    val existing = next.firstOrNull { it.ownedBy(owner) && it.status != DownloadStatus.CANCELED &&
                        it.item.id == bound.item.id && it.request.copy(item = bound.item) == bound }
                    existing?.id ?: run {
                        val plan = DownloadPlanner.estimate(bound)
                        val id = UUID.randomUUID().toString()
                        val created = now()
                        val pendingWatch = pending.value.firstOrNull { it.completed && it.accountKey == owner.accountKey &&
                            it.itemId == bound.item.id }?.recordedAtMillis
                        val watched = pendingWatch ?: if (bound.item.userData.played) watchTime(bound.item) else null
                        next += DownloadEntry(id, bound, estimatedBytes = plan.maxEstimatedBytes,
                            transferMode = plan.transferMode, createdAtMillis = created).withWatched(watched)
                        id
                    }
                }
                check(owner.accountKey == session.value?.accountKey) { "Download account changed" }
                if (next.size != entries.size) {
                    capacity(next, indexEntries = next, admitting = true).requireSpace()
                    commit(next)
                }
                if (next.any { it.id in ids && it.status == DownloadStatus.QUEUED }) schedule(settings.value.wifiOnly, true)
                ids
            }
        }
    }

    override fun localPlayableFor(itemId: String): LocalPlayableMedia? = findLocalPlayable { it.item.id == itemId }

    // If cleanup already chose a copy for deletion, wait for that decision to be published.
    override suspend fun localPlayableForPlayback(itemId: String): LocalPlayableMedia? =
        mutex.withLock { localPlayableFor(itemId) }

    override fun localPlayableByDownloadId(downloadId: String): LocalPlayableMedia? = findLocalPlayable { it.id == downloadId }

    private fun findLocalPlayable(matches: (DownloadEntry) -> Boolean): LocalPlayableMedia? {
        val entry = snapshot.value.completed.lastOrNull { matches(it) && store.hasLocalFile(it) } ?: return null
        return entry.localMedia?.takeIf { entry.ownedBy(session.value) }?.copy(downloadId = entry.id)
    }

    override suspend fun resume(id: String) {
        val owner = session.value ?: return
        cleanWatched(owner.accountKey, automatic = true)
        withContext(io) {
            controls.withLock {
                mutex.withLock {
                    val row = entries.find { it.id == id && it.ownedBy(owner) } ?: return@withContext
                    if (!row.ownedBy(session.value) || row.status !in setOf(DownloadStatus.PAUSED, DownloadStatus.FAILED, DownloadStatus.QUEUED))
                        return@withContext
                    val queued = row.copy(status = DownloadStatus.QUEUED, error = null, lastRetryReason = null)
                    if (queued != row) {
                        val next = replace(queued)
                        if (row.status != DownloadStatus.QUEUED) capacity(next, indexEntries = next, admitting = true).requireSpace()
                        commit(next)
                    }
                    schedule(settings.value.wifiOnly, true)
                }
            }
        }
    }

    private enum class StopAction { PAUSE, CANCEL, DELETE }

    override suspend fun pause(id: String) = stop(id, StopAction.PAUSE)
    override suspend fun cancel(id: String) = stop(id, StopAction.CANCEL)
    override suspend fun delete(id: String) = stop(id, StopAction.DELETE)

    private suspend fun stop(id: String, action: StopAction) {
        val remove = action != StopAction.PAUSE
        val owner = session.value ?: return
        withContext(io) {
            controls.withLock {
                withContext(NonCancellable) stopping@{
                    val job = mutex.withLock {
                        val row = entries.find { it.id == id && it.ownedBy(owner) && it.ownedBy(session.value) }
                            ?: return@stopping
                        if (action == StopAction.PAUSE && row.status !in runningStatuses) return@stopping
                        if (action == StopAction.CANCEL && row.status !in runningStatuses && row.status != DownloadStatus.PAUSED)
                            return@stopping
                        val status = if (remove) DownloadStatus.CANCELED else DownloadStatus.PAUSED
                        commit(replace(row.copy(status = status, bytesPerSecond = 0, localMedia = null, lastRetryReason = null)))
                        active?.takeIf { it.entry.id == id }?.job?.also { it.cancel() }
                    }
                    // Transfer's finally block (including remote encoding cleanup) runs outside the catalog lock.
                    job?.join()
                    if (remove) finishRemovals(setOf(id)) else mutex.withLock {
                        val row = entries.first { it.id == id }
                        commit(replace(store.settled(row)))
                    }
                }
            }
        }
    }

    // Caller holds controls. A tombstone stays charged to the volume until deletion succeeds.
    private suspend fun finishRemovals(ids: Set<String>) {
        val rows = mutex.withLock { entries.filter { it.id in ids && it.status == DownloadStatus.CANCELED } }
        if (rows.isEmpty()) return
        for (row in rows) beforeRemoval(row, store.folder(row.id))
        mutex.withLock {
            rows.forEach { store.remove(it.id) }
            commit(entries.filterNot { it.id in ids && it.status == DownloadStatus.CANCELED })
        }
    }

    suspend fun drain(onProgress: suspend (DownloadEntry) -> Unit) = withContext(io) {
        val owner = session.value ?: return@withContext
        cleanWatched(owner.accountKey, automatic = true)
        drainMutex.withLock {
            while (currentCoroutineContext().isActive && owner.accountKey == session.value?.accountKey) {
                if (!runNext(owner, onProgress)) break
            }
        }
    }

    internal suspend fun recordUnreachableQueueHead(accountKey: String): Boolean = withContext(io) {
        mutex.withLock {
            val owner = session.value?.takeIf { it.accountKey == accountKey } ?: return@withLock false
            val row = entries.firstOrNull { it.ownedBy(owner) && it.status == DownloadStatus.QUEUED }
                ?: return@withLock false
            if (row.lastRetryReason != SERVER_UNREACHABLE_RETRY_REASON) {
                commit(replace(row.copy(lastRetryReason = SERVER_UNREACHABLE_RETRY_REASON)))
            }
            true
        }
    }

    private suspend fun runNext(owner: AuthSession, onProgress: suspend (DownloadEntry) -> Unit): Boolean = coroutineScope {
        var retryReason: String? = null
        val work = mutex.withLock {
            val row = entries.firstOrNull { it.ownedBy(owner) && it.ownedBy(session.value) && it.status == DownloadStatus.QUEUED }
                ?: return@coroutineScope false
            val started = row.copy(status = DownloadStatus.DOWNLOADING, error = null)
            val job = launch(start = CoroutineStart.LAZY) { retryReason = runTransfer(started, onProgress) }
            val lease = Active(started, job, started.onDiskBytes)
            active = lease
            try {
                commit(replace(started))
            } catch (failure: Exception) {
                active = null
                job.cancel()
                throw failure
            }
            lease
        }
        var interrupted = false
        var phaseEnded: DownloadEntry? = null
        try {
            work.job.start()
            work.job.join()
        } finally {
            withContext(NonCancellable) {
                work.job.cancelAndJoin()
                mutex.withLock {
                    active = null
                    var row = entries.find { it.id == work.entry.id }
                    if (row?.status == DownloadStatus.DOWNLOADING) {
                        // Retry stopped workers and lost connections under the network constraint.
                        interrupted = true
                        row = store.settled(row).copy(status = DownloadStatus.QUEUED,
                            lastRetryReason = retryReason ?: row.lastRetryReason)
                        commit(replace(row))
                    } else if (work.preparing) {
                        publish()
                    }
                    if (work.preparing) phaseEnded = row?.takeIf { it.ownedBy(session.value) }
                }
            }
        }
        phaseEnded?.let { onProgress(it) }
        !interrupted
    }

    private fun running(id: String): DownloadEntry =
        entries.firstOrNull { it.id == id && it.status == DownloadStatus.DOWNLOADING && it.ownedBy(session.value) }
            ?: throw CancellationException("Download is no longer active")

    private suspend fun runTransfer(started: DownloadEntry, onProgress: suspend (DownloadEntry) -> Unit): String? {
        val dir = store.folder(started.id)
        val budget = DownloadWriteBudget { folder, additional ->
            check(folder.toPath().normalize().startsWith(dir.toPath())) { "Unexpected download directory" }
            mutex.withLock {
                running(started.id)
                val lease = checkNotNull(active)
                var approved = lease.approvedBytes.plusBytes(additional)
                try {
                    capacity(entries, approved = approved).requireSpace(additional)
                } catch (_: DownloadStorageException) {
                    // The writer may have just truncated a stale partial or replaced a sidecar.
                    // It writes serially, so remeasure only on a potential rejection.
                    approved = store.bytesIn(dir).plusBytes(additional)
                    capacity(entries, approved = approved).requireSpace(additional)
                }
                lease.approvedBytes = approved
            }
        }
        val firstByte = DownloadFirstMediaByte {
            val row = mutex.withLock {
                val current = running(started.id)
                active!!.preparing = false
                val receiving = current.copy(lastRetryReason = null)
                if (receiving != current) commit(replace(receiving)) else publish()
                receiving
            }
            onProgress(row)
        }
        try {
            mutex.withLock { running(started.id); capacity(entries).requireSpace() }
            onProgress(started)
            var lastSaved = started
            val result = withContext(budget + firstByte) {
                transfer(started, dir) { update ->
                    val row = mutex.withLock {
                        val current = running(started.id)
                        val progress = update.copy(id = started.id, request = mergedRequest(current, update), watchedAtMillis = current.watchedAtMillis,
                            status = DownloadStatus.DOWNLOADING, localMedia = null, lastRetryReason = current.lastRetryReason)
                        val next = replace(progress)
                        active!!.approvedBytes = progress.onDiskBytes
                        val checkpoint = progress.completedSegments != lastSaved.completedSegments || progress.totalSegments != lastSaved.totalSegments ||
                            progress.bytesDownloaded - lastSaved.bytesDownloaded >= CHECKPOINT_BYTES
                        if (checkpoint) {
                            capacity(next, indexEntries = next).requireSpace()
                            commit(next)
                            lastSaved = progress
                        } else {
                            capacity(next).requireSpace()
                            entries = next
                            publish()
                        }
                        progress
                    }
                    onProgress(row)
                }
            }
            mutex.withLock {
                val current = running(started.id)
                val local = requireNotNull(result.localMedia)
                val request = mergedRequest(current, result)
                val row = result.copy(id = started.id, request = request,
                    localMedia = local.copy(item = request.item), status = DownloadStatus.COMPLETED,
                    bytesPerSecond = 0, onDiskBytes = store.bytesIn(dir), watchedAtMillis = current.watchedAtMillis,
                    completedAtMillis = result.completedAtMillis ?: now(), lastRetryReason = null)
                check(store.hasLocalFile(row)) { "Completed download is missing media" }
                val next = replace(row)
                capacity(next, indexEntries = next, approved = row.onDiskBytes).requireSpace()
                commit(next)
                active!!.approvedBytes = row.onDiskBytes
            }
        } catch (canceled: CancellationException) {
            throw canceled
        } catch (failure: Exception) {
            // Leave the row active for runNext to requeue and end this drain. Continuing
            // down a season batch during a network outage would fail every remaining episode.
            failure.downloadRetryReason()?.let { return it }
            val exceeded = failure is DownloadStorageException
            // A resumed bundle can hit the cap during reinspection, before it writes any media.
            // Keep its partial payload available after the user frees space.
            val purge = exceeded && started.bytesDownloaded == 0L
            if (purge) beforeRemoval(started, dir)
            mutex.withLock {
                val current = running(started.id)
                if (purge) store.remove(started.id)
                val failed = store.settled(current).copy(status = DownloadStatus.FAILED, localMedia = null, bytesPerSecond = 0,
                    error = if (exceeded) failure.message else "Download interrupted. Resume to retry.", lastRetryReason = null)
                active!!.approvedBytes = failed.onDiskBytes
                commit(replace(failed))
            }
        }
        return null
    }

    // Preserve metadata discovered during negotiation and a watch toggle made during transfer.
    // The original source selector (including a default/null selection) identifies repeated requests.
    private fun mergedRequest(current: DownloadEntry, update: DownloadEntry): DownloadRequest {
        val fresh = update.item
        require(fresh.id == current.item.id)
        if (fresh === current.item) return current.request
        val item = if (fresh.userData.played == current.item.userData.played) fresh
            else fresh.copy(userData = fresh.userData.copy(played = current.item.userData.played))
        return current.request.copy(item = item)
    }

    private fun watchTime(item: MediaItem): Long {
        val seen = now()
        val timestamp = item.userData.lastPlayedDate ?: return seen
        return try { Instant.parse(timestamp).toEpochMilli().coerceIn(0L, seen) }
        catch (_: DateTimeParseException) { seen }
        catch (_: ArithmeticException) { seen }
    }

    private fun DownloadEntry.withWatched(time: Long?): DownloadEntry {
        val watched = time?.let { minOf(watchedAtMillis ?: it, it) }
        if (watched == watchedAtMillis && item.userData.played == (watched != null)) return this
        val metadata = item.copy(userData = item.userData.copy(played = watched != null))
        return copy(watchedAtMillis = watched, request = request.copy(item = metadata),
            localMedia = localMedia?.copy(item = metadata))
    }

    private suspend fun recordWatched(key: String, itemId: String, time: Long?): Unit = mutex.withLock {
        val next = entries.map { entry ->
            if ("${entry.request.serverId}:${entry.request.userId}" == key && entry.item.id == itemId) entry.withWatched(time)
            else entry
        }
        if (next != entries) commit(next)
    }

    private suspend fun observePlayedChanges() {
        combine(session, catalog) { owner, state ->
            owner?.accountKey to state.entries.filter { it.ownedBy(owner) }.map { it.item.id }.toSet()
        }.distinctUntilChanged().collectLatest { (owner, ids) ->
            if (owner != null) coroutineScope {
                for (id in ids) launch {
                    var previous: Boolean? = null
                    observeItem(id).filterNotNull().distinctUntilChangedBy { it.userData.played }.collect { item ->
                        val played = item.userData.played
                        if (session.value?.accountKey == owner && (played || previous == true)) {
                            recordWatched(owner, id, if (played) watchTime(item) else null)
                        }
                        previous = played
                    }
                }
            }
        }
    }

    override suspend fun deleteWatched() = cleanWatched(session.value?.accountKey, automatic = false)

    private suspend fun cleanWatched(owner: String?, automatic: Boolean) {
        if (automatic && settings.value.autoDeleteWatched == AutoDeleteWatched.NEVER) return
        withContext(io) {
            controls.withLock {
                val ids = mutex.withLock {
                    val current = session.value ?: return@withContext
                    if (current.accountKey != owner) return@withContext
                    // A control or admission can run immediately after the outbox committed a stop,
                    // before its collector gets a turn.
                    val completions = pending.value.filter { it.accountKey == owner && it.completed }
                        .groupBy { it.itemId }.mapValues { (_, events) -> events.minOf { it.recordedAtMillis } }
                    val refreshed = entries.map { row ->
                        if (row.ownedBy(current)) completions[row.item.id]?.let { row.withWatched(it) } ?: row else row
                    }
                    if (refreshed != entries) commit(refreshed)
                    val listening = protectedAudio.value
                    val ids = entries.filter {
                        val watched = it.watchedAtMillis
                        it.ownedBy(current) && it.status == DownloadStatus.COMPLETED && watched != null &&
                            !(it.item.isAudio && it.item.id in listening) &&
                            (!automatic || when (settings.value.autoDeleteWatched) {
                                AutoDeleteWatched.NEVER -> false
                                AutoDeleteWatched.IMMEDIATELY -> true
                                AutoDeleteWatched.AFTER_24_HOURS -> watched <= now() - DAY
                            })
                    }.mapTo(hashSetOf()) { it.id }
                    if (ids.isNotEmpty()) {
                        commit(entries.map { if (it.id in ids) it.copy(status = DownloadStatus.CANCELED, localMedia = null) else it })
                    }
                    ids
                }
                if (ids.isNotEmpty()) withContext(NonCancellable) { finishRemovals(ids) }
            }
        }
    }

    override fun close() {
        acknowledgement?.close()
        scope.cancel()
    }

    private companion object {
        const val CHECKPOINT_BYTES = 1024L * 1024
        const val DAY = 24L * 60 * 60 * 1000
        val runningStatuses = setOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING)
    }
}
