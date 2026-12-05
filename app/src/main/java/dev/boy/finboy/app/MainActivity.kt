package dev.boy.finboy.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import dev.boy.finboy.core.api.RouteState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.boy.finboy.auth.AuthScreen
import dev.boy.finboy.browse.HomeScreen
import dev.boy.finboy.browse.ItemDetailScreen
import dev.boy.finboy.browse.LibraryScreen
import dev.boy.finboy.browse.SearchScreen
import dev.boy.finboy.browse.rememberBrowseSession
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.ThemeMode
import dev.boy.finboy.core.data.VideoTrackSelection
import dev.boy.finboy.core.ui.*
import dev.boy.finboy.core.ui.jelly.JellyDialog
import dev.boy.finboy.core.ui.jelly.JellyLoader
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.JellySnackbar
import dev.boy.finboy.core.ui.jelly.LocalJellyHaze
import dev.boy.finboy.core.ui.jelly.LocalJellyMotionLevel
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import dev.boy.finboy.core.ui.jelly.LocalJellyShellStrip
import dev.boy.finboy.core.ui.jelly.jellyHazeSource
import dev.boy.finboy.downloads.ui.DownloadsScreen
import dev.boy.finboy.player.MiniPlayerBar
import dev.boy.finboy.requests.RequestsScreen
import dev.boy.finboy.settings.SettingsScreen
import dev.boy.finboy.update.UpdateBanner
import dev.boy.finboy.update.UpdateStatus
import dev.boy.finboy.update.WhatsNewDialog
import dev.boy.finboy.update.rememberUpdateInstallAction

class MainActivity : ComponentActivity() {
 private var pendingLink by mutableStateOf<PendingDeepLink?>(null)

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  if (savedInstanceState == null) receiveDeepLink(intent)
  else pendingLink = restoredPendingLink(savedInstanceState)
  enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
  window.isNavigationBarContrastEnforced = false
  setContent {
   ContainerHost(load = {
    ProcessAppContainer.get(applicationContext).also {
     it.updateRepository.prepareForUi()
     bindPendingLink()
    }
   }) { container ->
    RequestDownloadNotifications(container)
    FinboyApp(container, deepLink = pendingLink, consumeDeepLink = ::consumeDeepLink)
   }
  }
 }

 override fun onNewIntent(intent: Intent) {
  super.onNewIntent(intent)
  setIntent(intent)
  receiveDeepLink(intent)
 }

 override fun onSaveInstanceState(outState: Bundle) {
  super.onSaveInstanceState(outState)
  pendingLink?.let {
   outState.putString(LINK_URI, it.uri)
   outState.putString(LINK_OWNER, it.accountKey)
  }
 }

 private fun receiveDeepLink(intent: Intent?) {
  if (intent?.action != Intent.ACTION_VIEW) return
  val uri = intent.dataString ?: return
  val destination = FinboyDeepLinks.parse(uri) ?: return
  pendingLink = PendingDeepLink(uri, destination)
  bindPendingLink()
 }

 private fun bindPendingLink() {
  val container = ProcessAppContainer.current ?: return
  val link = pendingLink ?: return
  val owner = container.auth.session.value?.accountKey
  pendingLink = if (owner != null && (link.accountKey == null || link.accountKey == owner)) {
   PendingDeepLink(link.uri, link.destination, owner)
  } else null
 }

 private fun consumeDeepLink(link: PendingDeepLink): Boolean {
  if (pendingLink !== link) return false
  pendingLink = null
  return link.accountKey != null && ProcessAppContainer.current?.auth?.session?.value?.accountKey == link.accountKey
 }

 internal companion object {
  private const val LINK_URI = "pendingLinkUri"
  private const val LINK_OWNER = "pendingLinkOwner"

  fun restoredPendingLink(state: Bundle): PendingDeepLink? {
   val uri = state.getString(LINK_URI) ?: return null
   val owner = state.getString(LINK_OWNER)?.takeIf(String::isNotBlank) ?: return null
   return FinboyDeepLinks.parse(uri)?.let { PendingDeepLink(uri, it, owner) }
  }
 }

 @Composable private fun RequestDownloadNotifications(container: AppContainer) {
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
  val permission = Manifest.permission.POST_NOTIFICATIONS
  val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
   if (granted) ProcessAppContainer.refreshDownloadNotifications()
  }
  val pending by remember(container) {
   container.downloads.snapshot.map { it.queued.isNotEmpty() || it.active.isNotEmpty() || it.paused.isNotEmpty() }
    .distinctUntilChanged()
  }.collectAsStateWithLifecycle(initialValue = false)
  LaunchedEffect(pending) {
   if (pending && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
    requestDownloadPermissionOnce({ getPreferences(Context.MODE_PRIVATE) }) { launcher.launch(permission) }
   }
  }
 }
}

