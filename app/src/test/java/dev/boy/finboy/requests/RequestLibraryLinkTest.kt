package dev.boy.finboy.requests

import dev.boy.finboy.core.api.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestLibraryLinkTest {
    private val info = JellyseerrMediaInfoDto(jellyfinMediaId = "library-99")
    private val movie = JellyseerrMovieDetailsDto(id = 12, title = "Arrival", mediaInfo = info).toDetail(1)
    private val series = JellyseerrTvDetailsDto(id = 12, name = "Severance", mediaInfo = info).toDetail(1)

    @Test fun onlyAvailableMediaOrSeasonsWithAnItemIdCanLinkToTheLibrary() {
        assertNull(movie.libraryCandidate())
        val available = movie.copy(availability = MediaAvailability.AVAILABLE)
        assertEquals("library-99", available.libraryCandidate())
        assertNull(available.copy(jellyfinMediaId = " ").libraryCandidate())
        val season = RequestSeasonOption(3, "Season 3", 9, "2025", MediaAvailability.PARTIALLY_AVAILABLE, false)
        assertEquals("library-99", series.copy(seasons = listOf(season)).libraryCandidate())
        assertNull(series.copy(seasons = listOf(season.copy(availability = MediaAvailability.PROCESSING))).libraryCandidate())
    }

    @Test fun aResolutionRequiresTheSameItemIdTypeAndKnownTmdbIdentity() {
        val target = RequestLibraryTarget("library-99", 12, RequestMediaType.MOVIE)
        val seriesTarget = target.copy(type = RequestMediaType.TV)
        val item = MediaItem(id = "library-99", type = "Movie", providerIds = mapOf("TMDb" to "12"))
        assertTrue(target.matches(item))
        assertTrue(target.matches(item.copy(providerIds = emptyMap())))
        assertFalse(target.matches(item.copy(id = "different-library-id")))
        assertFalse(target.matches(item.copy(providerIds = mapOf("tmdb" to "13"))))
        assertFalse(seriesTarget.matches(item))
        assertTrue(seriesTarget.matches(item.copy(type = "Series")))
        assertFalse(seriesTarget.matches(item.copy(type = "Episode")))
    }

    @Test fun compactAndDashedJellyfinGuidsResolveToTheSameItem() {
        val compact = "ab00000000000000000000000000025b"
        val dashed = "ab000000-0000-0000-0000-00000000025b"
        val target = RequestLibraryTarget(compact, 603, RequestMediaType.MOVIE)
        val item = MediaItem(id = dashed, type = "Movie", providerIds = mapOf("Tmdb" to "603"))
        assertTrue(dashed in target.cacheIds)
        assertTrue(target.matches(item))
        assertTrue(target.matches(item.copy(id = dashed.uppercase())))
        assertFalse(target.matches(item.copy(id = dashed.dropLast(1) + "c")))
        assertFalse(target.matches(item.copy(id = compact + "-")))
        assertFalse(target.copy(id = "opaque-id").matches(item.copy(id = "opaqueid")))
    }

    @Test fun historyTargetsTheRequestedQualityAndCannotUseTheOtherQualitysId() {
        val media = info.copy(tmdbId = 12, status = 5, status4k = 5, jellyfinMediaId4k = "library-4k")
        val row = JellyseerrMediaRequestDto(id = 14, type = "movie", media = media, status = 2, is4k = true)
        fun target(request: JellyseerrMediaRequestDto) =
            request.historyEntry(MediaKey(12, RequestMediaType.MOVIE), 1, metadata = null, cached = null).libraryTarget()
        assertEquals("library-4k", target(row)?.id)
        assertEquals("library-99", target(row.copy(is4k = false))?.id)
        assertNull(target(row.copy(media = media.copy(jellyfinMediaId4k = null))))
        assertNull(target(row.copy(media = media.copy(status4k = 3))))
    }
}
