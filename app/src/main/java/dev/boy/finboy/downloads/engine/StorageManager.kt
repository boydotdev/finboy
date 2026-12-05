package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadEstimate
import dev.boy.finboy.core.data.DownloadStatus
import java.io.File
import java.io.IOException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class DownloadStorageException(message: String) : IOException(message)

/** A lease lives only in the coroutine running a single transfer, including its IO children. */
internal class DownloadWriteBudget(val check: suspend (File, Long) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<DownloadWriteBudget>
}

internal suspend fun checkDownloadGrowth(folder: File, additionalBytes: Long) {
    require(additionalBytes >= 0)
    val context = currentCoroutineContext()
    context.ensureActive()
    context[DownloadWriteBudget]?.check?.invoke(folder, additionalBytes)
}

internal fun Long.plusBytes(bytes: Long): Long = if (Long.MAX_VALUE - this < bytes) Long.MAX_VALUE else this + bytes

/** Reservations are global to the volume. Paused and failed items retain their actual files
 * and acquire a new reservation when resumed. Crediting retained payload avoids double-counting
 * resumable media against either the configured cap or the device's usable space. */
internal class StorageManager(
    entries: List<DownloadEntry>,
    indexBytes: Long,
    indexScratchBytes: Long,
    usableBytes: Long,
    cap: Long?,
    activeId: String?,
    activeBytes: Long,
    retainedPayloadBytes: Long = 0,
) {
    // -1 represents any deficit, including one larger than Long.MAX_VALUE.
    private fun Long.reserve(bytes: Long) = if (this < bytes) -1L else this - bytes

    private var remainingBudget = cap?.reserve(indexBytes)
    private var remainingFree = usableBytes.reserve(indexScratchBytes)

    init {
        for (entry in entries) {
            val present = if (entry.id == activeId) activeBytes else entry.onDiskBytes
            // Journals, sidecars and torn files occupy space without satisfying a media estimate.
            // A writer awaiting its next progress callback can already hold a lease for new payload.
            val inFlight = (present - entry.onDiskBytes).coerceAtLeast(0)
            // Verification reports start at zero while the prefix is still on disk.
            val retained = if (entry.id == activeId) retainedPayloadBytes else 0L
            val payload = maxOf(entry.bytesDownloaded, retained).plusBytes(inFlight).coerceIn(0, present)
            val remaining = if (entry.status == DownloadStatus.QUEUED || entry.status == DownloadStatus.DOWNLOADING)
                (entry.estimatedBytes - payload).coerceAtLeast(0) else 0L
            remainingBudget = remainingBudget?.reserve(present)?.reserve(remaining)
            remainingFree = remainingFree.reserve(remaining)
        }
    }

    fun estimate(plan: DownloadEstimate): DownloadEstimate {
        val needed = plan.maxEstimatedBytes
        return plan.copy(freeBytesAfter = (remainingFree.coerceAtLeast(0) - needed).coerceAtLeast(0),
            fitsStorage = remainingFree >= needed,
            fitsBudget = remainingBudget?.let { it >= needed } ?: true)
    }

    fun requireSpace(additionalDiskBytes: Long = 0) {
        if ((remainingBudget ?: 0L) < 0) throw DownloadStorageException("Download storage cap reached")
        if (remainingFree < additionalDiskBytes) throw DownloadStorageException("Insufficient free storage")
    }
}