private val downloadPermissionMutex = Mutex()

internal suspend fun requestDownloadPermissionOnce(preferences: () -> SharedPreferences, launch: () -> Unit) = downloadPermissionMutex.withLock {
 val key = "downloadNotificationPermissionRequested"
 val store = withContext(Dispatchers.IO) { preferences().takeUnless { it.getBoolean(key, false) } } ?: return@withLock
 launch()
 withContext(NonCancellable + Dispatchers.IO) { store.edit().putBoolean(key, true).apply() }
}

enum class AppRoute(val title: String, val icon: FinboyIconKind) {
 HOME("Home", FinboyIconKind.HOME),
 LIBRARY("Library", FinboyIconKind.LIBRARY),
 REQUESTS("Requests", FinboyIconKind.REQUESTS),
 DOWNLOADS("Downloads", FinboyIconKind.DOWNLOADS),
 SEARCH("Search", FinboyIconKind.SEARCH),
 SETTINGS("Settings", FinboyIconKind.SETTINGS),
}

/** Feature route callbacks are the integration seam. State remains repository-owned. */
data class AppRouteActions(
 val onSelectRoute: (AppRoute) -> Unit = {},
 val onOpenItem: (String) -> Unit = {},
 val onPlayVideo: (String, Long?) -> Unit = { _, _ -> },
 val onPlayAudio: (String) -> Unit = {},
 val onRefresh: () -> Unit = {},
 val onPlayVideoWithTracks: (String, Long?, VideoTrackSelection?) -> Unit = { id, startMs, _ -> onPlayVideo(id, startMs) },
 val onAddAccount: () -> Unit = {},
 val onPlayAudioFrom: (String, Long?) -> Unit = { id, _ -> onPlayAudio(id) },
)

