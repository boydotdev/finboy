package dev.boy.finboy.app

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.boy.finboy.browse.ItemDetailCallbacks
import dev.boy.finboy.browse.ItemDetailContent
import dev.boy.finboy.browse.ItemDetailUiState
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.api.RouteState
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.LocalJellyHaze
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import dev.boy.finboy.update.UpdateBanner
import dev.boy.finboy.update.UpdateFeed
import dev.boy.finboy.update.UpdateStatus
import dev.boy.finboy.update.UpdateUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun fiveTabsAndMiniPlayerRemainAvailableWhileNavigating() {
        compose.setContent {
            FinboyTheme {
                AccountNavigation("owner", "Fin", RouteState(),
                    miniPlayer = { Text("Playing fixture audio") },
                    downloadCount = 2,
                    routeContent = { tab, actions ->
                        Button(onClick = { actions.onOpenItem("film") }) { Text("Open from ${tab.title}") }
                    },
                    itemContent = { id, _, back -> Button(onClick = back) { Text("Close $id") } },
                )
            }
        }

        compose.onAllNodes(isSelectable()).assertCountEquals(5)
        for (title in listOf("Home", "Library", "Requests", "Downloads", "Search")) tab(title).assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
        val miniPlayer = compose.onNodeWithText("Playing fixture audio").assertIsDisplayed().fetchSemanticsNode()
        assertTrue(miniPlayer.boundsInRoot.bottom <= tab("Home").fetchSemanticsNode().boundsInRoot.top)

        tab("Library").performClick().assertIsSelected()
        compose.onNodeWithText("Open from Library").performClick()
        compose.onNodeWithText("Close film").assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").assertDoesNotExist()
        compose.onNodeWithText("Playing fixture audio").assertIsDisplayed()
        pressBack()
        compose.onNodeWithText("Open from Library").assertIsDisplayed()
        pressBack()
        tab("Home").assertIsSelected()

        tab("Requests").performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Open from Settings").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        tab("Requests").assertIsSelected()
        compose.onNodeWithContentDescription("Settings").performClick()
        pressBack()
        tab("Requests").assertIsSelected()
        pressBack()
        val offlineBanner = compose.onNodeWithText("Saved library stays available")
        val openDownloads = compose.onNodeWithContentDescription("Open Downloads")
        tab("Home").assertIsSelected()
        offlineBanner.assertIsDisplayed()
        openDownloads.performClick()
        tab("Downloads").assertIsSelected()
        offlineBanner.assertDoesNotExist()
        openDownloads.assertDoesNotExist()
        compose.onNodeWithText("Offline").assertIsDisplayed()
    }

    @Test fun outgoingAndIncomingTabsAreVisibleDuringTheCrossFade() {
        compose.setContent {
            FinboyTheme(reduceMotion = false) {
                AccountNavigation(
                    "owner", "Fin", RouteState(route = Route.DIRECT),
                    routeContent = { route, _ -> Text("${route.title} content") },
                    itemContent = { _, _, _ -> },
                )
            }
        }

        compose.onNodeWithText("Home content").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        tab("Library").performClick()
        compose.mainClock.advanceTimeBy(80)
        compose.onNodeWithText("Home content").assertIsDisplayed()
        compose.onNodeWithText("Library content").assertIsDisplayed()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Home content").assertDoesNotExist()
    }

    @Test fun scrubbingSelectsTheReleaseSlotAndTapsStillSelectImmediately() {
        val selected = mutableStateOf(AppRoute.HOME)
        val selections = mutableListOf<AppRoute>()
        compose.setContent {
            FinboyTheme {
                AppShellContent(
                    selected.value, "Fin", "Direct", offline = false,
                    actions = AppRouteActions(onSelectRoute = { selections += it; selected.value = it }),
                ) {}
            }
        }
        val home = tab("Home")
        home.performTouchInput {
            down(center)
            moveTo(center + Offset(width * 1.25f, 0f))
            moveTo(center + Offset(width * 2.95f, 0f))
        }
        home.assertIsSelected()
        home.performTouchInput { up() }
        tab("Downloads").assertIsSelected()
        tab("Search").performTouchInput { click() }
        tab("Search").assertIsSelected()
        compose.runOnIdle { assertEquals(listOf(AppRoute.DOWNLOADS, AppRoute.SEARCH), selections) }
    }

    @Test fun dockUsesTheUpCoordinateWhenTheFingerCrossesABoundaryOnRelease() {
        val selections = mutableListOf<AppRoute>()
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                JellyDock(AppRoute.HOME, 0, onSelect = { selections += it })
            }
        }
        tab("Home").performTouchInput {
            down(center)
            moveTo(center + Offset(width * 1.3f, 0f))
            // Move the pointer over Requests without dispatching a separate move event.
            updatePointerTo(0, center + Offset(width * 1.7f, 0f))
            up()
        }
        compose.runOnIdle { assertEquals(listOf(AppRoute.REQUESTS), selections) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun keyboardFocusMovesIndependentlyOfSelection() {
        // Synthetic Robolectric keys don't switch Compose out of touch mode.
        val keyboard = object : InputModeManager {
            override val inputMode = InputMode.Keyboard
            override fun requestInputMode(inputMode: InputMode) = inputMode == this.inputMode
        }
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides keyboard) {
                FinboyTheme(reduceMotion = true) {
                    ShellTank { AppShellContent(AppRoute.HOME, "Fin", "Direct", offline = false) {} }
                }
            }
        }
        val home = tab("Home")
        home.performSemanticsAction(SemanticsActions.RequestFocus)
        home.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        tab("Library").assertIsFocused().assertIsNotSelected()
        home.assertIsSelected()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/shell-dock-keyboard-focus-dark-1x.png")
    }

    @Test fun routesAndDetailUseFallbackGlassWhileSiblingChromeCanReadTheBackdrop() {
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                ShellTank {
                    val shellHaze = LocalJellyHaze.current
                    assertNotNull(shellHaze)
                    AccountNavigation(
                        "owner", "Fin", RouteState(route = Route.DIRECT),
                        miniPlayer = {
                            assertSame(shellHaze, LocalJellyHaze.current)
                            Text("Chrome")
                        },
                        routeContent = { _, actions ->
                            assertNull(LocalJellyHaze.current)
                            Button(onClick = { actions.onOpenItem("film") }) { Text("Open detail") }
                        },
                        itemContent = { _, _, _ ->
                            assertNull(LocalJellyHaze.current)
                            Text("Detail content")
                        },
                    )
                }
            }
        }
        compose.onNodeWithText("Chrome").assertIsDisplayed()
        compose.onNodeWithText("Open detail").performClick()
        compose.onNodeWithText("Detail content").assertIsDisplayed()
        tab("Home").assertDoesNotExist()
        compose.onNodeWithText("Chrome").assertIsDisplayed()
    }

    @Test fun contentExtendsUnderTheDockAndTheLastItemClearsTheMiniPlayer() {
        val playing = mutableStateOf(false)
        var inset = 0.dp
        compose.setContent {
            FinboyTheme {
                AppShellContent(
                    AppRoute.HOME, "Fin", "Direct", offline = false,
                    miniPlayer = { if (playing.value) Box(Modifier.fillMaxWidth().height(62.dp).testTag("mini")) },
                ) {
                    inset = LocalJellyShellBottomInset.current
                    LazyColumn(
                        Modifier.fillMaxSize().testTag("scroll-body"),
                        contentPadding = PaddingValues(bottom = inset),
                    ) {
                        items(20) { Text("Episode ${it + 1}", Modifier.height(48.dp)) }
                    }
                }
            }
        }
        val body = compose.onNodeWithTag("scroll-body")
        val dockTop = tab("Home").fetchSemanticsNode().boundsInRoot.top
        assertTrue(body.fetchSemanticsNode().boundsInRoot.bottom > dockTop)
        val idleInset = inset
        compose.runOnIdle { playing.value = true }
        body.performScrollToIndex(19)
        val playerTop = compose.onNodeWithTag("mini").fetchSemanticsNode().boundsInRoot.top
        val lastItem = compose.onNodeWithText("Episode 20").assertIsDisplayed().fetchSemanticsNode()
        assertTrue("Last row bottom ${lastItem.boundsInRoot.bottom} should clear player top $playerTop",
            lastItem.boundsInRoot.bottom < playerTop)
        compose.runOnIdle { assertEquals(70f, (inset - idleInset).value, 0.5f) }
    }

    @Test fun detailNoticeClearsTheMiniPlayerAndCanBeDismissed() {
        val message = "Couldn’t save changes. Try again."
        val notice = mutableStateOf<String?>(message)
        compose.setContent {
            FinboyTheme {
                AppShellContent(
                    AppRoute.HOME, "Fin", "Direct", offline = false, showingDetail = true,
                    miniPlayer = { Box(Modifier.fillMaxWidth().height(62.dp).testTag("mini")) },
                ) {
                    ItemDetailContent(
                        ItemDetailUiState(message = notice.value),
                        ItemDetailCallbacks(onDismissMessage = { notice.value = null }),
                    )
                }
            }
        }
        val mini = compose.onNodeWithTag("mini").fetchSemanticsNode().boundsInRoot
        val dismiss = compose.onNodeWithText("Dismiss").assertIsDisplayed()
        assertTrue(dismiss.fetchSemanticsNode().boundsInRoot.bottom < mini.top)
        dismiss.performTouchInput { click() }
        compose.onNodeWithText(message).assertDoesNotExist()
    }

    @Test fun iconOnlyTabsKeepTheirNamesAndTouchTargetsAtLargeFontScale() {
        val server = "A very long server name shared with the whole family"
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                FinboyTheme {
                    AppShellContent(AppRoute.HOME, server, "Direct", offline = false) {}
                }
            }
        }
        for (label in listOf("Home", "Library", "Requests", "Downloads", "Search")) {
            compose.onNode(hasContentDescription(label) and isSelectable()).assertHasClickAction()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        val layout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(server).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertEquals(1, layout.single().lineCount)
        assertTrue(layout.single().isLineEllipsized(0))
    }

    @Test fun offlineBannerTakesPriorityAndTheVerifiedUpdateIsActionableOnDownloads() {
        val update = UpdateUiState(
            installedVersionName = "0.3.0",
            installedVersionCode = 3,
            status = UpdateStatus.ReadyToInstall(UpdateFeed(4, "0.4.0", "a".repeat(64), "/downloads/Finboy.apk")),
        )
        var installed = false
        val selected = mutableStateOf(AppRoute.HOME)
        compose.setContent {
            FinboyTheme {
                AppShellContent(
                    selected.value, "Fin", "Offline", offline = true,
                    actions = AppRouteActions(onSelectRoute = { selected.value = it }),
                    updateAvailable = true,
                    updateBanner = { modifier ->
                        UpdateBanner(update, onDownload = {}, onInstall = { installed = true }, onDismiss = {}, modifier = modifier)
                    },
                ) {}
            }
        }

        compose.onNodeWithText("Offline mode").assertIsDisplayed()
        compose.onNodeWithText("Update ready").assertDoesNotExist()
        compose.onNodeWithContentDescription("Open Downloads").performClick()
        compose.onNodeWithText("Offline mode").assertDoesNotExist()
        compose.onNodeWithText("Update ready").assertIsDisplayed()
        compose.onNodeWithText("Install").performClick()
        compose.runOnIdle { assertTrue(installed) }
    }

    @Test fun requestsTabDoesNotClaimOfflineWhenOnlyJellyfinIsUnreachable() {
        val selected = mutableStateOf(AppRoute.HOME)
        val deviceOffline = mutableStateOf(false)
        var retries = 0
        compose.setContent {
            FinboyTheme {
                AppShellContent(
                    selected = selected.value,
                    serverName = "Fin",
                    routeLabel = "Offline",
                    offline = true,
                    requestsOffline = deviceOffline.value,
                    actions = AppRouteActions(
                        onSelectRoute = { selected.value = it },
                        onRefresh = { retries++ },
                    ),
                ) {}
            }
        }

        compose.onNodeWithText("Offline mode").assertIsDisplayed()
        compose.runOnIdle { selected.value = AppRoute.REQUESTS }
        compose.onNodeWithText("Offline mode").assertDoesNotExist()
        compose.onNodeWithText("No internet connection").assertDoesNotExist()

        compose.runOnIdle { deviceOffline.value = true }
        compose.onNodeWithText("No internet connection").assertIsDisplayed()
        compose.onNodeWithContentDescription("Open Downloads").assertDoesNotExist()
        compose.onNodeWithText("Retry").performClick()
        compose.runOnIdle {
            assertEquals(1, retries)
            assertEquals(AppRoute.REQUESTS, selected.value)
        }
    }

    @Test fun nestedDetailsRestoreAndPopUntilAnExplicitDestinationReplacesThem() {
        val link = mutableStateOf<PendingDeepLink?>(null)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            FinboyTheme {
                AccountUiState("owner") {
                    AccountNavigation("owner", "Fin", RouteState(), deepLink = link.value,
                        consumeDeepLink = { link.value = null; true },
                        routeContent = { route, actions ->
                            Button({ actions.onOpenItem("series") }) { Text("Open series from ${route.title}") }
                        },
                        itemContent = { id, actions, back ->
                            if (id == "series") {
                                Column {
                                    Button({ actions.onOpenItem("episode") }) { Text("Open episode") }
                                    Button({ actions.onSelectRoute(AppRoute.LIBRARY) }) { Text("Return to library") }
                                }
                            } else {
                                Button(back) { Text("Back from $id") }
                            }
                        },
                    )
                }
            }
        }
        tab("Search").performClick()
        compose.onNodeWithText("Open series from Search").performClick()
        compose.onNodeWithText("Open episode").performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Back from episode").performClick()
        compose.onNodeWithText("Open episode").performClick()
        pressBack()
        compose.onNodeWithText("Open episode").assertIsDisplayed()
        pressBack()
        compose.onNodeWithText("Open series from Search").performClick()
        compose.onNodeWithText("Open episode").performClick()
        compose.runOnIdle {
            link.value = PendingDeepLink("finboy://item/movie", FinboyDeepLinks.Destination.Item("movie"), "owner")
        }
        compose.onNodeWithText("Back from movie").performClick()
        compose.onNodeWithText("Open series from Search").performClick()
        tab("Library").assertDoesNotExist()
        compose.onNodeWithText("Return to library").performClick()
        tab("Library").assertIsSelected()
        compose.onNodeWithText("Open series from Library").assertIsDisplayed()
    }

    @Test fun restoredItemReturnsToItsOriginalBrowseState() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            FinboyTheme {
                AccountNavigation("owner", "Fin", RouteState(), routeContent = { route, actions ->
                    var filter by rememberSaveable { mutableStateOf("All") }
                    Button(onClick = { filter = "Movies"; actions.onOpenItem("film") }) {
                        Text("${route.title} filter $filter")
                    }
                }, itemContent = { id, _, back -> Button(onClick = back) { Text("Close $id") } })
            }
        }
        tab("Search").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Search filter All").performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Close film").performClick()
        tab("Search").assertIsSelected()
        compose.onNodeWithText("Search filter Movies").assertIsDisplayed()
        tab("Library").performClick()
        restoration.emulateSavedInstanceStateRestore()
        tab("Search").performClick()
        compose.onNodeWithText("Search filter Movies").assertIsDisplayed()
    }

    @Test fun firstOfflineResultOpensDownloadsOnlyOnceForUntouchedNavigation() {
        val startupRoute = mutableStateOf<AppRoute?>(null)
        compose.setContent {
            FinboyTheme {
                AccountNavigation("owner", "Fin", RouteState(), startupRoute = startupRoute.value,
                    routeContent = { _, _ -> }, itemContent = { _, _, _ -> })
            }
        }
        tab("Home").assertIsSelected()
        compose.runOnIdle { startupRoute.value = AppRoute.DOWNLOADS }
        tab("Downloads").assertIsSelected()
        pressBack()
        tab("Home").assertIsSelected()
    }

    @Test fun delayedOfflineResultRespectsRestorationAndExplicitTabSelection() {
        val startupRoute = mutableStateOf<AppRoute?>(null)
        val owner = mutableStateOf("owner-A")
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            FinboyTheme {
                AccountNavigation(owner.value, "Fin", RouteState(), startupRoute = startupRoute.value,
                    routeContent = { _, _ -> }, itemContent = { _, _, _ -> })
            }
        }
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle { startupRoute.value = AppRoute.DOWNLOADS }
        tab("Home").assertIsSelected()

        compose.runOnIdle { owner.value = "owner-B"; startupRoute.value = null }
        tab("Search").performClick()
        compose.runOnIdle { startupRoute.value = AppRoute.DOWNLOADS }
        tab("Search").assertIsSelected()
    }

    @Test fun restoringAPendingDeepLinkRequiresItsOriginalOwner() {
        val saved = Bundle().apply { putString("pendingLinkUri", "finboy://item/film") }
        assertNull(MainActivity.restoredPendingLink(saved))
        saved.putString("pendingLinkOwner", "owner-A")
        val link = requireNotNull(MainActivity.restoredPendingLink(saved))
        assertEquals("owner-A", link.accountKey)
        assertEquals(FinboyDeepLinks.Destination.Item("film"), link.destination)
    }

    @Test fun aDeepLinkTargetsItsOwnerAndTakesPrecedenceOverOfflineStartup() {
        val link = mutableStateOf<PendingDeepLink?>(PendingDeepLink("finboy://item/film",
            FinboyDeepLinks.Destination.Item("film"), "owner-A"))
        val owner = mutableStateOf("owner-B")
        compose.setContent {
            FinboyTheme {
                AccountNavigation(owner.value, "Fin", RouteState(),
                    startupRoute = AppRoute.DOWNLOADS, deepLink = link.value,
                    consumeDeepLink = { link.value = null; true },
                    routeContent = { _, _ -> }, itemContent = { id, _, _ -> Text("Detail $id") },
                )
            }
        }
        tab("Downloads").assertIsSelected()
        compose.onNodeWithText("Detail film").assertDoesNotExist()

        compose.runOnIdle { owner.value = "owner-A" }
        compose.onNodeWithText("Detail film").assertIsDisplayed()
        pressBack()
        tab("Home").assertIsSelected()
        compose.onNodeWithText("Detail film").assertDoesNotExist()
    }

    private fun tab(title: String) = compose.onNode(hasText(title) and isSelectable())

    private fun pressBack() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }
}
