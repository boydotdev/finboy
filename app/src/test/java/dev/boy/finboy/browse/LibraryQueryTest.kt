package dev.boy.finboy.browse

import dev.boy.finboy.core.api.ItemPage
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.DownloadSnapshot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class LibraryQueryTest {
    private val movies = BrowseFixtures.libraries.first()

    @Test fun querySortsFiltersAndPagingMatchJellyfinParameters() {
        val sorts = listOf("DateCreated" to "Descending", "SortName" to "Ascending",
            "ProductionYear,SortName" to "Descending", "Runtime" to "Ascending", "IsPlayed,SortName" to "Ascending")
        val filters = listOf(null, "IsUnplayed", null, "IsFavorite")
        for ((sort, ordering) in LibrarySort.entries.zip(sorts)) {
            for ((filter, expected) in LibraryFilter.entries.zip(filters)) {
                val query = libraryQuery(movies, sort, filter, "Drama")
                assertEquals(ordering, query.sortBy to query.sortOrder)
                assertEquals(expected, query.parameters()["Filters"])
                assertEquals("Drama", query.parameters()["Genres"])
                assertTrue(query.recursive)
                assertEquals(100, query.limit)
                assertEquals(0, query.startIndex)
                assertEquals(movies.id, query.parentId)
            }
        }
    }

    @Test fun collectionDeterminesTypesAndShapeIncludingNamedYtLibrary() {
        val formats = BrowseFixtures.libraries.map { it.libraryFormat() }
        assertEquals(listOf(listOf("Movie"), listOf("Series"), listOf("Audio"), listOf("Video", "Movie")), formats.map { it.types })
        assertEquals(listOf(2f / 3, 2f / 3, 16f / 9, 16f / 9), formats.map { it.aspect })
        assertEquals(LibraryFormat.VIDEO, movies.copy(name = "YT").libraryFormat())
        val musicVideos = movies.copy(collectionType = "musicvideos")
        assertEquals(listOf("MusicVideo"), libraryQuery(musicVideos, LibrarySort.TITLE, LibraryFilter.ALL, null).includeItemTypes)
        assertEquals(16f / 9, musicVideos.libraryFormat().aspect)
    }

    @Test fun scrubberUsesSortNameAndGroupsNonLetters() {
        val rows = listOf(MediaItem(name = "7th Street"), MediaItem(name = "The Coast", sortName = "coast"),
            MediaItem(name = "Elsewhere", sortName = " "), MediaItem(name = "Coasting"))
        assertEquals(0, scrubberIndex(rows, '#'))
        assertEquals(1, scrubberIndex(rows, 'C'))
        assertEquals(2, scrubberIndex(rows, 'E'))
        assertEquals(-1, scrubberIndex(rows, 'X'))
    }

    @Test fun pagingCountsServerRowsDeduplicatesAndReconcilesRefreshes() {
        val (a, b, c, d) = BrowseFixtures.movies
        val first = ItemPage(listOf(a, b), 5)
        val pages = LibraryPages().replace(0, first).replace(2, ItemPage(listOf(b, c), 5))
        assertEquals(listOf(a, b, c), pages.items)
        assertEquals(4, pages.nextOffset(2))
        val updated = pages.replace(0, first.copy(items = listOf(a.copy(name = "Updated"), b)))
        assertEquals(3, updated.items.size)
        assertEquals("Updated", updated.items.first().name)
        assertNull(updated.replace(4, ItemPage(listOf(d), 5)).nextOffset(2))
        assertEquals(listOf(d, b), updated.replace(0, first.copy(items = listOf(d, b))).items)
        assertNull(pages.replace(4, ItemPage(emptyList(), 5)).nextOffset(2))
    }

    @Test fun catalogMembershipUsesAncestryAndCachedRowsEvenWithoutAnyServerPage() {
        val otherMovies = movies.copy(id = "other-movies")
        val views = BrowseFixtures.libraries + otherMovies
        val movie = BrowseFixtures.movies.first()
        val episode = BrowseFixtures.episodes.first()
        val nested = movie.copy(id = "nested", parentId = "folder")
        val other = movie.copy(id = "other", parentId = otherMovies.id)
        val unknown = movie.copy(id = "unknown", parentId = null)
        val completed = listOf(movie, nested, other, unknown, episode, BrowseFixtures.ytVideos.first(), movie)
            .flatMap { BrowseFixtures.completed(it).entries }
        val catalog = DownloadSnapshot(completed + BrowseFixtures.queued(BrowseFixtures.movies[1]).entries)

        fun ids(view: MediaItem, vararg members: String) =
            libraryDownloadItems(view, views, catalog, members.toSet()).map { it.id }
        assertEquals(listOf(movie.id), ids(movies))
        assertEquals(listOf(movie.id, nested.id), ids(movies, nested.id, other.id))
        assertEquals(listOf(other.id), ids(otherMovies))
        assertEquals(listOf(episode.id), ids(views[1], BrowseFixtures.series.id))
        assertEquals(listOf(episode.id), ids(views[1], episode.seasonId!!))
    }

    @Test fun resolvesSeriesAndSeasonMembershipFromOnlyCachedMetadata() = runTest {
        val series = BrowseFixtures.series
        val season = BrowseFixtures.seasons.first()
        val cycle = MediaItem(id = "cycle", parentId = "cycle")
        val cache = listOf(series, season, cycle).associateBy { it.id }
        val read = mutableListOf<String>()
        val parents = setOf(season.id, series.id, cycle.id, "missing")
        assertEquals(setOf(season.id, series.id), cachedAncestorMembers(parents, setOf("shows")) { id ->
            read += id
            cache[id]
        })
        assertEquals(read.distinct(), read)
    }

    @Test fun downloadedShowsGroupBySeriesAndApplySortAndGenreToMatchingEpisodes() {
        val shows = BrowseFixtures.libraries[1]
        val (pilot, next) = BrowseFixtures.episodes
        val finale = BrowseFixtures.episodes.last().copy(dateCreated = "2026-11-20", genres = listOf("Drama"))
        val other = pilot.copy(id = "other", seriesId = "other-series", seriesName = "Antenna",
            dateCreated = "2026-11-19", genres = listOf("Drama"))
        val catalog = listOf(next, other, finale, pilot)
        assertEquals(listOf(finale, pilot, next, other), catalog.sortedDownloads(shows, LibrarySort.RECENT, null))
        val alphabetic = catalog.sortedDownloads(shows, LibrarySort.TITLE, "Drama")
        assertEquals(listOf(other, finale), alphabetic)
        assertEquals(1, scrubberIndex(alphabetic, 'C', bySeries = true))

        val (long, short) = BrowseFixtures.movies
        assertEquals(listOf(short, long), listOf(long, short).sortedDownloads(movies, LibrarySort.RUNTIME, "Drama"))
        assertTrue(listOf(long, short).sortedDownloads(movies, LibrarySort.TITLE, "Comedy").isEmpty())
    }

    @Test fun unplayedAndFavoritesRespectCurrentEmittedUserDataOnCachedPages() {
        val movie = BrowseFixtures.movies.first()
        val pages = LibraryPages().replace(0, ItemPage(listOf(movie)))
        assertEquals(listOf(movie), pages.items.matchingUserFilter(LibraryFilter.UNPLAYED))
        assertEquals(listOf(movie), pages.items.matchingUserFilter(LibraryFilter.FAVORITES))
        val updated = movie.copy(userData = movie.userData.copy(played = true, isFavorite = false))
        val refreshed = pages.replace(0, ItemPage(listOf(updated)))
        assertTrue(refreshed.items.matchingUserFilter(LibraryFilter.UNPLAYED).isEmpty())
        assertTrue(refreshed.items.matchingUserFilter(LibraryFilter.FAVORITES).isEmpty())
        assertEquals(listOf(updated), refreshed.items.matchingUserFilter(LibraryFilter.ALL))
    }
}