@Composable internal fun FinboyApp(
 container: AppContainer,
 routeContent: (@Composable (AppRoute, AppRouteActions) -> Unit)? = null,
 itemContent: (@Composable (String, AppRouteActions, () -> Unit) -> Unit)? = null,
 settingsContent: (@Composable (AppRouteActions) -> Unit)? = null,
 deepLink: PendingDeepLink? = null,
 consumeDeepLink: (PendingDeepLink) -> Boolean = { false },
 requestsContent: (@Composable (AppRouteActions) -> Unit)? = null,
) {
 val settings by container.settings.settings.collectAsStateWithLifecycle()
 val session by container.auth.session.collectAsStateWithLifecycle()
 val route by container.auth.routeState.collectAsStateWithLifecycle()
 val cacheError by container.library.cacheStorageError.collectAsStateWithLifecycle()
 val startupRoutes by container.startupRoutes.collectAsStateWithLifecycle()
 val updateRepository = container.updateRepository
 val updateState = updateRepository.state.collectAsStateWithLifecycle().value
 val downloadCount by remember(container) {
  container.downloads.snapshot.map { it.active.size + it.queued.size }.distinctUntilChanged()
 }.collectAsStateWithLifecycle(initialValue = 0)
 val connectivity = remember(container) {
  container.appContext.getSystemService(ConnectivityManager::class.java)
 }
 val deviceOnline by remember(container, connectivity) {
  if (connectivity == null) flowOf(true)
  else defaultNetworkEvents(container.appContext).onStart { emit(Unit) }.map { connectivity.activeNetwork != null }
 }.collectAsStateWithLifecycle(initialValue = connectivity?.activeNetwork != null)
 var addingAccount by rememberSaveable { mutableStateOf(false) }
 val scope = rememberCoroutineScope()
 val context = LocalContext.current
 val requestInstall = rememberUpdateInstallAction(updateRepository)
 val canDismissUpdate = session != null
 val updateBanner: (@Composable (Modifier) -> Unit)? = if (updateState.bannerFeed(canDismissUpdate) != null) {
  { modifier ->
   UpdateBanner(
    updateState,
    onDownload = { scope.launch { updateRepository.downloadManually() } },
    onInstall = requestInstall,
    onDismiss = if (canDismissUpdate) {
     { scope.launch { updateRepository.dismissBanner(updateState) } }
    } else null,
    modifier = modifier,
   )
  }
 } else {
  null
 }
 val ownerKey = session?.accountKey
 val activeUserName = session?.userName
 var jellyseerrReady by remember(container, ownerKey) { mutableStateOf(false) }
 LaunchedEffect(container, ownerKey, activeUserName) {
  container.jellyseerrRepository.setActiveOwner(ownerKey, activeUserName)
  jellyseerrReady = true
  if (ownerKey != null) container.jellyseerrRepository.verifySession()
 }
 LaunchedEffect(session?.accountKey, deepLink) {
  if (deepLink != null && deepLink.accountKey != container.auth.session.value?.accountKey) consumeDeepLink(deepLink)
 }
 val dark = when (settings.theme) { ThemeMode.DARK -> true; ThemeMode.LIGHT -> false; ThemeMode.SYSTEM -> isSystemInDarkTheme() }
 SideEffect {
  (context as? Activity)?.window?.let { window ->
   WindowCompat.getInsetsController(window, window.decorView).apply {
    isAppearanceLightStatusBars = !dark
    isAppearanceLightNavigationBars = !dark
   }
  }
 }
 FinboyTheme(dark, motionLevel = settings.motionLevel, tiltEnabled = settings.tiltEffects) {
  ShellTank(monitorPerformance = true) {
   val signedIn = session
   if (signedIn == null) key("signed-out") {
    SignedOutShellContent(updateBanner = updateBanner) { AuthScreen(container.auth) }
   }
   else AccountUiState(signedIn.accountKey) {
    val browseSession = rememberBrowseSession(signedIn.accountKey)
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(container.playback) {
     container.playback.playbackErrors.collect { message ->
      launch { snackbar.showSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Short) }
     }
    }
    AccountNavigation(signedIn.accountKey, signedIn.server.name, route,
     storageError = cacheError,
     onPlayVideo = container.playback::openVideo, onPlayAudio = container.playback::playAudio,
     onPlayAudioFrom = container.playback::playAudio,
     onPlayVideoWithTracks = { id, startMs, selection -> container.playback.openVideo(id, startMs, selection) },
     onAddAccount = { addingAccount = true }, snackbarHostState = snackbar,
     onRefresh = { scope.launch { container.refreshSession(signedIn.accountKey) } },
     startupRoute = startupRoutes[signedIn.accountKey],
     deepLink = deepLink, consumeDeepLink = consumeDeepLink,
     miniPlayer = { MiniPlayerBar(container.playback, imageLoader = container.imageLoader) },
     downloadCount = downloadCount,
     requestsOffline = !deviceOnline,
     updateAvailable = when (updateState.status) {
      is UpdateStatus.Available, is UpdateStatus.ReadyToInstall, is UpdateStatus.AwaitingConfirmation -> true
      else -> false
     },
     updateBanner = updateBanner,
     routeContent = routeContent ?: { selected, actions ->
      when (selected) {
       AppRoute.HOME -> HomeScreen(container, actions, browseSession, showStatusHeader = false)
       AppRoute.LIBRARY -> LibraryScreen(container, actions, browseSession)
       AppRoute.REQUESTS -> {
        if (requestsContent != null) requestsContent(actions)
        else if (jellyseerrReady) RequestsScreen(
         container = container, owner = signedIn.accountKey, actions = actions,
        )
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
         Row(
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically,
         ) {
          JellyLoader()
          Text("Opening Requests", style = MaterialTheme.typography.bodyMedium)
         }
        }
       }
       AppRoute.DOWNLOADS -> DownloadsScreen(container, actions)
       AppRoute.SEARCH -> SearchScreen(container, actions)
       AppRoute.SETTINGS -> {
        if (settingsContent != null) settingsContent(actions)
        else SettingsScreen(
         container, actions, onInstallUpdate = requestInstall, showTitle = false,
         jellyseerrReady = jellyseerrReady,
        )
       }
      }
     },
     itemContent = itemContent ?: { id, actions, back -> ItemDetailScreen(container, id, actions, back) },
    )
   }
   if (signedIn != null && addingAccount) {
    val close = { addingAccount = false }
    JellyDialog(
     onDismissRequest = close,
     properties = DialogProperties(usePlatformDefaultWidth = false),
     contentPadding = PaddingValues(0.dp),
    ) {
     AuthScreen(container.auth, onAuthenticated = close, onCancel = close)
    }
   }
   updateState.whatsNew?.let { feed ->
    WhatsNewDialog(feed) { scope.launch { updateRepository.dismissWhatsNew() } }
   }
  }
 }
}

