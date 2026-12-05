package dev.boy.finboy.requests

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.boy.finboy.core.ui.FinboyTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RequestsNarrowScreenshotTest(private val dark: Boolean, private val scale: Float) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
        fun parameters() = listOf(
            arrayOf<Any>(true, 1f),
            arrayOf<Any>(false, 1f),
            arrayOf<Any>(true, 1.5f),
            arrayOf<Any>(false, 1.5f),
            arrayOf<Any>(true, 2f),
            arrayOf<Any>(false, 2f),
        )
    }

    @get:Rule val compose = createComposeRule()
    private var originalScale = 1f

    @Before fun setup() {
        originalScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(scale)
    }

    @After fun teardown() {
        RuntimeEnvironment.setFontScale(originalScale)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun render(
        name: String,
        modal: Boolean = false,
        expectedAction: String? = null,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                FinboyTheme(darkTheme = dark, reduceMotion = true) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(400)
        if (expectedAction != null) compose.onNodeWithText(expectedAction).assertIsDisplayed()
        val theme = if (dark) "dark" else "light"
        val font = if (scale == 1.5f) "1.5x" else "${scale.toInt()}x"
        val path = "build/outputs/roborazzi/requests-360dp-$name-$theme-$font.png"
        if (modal) captureScreenRoboImage(path) else compose.onRoot().captureRoboImage(path)
    }

    @Test fun signIn() = render("signin", expectedAction = "Change server URL") {
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedOut("Session expired — sign in again."),
                baseUrl = "https://requests.example.com",
                suggestedUsername = "alex",
            ),
            publicSettings = RequestsScreenshotSamples.partialSettings,
        )
    }

    @Test fun discover() = render("discover") {
        RequestsContent(state = RequestsScreenshotSamples.signedInDiscover, showTitle = false)
    }

    @Test fun searchResults() = render("search-results") {
        RequestsContent(
            state = RequestsScreenshotSamples.signedInDiscover.copy(
                searchQuery = "dune",
                searchResults = RequestsScreenshotSamples.discoverMovies,
                searchPage = RequestPageState(loaded = true, hasMore = false),
            ),
            showTitle = false,
        )
    }

    @Test fun myRequests() = render("my-requests", expectedAction = "Cancel request") {
        val entries = RequestsScreenshotSamples.mixedMyRequests
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedIn(1, "Alex"),
                tabMode = RequestsTabMode.MY_REQUESTS,
                myRequests = entries,
                myRequestsTotal = entries.size,
                myRequestsPage = RequestPageState(loaded = true, hasMore = false),
            ),
            callbacks = RequestsCallbacks(
                historyLibraryLink = { entry ->
                    if (entry.jellyfinMediaId != null) {
                        LibraryAction(entry.mediaType, onOpen = {})
                    }
                },
            ),
            showTitle = false,
        )
    }

    @Test fun sheetRequestableMovie() = render("sheet-movie", modal = true) {
        RequestsScreenshotModal(RequestsScreenshotSamples.requestableMovieSheet())
    }

    @Test fun sheetShowSeasons() = render("sheet-show-seasons", modal = true) {
        RequestsScreenshotModal(RequestsScreenshotSamples.showSeasonPickerSheet(), libraryId = "jf-sev")
    }

    @Test fun sheetAvailableWithPlay() = render("sheet-available", modal = true) {
        RequestsScreenshotModal(
            sheet = RequestsScreenshotSamples.requestableMovieSheet().copy(
                detail = RequestsScreenshotSamples.movieDetail.copy(
                    availability = MediaAvailability.AVAILABLE,
                    jellyfinMediaId = "jf-arrival",
                ),
            ),
            libraryId = "jf-arrival",
        )
    }

    @Test fun sheetErrorWithRetry() = render("sheet-error", modal = true) {
        RequestsScreenshotModal(
            RequestSheetState.Error(
                message = "Couldn’t load this title. Check your connection and try again.",
                tmdbId = 101,
                mediaType = RequestMediaType.MOVIE,
            ),
        )
    }
}
