package dev.boy.finboy.browse

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.onNodeWithText
import org.junit.Test

class SearchScreenshotTest(dark: Boolean, scale: Float) : BrowseScreenshotTestBase(dark, scale) {
    private val fixture = DetailSearchFixtures.searchResults

    @Test fun results() = render("search-results") { SearchContent(fixture, SearchCallbacks()) }

    @Test fun empty() = render("search-empty") {
        SearchContent(fixture.copy(query = "distant coast", results = emptyList()), SearchCallbacks())
    }

    @Test fun loading() = render("search-loading") {
        SearchContent(fixture.copy(query = "harbor", status = SearchStatus.LOADING, results = emptyList()), SearchCallbacks())
    }

    @Test fun offline() {
        var opened: String? = null
        render("search-offline") {
            SearchContent(fixture.copy(isOffline = true), SearchCallbacks(onOpenItem = { opened = it }))
        }
        val cached = DetailSearchFixtures.episodeWithProgress
        compose.onNodeWithText(cached.name).assertIsEnabled().performClick()
        assertEquals(cached.id, opened)
    }

    @Test fun history() {
        var query = ""
        render("search-history") {
            SearchContent(
                SearchUiState(),
                SearchCallbacks(onQueryChange = { query = it }),
                recentQueries = listOf("Coast Signal"),
            )
        }
        compose.onNodeWithContentDescription("Search again").assertIsDisplayed()
        compose.onNodeWithText("Coast Signal").performClick()
        assertEquals("Coast Signal", query)
    }

    @Test fun downloaded() = render("search-downloaded-filter") {
        SearchContent(fixture.copy(filter = SearchFilter.DOWNLOADED), SearchCallbacks())
    }
}
