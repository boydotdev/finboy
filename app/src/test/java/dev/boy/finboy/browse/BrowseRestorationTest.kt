package dev.boy.finboy.browse

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.api.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BrowseRestorationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun episodeDownloadTargetsDistinguishRowsWithTheSameTitle() {
        var chosen: String? = null
        val downloads = object : BrowseDownloadActions by NoOpBrowseDownloadActions {
            override fun onDownload(item: MediaItem) { chosen = item.id }
        }
        compose.setContent {
            Column {
                for (number in 1..2) {
                    val episode = MediaItem(id = "episode-$number", name = "Pilot", type = "Episode",
                        parentIndexNumber = 1, indexNumber = number)
                    DetailEpisodeRow(episode, ItemDetailUiState(), ItemDetailCallbacks(downloads = downloads))
                }
            }
        }
        compose.onNodeWithContentDescription("Download · S1E1 · Pilot").assertHasClickAction()
        compose.onNodeWithContentDescription("Download · S1E2 · Pilot")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals("episode-2", chosen) }
    }

    @Test fun alphabeticalIndexOffersLabeledFullSizeLetterActions() {
        var chosen: Char? = null
        compose.setContent { AlphaScrubber { chosen = it } }
        compose.onNodeWithContentDescription("Jump to A").assertDoesNotExist()
        compose.onNodeWithContentDescription("Alphabetical index")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithContentDescription("Jump to A")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals('A', chosen) }
    }

    @Test fun loadingPlaceholdersPreserveTheRestoredLibraryPosition() {
        val rows = List(60) { MediaItem(id = "id-$it", type = "Movie", name = "Movie $it") }
        val ready = LibraryUiState(items = rows)
        var initial = ready
        lateinit var update: (LibraryUiState) -> Unit
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            var screen by remember { mutableStateOf(initial) }
            update = { screen = it }
            LibraryContent(screen, LibraryCallbacks())
        }
        compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("Movie 0")))
            .performScrollToIndex(40)
        compose.onNodeWithText("Movie 40").assertIsDisplayed()
        initial = ready.copy(loading = true, items = emptyList())
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.runOnIdle { update(ready) }
        compose.onNodeWithText("Movie 40").assertIsDisplayed()
    }

    @Test fun searchScrollRestoresAfterResultsLoadAndResetsForANewQuery() {
        val rows = List(60) { MediaItem(id = "id-$it", type = "Movie", name = "Result $it") }
        val ready = SearchUiState(query = "Result", status = SearchStatus.RESULTS, results = rows)
        var initial = ready
        lateinit var update: (SearchUiState) -> Unit
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            var screen by remember { mutableStateOf(initial) }
            update = { screen = it }
            SearchContent(screen, SearchCallbacks())
        }
        compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("Result 0")))
            .performScrollToIndex(40)
        compose.onNodeWithText("Result 40").assertIsDisplayed()
        initial = ready.copy(status = SearchStatus.LOADING, results = emptyList())
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle { update(ready) }
        compose.onNodeWithText("Result 40").assertIsDisplayed()
        compose.runOnIdle { update(ready.copy(query = "Other")) }
        compose.onNodeWithText("Result 0").assertIsDisplayed()
    }
}
