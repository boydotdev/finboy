package dev.boy.finboy.browse

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import dev.boy.finboy.core.api.LibraryView
import dev.boy.finboy.core.api.MediaItem
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryScreenshotTest(dark: Boolean, scale: Float) : BrowseScreenshotTestBase(dark, scale) {
    private val views = BrowseFixtures.libraries
    private fun full(view: LibraryView = views.first(), items: List<MediaItem> = BrowseFixtures.movies) =
        LibraryUiState(libraries = views, selectedLibraryId = view.id, items = items,
            genres = items.flatMap { it.genres }.distinct(), downloadedIds = setOf(items.first().id))
    private val callbacks = LibraryCallbacks()

    @Test fun movies() = render("library-full") {
        val movies = BrowseFixtures.movies.mapIndexed { i, movie ->
            if (i == 1) movie.copy(userData = movie.userData.copy(played = true)) else movie
        }
        LibraryContent(full(items = movies), callbacks)
    }
    @Test fun yt() = render("library-yt") { LibraryContent(full(views[3], BrowseFixtures.ytVideos), callbacks) }
    @Test fun sets() {
        val listening = resumeSetFixture
        val item = listening.item
        val state = full(views[2], listOf(item) + BrowseFixtures.sets).copy(
            downloadedIds = emptySet(),
            audioPositions = mapOf(item.id to listening),
        )
        val loaded = AtomicBoolean(false)
        compose.setBrowseContent(dark, scale) {
            LibraryContent(state, callbacks, artwork = rememberBusyBrowseArtwork { loaded.set(true) })
        }
        compose.waitUntil(timeoutMillis = 10_000) { loaded.get() }
        compose.onNodeWithText(item.name).assertIsDisplayed()
        compose.onNodeWithText("Watched").assertDoesNotExist()
        compose.captureBrowseCurrent("library-sets", dark, scale)
        compose.onNodeWithContentDescription("Show larger tiles").performClick()
        compose.captureBrowseCurrent("library-sets-larger", dark, scale)
    }
    @Test fun empty() = render("library-empty") { LibraryContent(full().copy(items = emptyList()), callbacks) }
    @Test fun loading() = render("library-loading") { LibraryContent(full().copy(items = emptyList(), loading = true), callbacks) }
    @Test fun offlineDownloaded() {
        render("library-offline-downloaded") {
            LibraryContent(full().copy(offline = true, filter = LibraryFilter.DOWNLOADED,
                items = listOf(BrowseFixtures.movies.first())), callbacks)
        }
        compose.onNodeWithText("Offline").assertDoesNotExist()
    }
    @Test fun onlineDownloadedShows() = render("library-online-downloaded") {
        val episodes = BrowseFixtures.episodes.take(3)
        LibraryContent(full(views[1], episodes).copy(filter = LibraryFilter.DOWNLOADED,
            downloadedIds = episodes.mapTo(mutableSetOf()) { it.id }), callbacks)
    }
    @Test fun scrubberPreviewFollowsTheFinger() {
        render("library-scrubber-preview-rest") {
            LibraryContent(full().copy(sort = LibrarySort.TITLE), callbacks)
        }
        val rail = compose.onNodeWithContentDescription("Alphabetical index")
        rail.performTouchInput { down(Offset(center.x, height * (13.5f / 27))) }
        compose.onNodeWithText("M").assertIsDisplayed()
        compose.captureBrowseCurrent("library-scrubber-preview", dark, scale)
        rail.performTouchInput { up() }
        compose.onNodeWithText("M").assertDoesNotExist()
    }

    @Test fun scrubber() {
        val first = BrowseFixtures.movies.sortedBy { it.sortName } + List(96) { i ->
            val movie = BrowseFixtures.movies[i % BrowseFixtures.movies.size]
            movie.copy(id = "tide-$i", name = "Tide ${i + 1}", sortName = "Tide ${i + 1}")
        }
        val last = first.last().copy(id = "zenith", name = "Zenith", sortName = "Zenith", productionYear = null)
        var requests = 0
        render("library-scrubber") {
            var pages by remember { mutableIntStateOf(0) }
            val state = full().copy(sort = LibrarySort.TITLE, items = if (pages == 14) first + last else first,
                nextOffset = if (pages == 14) null else (pages + 1) * 100)
            LibraryContent(state, LibraryCallbacks(onNextPage = { requests++; pages++ }))
        }
        compose.onNodeWithContentDescription("Alphabetical index").performTouchInput {
            click(Offset(center.x, height * (26.5f / 27)))
        }
        compose.onNodeWithText("Zenith").assertIsDisplayed()
        assertEquals(14, requests)
    }
}
