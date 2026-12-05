package dev.boy.finboy.browse

import dev.boy.finboy.core.api.MediaItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchControllerTest {
    @Test fun searchesOnlyTheLastTermAfter250ms() = runTest {
        val calls = mutableListOf<String>()
        val controller = SearchController(this, { term, _ ->
            calls += term
            listOf(MediaItem(id = term))
        }, { emptyList() })
        controller.submit("c", false)
        advanceTimeBy(150)
        controller.submit("coa", false)
        advanceTimeBy(100)
        controller.submit(" coast ", false)
        advanceTimeBy(249)
        runCurrent()
        assertTrue(calls.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("coast"), calls)
        assertEquals("coast", controller.state.value.results.single().id)

        controller.submit(" ", false)
        assertEquals(SearchStatus.IDLE, controller.state.value.status)
        assertTrue(controller.state.value.results.isEmpty())
    }

    @Test fun lateResponseFromAnOlderTermNeverReplacesNewerResults() = runTest {
        lateinit var releaseOld: Continuation<Unit>
        var oldReturned = false
        val controller = SearchController(this, { term, _ ->
            if (term == "old") {
                suspendCoroutine<Unit> { releaseOld = it }
                oldReturned = true
            }
            listOf(MediaItem(id = term))
        }, { emptyList() })
        controller.submit("old", false)
        advanceTimeBy(250)
        runCurrent()
        controller.submit("new", false)
        advanceTimeBy(250)
        runCurrent()
        assertEquals("new", controller.state.value.results.single().id)
        releaseOld.resume(Unit)
        runCurrent()
        assertTrue(oldReturned)
        assertEquals("new", controller.state.value.results.single().id)
    }

    @Test fun routeChangeDoesNotBypassDebouncingNewInput() = runTest {
        val calls = mutableListOf<Pair<String, Boolean>>()
        val controller = SearchController(this, { term, offline ->
            calls += term to offline
            emptyList()
        }, { emptyList() })
        controller.submit("co", false)
        advanceTimeBy(100)
        controller.submit("co", true)
        runCurrent()
        assertTrue(calls.isEmpty())
        controller.submit("coast", true)
        advanceTimeBy(250)
        runCurrent()
        assertEquals(listOf("coast" to true), calls)
    }

    @Test fun keepsResultsWhileBothNetworkTransitionsRunAndMergesMatchingDownloads() = runTest {
        val cached = MediaItem(id = "cached", name = "Harbor")
        val downloaded = MediaItem(id = "local", name = "Crossing", seriesName = "Harbor")
        val unmatched = MediaItem(id = "unmatched", name = "Weather")
        val online = MediaItem(id = "online", name = "Harbor Radio")
        val offlineGate = CompletableDeferred<Unit>()
        val onlineGate = CompletableDeferred<Unit>()
        val calls = mutableListOf<Boolean>()
        val controller = SearchController(this, { _, offline ->
            calls += offline
            if (offline) {
                offlineGate.await()
                listOf(cached, downloaded)
            } else if (calls.size > 1) {
                onlineGate.await()
                listOf(online)
            } else listOf(online, cached)
        }, { listOf(downloaded, unmatched, online.copy(id = "download-only")) })

        controller.submit("harbor", false)
        advanceTimeBy(250)
        runCurrent()
        controller.submit("harbor", true)
        runCurrent()
        assertTrue(controller.state.value.isOffline)
        assertEquals(SearchStatus.LOADING, controller.state.value.status)
        assertEquals(listOf(online, cached), controller.state.value.results)
        offlineGate.complete(Unit)
        runCurrent()
        val offlineResults = listOf(cached, downloaded, online.copy(id = "download-only"))
        assertEquals(offlineResults, controller.state.value.results)

        controller.submit("harbor", false)
        runCurrent()
        assertFalse(controller.state.value.isOffline)
        assertEquals(SearchStatus.LOADING, controller.state.value.status)
        assertEquals(offlineResults, controller.state.value.results)
        onlineGate.complete(Unit)
        runCurrent()
        assertEquals(listOf(online), controller.state.value.results)
        assertEquals(listOf(false, true, false), calls)
    }

    @Test fun retriesFailureAndIgnoresUnrelatedCacheUpdates() = runTest {
        var fail = true
        val results = listOf(MediaItem(id = "found"))
        val controller = SearchController(this, { _, _ ->
            if (fail) error("offline")
            results
        }, { emptyList() })
        controller.submit("harbor", false)
        advanceTimeBy(250)
        runCurrent()
        assertEquals(SearchStatus.ERROR, controller.state.value.status)

        fail = false
        controller.retry()
        runCurrent()
        controller.updateOnlineResults("old query", emptyList())
        assertEquals(results, controller.state.value.results)
        assertEquals(SearchStatus.RESULTS, controller.state.value.status)
        controller.updateOnlineResults("harbor", listOf(MediaItem(id = "updated")))
        assertEquals("updated", controller.state.value.results.single().id)
    }

    @Test fun clearsRowsForNewTermsEvenIfTheNextRequestFails() = runTest {
        val previous = listOf(MediaItem(id = "old"))
        val controller = SearchController(this, { term, _ ->
            if (term == "new") error("unavailable")
            previous
        }, { emptyList() })
        controller.submit("old", false)
        advanceTimeBy(250)
        runCurrent()
        controller.submit(" old ", false)
        assertEquals(previous, controller.state.value.results)
        controller.retry()
        assertEquals(previous, controller.state.value.results)

        // Text input can recompose before the lifecycle collector receives the controller update.
        val next = controller.state.value.withCatalog("new", SearchFilter.ALL, false, emptyList())
        assertEquals(SearchStatus.LOADING, next.status)
        assertTrue(next.filteredResults().isEmpty())
        controller.submit("new", false)
        assertTrue(controller.state.value.results.isEmpty())
        advanceTimeBy(250)
        runCurrent()
        assertEquals(SearchStatus.ERROR, controller.state.value.status)
        assertTrue(controller.state.value.results.isEmpty())
    }

    @Test fun downloadedSearchUsesTheWholeOwnedCatalogAndPrefersAvailablePageMetadata() {
        val movie = MediaItem(id = "movie", name = "West COAST")
        val episode = MediaItem(id = "episode", name = "Night", seriesName = "Coast")
        val set = MediaItem(id = "audio", name = "Dawn", artists = listOf("East Coast Radio"))
        val unrelated = MediaItem(id = "other", name = "Inland")
        val catalog = listOf(movie, episode, set, set, unrelated)
        val updatedMovie = movie.copy(productionYear = 2025)
        val page = List(99) { MediaItem(id = "server-$it", name = "Coast $it") } + updatedMovie
        val response = SearchUiState(query = "coast", status = SearchStatus.RESULTS, results = page)
        for (offline in listOf(false, true)) {
            val rows = response.withCatalog(" coast ", SearchFilter.DOWNLOADED, offline, catalog).filteredResults()
            assertEquals(listOf(updatedMovie, episode, set), rows)
            val localOnly = SearchUiState(status = SearchStatus.ERROR).withCatalog("CoAsT", SearchFilter.DOWNLOADED, offline, catalog)
            assertEquals(SearchStatus.RESULTS, localOnly.status)
            assertEquals(listOf(movie, episode, set), localOnly.filteredResults())
        }
    }

    @Test fun filtersAllSupportedTypesAndDownloadedIds() {
        val fromHomeVideoLibrary = MediaItem(id = "from-yt", name = "Archive", type = "Special", parentId = "yt")
        val state = DetailSearchFixtures.searchResults.copy(
            results = DetailSearchFixtures.searchResults.results + fromHomeVideoLibrary,
            isOffline = true,
        )
        fun filtered(filter: SearchFilter) = state.copy(filter = filter).filteredResults()
        assertTrue(filtered(SearchFilter.ALL).any { it.type == "Person" })
        assertEquals(listOf(DetailSearchFixtures.movie), filtered(SearchFilter.MOVIES))
        assertEquals(listOf(BrowseFixtures.series), filtered(SearchFilter.SHOWS))
        assertEquals(listOf(DetailSearchFixtures.episodeWithProgress), filtered(SearchFilter.EPISODES))
        assertEquals(listOf(BrowseFixtures.sets.first()), filtered(SearchFilter.SETS))
        assertEquals(listOf(BrowseFixtures.ytVideos[1], fromHomeVideoLibrary), filtered(SearchFilter.YT))
        assertEquals(listOf(DetailSearchFixtures.movie, BrowseFixtures.sets.first()), filtered(SearchFilter.DOWNLOADED))
    }
}
