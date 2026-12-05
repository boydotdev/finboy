package dev.boy.finboy.browse

import dev.boy.finboy.core.data.ArtworkRef
import dev.boy.finboy.core.data.backdropArtwork
import dev.boy.finboy.core.data.logoArtwork
import dev.boy.finboy.core.data.primaryArtwork
import dev.boy.finboy.core.data.thumbArtwork
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.api.UserData
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.QualityProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseContractsTest {
    @Test fun activeTransferRetainsItsIdStatusProgressAndError() {
        val item = BrowseFixtures.movies.first()
        for (status in listOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED, DownloadStatus.FAILED)) {
            val error = if (status == DownloadStatus.FAILED) "Connection interrupted" else null
            val entry = BrowseFixtures.downloading(item).entries.single().copy(status = status, error = error)
            val snapshot = DownloadSnapshot(listOf(entry))
            val expected = ItemDownloadState.ActiveTransfer("download-${item.id}", status, 0.42f, 299_040_000L, 712_000_000L, error)
            assertEquals(ItemDownloadState(activeTransfer = expected), snapshot.stateFor(item.id))
            assertFalse(snapshot.hasLocalCopy(item.id))
        }
    }

    @Test fun completedCopyRemainsAvailableDuringReplacement() {
        val copy = BrowseFixtures.completed().entries.single().copy(id = "copy", createdAtMillis = 2)
        val earlierCopy = copy.copy(id = "previous-copy", createdAtMillis = 1)
        val transfer = BrowseFixtures.paused(copy.item).entries.single().copy(id = "replacement", createdAtMillis = 4)
        val olderTransfer = transfer.copy(id = "older", createdAtMillis = 3)
        val canceled = transfer.copy(id = "canceled", status = DownloadStatus.CANCELED, createdAtMillis = 5)
        val unrelated = BrowseFixtures.failed().entries.single()
        val entries = listOf(olderTransfer, copy, canceled, transfer, unrelated, earlierCopy)
        val completedCopy = ItemDownloadState.CompletedCopy("copy", 712_000_000L, "Compact · 480p")
        assertEquals(ItemDownloadState(completedCopy = completedCopy), DownloadSnapshot(listOf(copy)).stateFor(copy.item.id))
        for (order in listOf(entries, entries.reversed())) {
            val snapshot = DownloadSnapshot(order)
            val state = snapshot.stateFor(copy.item.id)
            assertEquals(completedCopy, state.completedCopy)
            assertEquals("replacement", state.activeTransfer?.downloadId)
            assertEquals(DownloadStatus.PAUSED, state.activeTransfer?.status)
            assertTrue(snapshot.hasLocalCopy(copy.item.id))
            assertEquals(setOf(copy.item.id), snapshot.downloadedItemIds())
        }
    }

    @Test fun downloadingWinsOverNewerPendingTransfersAndIdleTiesAreStable() {
        val item = BrowseFixtures.movies.first()
        val active = BrowseFixtures.downloading(item).entries.single().copy(id = "active", createdAtMillis = 1)
        val failed = active.copy(id = "failed", createdAtMillis = 2, status = DownloadStatus.FAILED)
        val paused = failed.copy(id = "paused", status = DownloadStatus.PAUSED)
        val queued = paused.copy(id = "queued", status = DownloadStatus.QUEUED)
        val pending = listOf(failed, paused, queued)
        for (order in listOf(pending, pending.reversed())) {
            assertEquals(active.id, DownloadSnapshot(order + active).stateFor(item.id).activeTransfer?.downloadId)
            assertEquals(active.id, DownloadSnapshot(listOf(active) + order).stateFor(item.id).activeTransfer?.downloadId)
            assertEquals(queued.id, DownloadSnapshot(order).stateFor(item.id).activeTransfer?.downloadId)
        }
        val newestFailure = failed.copy(createdAtMillis = 3)
        assertEquals(failed.id, DownloadSnapshot(listOf(newestFailure) + pending).stateFor(item.id).activeTransfer?.downloadId)
    }

    @Test fun canceledAndMissingItemsHaveNoTransferOrLocalCopy() {
        val entry = BrowseFixtures.completed().entries.single()
        val canceled = entry.copy(status = DownloadStatus.CANCELED)
        val snapshot = DownloadSnapshot(listOf(canceled, BrowseFixtures.completed(BrowseFixtures.series).entries.single()))
        for (id in listOf(entry.item.id, "missing")) {
            assertEquals(ItemDownloadState(), snapshot.stateFor(id))
            assertFalse(snapshot.hasLocalCopy(id))
        }
    }

    @Test fun sizesUseDecimalUnits() {
        assertEquals("712 MB", formatBytes(712_000_000))
        assertEquals("13.9 GB", formatBytes(13_900_000_000))
        assertEquals("1.0 GB", formatBytes(1_000_000_000))
        assertEquals("14 MB", formatBytes(14_000_000))
        assertEquals("12.5 KB", formatBytes(12_500))
        assertEquals("14.5 MB", formatBytes(14_500_000))
        assertEquals("999 B", formatBytes(999))
        assertEquals("0 B", formatBytes(0))
    }

    @Test fun ticksConvertToRuntimeAndRemainingTime() {
        val minute = 600_000_000L
        val movie = MediaItem(runTimeTicks = 120 * minute)
        assertEquals("2h 0m", formatRuntime(movie.runTimeTicks))
        assertEquals("40m", formatRuntime(40 * minute))
        assertNull(formatRuntime(null))
        assertNull(formatRuntime(0))
        assertEquals("42m left", formatRemaining(movie.copy(userData = UserData(78 * minute))))
        assertEquals("1h 5m left", formatRemaining(movie.copy(userData = UserData(55 * minute))))
        assertNull(formatRemaining(movie.copy(userData = UserData(125 * minute))))
        assertNull(formatRemaining(movie.copy(userData = UserData(played = true))))
    }

    @Test fun watchProgressRequiresAnUnfinishedItemWithAValidPositionAndRuntime() {
        val item = MediaItem(runTimeTicks = 100L, userData = UserData(25))
        assertEquals(0.25f, item.progressFraction()!!, 0f)
        assertEquals(1f, item.copy(userData = UserData(150)).progressFraction()!!, 0f)
        assertNull(item.copy(runTimeTicks = null).progressFraction())
        assertNull(item.copy(runTimeTicks = 0).progressFraction())
        assertNull(item.copy(userData = UserData(0)).progressFraction())
        assertNull(item.copy(userData = UserData(-1)).progressFraction())
        assertNull(item.copy(userData = UserData(25, played = true)).progressFraction())
    }

    @Test fun shelfRatiosPreferValidMetadataThenUseMediaType() {
        val defaults = mapOf("Movie" to 2f / 3, "Series" to 2f / 3, "Season" to 2f / 3, "Episode" to 16f / 9,
            "Video" to 16f / 9, "MusicVideo" to 16f / 9, "Audio" to 1f, "MusicAlbum" to 1f)
        for ((type, ratio) in defaults) {
            val item = MediaItem(type = type)
            assertEquals(type, ratio, item.cardAspectRatio(), 0f)
            for (bad in listOf(Double.NaN, 0.39, 2.51)) {
                assertEquals(type, ratio, item.copy(primaryImageAspectRatio = bad).cardAspectRatio(), 0f)
            }
        }
        for (valid in listOf(0.4, 1.33, 2.5)) {
            assertEquals(valid.toFloat(), MediaItem(type = "Movie", primaryImageAspectRatio = valid).cardAspectRatio(), 0f)
        }
    }

    @Test fun imageReferencesPairEachTagWithItsOwnerAndMatchingHash() {
        val base = MediaItem(id = "item", seriesId = "series", parentPrimaryImageItemId = "parent",
            imageBlurHashes = mapOf("Primary" to mapOf("s" to "series-hash", "p" to "parent-hash")))
        assertNull(base.primaryArtwork())
        assertNull(base.thumbArtwork())
        assertNull(base.backdropArtwork())
        val parent = base.copy(parentPrimaryImageTag = "p")
        val series = parent.copy(seriesPrimaryImageTag = "s")
        val own = series.copy(imageTags = mapOf("Primary" to "own"))
        assertEquals(ArtworkRef("parent", "Primary", "p", "parent-hash"), parent.primaryArtwork())
        assertEquals(ArtworkRef("series", "Primary", "s", "series-hash"), series.primaryArtwork())
        assertEquals(ArtworkRef("item", "Primary", "own", null), own.primaryArtwork())
        assertEquals(own.primaryArtwork(), own.backdropArtwork())
        assertEquals(own.primaryArtwork(), own.thumbArtwork())
    }

    @Test fun wideArtworkUsesTheRequestedImageTypeAndParentFallbackOrder() {
        val parent = MediaItem(id = "ep", type = "Episode", parentBackdropItemId = "show", parentBackdropImageTags = listOf("pb"),
            parentThumbItemId = "season", parentThumbImageTag = "pt", imageBlurHashes = mapOf("Backdrop" to mapOf("pb" to "hash")))
        val withBackdrop = parent.copy(backdropImageTags = listOf("frame", "next"))
        val withThumb = withBackdrop.copy(imageTags = mapOf("Thumb" to "still"))
        assertEquals(ArtworkRef("ep", "Thumb", "still", null), withThumb.thumbArtwork())
        assertEquals(ArtworkRef("ep", "Backdrop", "frame", null), withThumb.backdropArtwork())
        assertEquals(withBackdrop.backdropArtwork(), withBackdrop.thumbArtwork())
        assertEquals(ArtworkRef("show", "Backdrop", "pb", "hash"), parent.backdropArtwork())
        assertEquals(ArtworkRef("season", "Thumb", "pt", null), parent.thumbArtwork())
        assertEquals(parent.backdropArtwork(), parent.copy(parentThumbItemId = null).thumbArtwork())
        assertEquals(parent.thumbArtwork(), parent.copy(parentBackdropItemId = null).backdropArtwork())
        val episode = MediaItem(id = "ep", type = "Episode", imageTags = mapOf("Primary" to "episode-still"))
        assertEquals(episode.primaryArtwork(), episode.thumbArtwork())
    }

    @Test fun logosPreferOwnTagsThenRequireBothPartsOfTheParentReference() {
        val base = MediaItem(
            id = "episode", parentLogoItemId = "series", parentLogoImageTag = "series-logo",
            imageBlurHashes = mapOf("Logo" to mapOf("series-logo" to "parent-hash")),
        )
        val parent = ArtworkRef("series", "Logo", "series-logo", "parent-hash")
        val own = base.copy(imageTags = mapOf("Logo" to "episode-logo"))
        assertEquals(ArtworkRef("episode", "Logo", "episode-logo", null), own.logoArtwork())
        assertEquals(parent, base.logoArtwork())
        assertEquals(parent, own.copy(imageTags = mapOf("Logo" to " ")).logoArtwork())
        assertNull(base.copy(parentLogoItemId = null).logoArtwork())
        assertNull(base.copy(parentLogoImageTag = null).logoArtwork())
    }

    @Test fun offlineCopiesPreferArtworkMatchingTheSlotAndHandleOlderBundles() {
        val legacy = requireNotNull(BrowseFixtures.completed().completed.single().localMedia)
        assertNull(legacy.artworkUri(wide = true))
        val poster = legacy.copy(posterUri = "file:///bundle/poster.jpg")
        val both = poster.copy(backdropUri = "file:///bundle/backdrop.jpg")
        assertEquals(poster.posterUri, poster.artworkUri(wide = true))
        assertEquals(both.backdropUri, both.artworkUri(wide = true))
        assertEquals(both.posterUri, both.artworkUri(wide = false))
        assertEquals(both.backdropUri, both.copy(posterUri = null).artworkUri(wide = false))
    }

    @Test fun profilesAndRoutesHaveTheirPresentationLabels() {
        assertEquals(listOf("Micro · 360p", "Compact · 480p", "Balanced · 720p", "High · 1080p", "Original · Source",
            "Compact Audio · 96 kbps", "Balanced Audio · 160 kbps", "Original Audio · Source"), QualityProfile.entries.map { it.label() })
        assertEquals(RoutePill.DIRECT, Route.DIRECT.toPill())
        assertEquals(RoutePill.REMOTE, Route.REMOTE.toPill())
        assertEquals(RoutePill.OFFLINE, Route.OFFLINE.toPill())
    }
}
