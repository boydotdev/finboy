package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadEstimate
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadStatus
import org.junit.Assert.*
import org.junit.Test

class StorageManagerTest {
    private fun entry(id: String, reserved: Long, written: Long, status: DownloadStatus) =
        DownloadEntry(id, DownloadRequest(MediaItem(id = id)), status, estimatedBytes = reserved, bytesDownloaded = written, onDiskBytes = written)

    @Test fun activeAndQueuedReserveRemainingBytesAndPausedKeepsActualBytes() {
        val rows = listOf(entry("active", 100, 25, DownloadStatus.DOWNLOADING),
            entry("waiting", 60, 10, DownloadStatus.QUEUED), entry("paused", 90, 20, DownloadStatus.PAUSED))
        // The active writer has 40 bytes approved. It still needs 60, the queue needs 50,
        // and the replacement index needs 10 bytes until rename.
        val policy = StorageManager(rows, indexBytes = 10, indexScratchBytes = 10, usableBytes = 160,
            cap = 220, activeId = "active", activeBytes = 40)
        val exact = policy.estimate(DownloadEstimate(estimatedBytes = 30))
        assertTrue(exact.fitsBudget)
        assertTrue(exact.fitsStorage)
        assertEquals(10L, exact.freeBytesAfter!!)
        val larger = policy.estimate(DownloadEstimate(estimatedBytes = 31))
        assertFalse(larger.fitsBudget)
        assertTrue(larger.fitsStorage)
        assertFalse(policy.estimate(DownloadEstimate(estimatedBytes = 41)).fitsStorage)
    }

    @Test fun tornFragmentAndJournalConsumeCapacityWithoutReducingRemainingMedia() {
        // Receipt for one published segment, eleven bytes of a torn digest, and an unverified final fragment.
        val row = entry("movie", 7_788, 7_863, DownloadStatus.QUEUED).copy(bytesDownloaded = 5_017)
        fun policy(cap: Long, free: Long) = StorageManager(listOf(row), 512, 512, free, cap, null, 0)
        val exact = policy(11_146, 3_283).estimate(DownloadEstimate(0))
        assertTrue(exact.fitsBudget)
        assertTrue(exact.fitsStorage)
        assertEquals(0L, exact.freeBytesAfter!!)
        assertFalse(policy(11_145, 3_283).estimate(DownloadEstimate(0)).fitsBudget)
        assertFalse(policy(11_146, 3_282).estimate(DownloadEstimate(0)).fitsStorage)
    }

    @Test fun verifyingRetainedPrefixAtExactCapDoesNotReserveItTwice() {
        val row = entry("movie", 7_788, 5_081, DownloadStatus.DOWNLOADING).copy(bytesDownloaded = 0)
        val exact = StorageManager(listOf(row), 512, 512, 3_283, 8_364, row.id, 5_081, retainedPayloadBytes = 5_017)
        exact.requireSpace()
        assertFalse(exact.estimate(DownloadEstimate(1)).fitsBudget)
        assertFalse(exact.estimate(DownloadEstimate(1)).fitsStorage)
    }

    @Test fun oversizedEstimatesCannotWrapTheBudgetOrDeviceReservation() {
        val policy = StorageManager(listOf(entry("one", Long.MAX_VALUE, 0, DownloadStatus.QUEUED),
            entry("two", Long.MAX_VALUE, 0, DownloadStatus.QUEUED)), 100, 0, 100, 1000, null, 0)
        val result = policy.estimate(DownloadEstimate(estimatedBytes = 1))
        assertFalse(result.fitsBudget)
        assertFalse(result.fitsStorage)
        assertEquals(0L, result.freeBytesAfter!!)
        assertThrows(DownloadStorageException::class.java) { policy.requireSpace() }
    }
}
