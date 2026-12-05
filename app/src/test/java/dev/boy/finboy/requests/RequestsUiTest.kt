package dev.boy.finboy.requests

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h892dp-420dpi", application = Application::class)
class RequestsUiTest {
    @get:Rule val compose = createComposeRule()

    private val sampleMovie = RequestCatalogItem(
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
    )

    private val sampleShow = RequestCatalogItem(
        tmdbId = 202,
        mediaType = RequestMediaType.TV,
        title = "Severance",
        year = "2022",
        overview = "Employees undergo a surgical procedure separating work and personal memories.",
        posterUrl = null,
        backdropUrl = null,
        rating = 8.4,
        availability = MediaAvailability.AVAILABLE,
        jellyfinMediaId = "jf-sev",
    )

    @Test
    fun blankJellyseerrUrlShowsSetupAndSavesTheEnteredUrl() {
        val saved = mutableListOf<String>()
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                RequestsContent(
                    state = RequestsUiState(authState = RequestsAuthState.SignedOut(), baseUrl = DEFAULT_JELLYSEERR_URL),
                    publicSettings = null,
                    callbacks = RequestsCallbacks(onSaveServerUrl = { saved += it }),
                )
            }
        }
        compose.onNodeWithText("Request movies & shows").assertIsDisplayed()
        compose.onNodeWithText("Connect your Jellyseerr server", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Sign in to", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Connect").performScrollTo().assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasText("Jellyseerr URL")).performTextInput("  http://192.168.1.20:5055 ")
        compose.onNodeWithText("Connect").performScrollTo().assertHeightIsAtLeast(48.dp).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("http://192.168.1.20:5055"), saved) }
    }

    @Test
    fun signInFormPrefillsUsernameSwitchesModesAndSubmits() {
        val events = mutableListOf<String>()
        val state = RequestsUiState(
            authState = RequestsAuthState.SignedOut("Session expired — sign in again"),
            baseUrl = "https://requests.example.com",
            suggestedUsername = "alex",
        )
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                RequestsContent(
                    state = state,
                    publicSettings = JellyseerrPublicSettingsDto(
                        mediaServerLogin = true,
                        localLogin = true,
                    ),
                    callbacks = RequestsCallbacks(
                        onSignInJellyfin = { u, p -> events += "jellyfin:$u:$p" },
                        onSignInLocal = { e, p -> events += "local:$e:$p" },
                        onOpenSettings = { events += "settings" },
                    ),
                )
            }
        }

        compose.onNodeWithText("Request movies & shows").assertIsDisplayed()
        compose.onNodeWithText("Sign in to requests.example.com").assertIsDisplayed()
        compose.onNodeWithText("Session expired — sign in again").performScrollTo().assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("alex")).performScrollTo().assertIsDisplayed()

        compose.onNodeWithText("Sign in to Requests").assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasText("Password")).performTextInput("secret123")
        compose.onNodeWithContentDescription("Show password").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithContentDescription("Hide password").assertIsDisplayed()
        compose.onNodeWithText("Sign in to Requests")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()

        compose.onNodeWithText("Local").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNode(hasSetTextAction() and hasText("Email")).performTextInput("alex@example.com")
        compose.onNodeWithText("Sign in to Requests").assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasText("Password")).performTextInput("local-draft")
        compose.onNodeWithText("Sign in to Requests").performScrollTo().performClick()
        compose.onNodeWithText("Change server URL").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()

        compose.runOnIdle {
            assertEquals(
                listOf(
                    "jellyfin:alex:secret123",
                    "local:alex@example.com:local-draft",
                    "settings",
                ),
                events,
            )
        }
    }

    @Test
    fun discoverOpensTheChosenShelfAndSearchOpensTheChosenTitle() {
        val events = mutableListOf<String>()
        val state = mutableStateOf(RequestsUiState(
            authState = RequestsAuthState.SignedIn(1, "alex"),
            shelves = mapOf(RequestShelf.TRENDING to listOf(sampleMovie)),
            myRequestsTotal = 37,
        ))
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                RequestsContent(
                    state = state.value,
                    callbacks = RequestsCallbacks(
                        onOpenDetail = { id, type -> events += "$type:$id" },
                        onOpenShelf = { events += it.name },
                        onSelectTab = { mode -> events += mode.name },
                    ),
                )
            }
        }
        compose.onNodeWithText("37").assertIsDisplayed()
        compose.onNodeWithText("Arrival").performClick()
        compose.onNodeWithContentDescription("See all trending").performClick()
        compose.runOnIdle {
            state.value = state.value.copy(searchQuery = "sev", searchResults = listOf(sampleShow),
                searchPage = RequestPageState(loaded = true))
        }
        compose.onNodeWithText("Severance").assertIsDisplayed().performClick()
        compose.onNodeWithText("My requests").performClick()
        assertEquals(listOf("MOVIE:101", "TRENDING", "TV:202", "MY_REQUESTS"), events)
    }

    @Test
    fun failureRetriesThePageAndOnlyASuccessfulEmptySearchShowsNoMatches() {
        var retries = 0
        val state = mutableStateOf(RequestsUiState(
            authState = RequestsAuthState.SignedIn(1, "alex"),
            searchQuery = "other",
            searchPage = RequestPageState(error = "Try again later"),
        ))
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                RequestsContent(state = state.value, callbacks = RequestsCallbacks(onLoadNextPage = { retries++ }))
            }
        }
        compose.onNodeWithText("No matches").assertDoesNotExist()
        compose.onNodeWithText("Retry").performClick()
        compose.runOnIdle {
            assertEquals(1, retries)
            state.value = state.value.copy(searchPage = RequestPageState(loaded = true))
        }
        compose.onNodeWithText("No matches").assertIsDisplayed()
        compose.runOnIdle {
            state.value = state.value.copy(searchResults = listOf(sampleMovie), searchPage = RequestPageState(
                loaded = true, hasMore = true, error = "Second page failed", next = 2,
            ))
        }
        compose.onNodeWithText("Arrival").assertIsDisplayed()
        compose.onNodeWithText("Second page failed").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        compose.runOnIdle { assertEquals(2, retries) }
    }

    @Test
    fun scrollingToTheGridFooterLoadsTheNextPageAndStopsAtTheEnd() {
        var calls = 0
        val page = mutableStateOf(RequestPageState(loaded = true, hasMore = true, next = 2))
        val titles = List(25) { sampleMovie.copy(tmdbId = it + 1, title = "Movie ${it + 1}") }
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                RequestGridContent(
                    title = "Trending",
                    items = titles,
                    page = page.value,
                    emptyTitle = "No titles",
                    emptyMessage = "",
                    offline = false,
                    verificationMessage = null,
                    callbacks = RequestsCallbacks(onLoadNextPage = {
                        calls++
                        page.value = RequestPageState(loaded = true, hasMore = false, next = 3)
                    }),
                )
            }
        }
        compose.runOnIdle { assertEquals(0, calls) }
        val grid = compose.onNode(hasScrollAction())
        grid.performScrollToIndex(titles.size + 1)
        compose.runOnIdle { assertEquals(1, calls) }
        grid.performScrollToIndex(0)
        grid.performScrollToIndex(titles.size + 1)
        compose.runOnIdle { assertEquals(1, calls) }
    }

    @Test
    fun failedVerificationKeepsTheSignedInCatalogAndRetriesOnlyVerification() {
        var checks = 0
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                RequestsContent(
                    state = RequestsUiState(
                        authState = RequestsAuthState.SignedIn(1, "alex"),
                        shelves = mapOf(RequestShelf.TRENDING to listOf(sampleMovie)),
                        verification = RequestsVerification.FAILED,
                        verificationMessage = "Your account lacks permission",
                    ),
                    callbacks = RequestsCallbacks(onRetryVerification = { checks++ }),
                )
            }
        }
        compose.onNodeWithText("Your account lacks permission").assertIsDisplayed()
        compose.onNodeWithText("Check connection").performClick()
        compose.onNodeWithText("Arrival").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, checks) }
    }

    @Test
    fun offlineEntryShowsTheSavedDiscoverShelfWithoutDuplicatingShellActions() {
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                RequestsContent(
                    state = RequestsUiState(
                        authState = RequestsAuthState.SignedIn(1, "alex"),
                        shelves = mapOf(RequestShelf.TRENDING to listOf(sampleMovie)),
                    ),
                    offline = true,
                )
            }
        }
        compose.onNodeWithText("Arrival").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("You're offline — requests require a connection").assertDoesNotExist()
        compose.onNodeWithContentDescription("Requests settings").assertDoesNotExist()
    }
}
