package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.ItemPage
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.core.data.TransferMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadPlannerTest {
    @Test fun unknownVideoCodecReservesH264UpperBound() {
        val request = DownloadRequest(MediaItem(runTimeTicks = HOUR))
        val unknown = DownloadPlanner.estimate(request)
        assertEquals(TransferMode.HLS, unknown.transferMode)
        assertEquals(446_985_000L, unknown.minEstimatedBytes)
        assertEquals(612_360_000L, unknown.maxEstimatedBytes)
        assertEquals(unknown.maxEstimatedBytes, unknown.estimatedBytes)

        val hevc = DownloadPlanner.estimate(request, serverSupportsHevc = true)
        val h264 = DownloadPlanner.estimate(request, serverSupportsHevc = false)
        assertEquals(unknown.minEstimatedBytes, hevc.estimatedBytes)
        assertEquals(hevc.estimatedBytes, hevc.maxEstimatedBytes)
        assertEquals(unknown.maxEstimatedBytes, h264.estimatedBytes)
        assertEquals(h264.estimatedBytes, h264.minEstimatedBytes)
    }

    @Test fun originalUsesTheSelectedSourceOrItsBitrate() {
        val first = MediaSourceInfo(id = "first", sizeBytes = 777)
        val second = MediaSourceInfo(id = "second", bitrate = 80_000, runTimeTicks = 35_000_000)
        val item = MediaItem(runTimeTicks = HOUR, sizeBytes = 999, mediaSources = listOf(first, second))
        val original = DownloadRequest(item, QualityProfile.ORIGINAL)

        val primary = DownloadPlanner.estimate(original)
        assertEquals(777L, primary.estimatedBytes)
        assertEquals(TransferMode.DIRECT, primary.transferMode)
        val secondary = DownloadPlanner.estimate(original.copy(mediaSourceId = second.id))
        assertEquals(35_000L, secondary.estimatedBytes)
        assertEquals(secondary.estimatedBytes, secondary.originalBytes!!)
        val absent = DownloadPlanner.estimate(original.copy(mediaSourceId = "unlisted"))
        assertFalse(absent.available)
        assertNull(absent.originalBytes)
    }

    @Test fun noBloatUsesExactSizeAndAnInclusiveThreshold() {
        val source = videoSource(195_615L).copy(runTimeTicks = 10_000_000)
        val request = DownloadRequest(MediaItem(mediaSources = listOf(source)))

        val direct = DownloadPlanner.estimate(request, serverSupportsHevc = false)
        assertEquals(TransferMode.DIRECT_NO_BLOAT, direct.transferMode)
        assertEquals(195_615L, direct.estimatedBytes)
        assertEquals(direct.estimatedBytes, direct.minEstimatedBytes)
        assertEquals(direct.estimatedBytes, direct.maxEstimatedBytes)
        assertEquals(TransferMode.HLS, DownloadPlanner.estimate(request).transferMode)

        val overThreshold = request.copy(item = request.item.copy(mediaSources = listOf(source.copy(sizeBytes = 195_616L))))
        assertEquals(TransferMode.HLS, DownloadPlanner.estimate(overThreshold, serverSupportsHevc = false).transferMode)
    }

    @Test fun incompatibleSourceAndBitmapBurnInUseHls() {
        val source = videoSource(14_000_000)
        val item = MediaItem(runTimeTicks = HOUR, mediaSources = listOf(source))
        val request = DownloadRequest(item, selectedSubtitleStreamIndices = listOf(2))
        assertEquals(TransferMode.DIRECT_NO_BLOAT, DownloadPlanner.estimate(request).transferMode)
        assertEquals(TransferMode.HLS, DownloadPlanner.estimate(request.copy(burnInBitmapSubtitles = true)).transferMode)
        val incompatible = source.copy(mediaStreams = listOf(MediaStream(type = "Video", codec = "vc1")))
        val incompatibleRequest = request.copy(item = item.copy(mediaSources = listOf(incompatible)))
        assertEquals(TransferMode.HLS, DownloadPlanner.estimate(incompatibleRequest).transferMode)
    }

    @Test fun compactAudioHasOneEstimateAndCanCopySmallerCompatibleFiles() {
        val source = MediaSourceInfo(
            container = "mp3", sizeBytes = 80_000_000,
            mediaStreams = listOf(MediaStream(type = "Audio", codec = "mp3")),
        )
        val item = MediaItem(type = "Audio", runTimeTicks = HOUR, mediaSources = listOf(source))
        val audio = DownloadPlanner.estimate(DownloadRequest(item))
        assertEquals(TransferMode.AUDIO, audio.transferMode)
        assertEquals(45_360_000L, audio.estimatedBytes)
        assertEquals(audio.estimatedBytes, audio.minEstimatedBytes)
        assertEquals(audio.estimatedBytes, audio.maxEstimatedBytes)

        val smallerItem = item.copy(mediaSources = listOf(source.copy(sizeBytes = 30_000_000)))
        val direct = DownloadPlanner.estimate(DownloadRequest(smallerItem))
        assertEquals(TransferMode.DIRECT_NO_BLOAT, direct.transferMode)
        assertEquals(30_000_000L, direct.estimatedBytes)
    }

    @Test fun unknownDurationReportsUnavailableWithoutNegativeBytes() {
        val estimate = DownloadPlanner.estimate(DownloadRequest(MediaItem(runTimeTicks = -1)))
        assertFalse(estimate.available)
        assertEquals(0L, estimate.estimatedBytes)
        assertNull(estimate.originalBytes)
    }

    @Test fun libraryFixturesHaveExactOriginalSizesAndCodecReservations() {
        val json = requireNotNull(javaClass.getResource("/fixtures/items.json")).readText()
        val items = JellyfinJson.decodeFromString<ItemPage>(json).items.associateBy { it.id }
        fun check(id: String, profile: QualityProfile, mode: TransferMode, low: Long, high: Long, original: Long?) {
            val request = DownloadRequest(items.getValue(id), profile)
            val plan = DownloadPlanner.estimate(request)
            assertEquals("$id $profile", mode, plan.transferMode)
            assertEquals(low, plan.minEstimatedBytes)
            assertEquals(high, plan.maxEstimatedBytes)
            assertEquals(high, plan.estimatedBytes)
            assertEquals(original, plan.originalBytes)
            assertEquals(low, DownloadPlanner.estimate(request, true).estimatedBytes)
            assertEquals(high, DownloadPlanner.estimate(request, false).estimatedBytes)
        }
        val movie = 14_925_000_000L
        check("movie-1", QualityProfile.MICRO, TransferMode.HLS, 532_980_000, 769_230_000, movie)
        check("movie-1", QualityProfile.COMPACT, TransferMode.HLS, 893_970_000, 1_224_720_000, movie)
        check("movie-1", QualityProfile.BALANCED, TransferMode.HLS, 1_538_460_000, 2_199_960_000, movie)
        check("movie-1", QualityProfile.HIGH, TransferMode.HLS, 2_986_200_000, 4_403_700_000, movie)
        check("movie-1", QualityProfile.ORIGINAL, TransferMode.DIRECT, movie, movie, movie)
        check("episode-1", QualityProfile.COMPACT, TransferMode.HLS, 297_990_000, 408_240_000, null)
        check("yt-1", QualityProfile.BALANCED, TransferMode.DIRECT_NO_BLOAT, 14_000_000, 14_000_000, 14_000_000)
        check("set-1", QualityProfile.COMPACT_AUDIO, TransferMode.AUDIO, 45_360_000, 45_360_000, 110_000_000)
        check("set-1", QualityProfile.BALANCED_AUDIO, TransferMode.AUDIO, 75_600_000, 75_600_000, 110_000_000)
        check("set-1", QualityProfile.ORIGINAL_AUDIO, TransferMode.DIRECT, 110_000_000, 110_000_000, 110_000_000)
    }

    @Test fun medianFinItemsUseBinarySourceSizesWithoutAllocatingMedia() {
        val fixture = requireNotNull(javaClass.getResource("/fixtures/items.json")).readText()
        val items = JellyfinJson.decodeFromString<ItemPage>(fixture).items.associateBy { it.id }
        fun check(id: String, bytes: Long, profile: QualityProfile, mode: TransferMode, low: Long, high: Long) {
            val template = items.getValue(id)
            val item = template.copy(sizeBytes = bytes, mediaSources = template.mediaSources.map { it.copy(sizeBytes = bytes) })
            val request = DownloadRequest(item, profile)
            val estimate = DownloadPlanner.estimate(request)
            assertEquals(bytes, estimate.originalBytes!!)
            assertEquals(mode, estimate.transferMode)
            assertEquals(low, DownloadPlanner.estimate(request, true).estimatedBytes)
            assertEquals(high, DownloadPlanner.estimate(request, false).estimatedBytes)
            assertEquals(high, estimate.estimatedBytes)
            val original = if (item.isAudio) QualityProfile.ORIGINAL_AUDIO else QualityProfile.ORIGINAL
            assertEquals(bytes, DownloadPlanner.estimate(request.copy(profile = original)).estimatedBytes)
        }
        check("movie-1", 14_925_011_354, QualityProfile.COMPACT, TransferMode.HLS, 893_970_000, 1_224_720_000)
        check("episode-1", 1_932_735_283, QualityProfile.COMPACT, TransferMode.HLS, 297_990_000, 408_240_000)
        check("yt-1", 14_680_064, QualityProfile.BALANCED, TransferMode.DIRECT_NO_BLOAT, 14_680_064, 14_680_064)
        check("set-1", 157_286_400, QualityProfile.COMPACT_AUDIO, TransferMode.AUDIO, 45_360_000, 45_360_000)
    }

    @Test fun fractionalMovieDurationRoundsHalfAByteUp() {
        val item = MediaItem(type = "Movie", runTimeTicks = 36_007_400_000L)
        val estimate = DownloadPlanner.estimate(DownloadRequest(item, QualityProfile.MICRO), serverSupportsHevc = true)
        assertEquals(266_544_779L, estimate.estimatedBytes)
    }

    @Test fun sparsePrimarySourceUsesItemTracksWithoutBorrowingThemForAlternateVersions() {
        val primary = MediaSourceInfo(id = "mobile", sizeBytes = 14_680_064)
        val alternate = primary.copy(id = "alternate")
        val item = MediaItem(container = "mp4", runTimeTicks = 1_200_000_000L,
            mediaStreams = videoSource(1).mediaStreams, mediaSources = listOf(primary, alternate))
        val direct = DownloadPlanner.estimate(DownloadRequest(item, mediaSourceId = primary.id))
        assertEquals(TransferMode.DIRECT_NO_BLOAT, direct.transferMode)
        assertEquals(14_680_064L, direct.estimatedBytes)
        val encode = DownloadPlanner.estimate(DownloadRequest(item, mediaSourceId = alternate.id))
        assertEquals(TransferMode.HLS, encode.transferMode)
        assertEquals(20_412_000L, encode.estimatedBytes)
    }

    private fun videoSource(size: Long) = MediaSourceInfo(
        container = "mp4", sizeBytes = size,
        mediaStreams = listOf(
            MediaStream(type = "Video", codec = "h264"),
            MediaStream(type = "Audio", codec = "aac"),
            MediaStream(index = 2, type = "Subtitle", codec = "pgssub"),
        ),
    )

    private companion object {
        const val HOUR = 36_000_000_000L
    }
}
