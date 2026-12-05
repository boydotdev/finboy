package dev.boy.finboy.requests

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.app.AppShellContent
import dev.boy.finboy.app.ShellTank
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.JellyField
import kotlin.math.abs
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal object RequestsScreenshotSamples {
    val discoverTrending = listOf(
        RequestCatalogItem(
            tmdbId = 101,
            mediaType = RequestMediaType.MOVIE,
            title = "Arrival",
            year = "2016",
            overview = "A linguist works with the military to communicate with alien lifeforms.",
            posterUrl = null,
            backdropUrl = null,
            rating = 7.9,
            availability = MediaAvailability.UNKNOWN,
            jellyfinMediaId = null,
        ),
        RequestCatalogItem(
            tmdbId = 202,
            mediaType = RequestMediaType.TV,
            title = "Severance",
            year = "2022",
            overview = "Mark leads a team of office workers whose memories have been surgically divided.",
            posterUrl = null,
            backdropUrl = null,
            rating = 8.4,
            availability = MediaAvailability.AVAILABLE,
            jellyfinMediaId = "jf-sev",
        ),
        RequestCatalogItem(
            tmdbId = 303,
            mediaType = RequestMediaType.TV,
            title = "Andor",
            year = "2022",
            overview = "In an era filled with danger, deception and intrigue, Cassian Andor embarks on a path.",
            posterUrl = null,
            backdropUrl = null,
            rating = 8.3,
            availability = MediaAvailability.PARTIALLY_AVAILABLE,
            jellyfinMediaId = "jf-andor",
        ),
        RequestCatalogItem(
            tmdbId = 404,
            mediaType = RequestMediaType.MOVIE,
            title = "Past Lives",
            year = "2023",
            overview = "Nora and Hae Sung are reunited in New York for one fateful week.",
            posterUrl = null,
            backdropUrl = null,
            rating = 7.8,
            availability = MediaAvailability.PENDING,
            jellyfinMediaId = null,
        ),
    )

    val discoverMovies = listOf(
        RequestCatalogItem(
            tmdbId = 505,
            mediaType = RequestMediaType.MOVIE,
            title = "Dune: Part Two",
            year = "2024",
            overview = "Paul Atreides unites with Chani and the Fremen.",
            posterUrl = null,
            backdropUrl = null,
            rating = 8.2,
            availability = MediaAvailability.PROCESSING,
            jellyfinMediaId = null,
        ),
        RequestCatalogItem(
            tmdbId = 606,
            mediaType = RequestMediaType.MOVIE,
            title = "The Holdovers",
            year = "2023",
            overview = "A cranky history teacher at a remote prep school stays over break.",
            posterUrl = null,
            backdropUrl = null,
            rating = 7.7,
            availability = MediaAvailability.AVAILABLE,
            jellyfinMediaId = "jf-holdovers",
        ),
        RequestCatalogItem(
            tmdbId = 707,
            mediaType = RequestMediaType.MOVIE,
            title = "Anatomy of a Fall",
            year = "2023",
            overview = "A woman is suspected of her husband's murder.",
            posterUrl = null,
            backdropUrl = null,
            rating = 7.6,
            availability = MediaAvailability.BLACKLISTED,
            jellyfinMediaId = null,
        ),
    )

    val discoverShows = listOf(
        RequestCatalogItem(
            tmdbId = 808,
            mediaType = RequestMediaType.TV,
            title = "Shōgun",
            year = "2024",
            overview = "In Japan in the year 1600, Lord Yoshii Toranaga fights for his life.",
            posterUrl = null,
            backdropUrl = null,
            rating = 8.5,
            availability = MediaAvailability.UNKNOWN,
            jellyfinMediaId = null,
        ),
        RequestCatalogItem(
            tmdbId = 909,
            mediaType = RequestMediaType.TV,
            title = "Slow Horses",
            year = "2022",
            overview = "A team of British intelligence agents serve in a dumping ground department.",
            posterUrl = null,
            backdropUrl = null,
            rating = 8.1,
            availability = MediaAvailability.AVAILABLE,
            jellyfinMediaId = "jf-slow",
        ),
    )

    val signedInDiscover = RequestsUiState(
        authState = RequestsAuthState.SignedIn(1, "Alex"),
        shelves = mapOf(
            RequestShelf.TRENDING to discoverTrending,
            RequestShelf.MOVIES to discoverMovies,
            RequestShelf.SHOWS to discoverShows,
        ),
        myRequestsTotal = 12,
    )

    val mixedMyRequests = listOf(
        UserRequestEntry(
            requestId = 1,
            tmdbId = 404,
            mediaType = RequestMediaType.MOVIE,
            title = "Past Lives",
            year = "2023",
            posterUrl = null,
            requestStatus = RequestApprovalStatus.PENDING,
            mediaAvailability = MediaAvailability.PENDING,
            seasons = emptyList(),
            createdAt = "2026-11-28T10:00:00Z",
            jellyfinMediaId = null,
            requestedByName = "Alex",
            canCancel = true,
            is4k = false,
        ),
        UserRequestEntry(
            requestId = 2,
            tmdbId = 505,
            mediaType = RequestMediaType.MOVIE,
            title = "Dune: Part Two",
            year = "2024",
            posterUrl = null,
            requestStatus = RequestApprovalStatus.APPROVED,
            mediaAvailability = MediaAvailability.PROCESSING,
            seasons = emptyList(),
            createdAt = "2026-11-27T10:00:00Z",
            jellyfinMediaId = null,
            requestedByName = "Alex",
            canCancel = false,
            is4k = false,
        ),
        UserRequestEntry(
            requestId = 3,
            tmdbId = 303,
            mediaType = RequestMediaType.TV,
            title = "Andor",
            year = "2022",
            posterUrl = null,
            requestStatus = RequestApprovalStatus.APPROVED,
            mediaAvailability = MediaAvailability.PARTIALLY_AVAILABLE,
            seasons = listOf(1, 2),
            createdAt = "2026-11-25T10:00:00Z",
            jellyfinMediaId = "jf-andor",
            requestedByName = "Alex",
            canCancel = false,
            is4k = false,
        ),
        UserRequestEntry(
            requestId = 4,
            tmdbId = 606,
            mediaType = RequestMediaType.MOVIE,
            title = "The Holdovers",
            year = "2023",
            posterUrl = null,
            requestStatus = RequestApprovalStatus.COMPLETED,
            mediaAvailability = MediaAvailability.AVAILABLE,
            seasons = emptyList(),
            createdAt = "2026-11-20T10:00:00Z",
            jellyfinMediaId = "jf-holdovers",
            requestedByName = "Alex",
            canCancel = false,
            is4k = false,
        ),
        UserRequestEntry(
            requestId = 5,
            tmdbId = 707,
            mediaType = RequestMediaType.MOVIE,
            title = "Anatomy of a Fall",
            year = "2023",
            posterUrl = null,
            requestStatus = RequestApprovalStatus.DECLINED,
            mediaAvailability = MediaAvailability.BLACKLISTED,
            seasons = emptyList(),
            createdAt = "2026-11-18T10:00:00Z",
            jellyfinMediaId = null,
            requestedByName = "Alex",
            canCancel = false,
            is4k = true,
        ),
        UserRequestEntry(
            requestId = 6,
            tmdbId = 808,
            mediaType = RequestMediaType.TV,
            title = "Shōgun",
            year = "2024",
            posterUrl = null,
            requestStatus = RequestApprovalStatus.FAILED,
            mediaAvailability = MediaAvailability.PENDING,
            seasons = listOf(1),
            createdAt = "2026-11-15T10:00:00Z",
            jellyfinMediaId = null,
            requestedByName = "Alex",
            canCancel = false,
            is4k = false,
        ),
    )

    val unlimitedQuota = JellyseerrQuotaDto(
        movie = JellyseerrQuotaLimitDto(limit = 0, restricted = false),
        tv = JellyseerrQuotaLimitDto(limit = 0, restricted = false),
    )

    val partialSettings = JellyseerrPublicSettingsDto(
        partialRequestsEnabled = true,
        localLogin = true,
        mediaServerLogin = true,
    )

    val movieDetail = RequestMediaDetail(
        tmdbId = 101,
        mediaType = RequestMediaType.MOVIE,
        title = "Arrival",
        year = "2016",
        runtimeMinutes = 116,
        rating = 7.9,
        tagline = null,
        overview = "Taking place after alien crafts land around the world, an expert linguist is recruited by the military to determine whether they come in peace or are a threat.",
        genres = listOf("Science Fiction", "Drama", "Mystery"),
        posterUrl = "fixture:poster",
        backdropUrl = "fixture:backdrop",
        availability = MediaAvailability.UNKNOWN,
        jellyfinMediaId = null,
        seasons = emptyList(),
        existingRequestId = null,
        existingRequestStatus = null,
        viewerId = 1,
    )

    val showDetail = RequestMediaDetail(
        tmdbId = 303,
        mediaType = RequestMediaType.TV,
        title = "Severance",
        year = "2022",
        runtimeMinutes = null,
        rating = 8.4,
        tagline = null,
        overview = "Mark leads a team of office workers whose memories have been surgically divided between their work and personal lives.",
        genres = listOf("Drama", "Mystery", "Sci-Fi"),
        posterUrl = "fixture:poster",
        backdropUrl = "fixture:backdrop",
        availability = MediaAvailability.PARTIALLY_AVAILABLE,
        jellyfinMediaId = "jf-sev",
        seasons = listOf(
            RequestSeasonOption(0, "Specials", 2, "2022", MediaAvailability.UNKNOWN, false),
            RequestSeasonOption(1, "Season 1", 9, "2022", MediaAvailability.AVAILABLE, false),
            RequestSeasonOption(2, "Season 2", 10, "2025", MediaAvailability.UNKNOWN, false),
            RequestSeasonOption(3, "Season 3", 10, "2026", MediaAvailability.UNKNOWN, false),
        ),
        existingRequestId = null,
        existingRequestStatus = null,
        viewerId = 1,
    )

    fun requestableMovieSheet() = RequestSheetState.Loaded(
        detail = movieDetail,
        permissions = 32,
        quota = unlimitedQuota,
        settings = partialSettings,
    )

    fun showSeasonPickerSheet() = RequestSheetState.Loaded(
        detail = showDetail,
        selectedSeasons = setOf(2, 3),
        permissions = 32,
        quota = unlimitedQuota,
        settings = partialSettings,
    )
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RequestsScreenshotTest(private val dark: Boolean, private val scale: Float) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
        fun parameters() = listOf(
            arrayOf<Any>(true, 1f),
            arrayOf<Any>(false, 1f),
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
        scrollToNodeText: String? = null,
        modal: Boolean = false,
        beforeCapture: (() -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                FinboyTheme(darkTheme = dark, reduceMotion = true) {
                    content()
                }
            }
        }
        if (scrollToNodeText != null) {
            compose.onNode(
                hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
            ).performScrollToNode(hasText(scrollToNodeText))
            compose.onNode(hasText(scrollToNodeText)).assertIsDisplayed()
        }
        compose.mainClock.advanceTimeBy(400)
        beforeCapture?.invoke()
        val theme = if (dark) "dark" else "light"
        val font = if (scale == 2f) "2x" else "1x"
        val path = "build/outputs/roborazzi/requests-$name-$theme-$font.png"
        if (modal) captureScreenRoboImage(path) else compose.onRoot().captureRoboImage(path)
    }

    private fun renderSheet(
        name: String,
        sheet: RequestSheetState,
        verifiedLibraryId: String? = null,
    ) = render("sheet-$name", modal = true) {
        RequestsScreenshotModal(sheet, verifiedLibraryId)
    }

    @Test fun jellyseerrSetup() = render("setup") {
        RequestsContent(state = RequestsUiState(authState = RequestsAuthState.SignedOut(), baseUrl = ""), publicSettings = null)
    }

    @Test fun signIn() = render("signin") {
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedOut(),
                baseUrl = "https://requests.example.com",
                suggestedUsername = "alex",
            ),
            publicSettings = RequestsScreenshotSamples.partialSettings,
        )
    }

    @Test fun discoverLoaded() = render("discover") {
        RequestsContent(state = RequestsScreenshotSamples.signedInDiscover, showTitle = false)
    }

    @Test fun discoverLoading() = render("discover-loading") {
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedIn(1, "Alex"),
                isLoadingDiscover = true,
            ),
            showTitle = false,
        )
    }

    @Test fun discoverFailedShelf() = render("discover-failed-shelf") {
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedIn(1, "Alex"),
                shelves = mapOf(
                    RequestShelf.TRENDING to RequestsScreenshotSamples.discoverTrending,
                    RequestShelf.SHOWS to RequestsScreenshotSamples.discoverShows,
                ),
                shelfErrors = mapOf(
                    RequestShelf.MOVIES to "Couldn’t load popular movies right now.",
                ),
                myRequestsTotal = 12,
            ),
            showTitle = false,
        )
    }

    @Test fun searchResults() = render("search-results") {
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedIn(1, "Alex"),
                searchQuery = "dune",
                searchResults = RequestsScreenshotSamples.discoverMovies + RequestsScreenshotSamples.discoverTrending.take(2),
                searchPage = RequestPageState(loaded = true, hasMore = false),
            ),
            showTitle = false,
        )
    }

    @Test fun searchEmpty() = render("search-empty") {
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedIn(1, "Alex"),
                searchQuery = "zzzzzz",
                searchResults = emptyList(),
                searchPage = RequestPageState(loaded = true, hasMore = false),
            ),
            showTitle = false,
        )
    }

    @Test fun seeAllGrid() = render("see-all-grid") {
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedIn(1, "Alex"),
                gridShelf = RequestShelf.TRENDING,
                gridItems = RequestsScreenshotSamples.discoverTrending + RequestsScreenshotSamples.discoverMovies,
                gridPage = RequestPageState(loaded = true, hasMore = false),
            ),
            showTitle = false,
        )
    }

    @Test fun myRequestsMixed() = render("my-requests") {
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedIn(1, "Alex"),
                tabMode = RequestsTabMode.MY_REQUESTS,
                myRequests = RequestsScreenshotSamples.mixedMyRequests,
                myRequestsTotal = RequestsScreenshotSamples.mixedMyRequests.size,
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

    @Test fun myRequestsMixedLower() = render("my-requests-tail", scrollToNodeText = "Failed") {
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedIn(1, "Alex"),
                tabMode = RequestsTabMode.MY_REQUESTS,
                myRequests = RequestsScreenshotSamples.mixedMyRequests,
                myRequestsTotal = RequestsScreenshotSamples.mixedMyRequests.size,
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

    @Test fun myRequestsEmpty() = render("my-requests-empty") {
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedIn(1, "Alex"),
                tabMode = RequestsTabMode.MY_REQUESTS,
                myRequests = emptyList(),
                myRequestsTotal = 0,
                myRequestsPage = RequestPageState(loaded = true, hasMore = false),
            ),
            showTitle = false,
        )
    }

    @Test fun deviceOfflineInShell() = render("offline") {
        ShellTank(JellyField.fixed()) {
            AppShellContent(
                selected = AppRoute.REQUESTS,
                serverName = "Fin",
                routeLabel = "Offline",
                offline = true,
                requestsOffline = true,
            ) {
                RequestsContent(
                    state = RequestsScreenshotSamples.signedInDiscover,
                    offline = true,
                    showTitle = false,
                )
            }
        }
    }

    @Test fun sheetRequestableMovie() = renderSheet(
        name = "movie",
        sheet = RequestsScreenshotSamples.requestableMovieSheet(),
    )

    @Test fun sheetShowSeasonPicker() = renderSheet(
        name = "show-seasons",
        sheet = RequestsScreenshotSamples.showSeasonPickerSheet(),
        verifiedLibraryId = "jf-sev",
    )

    @Test fun sheetAlreadyRequested() = renderSheet(
        name = "already-requested",
        sheet = RequestsScreenshotSamples.requestableMovieSheet().copy(
            detail = RequestsScreenshotSamples.movieDetail.copy(
                availability = MediaAvailability.PENDING,
                existingRequestId = 42,
                existingRequestStatus = RequestApprovalStatus.PENDING,
                reportedRequests = listOf(JellyseerrMediaRequestDto(id = 42, status = 1, requestedBy = JellyseerrUserDto(1))),
            ),
        ),
    )

    @Test fun sheetAvailableMovie() = renderSheet(
        name = "available-movie",
        sheet = RequestsScreenshotSamples.requestableMovieSheet().copy(
            detail = RequestsScreenshotSamples.movieDetail.copy(
                availability = MediaAvailability.AVAILABLE,
                jellyfinMediaId = "jf-arrival",
            ),
        ),
        verifiedLibraryId = "jf-arrival",
    )

    @Test fun sheetAvailableSeries() = renderSheet(
        name = "available-series",
        sheet = RequestsScreenshotSamples.showSeasonPickerSheet().copy(
            detail = RequestsScreenshotSamples.showDetail.copy(
                availability = MediaAvailability.AVAILABLE,
                seasons = RequestsScreenshotSamples.showDetail.seasons.map {
                    it.copy(availability = MediaAvailability.AVAILABLE)
                },
            ),
        ),
        verifiedLibraryId = "jf-sev",
    )

    @Test fun sheetNotPermitted() = renderSheet(
        name = "not-permitted",
        sheet = RequestsScreenshotSamples.requestableMovieSheet().copy(permissions = 0),
    )

    @Test fun sheetQuotaReached() = renderSheet(
        name = "quota-reached",
        sheet = RequestsScreenshotSamples.requestableMovieSheet().copy(
            quota = JellyseerrQuotaDto(
                movie = JellyseerrQuotaLimitDto(
                    limit = 5,
                    remaining = 0,
                    restricted = true,
                    next = "2026-12-08T00:00:00Z",
                ),
            ),
        ),
    )

    @Test fun sheetSubmitting() = renderSheet(
        name = "submitting",
        sheet = RequestsScreenshotSamples.requestableMovieSheet().copy(submitting = true),
    )

    @Test fun sheetErrorWithRetry() = renderSheet(
        name = "error",
        sheet = RequestSheetState.Error(
            message = "Couldn’t reach Jellyseerr. Check your connection and try again.",
            tmdbId = 101,
            mediaType = RequestMediaType.MOVIE,
        ),
    )

    @Test fun sheetChecking() = renderSheet(
        name = "checking",
        sheet = RequestsScreenshotSamples.requestableMovieSheet().copy(checking = true),
    )

    @Test fun sheetSuccess() = renderSheet(
        name = "success",
        sheet = RequestsScreenshotSamples.requestableMovieSheet().copy(
            detail = RequestsScreenshotSamples.movieDetail.copy(
                availability = MediaAvailability.PENDING,
                existingRequestStatus = RequestApprovalStatus.PENDING,
                existingRequestId = 20,
            ),
            feedbackMessage = "Movie requested",
        ),
    )

    @Test fun sheetArtwork() = render(
        name = "sheet-artwork",
        modal = true,
        beforeCapture = {
            // Wait for the wide backdrop, which is taller than the 96dp portrait fallback.
            compose.waitUntil(5_000) {
                val bounds = compose.onNodeWithTag("request-detail-artwork").fetchSemanticsNode().boundsInRoot
                bounds.height > 0 && abs(bounds.width / bounds.height - 2.2f) < 0.02f
            }
        },
    ) {
        WithRequestsScreenshotArtwork {
            RequestsScreenshotModal(RequestsScreenshotSamples.requestableMovieSheet())
        }
    }

    @Test fun cancelConfirmation() = render(
        name = "cancel-confirmation",
        modal = true,
        beforeCapture = {
            compose.onNodeWithContentDescription("Cancel request for Past Lives").performClick()
            compose.waitForIdle()
        },
    ) {
        RequestsContent(
            state = RequestsUiState(
                authState = RequestsAuthState.SignedIn(1, "Alex"),
                tabMode = RequestsTabMode.MY_REQUESTS,
                myRequests = RequestsScreenshotSamples.mixedMyRequests.take(1),
                myRequestsTotal = 1,
                myRequestsPage = RequestPageState(loaded = true, hasMore = false),
            ),
            showTitle = false,
        )
    }

}


@Composable
internal fun RequestsScreenshotModal(sheet: RequestSheetState, libraryId: String? = null) {
    RequestsContent(
        state = RequestsScreenshotSamples.signedInDiscover.copy(sheet = sheet),
        verifiedLibraryId = libraryId,
        showTitle = false,
    )
}
