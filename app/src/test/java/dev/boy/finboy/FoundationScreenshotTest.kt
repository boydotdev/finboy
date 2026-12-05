package dev.boy.finboy

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.boy.finboy.auth.*
import dev.boy.finboy.browse.BrowseFixtures
import dev.boy.finboy.browse.HomeCallbacks
import dev.boy.finboy.browse.HomeContent
import dev.boy.finboy.browse.RoutePill
import dev.boy.finboy.browse.homeUiState
import dev.boy.finboy.app.*
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.AudioNowPlaying
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.ui.*
import dev.boy.finboy.core.ui.jelly.*
import dev.boy.finboy.player.AudioBarActions
import dev.boy.finboy.player.MiniPlayerBarContent
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoundationScreenshotTest(private val dark: Boolean, private val scale: Float) {
 companion object {
  @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
  fun parameters() = listOf(arrayOf<Any>(true, 1f), arrayOf<Any>(false, 1f), arrayOf<Any>(true, 2f), arrayOf<Any>(false, 2f))
 }
 @get:Rule val compose = createComposeRule()
 private var originalScale = 1f
 @Before fun setup() { originalScale = RuntimeEnvironment.getFontScale(); RuntimeEnvironment.setFontScale(scale) }
 @After fun teardown() { RuntimeEnvironment.setFontScale(originalScale) }
 private fun render(
  name: String,
  scrollTo: String? = null,
  settle: Long = 400,
  dockPose: DockPose? = null,
  field: JellyField = JellyField.fixed(),
  content: @Composable () -> Unit,
 ) {
  compose.setContent {
   val density = LocalDensity.current
   CompositionLocalProvider(
    LocalDensity provides Density(density.density, scale),
    LocalDockPose provides dockPose,
   ) {
    FinboyTheme(dark) {
     if (name.startsWith("shell-")) ShellTank(field, content = content) else content()
    }
   }
  }
  if (scrollTo != null) compose.onNodeWithText(scrollTo).performScrollTo().assertIsDisplayed()
  compose.mainClock.advanceTimeBy(settle)
  if (name.startsWith("shell-") && scale == 2f) compose.onNodeWithContentDescription("Downloads").assertIsDisplayed().assertHasClickAction()
  compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name-${if (dark) "dark" else "light"}-${if (scale == 2f) "2x" else "1x"}.png")
 }
 @Test fun serverSetup() = render("auth-server") { ServerSetupContent(AuthUiState(serverUrl = EXAMPLE_SERVER)) }
 @Test fun addAccount() = render("auth-add-account") { AuthContent(AuthUiState(), onCancel = {}) }
 @Test fun serverDirect() = render("auth-direct", if (scale == 2f) "Use username & password" else "Hide local URL") { ServerSetupContent(AuthUiState(serverUrl = EXAMPLE_SERVER, directUrl = EXAMPLE_DIRECT, directExpanded = true)) }
 @Test fun serverError() = render("auth-server-error", if (scale == 2f) "Use username & password" else "We couldn’t reach your server. Check your connection and try again.") { ServerSetupContent(AuthUiState(serverUrl = EXAMPLE_SERVER, error = "We couldn’t reach your server. Check your connection and try again.")) }
 @Test fun password() = render("auth-password", if (scale == 2f) "Sign in" else null) { PasswordSignInContent(AuthUiState(step = AuthStep.PASSWORD, serverUrl = EXAMPLE_SERVER, serverName = "Fin", username = "movie-lover", password = "example-only")) }
 @Test fun passwordError() = render("auth-password-error", if (scale == 2f) "Try Quick Connect instead" else "Sign-in wasn’t accepted. Check your username and password, then try again.") { PasswordSignInContent(AuthUiState(step = AuthStep.PASSWORD, serverUrl = EXAMPLE_SERVER, serverName = "Fin", username = "movie-lover", password = "example-only", error = "Sign-in wasn’t accepted. Check your username and password, then try again.")) }
 @Test fun quickConnect() = render("auth-quick", "Waiting for approval") { QuickConnectContent(AuthUiState(step = AuthStep.QUICK_CONNECT, serverName = "Fin", quickConnectCode = "842613")) }
 @Test
 @Config(qualifiers = "w360dp-h780dp-420dpi")
 fun quickConnectNarrow() {
  render("auth-quick-360dp", "Waiting for approval", settle = 850) {
   QuickConnectContent(AuthUiState(step = AuthStep.QUICK_CONNECT, serverName = "Fin", quickConnectCode = "842613"))
  }
  compose.onNodeWithContentDescription("Sign-in code 8 4 2 6 1 3").assertIsDisplayed().performClick()
  compose.onNodeWithText("Copied").assertIsDisplayed()
 }
 @Test fun quickConnectExpired() = render("auth-quick-expired", if (scale == 2f) "Use username & password instead" else "Get a new code") { QuickConnectContent(AuthUiState(step = AuthStep.QUICK_CONNECT, serverName = "Fin", quickConnectCode = "842613", expired = true)) }
 @Test fun startupFailure() = render("app-startup-error") { AppLoadingContent(failed = true) }
 @Test fun startup() = render("app-startup") { AppLoadingContent() }
 @Test fun shellStorageError() = render("shell-storage-error") {
  AppShellContent(AppRoute.HOME, "Fin", "Remote", false, storageError = "Your playback is saved. We couldn’t update the library cache. Check available storage, then try again.") { ContinueWatchingHeading() }
 }
 @Test fun shellOffline() {
  var retries = 0
  var destination: AppRoute? = null
  render("shell-offline") {
   AppShellContent(AppRoute.HOME, "Fin", "Offline", true,
    actions = AppRouteActions(onRefresh = { retries++ }, onSelectRoute = { destination = it })) { ContinueWatchingHeading() }
  }
  val actions = listOf(
   "Retry" to compose.onNodeWithText("Retry"),
   "Downloads" to compose.onNodeWithContentDescription("Open Downloads"),
  )
  for ((label, button) in actions) {
   button.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
   val layouts = mutableListOf<TextLayoutResult>()
   val textNode = if (label == "Downloads") {
    compose.onNode(hasText(label) and hasParent(hasContentDescription("Open Downloads")), useUnmergedTree = true)
   } else {
    compose.onNodeWithText(label, useUnmergedTree = true)
   }
   textNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
   val layout = layouts.single()
   // String text semantics rebuilds the paragraph at the parent constraint width.
   Assert.assertEquals("$label must fit on one line", label.length, layout.getLineEnd(0, visibleEnd = true))
   Assert.assertTrue(
    "$label must fit its measured text bounds",
    layout.getLineLeft(0) >= 0f && layout.getLineRight(0) <= layout.size.width &&
     layout.getLineTop(0) >= 0f && layout.getLineBottom(0) <= layout.size.height,
   )
  }
  compose.onNodeWithText("Retry").performClick()
  Assert.assertEquals(1, retries)
  Assert.assertNull(destination)
  compose.onNodeWithContentDescription("Open Downloads").performClick()
  Assert.assertEquals(AppRoute.DOWNLOADS, destination)
 }
 @Test fun shellOnlineHome() {
  render("shell-online-home") {
   AppShellContent(AppRoute.HOME, "Fin", "Remote", offline = false, downloadCount = 3) { RecentlyAddedHeading() }
  }
  compose.onNodeWithContentDescription("Settings").assertIsDisplayed().assertHasClickAction()
  for (tab in listOf("Home", "Library", "Requests", "Downloads", "Search")) {
   val node = if (scale == 2f) compose.onNodeWithContentDescription(tab) else compose.onNodeWithText(tab)
   node.assertIsDisplayed().assertHasClickAction()
  }
 }
 @Test fun shellDockStretched() = render("shell-dock-stretched", dockPose = DockPose(0.12f, 1.20f)) {
  AppShellContent(AppRoute.LIBRARY, "Fin", "Direct", offline = false, downloadCount = 12) {
   PreviewShelves()
  }
 }
 @Test fun shellInjectedTilt() = render(
  "shell-tilt", field = JellyField.fixed(tilt = Offset(0.9f, -0.7f), slosh = Offset(0.45f, -0.3f)),
 ) {
  AppShellContent(AppRoute.HOME, "Fin", "Direct", offline = false, downloadCount = 12, updateAvailable = true) {
   PreviewShelves()
  }
 }
 @Test fun shellSettings() = render("shell-settings") {
  AppShellContent(AppRoute.SETTINGS, "Fin", "Direct", offline = false) {}
 }
 @Composable
 private fun PreviewShelves() {
  val home = BrowseFixtures.home
  HomeContent(homeUiState(home, home.accountKey, "Fin", RoutePill.DIRECT, DownloadSnapshot(), showStatusHeader = false), HomeCallbacks())
 }
 private val nowPlaying = AudioNowPlaying(
   item = MediaItem(id = "night-set", name = "Night Set", type = "Audio", artists = listOf("Finboy Sessions")),
   isPlaying = true,
   positionMs = 240_000,
   durationMs = 720_000,
  )
 @Test fun shellMiniPlayer() {
  render("shell-miniplayer") {
   AppShellContent(
    AppRoute.HOME, "Fin", "Remote", offline = false,
    miniPlayer = { MiniPlayerBarContent(nowPlaying, buffering = false, nowMillis = 0L, actions = AudioBarActions()) },
   ) { RecentlyAddedHeading() }
  }
  compose.onNodeWithText("Night Set").assertIsDisplayed()
  compose.onNodeWithContentDescription("Pause").assertIsDisplayed().assertHasClickAction()
 }
 @Test fun shellPlaybackError() {
  val message = "Couldn’t start audio playback. Try again."
  render("shell-playback-error") {
   val host = remember { SnackbarHostState() }
   LaunchedEffect(host) { host.showSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Indefinite) }
   AppShellContent(AppRoute.HOME, "Fin", "Remote", offline = false,
    miniPlayer = { MiniPlayerBarContent(nowPlaying, buffering = false, nowMillis = 0L, actions = AudioBarActions()) },
    snackbarHostState = host,
   ) { RecentlyAddedHeading() }
  }
  val notice = compose.onNodeWithText(message).assertIsDisplayed().fetchSemanticsNode()
  val player = compose.onNodeWithText("Night Set").assertIsDisplayed().fetchSemanticsNode()
  Assert.assertTrue(notice.boundsInRoot.bottom <= player.boundsInRoot.top)
 }
 @OptIn(ExperimentalLayoutApi::class)
 @Test fun components() = render("core-components") {
  CoreScene {
   Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text("Your library, ready.", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
    FinboyBrandMark(size = 40.dp)
   }
   FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    RouteBadge("Direct", direct = true)
    RouteBadge("Offline", offline = true)
    FinboyStatusPill("Available", FinboyTheme.colors.accentSuccess, icon = FinboyIconKind.CHECK_CIRCLE)
    FinboyMetaPill("HEVC")
   }
   val searchFocus = remember { FocusRequester() }
   FinboySearchBar("Dune", {}, "Search library", Modifier.focusRequester(searchFocus))
   LaunchedEffect(Unit) { searchFocus.requestFocus() }
   FinboySectionLabel("Download quality", actionLabel = "See all", onAction = {})
   Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    FinboyOptionRow(title = "Compact · 480p", detail = "~620 MB", selected = true, onClick = {})
    FinboyOptionRow(title = "Balanced · 720p", detail = "~1.1 GB", selected = false, onClick = {})
   }
   FinboySurfaceCard(onClick = {}) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
     Text("Device storage", style = MaterialTheme.typography.titleLarge)
     StorageBar(18_000_000_000L, 36_000_000_000L, 80_000_000_000L, showLegend = true)
    }
   }
   LoadingState("Refreshing your library")
  }
 }

 @Test fun componentStates() = render("core-components-states") {
  CoreScene {
   FinboyEmptyState(
    title = "No downloads yet",
    message = "Download a title to watch it offline.",
    icon = FinboyIconKind.DOWNLOADS,
    actionLabel = "Browse library",
    onAction = {},
   )
   ErrorState("We couldn’t reach your library. Check your connection and try again.", actionLabel = "Retry")
   ErrorState("Couldn’t check storage.", compact = true, actionLabel = "Retry")
  }
 }

 @Test fun componentBanners() = render("core-components-banners") {
  CoreScene {
   Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
   ) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
     FinboyBrandMark(size = 28.dp)
     Text("Finboy", style = MaterialTheme.typography.titleLarge)
    }
    RouteBadge("Remote")
   }
   FinboyStripBanner(
    title = "Offline mode",
    supporting = "Saved library stays available",
    accentColor = FinboyTheme.colors.routeOffline,
    icon = FinboyIconKind.OFFLINE,
    actionLabel = "Downloads",
    onAction = {},
    secondaryActionLabel = "Retry",
    onSecondaryAction = {},
   )
   FinboyBanner(
    title = "A new version is ready",
    message = "Install the update to keep your downloads running smoothly.",
    accentColor = MaterialTheme.colorScheme.primary,
    icon = FinboyIconKind.UPDATE,
    actionLabel = "Install update",
    onAction = {},
    secondaryActionLabel = "Later",
    onSecondaryAction = {},
    onDismiss = {},
   )
   Box(
    Modifier.fillMaxWidth().background(
     Brush.horizontalGradient(listOf(FinboyTheme.colors.liquidStart, FinboyTheme.colors.liquidEnd)),
     FinboyShapes.poster,
    ).padding(16.dp),
   ) {
    FinboyCardBadge("Downloaded", FinboyTheme.colors.accentSuccess)
    FinboyCardBadge(
     "Downloaded", FinboyTheme.colors.accentSuccess, modifier = Modifier.align(Alignment.CenterEnd).width(32.dp),
    )
   }
   FinboySurfaceCard(contentPadding = PaddingValues(0.dp)) {
    FinboyPreferenceRow(
     title = "Default quality", subtitle = "Applies to new downloads", value = "Balanced",
     icon = FinboyIconKind.SETTINGS, onClick = {},
    )
   }
  }
 }

 @Test fun componentInputs() = render("core-components-inputs") {
  CoreScene {
   Text("Sign in to your server", style = MaterialTheme.typography.headlineMedium)
   val fieldFocus = remember { FocusRequester() }
   JellyTextField(
    value = "finboy",
    onValueChange = {},
    modifier = Modifier.fillMaxWidth().focusRequester(fieldFocus),
    label = { Text("Username") },
    leadingIcon = { FinboyIcon(FinboyIconKind.SETTINGS) },
    singleLine = true,
   )
   LaunchedEffect(Unit) { fieldFocus.requestFocus() }
   JellyTextField(
    value = "",
    onValueChange = {},
    modifier = Modifier.fillMaxWidth(),
    label = { Text("Server URL") },
    placeholder = { Text("https://your-server.com") },
    supportingText = { Text("Enter a valid server address.") },
    isError = true,
    singleLine = true,
   )
   JellyDivider()
   Row(verticalAlignment = Alignment.CenterVertically) {
    JellyCheckbox(checked = true, onCheckedChange = {})
    Text("Remember this device")
   }
   Row(verticalAlignment = Alignment.CenterVertically) {
    JellyCheckbox(checked = false, onCheckedChange = {})
    Text("Connect automatically")
   }
   JellySnackbar(
    object : SnackbarData {
     override val visuals = object : SnackbarVisuals {
      override val message = "Download removed"
      override val actionLabel = "Undo"
      override val withDismissAction = true
      override val duration = SnackbarDuration.Short
     }
     override fun dismiss() = Unit
     override fun performAction() = Unit
    },
   )
  }
 }

 @Test fun componentFeedback() {
  compose.mainClock.autoAdvance = false
  render("core-components-feedback", settle = 1_350) {
   CoreScene {
    Text("Syncing your library", style = MaterialTheme.typography.headlineMedium)
    Row(
     Modifier.fillMaxWidth(),
     horizontalArrangement = Arrangement.spacedBy(16.dp),
     verticalAlignment = Alignment.CenterVertically,
    ) {
     JellyProgressRing({ 0.68f }, size = 32.dp)
     JellyProgressRing({ null }, tone = LiquidTone.Transfer, size = 32.dp)
     LoadingState("Checking for updates")
    }
    FinboyShimmerScope {
     FinboySurfaceCard {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
       FinboyShimmerBox(Modifier.fillMaxWidth().height(76.dp))
       FinboyShimmerBox(Modifier.fillMaxWidth(0.68f).height(14.dp), FinboyShapes.pill)
       FinboyShimmerBox(Modifier.fillMaxWidth(0.44f).height(10.dp), FinboyShapes.pill)
      }
     }
    }
    FinboySurfaceCard {
     FinboyRefreshBox(refreshing = true, onRefresh = {}, modifier = Modifier.fillMaxWidth().height(110.dp)) {
      Text("Library", Modifier.alignAtBottom(), style = MaterialTheme.typography.titleMedium)
     }
    }
    FinboyTheme(darkTheme = dark, reduceMotion = true) {
     FinboySurfaceCard {
      FinboyRefreshBox(refreshing = true, onRefresh = {}, modifier = Modifier.fillMaxWidth().height(92.dp)) {
       Text("Library", Modifier.alignAtBottom(), style = MaterialTheme.typography.titleMedium)
      }
     }
    }
   }
  }
 }

 @Test fun componentDialog() = renderCoreWindow("dialog") {
  JellyDialog(
   onDismissRequest = {},
   title = { Text("Remove download?") },
   text = { Text("You can download this title again from your library.") },
   icon = { FinboyIcon(FinboyIconKind.DELETE) },
   dismissButton = { JellyButton("Keep download", {}, style = JellyButtonStyle.Ghost) },
   confirmButton = { JellyButton("Remove download", {}, style = JellyButtonStyle.Danger) },
   maxContentHeight = 120.dp,
  )
 }

 @OptIn(ExperimentalMaterial3Api::class)
 @Test fun componentSheet() = renderCoreWindow("sheet") {
  FinboyModalSheet(onDismissRequest = {}) {
   Column(
    Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
   ) {
    FinboySectionLabel("Audio track")
    FinboyOptionRow("Original", selected = true, onClick = {}, detail = "English · Stereo")
    FinboyOptionRow("Audio description", selected = false, onClick = {}, detail = "English · Stereo")
   }
  }
 }

 @Test fun componentMenu() = renderCoreWindow("menu") {
  CoreScene {
   FinboySectionLabel("Downloaded titles")
   Box {
    JellyButton("Sort by", {}, style = JellyButtonStyle.Tonal, trailingIcon = FinboyIconKind.CHEVRON_DOWN)
    JellyMenu(expanded = true, onDismissRequest = {}) {
     JellyMenuItem(text = { Text("Recently downloaded") }, selected = true, onClick = {})
     JellyMenuItem(text = { Text("Title") }, selected = false, onClick = {})
     JellyMenuItem(text = { Text("File size") }, selected = false, onClick = {})
    }
   }
  }
 }

 @OptIn(ExperimentalRoborazziApi::class)
 private fun renderCoreWindow(name: String, content: @Composable () -> Unit) {
  compose.setContent {
   FinboyTheme(dark) {
    Box(Modifier.fillMaxSize()) {
     JellyBackdrop(Modifier.matchParentSize())
     content()
    }
   }
  }
  compose.mainClock.advanceTimeBy(800)
  compose.waitForIdle()
  captureScreenRoboImage("build/outputs/roborazzi/core-components-$name-${if (dark) "dark" else "light"}-${if (scale == 2f) "2x" else "1x"}.png")
 }

}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CoreScene(content: @Composable ColumnScope.() -> Unit) {
 Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
  JellyBackdrop(Modifier.matchParentSize())
  Column(
   Modifier.widthIn(max = 360.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
   verticalArrangement = Arrangement.spacedBy(16.dp),
   content = content,
  )
 }
}

private fun Modifier.alignAtBottom(): Modifier = fillMaxSize().wrapContentSize(Alignment.BottomStart)

@Composable
private fun RecentlyAddedHeading() {
 Text("Recently Added", Modifier.padding(24.dp), style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun ContinueWatchingHeading() {
 Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
  Text("Home", style = MaterialTheme.typography.headlineLarge)
  Text("Continue Watching", style = MaterialTheme.typography.titleMedium)
 }
}
