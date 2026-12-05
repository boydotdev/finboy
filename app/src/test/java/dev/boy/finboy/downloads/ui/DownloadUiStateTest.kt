package dev.boy.finboy.downloads.ui

import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.api.UserData
import dev.boy.finboy.core.data.*
import dev.boy.finboy.downloads.engine.DownloadPlanner
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DownloadUiStateTest {
    @Test
    fun formatsDecimalSizesRatesAndProfiles() {
        assertEquals("1.2 GB", formatBytes(1_234_000_000))
        assertEquals("1.0 GB", formatBytes(1_000_000_000))
        assertEquals("712 MB", formatBytes(712_123_456))
        assertEquals("14 MB", formatBytes(14_000_000))
        assertEquals("14.3 MB", formatBytes(14_300_000))
        assertEquals("980 KB", formatBytes(980_000))
        assertEquals("0 B", formatBytes(0))
        assertEquals("2.4 MB/s", formatSpeed(2_400_000))
        assertEquals(listOf(
            "Micro · 360p", "Compact · 480p", "Balanced · 720p", "High · 1080p", "Original · Source",
            "Compact Audio · 96 kbps", "Balanced Audio · 160 kbps", "Original Audio · Source",
        ), QualityProfile.entries.map(::profileLabel))
    }

    @Test
    fun badgesDescribeTheStoredTransfer() {
        val copy = DownloadEntry("vid", DownloadRequest(MediaItem(id = "movie")), status = DownloadStatus.COMPLETED)
        assertEquals(listOf("Direct"), qualityBadges(copy.copy(transferMode = TransferMode.DIRECT_NO_BLOAT)))
        assertEquals(listOf("Original"), qualityBadges(copy.copy(transferMode = TransferMode.DIRECT,
            request = copy.request.copy(profile = QualityProfile.ORIGINAL))))
        assertEquals(listOf("432p HEVC", "Burned-in subs"), qualityBadges(copy.copy(
            height = 432, codec = "hevc", request = copy.request.copy(burnInBitmapSubtitles = true))))
        assertEquals(listOf("480p H.264"), qualityBadges(copy.copy(codec = "h264")))
        assertEquals(listOf("480p"), qualityBadges(copy))
        assertEquals(listOf("AAC 160 kbps"), qualityBadges(copy.copy(
            transferMode = TransferMode.AUDIO, request = copy.request.copy(profile = QualityProfile.BALANCED_AUDIO))))
    }

    @Test
    fun estimateTextHandlesRangesCopyAndUnknownSize() {
        val compact = QualityProfile.COMPACT
        assertEquals("~620–880 MB", QualityOption(compact,
            DownloadEstimate(880_000_000, minEstimatedBytes = 620_000_000)).text)
        assertEquals("~880 MB", QualityOption(compact, DownloadEstimate(880_000_000)).text)
        assertEquals("~880 MB–1.2 GB", QualityOption(compact,
            DownloadEstimate(1_200_000_000, minEstimatedBytes = 880_000_000)).text)
        assertEquals("Direct copy · already smaller (14 MB)", QualityOption(compact,
            DownloadEstimate(14_000_000, transferMode = TransferMode.DIRECT_NO_BLOAT), modeledEncodeBytes = 15_000_000).text)
        assertEquals("13.9 GB", QualityOption(QualityProfile.ORIGINAL, DownloadEstimate(13_900_000_000), exactOriginal = true).text)
        assertEquals("Size unknown", QualityOption(compact, DownloadEstimate(available = false)).text)
        assertEquals("Estimating…", QualityOption(compact).text)
    }

    @Test fun originalsFollowTheSelectedSourcesExactSizeOrBitrateModel() {
        val primary = MediaSourceInfo(id = "first")
        val alternate = MediaSourceInfo(id = "alternate", bitrate = 800_000)
        val item = MediaItem(mediaSources = listOf(primary, alternate), sizeBytes = 2_000_000, runTimeTicks = 100_000_000)
        for (profile in listOf(QualityProfile.ORIGINAL, QualityProfile.ORIGINAL_AUDIO)) {
            fun option(source: String): QualityOption {
                val request = DownloadRequest(item, profile, mediaSourceId = source)
                return qualityOption(request, DownloadPlanner.estimate(request), loading = false)
            }
            assertEquals("2 MB", option("first").text)
            assertEquals("~1 MB", option("alternate").text)
            assertEquals("~1 MB", option("alternate").upperSize)
        }
    }

    @Test fun copyLabelComparesTheSourceToTheSmallerEncode() {
        // The Compact Audio encode is 12,600 bytes per second including container overhead.
        val source = MediaSourceInfo(id = "audio", container = "mp3",
            mediaStreams = listOf(MediaStream(type = "Audio", codec = "mp3")))
        fun option(bytes: Long): QualityOption {
            val item = MediaItem(type = "Audio", runTimeTicks = 10_000_000,
                mediaSources = listOf(source.copy(sizeBytes = bytes)))
            val request = DownloadRequest(item, QualityProfile.COMPACT_AUDIO)
            return qualityOption(request, DownloadPlanner.estimate(request).copy(freeBytesAfter = 100_000), loading = false)
        }
        assertEquals("Direct copy · already smaller (12.6 KB)", option(12_600).text)
        assertEquals("Direct copy · about the same size (14 KB)", option(14_000).text)
        assertEquals("100 KB free after", option(14_000).freeAfter)
        assertNull(QualityOption(QualityProfile.COMPACT, DownloadEstimate(available = false, freeBytesAfter = 100_000)).freeAfter)
    }

    @Test
    fun qualityWarnsAndBlocksOnlyForAdmissionAndLoading() {
        val original = QualityProfile.ORIGINAL
        val estimate = DownloadEstimate(13_900_000_000, fitsStorage = false, fitsBudget = false)
        val state = QualitySheetState("Harbor Lights", options = listOf(QualityOption(original, estimate, exactOriginal = true)),
            selectedProfile = original, storageCapBytes = 10_000_000_000)
        assertEquals(listOf(
            "Exceeds your 10 GB storage cap", "Not enough free space on this device", "Large original file (13.9 GB)",
        ), qualityWarnings(state))
        assertFalse(state.canSubmit)
        val fits = state.copy(options = listOf(QualityOption(original, estimate.copy(fitsStorage = true, fitsBudget = true))))
        assertTrue(fits.canSubmit)
        assertFalse(fits.copy(options = fits.options + QualityOption(QualityProfile.MICRO)).canSubmit)
        val boundary = fits.copy(options = listOf(QualityOption(original, DownloadEstimate(4L shl 30))))
        assertTrue(qualityWarnings(boundary).isEmpty())
        assertTrue(qualityWarnings(boundary.copy(options =
            listOf(QualityOption(original, DownloadEstimate((4L shl 30) + 1))))).isNotEmpty())
    }

    @Test
    fun tracksUseSourceIndicesAndBuildOneBitmapPlusSidecars() {
        val item = MediaItem(id = "movie", type = "Movie", mediaSources = listOf(MediaSourceInfo(
            id = "source",
            mediaStreams = listOf(
                MediaStream(index = 3, type = "Audio", displayTitle = "English"),
                MediaStream(index = 11, type = "Subtitle", codec = "hdmv_pgs_subtitle", title = "English"),
                MediaStream(index = 4, type = "Subtitle", codec = "subrip", title = "English CC"),
                MediaStream(index = 14, type = "Subtitle", codec = "vobsub", isTextSubtitleStream = true),
                MediaStream(index = 25, type = "Subtitle", codec = "unknown"),
            ),
        )))
        val (audio, subtitles) = trackChoices(item, item.firstSourceId())
        assertEquals(listOf(TrackChoice(3, "English")), audio)
        assertEquals(listOf(TrackChoice(11, "English · PGS", true), TrackChoice(4, "English CC"),
            TrackChoice(14, "Subtitles 14")), subtitles)
        val state = QualitySheetState("Harbor Lights", options = emptyList(), selectedProfile = QualityProfile.COMPACT,
            mediaSourceId = "source", audioTracks = audio, selectedAudioIndex = 3, subtitleTracks = subtitles,
            selectedSubtitleIndices = setOf(11, 4), burnIn = true)
        assertTrue(state.canBurnIn)
        assertEquals(listOf(
            "PGS/VobSub subtitles are images. Burning them in re-encodes the video and they can’t be turned off.",
            "Saved as a separate subtitle file you can toggle offline.",
        ), subtitleNotes(state))
        val request = buildDownloadRequest(item, state)
        assertEquals("source", request.mediaSourceId)
        assertEquals(3, request.selectedAudioStreamIndex)
        assertEquals(listOf(4, 11), request.selectedSubtitleStreamIndices)
        assertTrue(request.burnInBitmapSubtitles)
        assertNull(request.userId)
        assertFalse(buildDownloadRequest(item, state.copy(selectedProfile = QualityProfile.ORIGINAL)).burnInBitmapSubtitles)
        assertFalse(buildDownloadRequest(item, state.copy(isAudio = true)).burnInBitmapSubtitles)
        assertFalse(buildDownloadRequest(item, state.copy(selectedSubtitleIndices = setOf(4))).burnInBitmapSubtitles)
        assertFalse(buildDownloadRequest(item.copy(mediaSources = emptyList()), state.copy(mediaSourceId = null)).burnInBitmapSubtitles)
        assertEquals("source", buildDownloadRequest(item, state.copy(mediaSourceId = null)).mediaSourceId)
    }

    @Test
    fun burnInPlanUsesManagerHeadroomAndVisibleCapReservations() {
        val item = MediaItem(id = "movie", type = "Movie", runTimeTicks = 72_000_000_000,
            mediaSources = listOf(MediaSourceInfo(id = "source", container = "mp4", sizeBytes = 14_000_000,
                mediaStreams = listOf(MediaStream(type = "Video", codec = "h264")))))
        val request = DownloadRequest(item, QualityProfile.COMPACT, mediaSourceId = "source")
        val base = DownloadEstimate(14_000_000, freeBytesAfter = 800_000_000, transferMode = TransferMode.DIRECT_NO_BLOAT)
        val snapshot = DownloadSnapshot(totalFinboyBytes = 400_000_000)
        assertSame(base, adjustQualityEstimate(request, base, snapshot, null))
        val adjusted = adjustQualityEstimate(request.copy(burnInBitmapSubtitles = true),
            base, snapshot, 1_000_000_000)
        assertEquals(TransferMode.HLS, adjusted.transferMode)
        assertEquals(1_224_720_000L, adjusted.maxEstimatedBytes)
        assertEquals(0L, adjusted.freeBytesAfter)
        assertFalse(adjusted.fitsStorage)
        assertFalse(adjusted.fitsBudget)
        val room = adjustQualityEstimate(request.copy(selectedAudioStreamIndex = 3),
            base.copy(freeBytesAfter = 900_000_000, fitsBudget = false), snapshot, null)
        assertEquals(900_000_000L, room.freeBytesAfter)
        assertFalse(room.fitsBudget)
    }

    @Test
    fun ambiguousBitmapSelectionAndWrongProfileCannotProduceABurnInRequest() {
        val item = MediaItem(id = "movie", type = "Movie")
        val sample = testVideoQuality()
        val ambiguous = sample.copy(subtitleTracks = sample.subtitleTracks + TrackChoice(8, "VobSub", true),
            selectedSubtitleIndices = setOf(4, 6, 8), burnIn = true)
        assertFalse(ambiguous.canBurnIn)
        val request = buildDownloadRequest(item, ambiguous)
        assertFalse(request.burnInBitmapSubtitles)
        assertEquals(listOf(6), request.selectedSubtitleStreamIndices)
        val wrongProfile = sample.copy(selectedProfile = QualityProfile.BALANCED_AUDIO, burnIn = true)
        assertFalse(wrongProfile.canBurnIn)
        assertThrows(IllegalArgumentException::class.java) { buildDownloadRequest(item, wrongProfile) }
    }

    @Test
    fun nextUnwatchedSkipsPlayedAndVisibleExistingEpisodesInSeasonOrder() {
        val first = testEpisode(1, 1).copy(userData = UserData(played = true))
        val second = testEpisode(1, 2)
        val third = testEpisode(1, 3)
        val fourth = testEpisode(1, 4)
        val later = testEpisode(2, 1)
        val last = testEpisode(2, 2)
        val disallowed = testEpisode(1, 5).copy(canDownload = false)
        val folder = testEpisode(1, 6).copy(isFolder = true)
        val paused = testEpisode(1, 7)
        val failed = testEpisode(1, 8)
        val snapshot = DownloadSnapshot(listOf(
            DownloadEntry("saved", DownloadRequest(second), DownloadStatus.COMPLETED),
            DownloadEntry("queued", DownloadRequest(third)),
            DownloadEntry("cancelled", DownloadRequest(fourth), DownloadStatus.CANCELED),
            DownloadEntry("paused", DownloadRequest(paused), DownloadStatus.PAUSED),
            DownloadEntry("failed", DownloadRequest(failed), DownloadStatus.FAILED),
        ))
        val input = listOf(last, later, fourth, third, second, first, folder, disallowed, paused, failed)
        assertEquals(listOf(fourth, later, last), nextUnwatched(input, snapshot = snapshot))
        assertEquals(listOf(fourth), nextUnwatched(input, count = 1, snapshot = snapshot))
        assertEquals(listOf(first, second, third, fourth, paused, failed, later, last), seasonDownloadEpisodes(input))
    }

    @Test
    fun batchSumsUpperBoundsAndReservesOnlyUnwrittenQueueBytes() {
        val rows = listOf(
            BatchEpisode(testEpisode(1, 1), DownloadEstimate(880_000_000,
                minEstimatedBytes = 620_000_000, freeBytesAfter = 40_320_000_000)),
            BatchEpisode(testEpisode(1, 2), DownloadEstimate(1_720_000_000)),
            BatchEpisode(testEpisode(1, 3), DownloadEstimate(available = false)),
        )
        val active = DownloadEntry("active", DownloadRequest(testEpisode(2, 1)), DownloadStatus.DOWNLOADING,
            estimatedBytes = 2_000_000_000, onDiskBytes = 1_000_000_000)
        val paused = active.copy(id = "paused", status = DownloadStatus.PAUSED)
        val snapshot = DownloadSnapshot(listOf(active, paused), totalFinboyBytes = 7_000_000_000,
            storageCapBytes = 10_000_000_000)
        val impact = batchStorageImpact(rows, snapshot)
        assertEquals(2_600_000_000L, impact.totalBytes)
        assertNull(impact.freeBytesAfter)
        assertEquals(1, impact.unknownCount)
        assertEquals("Needs ~2.6 GB; your 10 GB cap has 2.0 GB left", impact.capWarning)
        assertFalse(BatchSheetState("Season 1", rows, QualityProfile.COMPACT, impact).canSubmit)
        assertTrue(BatchSheetState("Season 1", rows, QualityProfile.COMPACT,
            batchStorageImpact(rows, snapshot, capBytes = 12_000_000_000)).canSubmit)
        val tight = rows.toMutableList().apply { this[0] = this[0].copy(estimate = this[0].estimate?.copy(freeBytesAfter = 1)) }
        assertNotNull(batchStorageImpact(tight, snapshot, null).storageWarning)
    }

    @Test
    fun downloadsStateGroupsCopiesAndMapsVolumeAndCleanup() {
        val state = downloadsUiState(testSnapshot(), AppSettings(autoDeleteWatched = AutoDeleteWatched.AFTER_24_HOURS), offline = true)
        assertEquals(listOf("Movies", "Shows", "Night Ferry", "Season 1", "Season 2", "YT", "Audio Sets", "Other"),
            state.library.filterIsInstance<DownloadLibraryRow.Header>().map { it.title })
        assertEquals(listOf("harbor-copy", "episode-copy-1-2", "episode-copy-1-3", "episode-copy-2-1", "kite-copy", "set-copy", "other-copy"),
            state.library.filterIsInstance<DownloadLibraryRow.Copy>().map { it.entry.id })
        assertEquals(listOf("active", "queued", "paused", "failed"), state.queue.map { it.id })
        assertEquals("2.4 MB/s · 312 / 880 MB · 52 of 147 segments", queueStatusLine(state.queue.first()))
        assertEquals(3_400_000_000L, state.storage.finboyBytes)
        assertEquals(80_100_000_000L, state.storage.otherBytes)
        assertEquals(41_200_000_000L, state.storage.freeBytes)
        assertEquals(1_800_000_000L, state.storage.cleanupBytes)
        assertTrue(state.offline)
        assertEquals(0L, downloadsUiState(DownloadSnapshot(deviceFreeBytes = 20, deviceTotalBytes = 1),
            AppSettings(), false).storage.otherBytes)
        assertNull(downloadsUiState(DownloadSnapshot(), AppSettings(), false).storage.cleanupBytes)
    }

    @Test
    fun downloadsStateExposesPreparingIdAndWifiWaitConditions() {
        val active = DownloadEntry("active", DownloadRequest(testEpisode(1, 1)), DownloadStatus.DOWNLOADING,
            estimatedBytes = 1_500_000_000)
        val queued = DownloadEntry("queued", DownloadRequest(MediaItem(id = "street", name = "Side Street", type = "Movie")),
            DownloadStatus.QUEUED)
        val snapshot = DownloadSnapshot(entries = listOf(active, queued), preparingDownloadId = active.id)

        val meteredWifiOnly = downloadsUiState(snapshot, AppSettings(wifiOnly = true), offline = false, isNetworkMetered = true)
        assertEquals("active", meteredWifiOnly.preparingDownloadId)
        assertTrue(meteredWifiOnly.waitingForWifi)

        assertFalse(downloadsUiState(snapshot, AppSettings(wifiOnly = true), offline = true, isNetworkMetered = true).waitingForWifi)
        assertFalse(downloadsUiState(snapshot, AppSettings(wifiOnly = false), offline = false, isNetworkMetered = true).waitingForWifi)
        assertFalse(downloadsUiState(snapshot, AppSettings(wifiOnly = true), offline = false, isNetworkMetered = false).waitingForWifi)
        assertFalse(downloadsUiState(snapshot.copy(entries = listOf(active)), AppSettings(wifiOnly = true),
            offline = false, isNetworkMetered = true).waitingForWifi)
    }

    @Test
    fun queueStatusLineReportsPreparingStateWithAndWithoutEstimate() {
        val entry = DownloadEntry("prep", DownloadRequest(MediaItem(id = "movie", name = "Harbor Lights", type = "Movie")),
            DownloadStatus.DOWNLOADING, bytesDownloaded = 0, estimatedBytes = 1_500_000_000)
        assertEquals("Preparing on server… · 0 B / 1.5 GB", queueStatusLine(entry, preparing = true))
        assertEquals("Preparing on server…", queueStatusLine(entry.copy(estimatedBytes = 0), preparing = true))
        assertEquals("0 B / 1.5 GB", queueStatusLine(entry, preparing = false))
        assertEquals("0 B / 1.5 GB", queueStatusLine(entry.copy(status = DownloadStatus.QUEUED), preparing = true))
    }

    @Test
    fun batchHonorsManagerRejectionsEvenWithUnknownSizeOrInvisibleReservations() {
        val episode = testEpisode(1, 1)
        val snapshot = DownloadSnapshot(storageCapBytes = 1_000)
        fun preview(estimate: DownloadEstimate): BatchSheetState {
            val rows = listOf(BatchEpisode(episode, estimate))
            return BatchSheetState("Season", rows, QualityProfile.COMPACT, batchStorageImpact(rows, snapshot))
        }
        val known = DownloadEstimate(5, fitsBudget = false)
        assertNotNull(preview(known).storage.capWarning)
        assertFalse(preview(known).canSubmit)
        val unknown = DownloadEstimate(available = false)
        assertTrue(preview(unknown).canSubmit)
        assertFalse(preview(unknown.copy(fitsBudget = false)).canSubmit)
        assertNotNull(preview(unknown.copy(fitsStorage = false)).storage.storageWarning)
        assertFalse(preview(unknown.copy(fitsStorage = false)).canSubmit)
        val rows = listOf(BatchEpisode(episode, unknown), BatchEpisode(testEpisode(1, 2),
            DownloadEstimate(40, freeBytesAfter = 30)), BatchEpisode(testEpisode(1, 3), DownloadEstimate(35)))
        assertNotNull(batchStorageImpact(rows, snapshot).storageWarning)
        assertNull(batchStorageImpact(rows, snapshot).freeBytesAfter)
    }

    @Test
    fun partialEpisodeMetadataStillGroupsAndSortsCopiesInTheSameSeason() {
        val first = testEpisode(1, 1).copy(seriesId = null, seasonId = null)
        val second = testEpisode(1, 2)
        val third = testEpisode(1, 3).copy(parentIndexNumber = null)
        val distinct = testEpisode(1, 4).copy(seriesId = "other", seriesName = "Another show")
        val rows = listOf(third, distinct, second, first).map {
            DownloadEntry(it.id, DownloadRequest(it), DownloadStatus.COMPLETED)
        }
        val library = downloadsUiState(DownloadSnapshot(rows), AppSettings(), false).library
        assertEquals(listOf("Shows", "Another show", "Season 1", "Night Ferry", "Season 1"),
            library.filterIsInstance<DownloadLibraryRow.Header>().map { it.title })
        assertEquals(listOf(distinct, first, second, third),
            library.filterIsInstance<DownloadLibraryRow.Copy>().map { it.entry.item })
    }

    @Test
    fun launcherChoosesSheetOrQueuesMediaSpecificDefault() = runTest {
        val seen = mutableListOf<DownloadRequest>()
        val opened = mutableListOf<MediaItem>()
        val manager = object : DownloadManager by NoOpDownloadManager() {
            override suspend fun enqueue(request: DownloadRequest): String {
                seen += request
                return "copy"
            }
        }
        val movie = MediaItem(id = "movie", type = "Movie", mediaSources = listOf(MediaSourceInfo(id = "first")))
        val audio = MediaItem(id = "set", type = "Audio", mediaSources = listOf(MediaSourceInfo()))
        val normal = DownloadLauncher(AppSettings())
        val automatic = DownloadLauncher(AppSettings(alwaysUseDefaultProfile = true,
            defaultVideoProfile = QualityProfile.HIGH, defaultAudioProfile = QualityProfile.BALANCED_AUDIO))
        dispatchDownload(normal.onTap(movie), manager, opened::add)
        dispatchDownload(automatic.onLongPress(audio), manager, opened::add)
        dispatchDownload(automatic.onTap(movie), manager, opened::add)
        dispatchDownload(automatic.onTap(audio), manager, opened::add)
        assertEquals(listOf(movie, audio), opened)
        assertEquals(listOf(
            DownloadRequest(movie, QualityProfile.HIGH, mediaSourceId = "first"),
            DownloadRequest(audio, QualityProfile.BALANCED_AUDIO),
        ), seen)
    }
}
