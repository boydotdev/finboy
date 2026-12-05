package dev.boy.finboy.browse

import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.PersonInfo
import dev.boy.finboy.core.data.DownloadSnapshot

internal object DetailSearchFixtures {
    private const val blurHash = "LEHV6nWB2yk8pyo0adR*.7kCMdnj"

    private fun PersonInfo.withPortrait(): PersonInfo =
        copy(primaryImageTag = id, imageBlurHashes = mapOf("Primary" to mapOf(id to blurHash)))

    val movie = BrowseFixtures.movies.first().copy(people = BrowseFixtures.movies.first().people.map { it.withPortrait() })
    val movieState = ItemDetailUiState(
        item = movie,
        audioIndex = 1,
        similar = BrowseFixtures.movies.drop(1),
    )

    fun movieWithDownloads(snapshot: DownloadSnapshot): ItemDetailUiState =
        movieState.copy(downloads = mapOf(movie.id to snapshot.stateFor(movie.id)))

    val episodeWithProgress = BrowseFixtures.episodes[2]
    private val series = BrowseFixtures.series.copy(people = BrowseFixtures.series.people.map { it.withPortrait() })
    val seriesState = ItemDetailUiState(
        item = series,
        seasons = BrowseFixtures.seasons,
        episodesBySeason = BrowseFixtures.episodesBySeason,
        downloads = mapOf(episodeWithProgress.id to BrowseFixtures.downloading().stateFor(episodeWithProgress.id)),
    )

    val longEpisodes: List<MediaItem> = List(26) { index ->
        val template = BrowseFixtures.episodes[index % BrowseFixtures.episodes.size]
        template.copy(
            id = "long-episode-${index + 1}",
            indexNumber = index + 1,
            name = if (index == 20) "A Letter Addressed to Everyone Who Stayed Behind When the Last Ferry Sailed" else template.name,
        )
    }

    val longSeriesState = seriesState.copy(
        item = series.copy(
            name = "Coast Signal and the Voices That Carried Across the Northern Sea through the Longest Night of Winter",
        ),
        episodesBySeason = BrowseFixtures.episodesBySeason + (BrowseFixtures.seasons.first().id to longEpisodes),
        downloads = mapOf(longEpisodes[20].id to BrowseFixtures.downloading(longEpisodes[20]).stateFor(longEpisodes[20].id)),
    )

    private val person = MediaItem(
        id = "person-1",
        type = "Person",
        name = "Mara Bell",
        imageTags = mapOf("Primary" to "mara"),
        imageBlurHashes = mapOf("Primary" to mapOf("mara" to blurHash)),
    )
    val searchResults = SearchUiState(
        query = "the",
        status = SearchStatus.RESULTS,
        results = listOf(
            movie,
            episodeWithProgress,
            BrowseFixtures.ytVideos[1],
            BrowseFixtures.sets.first(),
            BrowseFixtures.series,
            person,
        ),
        downloadedIds = setOf(movie.id, BrowseFixtures.sets.first().id),
        videoLibraryIds = setOf("yt"),
    )
}
