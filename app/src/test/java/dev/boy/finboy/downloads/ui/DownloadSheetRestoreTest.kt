package dev.boy.finboy.downloads.ui

import android.app.Application
import android.os.Bundle
import android.os.Parcel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DownloadSheetRestoreTest {
    @Test fun qualityReopensFromCurrentMetadataOnlyForItsOwner() = runTest {
        val item = testEpisode(1, 2)
        val saved = parcel(requireNotNull(DownloadSheet.Quality(item).saveFor("Aa")))
        // These owner strings have the same JVM hash.
        assertNull(restoreDownloadSheet(saved, "BB"))
        assertNull(restoreDownloadSheet(saved, null))
        val restored = requireNotNull(restoreDownloadSheet(saved, "Aa"))
        val updated = item.copy(name = "Updated title")
        assertEquals(DownloadSheet.Quality(updated), restored.resolve { id -> updated.takeIf { it.id == id } })
        assertNull(restored.resolve { null })
    }

    @Test fun batchKeepsOrderAndNeverReopensAPartialSelection() = runTest {
        val items = listOf(testEpisode(2, 1), testEpisode(1, 4))
        val saved = parcel(requireNotNull(DownloadSheet.Batch("Trip", items).saveFor("owner")))
        val restored = requireNotNull(restoreDownloadSheet(saved, "owner"))
        val byId = items.associateBy { it.id }
        assertEquals(DownloadSheet.Batch("Trip", items), restored.resolve { byId[it] })
        assertNull(restored.resolve { id -> items.first().takeIf { it.id == id } })
        val ineligible = items.map { it.copy(canDownload = false) }.associateBy { it.id }
        assertNull(restored.resolve { ineligible[it] })
        val largeItem = items.first().copy(id = "x".repeat(32_768))
        assertNull(DownloadSheet.Batch("Trip", listOf(largeItem)).saveFor("owner"))
    }

    private fun parcel(saved: Bundle): Bundle {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(saved)
            parcel.setDataPosition(0)
            requireNotNull(parcel.readBundle(javaClass.classLoader))
        } finally {
            parcel.recycle()
        }
    }
}