/** Use the full account key in the registry as composition keys can have colliding hashes. */
@Composable internal fun AccountUiState(accountKey: String, content: @Composable () -> Unit) {
 key(accountKey) {
  rememberSaveableStateHolder().SaveableStateProvider(accountKey, content)
 }
}

@Composable internal fun SignedOutShellContent(
 updateBanner: (@Composable (Modifier) -> Unit)? = null,
 modifier: Modifier = Modifier,
 content: @Composable () -> Unit,
) {
 val level = LocalJellyMotionLevel.current
 Column(modifier.fillMaxSize().safeDrawingPadding()) {
  Box(Modifier.weight(1f).fillMaxWidth().jellyHazeSource()) {
   CompositionLocalProvider(LocalJellyHaze provides null, content = content)
  }
  AnimatedVisibility(
   visible = updateBanner != null,
   enter = level.stripEnter(),
   exit = level.stripExit(),
  ) {
   CompositionLocalProvider(LocalJellyShellStrip provides true) {
    updateBanner?.invoke(Modifier.padding(horizontal = ShellGutter, vertical = 8.dp))
   }
  }
 }
}

@Composable fun AppShellContent(
 selected: AppRoute,
 serverName: String,
 routeLabel: String,
 offline: Boolean,
 actions: AppRouteActions = AppRouteActions(),
 storageError: String? = null,
 miniPlayer: @Composable () -> Unit = {},
 snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
 showingDetail: Boolean = false,
 onBackFromSettings: () -> Unit = { actions.onSelectRoute(AppRoute.HOME) },
 downloadCount: Int = 0,
 updateAvailable: Boolean = false,
 updateBanner: (@Composable (Modifier) -> Unit)? = null,
 requestsOffline: Boolean = offline,
 content: @Composable () -> Unit,
) {
 val level = LocalJellyMotionLevel.current
 val colors = MaterialTheme.colorScheme
 val extended = FinboyTheme.colors
 Scaffold(
  containerColor = Color.Transparent,
  snackbarHost = {
   SnackbarHost(snackbarHostState) { data ->
    JellySnackbar(data, Modifier.widthIn(max = 480.dp).padding(horizontal = ShellGutter, vertical = 8.dp))
   }
  },
  topBar = {
   if (!showingDetail) ShellTopBar(
    selected, serverName, routeLabel, offline, updateAvailable,
    onBack = onBackFromSettings, onSettings = { actions.onSelectRoute(AppRoute.SETTINGS) },
   )
  },
  bottomBar = {
   ShellBottomDock(miniPlayer) {
    if (!showingDetail) JellyDock(selected, downloadCount, actions.onSelectRoute)
   }
  },
 ) { padding ->
  val layoutDirection = LocalLayoutDirection.current
  val bodyPadding = PaddingValues(
   start = padding.calculateStartPadding(layoutDirection),
   top = if (showingDetail) 0.dp else padding.calculateTopPadding(),
   end = padding.calculateEndPadding(layoutDirection),
  )
  val activeBanner = when {
   showingDetail -> ShellBanner.None
   storageError != null -> ShellBanner.StorageError(storageError)
   selected == AppRoute.REQUESTS && requestsOffline -> ShellBanner.RequestsOffline
   offline && selected != AppRoute.DOWNLOADS && selected != AppRoute.REQUESTS -> ShellBanner.Offline
   selected != AppRoute.SETTINGS && updateBanner != null -> ShellBanner.Update(updateBanner)
   else -> ShellBanner.None
  }
  val bannerTransition = updateTransition(activeBanner, label = "shell banner")
  Column(Modifier.fillMaxSize().padding(bodyPadding).consumeWindowInsets(bodyPadding)) {
   bannerTransition.AnimatedVisibility(
    visible = { it != ShellBanner.None },
    enter = level.stripEnter(),
    exit = level.stripExit(),
   ) {
    val bannerModifier = Modifier.padding(horizontal = ShellGutter, vertical = 8.dp)
    val banner = if (activeBanner == ShellBanner.None && !showingDetail) bannerTransition.currentState else activeBanner
    CompositionLocalProvider(LocalJellyShellStrip provides true) {
     when (banner) {
      ShellBanner.None -> Unit
      is ShellBanner.StorageError -> FinboyStripBanner(
       title = "Storage error",
       supporting = banner.message,
       accentColor = colors.error,
       icon = FinboyIconKind.INFO,
       actionLabel = "Retry",
       actionContentDescription = "Try again",
       onAction = actions.onRefresh,
       politeLiveRegion = true,
       modifier = bannerModifier,
      )
      ShellBanner.Offline -> FinboyStripBanner(
       title = "Offline mode",
       supporting = "Saved library stays available",
       accentColor = extended.routeOffline,
       icon = FinboyIconKind.OFFLINE,
       actionLabel = "Downloads",
       actionContentDescription = "Open Downloads",
       onAction = { actions.onSelectRoute(AppRoute.DOWNLOADS) },
       secondaryActionLabel = "Retry",
       onSecondaryAction = actions.onRefresh,
       modifier = bannerModifier,
      )
      ShellBanner.RequestsOffline -> FinboyStripBanner(
       title = "No internet connection",
       supporting = "Requests needs a connection",
       accentColor = extended.routeOffline,
       icon = FinboyIconKind.CLOUD_OFF,
       actionLabel = "Retry",
       onAction = actions.onRefresh,
       modifier = bannerModifier,
      )
      is ShellBanner.Update -> banner.content(bannerModifier)
     }
    }
   }
   val bottomInset = padding.calculateBottomPadding()
   CompositionLocalProvider(LocalJellyShellBottomInset provides (bottomInset + 8.dp)) {
    Box(
     Modifier.weight(1f).fillMaxWidth()
      .consumeWindowInsets(PaddingValues(bottom = bottomInset))
      .jellyHazeSource(),
    ) {
     // Haze excludes its ancestor source. In-route glass uses its dense fallback fill.
     CompositionLocalProvider(LocalJellyHaze provides null, content = content)
    }
   }
  }
 }
}

