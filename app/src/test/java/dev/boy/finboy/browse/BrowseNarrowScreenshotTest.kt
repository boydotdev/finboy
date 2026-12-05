package dev.boy.finboy.browse

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w360dp-h800dp-420dpi")
class BrowseNarrowScreenshotTest(dark: Boolean, scale: Float) : BrowseScreenshotTestBase(dark, scale) {
    private val largeScale = scale.coerceAtLeast(1.5f)

    @Test fun heroKeepsTitleTimeAndPlayVisible() {
        val home = BrowseFixtures.home
        val movie = home.continueWatching.first()
        val state = HomeUiState(route = RoutePill.DIRECT, showStatusHeader = false, continueWatching = listOf(movie))
        compose.captureBrowse("home-narrow", dark, largeScale) {
            HomeContent(state, HomeCallbacks())
        }

        val play = compose.onNodeWithContentDescription("Resume ${movie.name}")
        play.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val time = compose.onNodeWithText("42m left", useUnmergedTree = true).assertIsDisplayed()
        val title = compose.onNodeWithText(movie.name, useUnmergedTree = true).assertIsDisplayed()
        assertTrue(title.getUnclippedBoundsInRoot().bottom <= time.getUnclippedBoundsInRoot().top)
    }

    @Test fun detailActionsStackAndKeepTheirTouchTargets() {
        val state = DetailSearchFixtures.movieState
        compose.captureBrowse("detail-narrow", dark, largeScale) {
            ItemDetailContent(state, ItemDetailCallbacks())
        }

        val resumeLabel = requireNotNull(state.item).detailPlay(offlineReady = false).label
        val play = compose.onNodeWithText(resumeLabel).assertIsDisplayed().assertHeightIsAtLeast(56.dp)
        val download = compose.onNodeWithText("Download").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        assertTrue(play.getUnclippedBoundsInRoot().bottom <= download.getUnclippedBoundsInRoot().top)
    }
}
