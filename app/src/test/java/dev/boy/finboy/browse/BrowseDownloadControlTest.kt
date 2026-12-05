package dev.boy.finboy.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.boy.finboy.core.data.DownloadSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowseDownloadControlTest(dark: Boolean, scale: Float) : BrowseScreenshotTestBase(dark, scale) {
    @Test fun replacementActionsTargetTheTransferAndTheCompletedCopySeparately() {
        val item = BrowseFixtures.movies.first()
        val copy = BrowseFixtures.completed(item).entries.single().copy(id = "local")
        val transfer = BrowseFixtures.paused(item).entries.single().copy(id = "replacement")
        val state = DownloadSnapshot(listOf(copy, transfer)).stateFor(item.id)
        val actions = mutableListOf<Pair<String, DownloadAction>>()
        render("replacement") {
            Column {
                BrowseCard(item, downloadState = state, onClick = {})
                DownloadStateButton(state, onDownload = {}, onLongPressDownload = {},
                    onAction = { id, action -> actions += id to action })
            }
        }

        compose.onNode(hasText("Offline ready") or hasContentDescription("Offline ready")).assertIsDisplayed()
        compose.onNodeWithText("Paused").performClick()
        compose.onNodeWithText("Resume").performClick()
        compose.onNodeWithText("Paused").performClick()
        compose.onNodeWithText("Delete downloaded copy").performClick()
        assertEquals(listOf("replacement" to DownloadAction.RESUME, "local" to DownloadAction.DELETE), actions)
    }
}