private sealed interface ShellBanner {
 data object None : ShellBanner
 data class StorageError(val message: String) : ShellBanner
 data object Offline : ShellBanner
 data object RequestsOffline : ShellBanner
 data class Update(val content: @Composable (Modifier) -> Unit) : ShellBanner
}

internal sealed interface ContainerLoadState {
 data object Loading : ContainerLoadState
 data class Ready(val container: AppContainer) : ContainerLoadState
 data object Failed : ContainerLoadState
}

/** Store failures keep the durable files intact and offer an explicit retry. */
@Composable internal fun ContainerHost(load: suspend () -> AppContainer, content: @Composable (AppContainer) -> Unit = { FinboyApp(it) }) {
 var attempt by remember { mutableIntStateOf(0) }
 val state by produceState<ContainerLoadState>(ContainerLoadState.Loading, attempt) {
  value = ContainerLoadState.Loading
  try { value = ContainerLoadState.Ready(load()) }
  catch (cancel: CancellationException) { throw cancel }
  catch (_: Exception) { value = ContainerLoadState.Failed }
 }
 when (val current = state) {
  is ContainerLoadState.Ready -> content(current.container)
  else -> FinboyTheme { AppLoadingContent(current == ContainerLoadState.Failed) { attempt++ } }
 }
}

