package dev.boy.finboy.requests

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import dev.boy.finboy.core.ui.FinboyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp", application = Application::class)
class RequestDetailUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun actionTableAndVerifiedLibraryLinkAtBothFontScales() {
        val state = mutableStateOf(movieSheet())
        val verified = mutableStateOf<String?>(null)
        val font = mutableStateOf(1f)
        val opened = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font.value)) {
                FinboyTheme(reduceMotion = true) {
                    RequestDetailSheetContent(state.value, false,
                        RequestDetailSheetActions(onOpenJellyfinItem = opened::add), verifiedLibraryId = verified.value)
                }
            }
        }
        val movie = movieSheet()
        val show = seriesSheet()
        val available = movie.copy(detail = movie.detail.copy(availability = MediaAvailability.AVAILABLE, jellyfinMediaId = "film"))
        val checks = listOf(
            movie to "Request movie",
            movie.copy(checking = true) to "Checking…",
            movie.copy(detail = movie.detail.copy(existingRequestStatus = RequestApprovalStatus.PENDING)) to "Requested · Pending approval",
            movie.copy(detail = movie.detail.copy(availability = MediaAvailability.PROCESSING)) to "Approved · Processing",
            available to "Available",
            movie.copy(detail = movie.detail.copy(existingRequestId = 10, existingRequestStatus = RequestApprovalStatus.UNKNOWN)) to
                "Request received · Status unavailable",
            movie.copy(detail = movie.detail.copy(existingRequestId = 10, existingRequestStatus = RequestApprovalStatus.COMPLETED)) to "Request completed",
            movie.copy(permissions = 0) to "Not permitted",
            movie.copy(quota = JellyseerrQuotaDto(movie = JellyseerrQuotaLimitDto(restricted = true))) to "Quota reached",
            show to "Select seasons to request",
            show.copy(settings = JellyseerrPublicSettingsDto(partialRequestsEnabled = false)) to "Request whole series",
        )
        for (scale in listOf(1f, 2f)) {
            compose.runOnIdle { font.value = scale; verified.value = null }
            for ((sheet, label) in checks) {
                compose.runOnIdle { state.value = sheet }
                compose.onNodeWithText(label).assertIsDisplayed()
                compose.onNodeWithText("Standard quality").assertDoesNotExist()
                compose.onNodeWithText("Play in Finboy").assertDoesNotExist()
            }
            compose.runOnIdle { state.value = available; verified.value = "film" }
            compose.onNodeWithText("Play in Finboy").assertIsEnabled().performClick()
        }
        assertEquals(listOf("film", "film"), opened)
    }

    @Test fun seasonSelectionVerifiedSeriesLinkAndConfirmedCancellation() {
        val show = seriesSheet()
        val state = mutableStateOf(show)
        val events = mutableListOf<String>()
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                RequestDetailSheetContent(state.value, false, RequestDetailSheetActions(
                    onToggleSeason = { state.value = state.value.copy(selectedSeasons = setOf(it)) },
                    onSelectAllSeasons = { state.value = state.value.copy(selectedSeasons = setOf(2, 3)) },
                    onClearSeasons = { state.value = state.value.copy(selectedSeasons = emptySet()) },
                    onRequestTv = { id, seasons -> events += "$id:$seasons" },
                    onOpenJellyfinItem = { events += it },
                    onCancelRequest = { events += "cancel $it" },
                ), verifiedLibraryId = "series")
            }
        }
        fun scroll(text: String) {
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text))
        }
        compose.onNodeWithText("Select seasons to request").assertIsNotEnabled()
        scroll("Season 2")
        compose.onNodeWithContentDescription("Season 2 of ${show.detail.title}").performClick()
        compose.onNodeWithText("Request 1 season").assertIsEnabled()
        scroll("Select all")
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Request 2 seasons").performClick()
        compose.onNodeWithText("Clear selection").performClick()
        compose.onNodeWithText("Select seasons to request").assertIsNotEnabled()
        scroll("Open series")
        compose.onNodeWithText("Open series").performClick()
        val standard = JellyseerrMediaRequestDto(id = 70, status = 1, requestedBy = JellyseerrUserDto(1))
        val selected = standard.copy(id = 71, is4k = true, seasons = listOf(JellyseerrRequestSeasonDto(seasonNumber = 2)))
        compose.runOnIdle {
            state.value = show.copy(detail = show.detail.copy(reportedRequests = listOf(standard, selected)), historyRequestId = selected.id)
        }
        scroll("Cancel request")
        compose.onNodeWithContentDescription("Cancel request for ${show.detail.title}").performClick()
        compose.onNodeWithText("Remove your pending request for ${show.detail.title} (4K · Season 2)?").assertExists()
        compose.onNodeWithText("Keep request").performClick()
        compose.onNodeWithContentDescription("Cancel request for ${show.detail.title}").performClick()
        compose.onNode(hasText("Cancel request") and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle { assertEquals(listOf("92:[2, 3]", "series", "cancel 71"), events) }
    }

    @Test fun wrappedTitleAtDoubleFontSitsBelowArtworkWithoutTruncation() {
        val show = seriesSheet()
        val detail = show.detail.copy(posterUrl = "fixture:poster", backdropUrl = "fixture:backdrop")
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                FinboyTheme(reduceMotion = true) {
                    RequestDetailSheetContent(show.copy(detail = detail), false, RequestDetailSheetActions())
                }
            }
        }
        val title = compose.onNodeWithText(detail.title)
        val layouts = mutableListOf<TextLayoutResult>()
        title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse(layouts.single().hasVisualOverflow)
        assertTrue(layouts.single().lineCount > 1)
        val imageBottom = compose.onNodeWithTag("request-detail-artwork").fetchSemanticsNode().boundsInRoot.bottom
        assertTrue(title.fetchSemanticsNode().boundsInRoot.top >= imageBottom)
    }

    @Test fun hardwareBackDismissesSubmittingModal() {
        val sheet = mutableStateOf<RequestSheetState>(movieSheet().copy(submitting = true))
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                RequestDetailSheet(sheet.value, false, RequestDetailSheetActions(onDismiss = { sheet.value = RequestSheetState.Hidden }))
            }
        }
        compose.onNodeWithText("Requesting…").assertIsNotEnabled()
        compose.runOnIdle { ShadowDialog.getLatestDialog().onBackPressed() }
        compose.onNodeWithText("Requesting…").assertDoesNotExist()
    }
}
