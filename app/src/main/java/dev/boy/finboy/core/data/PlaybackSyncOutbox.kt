package dev.boy.finboy.core.data

import dev.boy.finboy.core.api.JellyfinApiException
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.PlaybackReport
import java.io.Closeable
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

internal fun validatedPlaySessionId(id: String?, accessToken: String?): String? =
    id?.takeIf { it != accessToken && it.length in 1..128 && it.all { char -> char in '!'..'~' } }

@Serializable enum class PlaybackEventKind { PROGRESS, STOPPED }
@Serializable
data class PendingPlaybackEvent(
    val id: String, val accountKey: String, val itemId: String, val positionTicks: Long,
    val isPaused: Boolean, val completed: Boolean = false, val kind: PlaybackEventKind,
    val recordedAtMillis: Long, val terminalStatusCode: Int? = null,
    val stopReported: Boolean = false,
    val playSessionId: String? = null,
    val mediaSourceId: String? = null,
    val playMethod: String? = null,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null,
)

data class PlaybackReportContext(
    val playSessionId: String? = null,
    val mediaSourceId: String? = null,
    val playMethod: String? = null,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null,
)

/** Capture this at playback start, then use it for every callback even after switching accounts. */
interface PlaybackProgressRecorder {
    val accountKey: String
    suspend fun recordProgress(itemId: String, posTicks: Long, isPaused: Boolean)
    suspend fun recordStopped(itemId: String, posTicks: Long, completed: Boolean)
    suspend fun recordProgress(itemId: String, posTicks: Long, isPaused: Boolean, context: PlaybackReportContext? = null) =
        recordProgress(itemId, posTicks, isPaused)
    suspend fun recordStopped(itemId: String, posTicks: Long, completed: Boolean, context: PlaybackReportContext? = null) =
        recordStopped(itemId, posTicks, completed)
}

/** At-least-once delivery; entries are removed only after every required request succeeds. */
class PlaybackSyncOutbox(file: File, private val api: JellyfinApi, private val auth: AuthRepository) {
    private val store = DiskStore(file, ListSerializer(PendingPlaybackEvent.serializer()), emptyList())
    private val mutablePending = MutableStateFlow(validateSessionIds(store.read()))
    private val mutex = Mutex()
    private val flushMutex = Mutex()
    private var inFlightId: String? = null // Guarded by mutex.
    private val acknowledgementListeners = CopyOnWriteArrayList<suspend (PendingPlaybackEvent) -> Unit>()
    val pending: StateFlow<List<PendingPlaybackEvent>> = mutablePending.asStateFlow()

    // The library records accepted playback before the pending flow can drop the event.
    internal fun onAcknowledged(listener: suspend (PendingPlaybackEvent) -> Unit): Closeable {
        acknowledgementListeners.add(listener)
        return Closeable { acknowledgementListeners.remove(listener) }
    }

    fun bindToCurrentAccount(): PlaybackProgressRecorder {
        val owner = requireNotNull(auth.session.value) { "Cannot record playback without an account" }
        return object : PlaybackProgressRecorder {
            override val accountKey: String = owner.accountKey
            override suspend fun recordProgress(itemId: String, posTicks: Long, isPaused: Boolean) =
                recordProgress(itemId, posTicks, isPaused, null)
            override suspend fun recordStopped(itemId: String, posTicks: Long, completed: Boolean) =
                recordStopped(itemId, posTicks, completed, null)
            override suspend fun recordProgress(itemId: String, posTicks: Long, isPaused: Boolean, context: PlaybackReportContext?) =
                record(owner, itemId, posTicks, isPaused, false, PlaybackEventKind.PROGRESS, context)
            override suspend fun recordStopped(itemId: String, posTicks: Long, completed: Boolean, context: PlaybackReportContext?) =
                record(owner, itemId, posTicks, true, completed, PlaybackEventKind.STOPPED, context)
        }
    }

    suspend fun recordProgress(itemId: String, posTicks: Long, isPaused: Boolean) = bindToCurrentAccount().recordProgress(itemId, posTicks, isPaused)
    suspend fun recordStopped(itemId: String, posTicks: Long, completed: Boolean) = bindToCurrentAccount().recordStopped(itemId, posTicks, completed)

