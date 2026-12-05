package dev.boy.finboy.journey

import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.MediaStream

internal const val SERVER_ID = "journey-server"
internal const val USER_ID = "journey-user"
internal const val MOVIE_ID = "journey-movie-1"
internal const val SERIES_ID = "journey-series-1"
internal const val SEASON_ID = "journey-season-1"
internal const val AUDIO_ID = "journey-audio-1"

internal fun fixtureBytes(path: String): ByteArray =
    requireNotNull(JourneyFixtureServer::class.java.getResource("/fixtures/$path")).readBytes()

internal class JourneyLibrary(toneBytes: Int) {
    private val poster = mapOf("Primary" to "journey-poster")

    private fun view(id: String, name: String, collection: String) = MediaItem(
        id = id, serverId = SERVER_ID, name = name, type = "CollectionFolder",
        collectionType = collection, isFolder = true, imageTags = poster,
    )

    val views = listOf(
        view("journey-movies", "Movies", "movies"),
        view("journey-shows", "Shows", "tvshows"),
        view("journey-sets", "Sets", "music"),
    )

    private fun video(id: String, name: String, type: String, parent: String): MediaItem {
        // Budget the fictional original by bitrate. Compact should negotiate HLS.
        val source = MediaSourceInfo(
            id = "$id-source", container = "mp4", runTimeTicks = 105_000_000, bitrate = 4_000_000,
            supportsDirectPlay = true, supportsTranscoding = true, defaultAudioStreamIndex = 1,
            defaultSubtitleStreamIndex = 2, mediaStreams = listOf(
                MediaStream(0, "Video", "hevc", width = 854, height = 480),
                MediaStream(1, "Audio", "aac", channels = 2, language = "eng", isDefault = true),
                MediaStream(2, "Subtitle", "subrip", displayTitle = "English", language = "eng",
                    isDefault = true, isTextSubtitleStream = true, supportsExternalStream = true),
            ),
        )
        return MediaItem(
            id = id, name = name, serverId = SERVER_ID, type = type, mediaType = "Video", parentId = parent,
            runTimeTicks = source.runTimeTicks, container = source.container, mediaSources = listOf(source),
            imageTags = poster, backdropImageTags = listOf("journey-backdrop"), canDownload = true,
        )
    }

    val movie = video(MOVIE_ID, "Harbor Lights", "Movie", views[0].id).copy(
        overview = "A harbor keeper counts the lights before dawn.", genres = listOf("Drama"),
    )
    val series = MediaItem(
        id = SERIES_ID, serverId = SERVER_ID, name = "Tidepool", type = "Series", isFolder = true,
        parentId = views[1].id, childCount = 1, recursiveItemCount = 2, imageTags = poster,
        overview = "Two visits to the same pool on a changing tide.",
    )
    val season = MediaItem(
        id = SEASON_ID, serverId = SERVER_ID, name = "Season 1", type = "Season", isFolder = true,
        parentId = series.id, seriesId = series.id, seriesName = series.name, indexNumber = 1,
        childCount = 2, imageTags = poster,
    )
    val episodes = listOf("Low Water", "The Returning Tide").mapIndexed { index, name ->
        video("journey-episode-${index + 1}", name, "Episode", season.id).copy(
            seriesId = series.id, seriesName = series.name, seasonId = season.id, seasonName = season.name,
            parentIndexNumber = 1, indexNumber = index + 1,
        )
    }
    val audio = MediaItem(
        id = AUDIO_ID, serverId = SERVER_ID, name = "Night Set", type = "Audio", mediaType = "Audio",
        artists = listOf("Fixture Ensemble"), parentId = views[2].id, canDownload = true,
        imageTags = poster, runTimeTicks = 100_000_000, container = "m4a",
        mediaSources = listOf(MediaSourceInfo(
            id = "$AUDIO_ID-source", container = "m4a", sizeBytes = toneBytes.toLong(),
            runTimeTicks = 100_000_000, supportsDirectPlay = true, defaultAudioStreamIndex = 0,
            mediaStreams = listOf(MediaStream(0, "Audio", "aac", channels = 1, bitRate = 64_000, isDefault = true)),
        )),
    )
    val catalog = listOf(movie, series, season, audio) + episodes
    val byId = (catalog + views).associateBy { it.id }
}
