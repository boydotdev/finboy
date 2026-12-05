package dev.boy.finboy.browse

import dev.boy.finboy.core.api.ChapterInfo
import dev.boy.finboy.core.api.LibraryView
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.api.PersonInfo
import dev.boy.finboy.core.api.UserData
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.HomeSnapshot
import dev.boy.finboy.core.data.LocalPlayableMedia

object BrowseFixtures {
    const val accountKey = "fixture-server:fixture-user"
    private const val minute = 600_000_000L
    private val hashes = listOf("LEHV6nWB2yk8pyo0adR*.7kCMdnj", "L6PZfSi_.AyE_3t7t7R**0o#DgR4", "LKO2?U%2Tw=w]~RBVZRi};RPxuwH")

    private fun MediaItem.illustrated(index: Int): MediaItem {
        val poster = "$id-primary"
        val backdrop = "$id-backdrop"
        return copy(
            imageTags = mapOf("Primary" to poster),
            backdropImageTags = listOf(backdrop),
            imageBlurHashes = mapOf(
                "Primary" to mapOf(poster to hashes[index % hashes.size]),
                "Backdrop" to mapOf(backdrop to hashes[(index + 1) % hashes.size]),
            ),
        )
    }

    private fun library(id: String, name: String, collection: String): LibraryView =
        MediaItem(id = id, name = name, type = "CollectionFolder", collectionType = collection, isFolder = true)

    val libraries: List<LibraryView> = listOf(
        library("movies", "Movies", "movies"), library("shows", "Shows", "tvshows"),
        library("sets", "Sets", "music"), library("yt", "YT", "homevideos"),
    )

    private val movieStreams = listOf(
        MediaStream(0, "Video", "hevc", width = 3840, height = 2160, bitDepth = 10, videoRange = "HDR", videoRangeType = "HDR10"),
        MediaStream(1, "Audio", "dts", language = "eng", channels = 6, channelLayout = "5.1", displayTitle = "English · DTS 5.1", isDefault = true),
        MediaStream(2, "Subtitle", "pgssub", language = "spa", displayTitle = "Spanish · PGS"),
        MediaStream(3, "Subtitle", "srt", language = "eng", displayTitle = "English · SRT", isTextSubtitleStream = true),
    )
    private val cast = listOf(
        PersonInfo("actor-1", "Mara Bell", "The surveyor", "Actor"),
        PersonInfo("actor-2", "Theo Park", "Station keeper", "Actor"),
        PersonInfo("director-1", "Lena Holt", type = "Director"),
    )
    val movies: List<MediaItem> = listOf(
        "The Last Observatory at the Edge of the Northern Sea", "Night Ferry", "Glass Mountain", "After the Flood",
    ).mapIndexed { index, title ->
        val id = "movie-${index + 1}"
        val runtime = (120L - index * 6) * minute
        val source = MediaSourceInfo(id = "$id-source", container = "mkv", sizeBytes = 13_900_000_000L,
            runTimeTicks = runtime, defaultAudioStreamIndex = 1, mediaStreams = movieStreams)
        MediaItem(id = id, name = title, sortName = title.removePrefix("The "), type = "Movie", mediaType = "Video",
            serverId = "fixture-server", parentId = "movies", productionYear = 2025 - index, officialRating = "PG-13",
            overview = "On a winter crossing, a surveyor traces a radio transmission to a station abandoned decades ago.",
            runTimeTicks = runtime, genres = listOf("Adventure", "Drama"), primaryImageAspectRatio = 2.0 / 3,
            people = cast, mediaSources = listOf(source), mediaStreams = movieStreams,
            userData = if (index == 0) UserData(playbackPositionTicks = 78 * minute, isFavorite = true) else UserData(),
        ).illustrated(index)
    }

    val series: MediaItem = MediaItem(
        id = "series-1", name = "Coast Signal", type = "Series", parentId = "shows", isFolder = true,
        productionYear = 2024, overview = "Radio operators on an island chain piece together the stories carried by the tide.",
        genres = listOf("Drama", "Mystery"), childCount = 2, people = cast,
    ).illustrated(1)

    private val firstSeasonTitles = listOf(
        "Pilot", "The Sound Between Stations", "A Letter Addressed to Everyone Who Stayed Behind",
        "Night Watch", "The Salt Line", "Antenna Weather", "A Map of the Unlit Coast", "Headlands",
        "The Last Boat Across the Channel", "First Light",
    )
    private val secondSeasonTitles = listOf("The Return Crossing", "Breakwater", "A Signal from Inland")
    val seasons: List<MediaItem> = listOf(firstSeasonTitles, secondSeasonTitles).mapIndexed { index, titles ->
        val number = index + 1
        MediaItem(id = "season-$number", name = "Season $number", type = "Season", isFolder = true,
            parentId = series.id, seriesId = series.id, seriesName = series.name, indexNumber = number,
            childCount = titles.size, seriesPrimaryImageTag = series.imageTags["Primary"])
    }

