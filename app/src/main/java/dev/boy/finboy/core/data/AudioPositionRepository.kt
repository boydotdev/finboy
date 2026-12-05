package dev.boy.finboy.core.data

import android.util.Log
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.MediaItem
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class AudioPosition(
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val item: MediaItem,
    val cleared: Boolean = false,
) {
    val fraction: Float get() = (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0).toFloat()
}

private typealias Positions = Map<String, AudioPosition>

@Serializable
private data class AudioPositions(val accounts: Map<String, Positions> = emptyMap())

/** A single process-owned FIFO orders engine captures, session starts, and account removal. */
class AudioPositionRepository(
    file: File,
    private val session: StateFlow<AuthSession?>,
    private val now: () -> Long = System::currentTimeMillis,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val store = DiskStore(file, AudioPositions.serializer(), AudioPositions(), Json(JellyfinJson) { encodeDefaults = false })
    private var committed = store.read().let { stored ->
        AudioPositions(stored.accounts.mapValues { (_, entries) ->
            entries.mapValues { (_, entry) -> entry.copy(item = entry.item.listeningSnapshot()) }
        })
    }
    // A failed reset stays effective locally. Only the FIFO reads or writes the committed copy.
    private val visible = MutableStateFlow(committed)
    private val work = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val active = mutableMapOf<Pair<String, String>, ListeningSession>()
    private val protected = MutableStateFlow<Set<PlaybackProtection>>(emptySet())

    val positions: StateFlow<Map<String, AudioPosition>> = ownerState { owner ->
        effectiveEntries(owner).filterValues { !it.cleared }
    }

    internal val entries: StateFlow<Map<String, AudioPosition>> = ownerState(::effectiveEntries)

    internal val protectedItemIds: StateFlow<Set<String>> = ownerState { owner ->
        // Release follows the final commit. Read leases first so cleanup sees at least one.
        val playing = protected.value.filter { it.owner == owner }.map { it.itemId }
        effectiveEntries(owner).filterValues { !it.cleared }.keys + playing
    }

    init {
        scope.launch {
            for (command in work) command()
        }
    }

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private fun <T> ownerState(read: (String?) -> T): StateFlow<T> = object : StateFlow<T> {
        override val value get() = read(session.value?.accountKey)
        override val replayCache get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<T>): Nothing {
            combine(session, visible, protected) { _, _, _ -> value }.distinctUntilChanged().collect {
                collector.emit(value)
            }
            error("Audio position state flows never complete")
        }
    }

    private fun effectiveEntries(owner: String?) = visible.value.accounts[owner].orEmpty()

    internal fun protectPlayback(owner: String, itemId: String) = PlaybackProtection(owner, itemId).also { lease ->
        protected.update { it + lease }
    }

    internal inner class PlaybackProtection(val owner: String, val itemId: String) {
        fun release(afterCapture: Boolean) {
            if (afterCapture) work.trySend { protected.update { it - this } }.getOrThrow()
            else protected.update { it - this }
        }
    }

    internal fun begin(owner: String, item: MediaItem, startPositionMs: Long?): ListeningSession {
        val listening = ListeningSession(owner, item.listeningSnapshot())
        work.trySend {
            active[owner to item.id] = listening
            val entries = effectiveEntries(owner)
            val entry = entries[item.id]
            val duration = item.durationMs.takeIf { it > 0 } ?: entry?.durationMs ?: 0L
            val failure = when {
                startPositionMs == 0L -> clear(owner, listening.item, duration)
                entry?.cleared == true && committed.accounts[owner]?.get(item.id) != entry -> persist(owner, entries)
                else -> null
            }
            val position = startPositionMs ?: entry?.let { if (it.cleared) 0L else it.positionMs }
            listening.start.complete(Start(position, duration, resetFailed = failure != null))
        }.getOrThrow()
        return listening
    }

    internal data class Start(val positionMs: Long?, val durationMs: Long, val resetFailed: Boolean)

    internal inner class ListeningSession(private val owner: String, internal val item: MediaItem) {
        internal val start = CompletableDeferred<Start>()
        fun capture(positionMs: Long, durationMs: Long, ended: Boolean = false, closing: Boolean = false) {
            work.trySend {
                val key = owner to item.id
                // Identity is the generation. Callbacks from a replaced session cannot amend its successor.
                if (active[key] !== this) return@trySend
                if (isEligible(item, durationMs)) {
                    if (ended || !isResumable(positionMs, durationMs)) {
                        clear(owner, item, durationMs)
                    } else {
                        val entries = effectiveEntries(owner)
                        val entry = entries[item.id]
                        val next = if (entry?.cleared == false && entry.positionMs == positionMs && entry.durationMs == durationMs) {
                            entries
                        } else entries.withEntry(AudioPosition(positionMs, durationMs, now(), item))
                        persist(owner, next)
                    }
                }
                if (closing) active.remove(key)
            }.getOrThrow()
        }

        fun close() = capture(0, 0, closing = true)
    }

    internal suspend fun forget(owner: String) {
        val done = CompletableDeferred<Unit>()
        work.trySend {
            active.keys.removeAll { it.first == owner }
            val failure = persist(owner, emptyMap())
            if (failure == null) done.complete(Unit) else done.completeExceptionally(failure)
        }.getOrThrow()
        done.await()
    }

    private suspend fun clear(owner: String, item: MediaItem, durationMs: Long): IOException? {
        val entries = effectiveEntries(owner)
        val entry = entries[item.id]
        val marker = entry?.takeIf { it.cleared } ?: AudioPosition(0, durationMs, now(), item, cleared = true)
        val next = if (entry == marker) entries else entries.withEntry(marker)
        val failure = persist(owner, next)
        if (failure != null) visible.value = visible.value.withEntries(owner, next)
        return failure
    }

    private fun Positions.withEntry(entry: AudioPosition): Positions =
        (this - entry.item.id + (entry.item.id to entry)).toMutableMap().apply {
            if (size > MAX_ENTRIES) remove(minBy { it.value.updatedAt }.key)
        }

    private fun AudioPositions.withEntries(owner: String, entries: Positions) =
        AudioPositions(if (entries.isEmpty()) accounts - owner else accounts + (owner to entries))

    private suspend fun persist(owner: String, entries: Positions): IOException? {
        val next = committed.withEntries(owner, entries)
        return try {
            if (next != committed) {
                store.write(next)
                committed = next
            }
            visible.value = visible.value.withEntries(owner, entries)
            null
        } catch (e: IOException) {
            Log.w("AudioPositions", "Could not save listening position", e)
            e
        }
    }

    companion object {
        internal const val MIN_DURATION_MS = 5 * 60_000L
        internal const val MIN_POSITION_MS = 10_000L
        internal const val FINISH_WINDOW_MS = 15_000L
        private const val MAX_ENTRIES = 100

        internal fun isEligible(item: MediaItem, durationMs: Long) =
            item.isAudio && !item.isFolder && item.type != "MusicAlbum" && durationMs >= MIN_DURATION_MS

        internal fun isResumable(positionMs: Long, durationMs: Long) =
            positionMs >= MIN_POSITION_MS && positionMs < durationMs - FINISH_WINDOW_MS
    }
}

private fun MediaItem.listeningSnapshot(): MediaItem {
    val artwork = primaryArtwork() ?: backdropArtwork()
    return MediaItem(
        id = id,
        name = name,
        type = type,
        mediaType = mediaType,
        isFolder = isFolder,
        runTimeTicks = runTimeTicks,
        imageTags = imageTags.filterKeys { it == "Primary" || it == "Thumb" },
        backdropImageTags = backdropImageTags.take(1),
        imageBlurHashes = artwork?.let { ref ->
            val tag = ref.tag ?: return@let null
            ref.blurHash?.let { mapOf(ref.imageType to mapOf(tag to it)) }
        }.orEmpty(),
        albumId = albumId,
        albumPrimaryImageTag = albumPrimaryImageTag,
        parentPrimaryImageItemId = parentPrimaryImageItemId,
        parentPrimaryImageTag = parentPrimaryImageTag,
        parentBackdropItemId = parentBackdropItemId,
        parentBackdropImageTags = parentBackdropImageTags.take(1),
        parentThumbItemId = parentThumbItemId,
        parentThumbImageTag = parentThumbImageTag,
    )
}