@Composable internal fun AccountNavigation(
 accountKey: String,
 serverName: String,
 route: RouteState,
 storageError: String? = null,
 onPlayVideo: (String, Long?) -> Unit = { _, _ -> },
 onPlayAudio: (String) -> Unit = {},
 onRefresh: () -> Unit = {},
 startupRoute: AppRoute? = null,
 deepLink: PendingDeepLink? = null,
 consumeDeepLink: (PendingDeepLink) -> Boolean = { false },
 miniPlayer: @Composable () -> Unit = {},
 onPlayVideoWithTracks: (String, Long?, VideoTrackSelection?) -> Unit = { id, startMs, _ -> onPlayVideo(id, startMs) },
 onAddAccount: () -> Unit = {},
 onPlayAudioFrom: (String, Long?) -> Unit = { id, _ -> onPlayAudio(id) },
 snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
 routeContent: @Composable (AppRoute, AppRouteActions) -> Unit,
 itemContent: @Composable (String, AppRouteActions, () -> Unit) -> Unit,
 downloadCount: Int = 0,
 updateAvailable: Boolean = false,
 updateBanner: (@Composable (Modifier) -> Unit)? = null,
 requestsOffline: Boolean = route.route == Route.OFFLINE,
) {
 // Reset the live navigation when the signed-in owner changes.
 key(accountKey) {
  var selected by rememberSaveable { mutableStateOf(AppRoute.HOME) }
  var previousTab by rememberSaveable { mutableStateOf(AppRoute.HOME) }
  var itemStack by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
  val restored = rememberSaveable(saver = Saver<Boolean, Boolean>(save = { true }, restore = { it })) { false }
  var navigated by remember { mutableStateOf(false) }
  fun selectRoute(route: AppRoute) {
   navigated = true
   if (route == AppRoute.SETTINGS && selected != AppRoute.SETTINGS) previousTab = selected
   selected = route
   itemStack = arrayListOf()
  }
  fun openItem(id: String) {
   navigated = true
   itemStack = ArrayList((itemStack + id).takeLast(16))
  }
  fun popItem() { itemStack = ArrayList(itemStack.dropLast(1)) }

  LaunchedEffect(deepLink, startupRoute) {
   if (deepLink?.accountKey == accountKey && consumeDeepLink(deepLink)) {
    when (val destination = deepLink.destination) {
     is FinboyDeepLinks.Destination.Tab -> selectRoute(destination.route)
     is FinboyDeepLinks.Destination.Item -> {
      navigated = true
      itemStack = arrayListOf(destination.id)
     }
    }
   }
   if (!restored && !navigated && startupRoute != null) selectRoute(startupRoute)
  }
  fun backFromSettings() = selectRoute(previousTab)
  BackHandler(itemStack.isNotEmpty() || selected != AppRoute.HOME) {
   when {
    itemStack.isNotEmpty() -> popItem()
    selected == AppRoute.SETTINGS -> backFromSettings()
    else -> selectRoute(AppRoute.HOME)
   }
  }
  val actions = AppRouteActions(::selectRoute, ::openItem, onPlayVideo, onPlayAudio, onRefresh, onPlayVideoWithTracks, onAddAccount, onPlayAudioFrom)
  val routeState = rememberSaveableStateHolder()
  val level = LocalJellyMotionLevel.current
  AppShellContent(
   selected, serverName, route.route.name.lowercase().replaceFirstChar { it.uppercase() }, route.route == Route.OFFLINE,
   actions, storageError, miniPlayer, snackbarHostState,
   showingDetail = itemStack.isNotEmpty(), onBackFromSettings = ::backFromSettings,
   downloadCount = downloadCount, updateAvailable = updateAvailable, updateBanner = updateBanner,
   requestsOffline = requestsOffline,
  ) {
   AnimatedContent(
    targetState = itemStack.lastOrNull(),
    modifier = Modifier.fillMaxSize(),
    transitionSpec = {
     val enter = when {
      level == JellyMotionLevel.Still -> EnterTransition.None
      level == JellyMotionLevel.Calm || targetState == null -> fadeIn(FinboyMotion.standardTween())
      else -> fadeIn(FinboyMotion.standardTween()) + scaleIn(JellyMotion.Goo, initialScale = 0.94f)
     }
     val exit = when {
      level == JellyMotionLevel.Still -> ExitTransition.None
      level == JellyMotionLevel.Calm || initialState == null -> fadeOut(FinboyMotion.fastTween())
      else -> fadeOut(FinboyMotion.standardTween()) + scaleOut(JellyMotion.Goo, targetScale = 0.94f)
     }
     (enter togetherWith exit).apply { targetContentZIndex = if (targetState == null) -1f else 0f }
    },
    label = "item detail",
   ) { itemId ->
    if (itemId == null) {
     val lift = with(LocalDensity.current) { 12.dp.roundToPx() }
     AnimatedContent(
      targetState = selected,
      modifier = Modifier.fillMaxSize(),
      transitionSpec = {
       if (level == JellyMotionLevel.Still) EnterTransition.None togetherWith ExitTransition.None
       else {
        val appear = fadeIn(FinboyMotion.standardTween())
        val disappear = fadeOut(tween(durationMillis = FinboyMotion.Fast, delayMillis = 60))
        val enter = if (level == JellyMotionLevel.Lively) {
         appear + slideInVertically(JellyMotion.goo()) { lift }
        } else appear
        val exit = if (level == JellyMotionLevel.Lively) {
         disappear + scaleOut(JellyMotion.Goo, targetScale = 0.98f)
        } else disappear
        (enter togetherWith exit).apply { targetContentZIndex = 1f }
       }
      },
      label = "primary tab",
     ) { tab ->
      routeState.SaveableStateProvider(tab.name) { routeContent(tab, actions) }
     }
    } else itemContent(itemId, actions, ::popItem)
   }
  }
 }
}