    private val hdStreams = listOf(
        MediaStream(0, "Video", "h264", width = 1920, height = 1080),
        MediaStream(1, "Audio", "aac", language = "eng", channels = 2),
    )
    private fun episodesFor(season: MediaItem, titles: List<String>): List<MediaItem> = titles.mapIndexed { index, title ->
        val id = "${season.id}-episode-${index + 1}"
        val source = MediaSourceInfo(id = "$id-source", container = "mp4", sizeBytes = 1_800_000_000L, mediaStreams = hdStreams)
        MediaItem(id = id, name = title, type = "Episode", mediaType = "Video", parentId = season.id,
            seriesId = series.id, seriesName = series.name, seasonId = season.id, seasonName = season.name,
            indexNumber = index + 1, parentIndexNumber = season.indexNumber, primaryImageAspectRatio = 16.0 / 9,
            runTimeTicks = 45 * minute, mediaSources = listOf(source), mediaStreams = hdStreams,
            userData = when {
                season.indexNumber != 1 -> UserData()
                index < 2 -> UserData(played = true, playCount = 1)
                index == 2 -> UserData(playbackPositionTicks = 17 * minute)
                else -> UserData()
            },
        ).illustrated(index)
    }
    val episodesBySeason: Map<String, List<MediaItem>> = mapOf(
        seasons[0].id to episodesFor(seasons[0], firstSeasonTitles),
        seasons[1].id to episodesFor(seasons[1], secondSeasonTitles),
    )
    val episodes: List<MediaItem> = episodesBySeason.getValue(seasons.first().id)

    val ytVideos: List<MediaItem> = listOf("Field Notes from the Ice", "Inside the Projection Booth").mapIndexed { index, title ->
        val id = "yt-${index + 1}"
        val source = MediaSourceInfo(id = "$id-source", container = "mp4", sizeBytes = 14_000_000L,
            supportsDirectPlay = true, mediaStreams = hdStreams)
        MediaItem(id = id, name = title, type = "Video", mediaType = "Video", parentId = "yt", runTimeTicks = 2 * minute,
            primaryImageAspectRatio = 16.0 / 9, mediaSources = listOf(source), mediaStreams = hdStreams).illustrated(index + 1)
    }

    val sets: List<MediaItem> = listOf("Harbor Radio After Hours", "Low Tide Sessions").mapIndexed { index, title ->
        val id = "set-${index + 1}"
        val streams = listOf(MediaStream(0, "Audio", "mp3", channels = 2, sampleRate = 44_100, bitRate = 256_000L))
        val source = MediaSourceInfo(id = "$id-source", container = "mp3", sizeBytes = 115_200_000L,
            bitrate = 256_000L, mediaStreams = streams)
        MediaItem(id = id, name = title, type = "Audio", mediaType = "Audio", parentId = "sets", runTimeTicks = 60 * minute,
            artists = listOf("Iris Vale", "North Quay"), album = "Harbor Sessions", primaryImageAspectRatio = 1.0,
            chapters = listOf(ChapterInfo("Warm-up"), ChapterInfo("High water", 20 * minute), ChapterInfo("Daybreak", 45 * minute)),
            mediaSources = listOf(source), mediaStreams = streams).illustrated(index + 2)
    }

    val home: HomeSnapshot = HomeSnapshot(
        accountKey = accountKey, libraries = libraries, continueWatching = listOf(movies.first(), episodes[2]),
        nextUp = listOf(episodes[3]), recentlyAdded = mapOf("movies" to movies, "shows" to listOf(series), "sets" to sets, "yt" to ytVideos),
        updatedAtMillis = 1_800_000_000_000L,
    )

    private fun entry(item: MediaItem, status: DownloadStatus, bytes: Long = 0): DownloadEntry {
        val completed = status == DownloadStatus.COMPLETED
        return DownloadEntry(
            id = "download-${item.id}", request = DownloadRequest(item, mediaSourceId = item.mediaSources.firstOrNull()?.id),
            status = status, bytesDownloaded = bytes, estimatedBytes = 712_000_000L,
            onDiskBytes = bytes, createdAtMillis = 1_800_000_000_000L,
            completedAtMillis = if (completed) 1_800_000_060_000L else null,
            error = if (status == DownloadStatus.FAILED) "Connection interrupted" else null,
            localMedia = if (completed) LocalPlayableMedia(item.id, "fixture-server", "file:///fixtures/${item.id}.mp4", item) else null,
        )
    }

    private fun snapshot(vararg entries: DownloadEntry) = DownloadSnapshot(
        entries = entries.toList(), totalFinboyBytes = entries.sumOf { it.onDiskBytes },
        deviceFreeBytes = 41_200_000_000L, deviceTotalBytes = 128_000_000_000L,
    )

    fun completed(item: MediaItem = movies.first()): DownloadSnapshot =
        snapshot(entry(item, DownloadStatus.COMPLETED, 712_000_000L))
    fun downloading(item: MediaItem = episodes[2]): DownloadSnapshot =
        snapshot(entry(item, DownloadStatus.DOWNLOADING, 299_040_000L))
    fun queued(item: MediaItem = episodes[3]): DownloadSnapshot = snapshot(entry(item, DownloadStatus.QUEUED))
    fun paused(item: MediaItem = sets.first()): DownloadSnapshot = snapshot(entry(item, DownloadStatus.PAUSED, 178_000_000L))
    fun failed(item: MediaItem = ytVideos.first()): DownloadSnapshot = snapshot(entry(item, DownloadStatus.FAILED))

    val downloads: DownloadSnapshot = snapshot(
        completed().entries.single(), downloading().entries.single(), queued().entries.single(),
        paused().entries.single(), failed().entries.single(),
    )
}