    private suspend fun record(
        owner: AuthSession, itemId: String, ticks: Long, paused: Boolean, completed: Boolean,
        kind: PlaybackEventKind, context: PlaybackReportContext?,
    ) = mutex.withLock {
        require(itemId.isNotBlank() && ticks >= 0) { "Invalid playback position" }
        val account = owner.accountKey
        val event = PendingPlaybackEvent(UUID.randomUUID().toString(), account, itemId, ticks, paused, completed, kind,
            System.currentTimeMillis(), playSessionId = validatedPlaySessionId(context?.playSessionId, owner.accessToken),
            mediaSourceId = context?.mediaSourceId,
            playMethod = context?.playMethod, audioStreamIndex = context?.audioStreamIndex,
            subtitleStreamIndex = context?.subtitleStreamIndex)
        // Coalesce consecutive progress reports only. Preserve stops/completions and their order.
        val previous = mutablePending.value
        val last = previous.lastOrNull()
        val canCoalesce = kind == PlaybackEventKind.PROGRESS && last?.kind == PlaybackEventKind.PROGRESS &&
            last.accountKey == account && last.itemId == itemId && last.terminalStatusCode == null && last.id != inFlightId
        val next = if (canCoalesce) previous.dropLast(1) + event else previous + event
        commit(next)
    }

    suspend fun flushPending() = flushMutex.withLock {
        val account = auth.session.value?.accountKey ?: return@withLock
        while (true) {
            val event = mutex.withLock {
                mutablePending.value.firstOrNull { it.accountKey == account && it.terminalStatusCode == null }
                    ?.also { inFlightId = it.id }
            } ?: break
            try {
                val c = auth.credentialsFor(event.accountKey) ?: break
                val report = PlaybackReport(itemId = event.itemId, positionTicks = event.positionTicks, isPaused = event.isPaused,
                    playSessionId = validatedPlaySessionId(event.playSessionId, c.accessToken), mediaSourceId = event.mediaSourceId,
                    playMethod = event.playMethod ?: "DirectPlay",
                    audioStreamIndex = event.audioStreamIndex, subtitleStreamIndex = event.subtitleStreamIndex)
                when (event.kind) {
                    PlaybackEventKind.PROGRESS -> api.reportProgress(c, report)
                    PlaybackEventKind.STOPPED -> {
                        if (!event.stopReported) {
                            api.reportStopped(c, report)
                            if (event.completed) {
                                withContext(NonCancellable) {
                                    mutex.withLock {
                                        commit(mutablePending.value.map { if (it.id == event.id) it.copy(stopReported = true) else it })
                                    }
                                }
                            }
                        }
                        if (event.completed) {
                            val current = auth.credentialsFor(event.accountKey) ?: break
                            api.setPlayed(current, event.itemId, true)
                        }
                    }
                }
                acknowledgementListeners.forEach { it(event) }
                mutex.withLock {
                    // A concurrent progress update has a different ID and must not be dropped.
                    val remaining = mutablePending.value.filterNot { it.id == event.id }
                    commit(remaining)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: JellyfinApiException) {
                if (e.statusCode == 404 || e.statusCode == 410) {
                    mutex.withLock { commit(mutablePending.value.map { if (it.id == event.id) it.copy(terminalStatusCode = e.statusCode) else it }) }
                    // Deleted media cannot block progress for independent items. Preserve a diagnostic record.
                } else break
            } catch (_: Exception) {
                break // Preserve this and later events for reconnect, without spinning.
            } finally {
                withContext(NonCancellable) { mutex.withLock { inFlightId = null } }
            }
        }
    }

    suspend fun retryFailed() = mutex.withLock { commit(mutablePending.value.map { it.copy(terminalStatusCode = null) }) }

    private fun validateSessionIds(events: List<PendingPlaybackEvent>): List<PendingPlaybackEvent> {
        val token = auth.session.value?.accessToken
        return events.map { event ->
            val id = validatedPlaySessionId(event.playSessionId, token)
            if (id == event.playSessionId) event else event.copy(playSessionId = id)
        }
    }

    private suspend fun commit(next: List<PendingPlaybackEvent>) = withContext(NonCancellable) {
        val sanitized = validateSessionIds(next)
        store.write(sanitized)
        mutablePending.value = sanitized
    }
}
