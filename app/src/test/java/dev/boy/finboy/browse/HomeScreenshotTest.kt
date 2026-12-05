package dev.boy.finboy.browse

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.app.AppShellContent
import dev.boy.finboy.app.ShellTank
import dev.boy.finboy.core.api.UserData
import dev.boy.finboy.core.data.DownloadSnapshot
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeScreenshotTest(dark: Boolean, scale: Float) : BrowseScreenshotTestBase(dark, scale) {
    private val home = BrowseFixtures.home
    private fun full(route: RoutePill = RoutePill.DIRECT, downloads: DownloadSnapshot = DownloadSnapshot()) =
        homeUiState(home, home.accountKey, "Fin", route, downloads)

    @Test fun fullHome() {
        var played: Pair<String, Long?>? = null
        var opened: String? = null
        val actions = AppRouteActions(onPlayVideo = { id, ms -> played = id to ms }, onOpenItem = { opened = it })
        render("home-full") { HomeContent(full(), HomeCallbacks(BrowseActions(actions))) }
        val movie = home.continueWatching.first()
        compose.onNodeWithContentDescription("Resume ${movie.name}").performClick()
        assertEquals(movie.id to (movie.userData.playbackPositionTicks / 10_000L), played)
        compose.onAllNodesWithText(movie.name).onFirst().performClick()
        assertEquals(movie.id, opened)
    }

    @Test fun continueWatchingOverBusyArtwork() {
        val loaded = AtomicBoolean(false)
        compose.setBrowseContent(dark, scale) {
            val media = home.continueWatching.first().copy(backdropImageTags = listOf("busy"))
            HomeContent(
                full().copy(continueWatching = listOf(media), nextUp = emptyList()),
                HomeCallbacks(),
                artwork = rememberBusyBrowseArtwork { loaded.set(true) },
            )
        }
        compose.waitUntil(timeoutMillis = 10_000) { loaded.get() }
        compose.captureBrowseCurrent("home-busy-hero", dark, scale)
    }

    @Test fun nextUpPlayOverArtworkInShell() {
        val loaded = AtomicBoolean(false)
        val episode = home.nextUp.first().copy(backdropImageTags = listOf("busy"))
        compose.setBrowseContent(dark, scale) {
            ShellTank {
                AppShellContent(AppRoute.HOME, "Fin", "Direct", offline = false) {
                    HomeContent(
                        full().copy(continueWatching = emptyList(), nextUp = listOf(episode), showStatusHeader = false),
                        HomeCallbacks(),
                        artwork = rememberBusyBrowseArtwork { loaded.set(true) },
                    )
                }
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) { loaded.get() }
        compose.onNodeWithContentDescription("Play ${episode.name}").assertIsDisplayed()
        compose.captureBrowseCurrent("home-next-up-glass", dark, scale)
    }

    @Test fun continueWatchingAudio() {
        val media = BrowseFixtures.sets.first().copy(userData = UserData(6_000_000_000))
        var played: String? = null
        render("home-continue-audio") {
            HomeContent(full().copy(continueWatching = listOf(media)),
                HomeCallbacks(BrowseActions(AppRouteActions(onPlayAudio = { played = it }))))
        }
        compose.onNodeWithText("50m left").assertExists()
        compose.onNodeWithContentDescription("Play ${media.name}").performClick()
        assertEquals(media.id, played)
    }

    @Test fun continueListeningWorksFromAnOfflineSnapshot() {
        val listening = resumeSetFixture
        val item = listening.item
        var played: String? = null
        val loaded = AtomicBoolean(false)
        compose.setBrowseContent(dark, scale) {
            CompositionLocalProvider(LocalInputModeManager provides BrowseKeyboardMode) { HomeContent(
                full(RoutePill.OFFLINE, BrowseFixtures.completed(item)).copy(
                    showStatusHeader = false, audioPositions = mapOf(item.id to listening),
                ),
                HomeCallbacks(BrowseActions(AppRouteActions(onPlayAudio = { played = it }))),
                artwork = rememberBusyBrowseArtwork { loaded.set(true) },
            ) }
        }
        compose.waitUntil(timeoutMillis = 10_000) { loaded.get() }
        compose.onNodeWithText("Continue listening").assertIsDisplayed()
        compose.onNodeWithText("1h 18m left").assertIsDisplayed()
        compose.captureBrowseCurrent("home-continue-listening", dark, scale)
        compose.onNodeWithText(item.name).pressDpadCenterOnButton()
        assertEquals(item.id, played)
    }

    @Test fun loading() = render("home-loading") {
        HomeContent(HomeUiState("Fin", RoutePill.REMOTE, loading = true), HomeCallbacks())
    }

    @Test fun empty() = render("home-empty") { HomeContent(HomeUiState("Fin", RoutePill.REMOTE), HomeCallbacks()) }

    @Test fun offline() = render("home-offline") {
        HomeContent(full(RoutePill.OFFLINE, BrowseFixtures.completed()), HomeCallbacks())
    }

    @Test fun shellHostedOfflineHomeKeepsShelvesWithoutASecondNotice() {
        val stale = home.copy(error = "Unable to refresh. Showing saved library.")
        render("home-shell-offline") {
            HomeContent(homeUiState(stale, stale.accountKey, "Fin", RoutePill.OFFLINE,
                BrowseFixtures.completed(), showStatusHeader = false), HomeCallbacks())
        }
        compose.onNodeWithText("Continue watching").assertIsDisplayed()
        compose.onNodeWithText("Retry").assertDoesNotExist()
        compose.onNodeWithContentDescription("Open Downloads").assertDoesNotExist()
        compose.onNodeWithText("Offline mode").assertDoesNotExist()
    }

    @Test fun offlineNextUpKeepsLocalPlayAndTransferControls() {
        val idle = home.nextUp.first()
        val local = BrowseFixtures.episodes[4]
        val paused = BrowseFixtures.episodes[5]
        val downloads = DownloadSnapshot(BrowseFixtures.completed(local).entries + BrowseFixtures.paused(paused).entries)
        render("home-offline-next-up") {
            HomeContent(full(RoutePill.OFFLINE, downloads).copy(continueWatching = emptyList(),
                nextUp = listOf(idle, local, paused)), HomeCallbacks())
        }

        compose.onNodeWithContentDescription("Play ${idle.name}").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Download ${idle.name}").assertIsNotEnabled()
        // Navigate the horizontal shelf, inside the vertical Home list.
        val shelf = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        compose.onNode(shelf and hasAnyDescendant(hasContentDescription("Download ${idle.name}"))).performScrollToIndex(1)
        compose.onNodeWithContentDescription("Play offline ${local.name}").assertIsEnabled()
        compose.onNodeWithContentDescription("Download ${local.name}").assertIsEnabled()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        compose.onNode(shelf and hasAnyDescendant(hasContentDescription("Download ${local.name}"))).performScrollToIndex(2)
        compose.onNodeWithContentDescription("Download ${paused.name}").assertIsEnabled().performClick()
        compose.onNodeWithText("Resume").assertIsDisplayed()
    }

    @Test fun longTitles() = render("home-long-titles") {
        val media = home.continueWatching.first().copy(name = "The Last Observatory at the Edge of the Northern Sea, Part II — Signals Beyond the Harbor")
        HomeContent(full().copy(serverName = "Northern Coast Media Archive", continueWatching = listOf(media)), HomeCallbacks())
    }

    @Test fun activeDownload() = render("home-active-download") {
        HomeContent(full(downloads = BrowseFixtures.downloading(home.nextUp.first())).copy(continueWatching = emptyList()), HomeCallbacks())
    }
}
