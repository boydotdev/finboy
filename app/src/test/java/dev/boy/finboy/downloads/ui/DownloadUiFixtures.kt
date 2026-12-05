package dev.boy.finboy.downloads.ui

import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.*

internal fun testEpisode(season: Int, number: Int, title: String = "Episode $number") = MediaItem(
    id = "episode-$season-$number",
    name = title,
    type = "Episode",
    seriesId = "ferry",
    seriesName = "Night Ferry",
    seasonId = "season-$season",
    parentIndexNumber = season,
    indexNumber = number,
)

internal fun testSnapshot(): DownloadSnapshot {
    val movie = MediaItem(id = "harbor", name = "Harbor Lights", type = "Movie",
        imageTags = mapOf("Primary" to "poster"),
        imageBlurHashes = mapOf("Primary" to mapOf("poster" to "LEHV6nWB2yk8pyo0adR*.7kCMdnj")))
    val clip = MediaItem(id = "kite", name = "Kites at the Pier", type = "Video")
    val audio = MediaItem(id = "morning", name = "Morning Set", type = "Audio")
    val active = DownloadEntry(
        "active", DownloadRequest(testEpisode(2, 3, "Last Crossing")), DownloadStatus.DOWNLOADING,
        bytesDownloaded = 312_000_000, estimatedBytes = 880_000_000, bytesPerSecond = 2_400_000,
        completedSegments = 52, totalSegments = 147,
    )
    val episodes = listOf(testEpisode(2, 1, "Second Shift"), testEpisode(1, 3, "Sea Glass"), testEpisode(1, 2, "Low Tide"))
    return DownloadSnapshot(
        entries = listOf(
            active,
            active.copy(id = "queued", request = DownloadRequest(MediaItem(id = "street", name = "Side Street", type = "Movie")),
                status = DownloadStatus.QUEUED, bytesDownloaded = 0, completedSegments = 0, totalSegments = 0),
            DownloadEntry("paused", DownloadRequest(MediaItem(id = "blue", name = "Blue Hour", type = "Movie"), QualityProfile.HIGH),
                DownloadStatus.PAUSED, bytesDownloaded = 94_000_000, estimatedBytes = 1_240_000_000),
            DownloadEntry("failed", DownloadRequest(MediaItem(id = "waves", name = "Waves at Dawn", type = "Video")),
                DownloadStatus.FAILED, estimatedBytes = 480_000_000, error = "Connection lost. Try again."),
            DownloadEntry("canceled", DownloadRequest(MediaItem(id = "old", name = "Old Copy")), DownloadStatus.CANCELED),
            DownloadEntry("harbor-copy", DownloadRequest(movie, QualityProfile.BALANCED),
                DownloadStatus.COMPLETED, onDiskBytes = 1_800_000_000, codec = "hevc", height = 720, watchedAtMillis = 100),
            DownloadEntry("kite-copy", DownloadRequest(clip), DownloadStatus.COMPLETED,
                onDiskBytes = 14_000_000, transferMode = TransferMode.DIRECT_NO_BLOAT),
            DownloadEntry("set-copy", DownloadRequest(audio), DownloadStatus.COMPLETED,
                onDiskBytes = 43_200_000, transferMode = TransferMode.AUDIO),
            DownloadEntry("other-copy", DownloadRequest(MediaItem(id = "extra", name = "Harbor Interview")),
                DownloadStatus.COMPLETED, onDiskBytes = 81_500_000, transferMode = TransferMode.DIRECT),
        ) + episodes.map { item ->
            DownloadEntry("episode-copy-${item.parentIndexNumber}-${item.indexNumber}", DownloadRequest(item),
                DownloadStatus.COMPLETED, onDiskBytes = 312_000_000, codec = "h264")
        },
        totalFinboyBytes = 3_400_000_000,
        deviceFreeBytes = 41_200_000_000,
        deviceTotalBytes = 124_700_000_000,
        storageCapBytes = 10_000_000_000,
    )
}

internal fun testVideoQuality() = QualitySheetState(
    title = "Harbor Lights",
    subtitle = "2025",
    options = listOf(
        QualityOption(QualityProfile.MICRO, DownloadEstimate(530_000_000, minEstimatedBytes = 370_000_000, freeBytesAfter = 41_550_000_000)),
        QualityOption(QualityProfile.COMPACT, DownloadEstimate(
            880_000_000, minEstimatedBytes = 620_000_000, freeBytesAfter = 41_200_000_000)),
        QualityOption(QualityProfile.BALANCED, DownloadEstimate(1_500_000_000, minEstimatedBytes = 1_100_000_000, freeBytesAfter = 40_580_000_000)),
        QualityOption(QualityProfile.HIGH, DownloadEstimate(3_200_000_000, minEstimatedBytes = 2_200_000_000, freeBytesAfter = 38_880_000_000)),
        QualityOption(QualityProfile.ORIGINAL, DownloadEstimate(
            13_900_000_000, freeBytesAfter = 28_180_000_000, fitsBudget = false, transferMode = TransferMode.DIRECT), exactOriginal = true),
    ),
    selectedProfile = QualityProfile.COMPACT,
    mediaSourceId = "harbor-source",
    audioTracks = listOf(TrackChoice(1, "English · Stereo"), TrackChoice(3, "Spanish · 5.1")),
    subtitleTracks = listOf(TrackChoice(4, "English · PGS", isBitmap = true), TrackChoice(6, "English CC")),
    selectedSubtitleIndices = setOf(4),
    showHevcTip = true,
    storageCapBytes = 10_000_000_000,
)
