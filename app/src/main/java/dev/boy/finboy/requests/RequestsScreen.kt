package dev.boy.finboy.requests

import android.net.ConnectivityManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.app.defaultNetworkEvents
import dev.boy.finboy.core.ui.jelly.JellyBackdrop
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBackdrop
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class RequestsCallbacks(
    val onSignInJellyfin: (String, String) -> Unit = { _, _ -> },
    val onSignInLocal: (String, String) -> Unit = { _, _ -> },
    val onOpenSettings: () -> Unit = {},
    /** Saves the first Jellyseerr URL from the setup state after a successful probe. */
    val onSaveServerUrl: (String) -> Unit = {},
    val onSearchQueryChange: (String) -> Unit = {},
    val onSelectTab: (RequestsTabMode) -> Unit = {},
    val onOpenShelf: (RequestShelf) -> Unit = {},
    val onLoadNextPage: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRetryVerification: () -> Unit = {},
    val onOpenDetail: (Int, RequestMediaType) -> Unit = { _, _ -> },
    val onOpenHistoryDetail: (UserRequestEntry) -> Unit = {},
    val onFirstVisibleRequest: (Int?) -> Unit = {},
    val historyLibraryLink: @Composable (UserRequestEntry) -> Unit = {},
    val onCancelRequest: (Int) -> Unit = {},
    val sheetActions: RequestDetailSheetActions = RequestDetailSheetActions(),
)

@Composable
fun RequestsScreen(container: AppContainer, owner: String, actions: AppRouteActions, modifier: Modifier = Modifier) {
    val repository = container.jellyseerrRepository
    val state by repository.state.collectAsStateWithLifecycle()
    val connectivity = remember(container) { requireNotNull(container.appContext.getSystemService(ConnectivityManager::class.java)) }
    val online by remember(container) {
        defaultNetworkEvents(container.appContext).onStart { emit(Unit) }.map { connectivity.activeNetwork != null }
    }.collectAsStateWithLifecycle(initialValue = connectivity.activeNetwork != null)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var publicSettings by remember(owner, state.baseUrl) { mutableStateOf<JellyseerrPublicSettingsDto?>(null) }
    var signInError by remember(owner, state.baseUrl) { mutableStateOf<String?>(null) }
    var signingIn by remember(owner, state.baseUrl) { mutableStateOf(false) }
    var probeAttempt by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var firstVisibleRequest by remember(owner, state.baseUrl, state.tabMode) { mutableStateOf<Int?>(null) }
    val signedIn = state.authState is RequestsAuthState.SignedIn

    LaunchedEffect(repository, owner, state.baseUrl, signedIn, online, probeAttempt) {
        if (signedIn || !online || state.baseUrl.isBlank()) return@LaunchedEffect
        signInError = null
        repository.probeServer(state.baseUrl)
            .onSuccess { publicSettings = it }
            .onFailure { signInError = it.message }
    }
    LaunchedEffect(repository, lifecycle, owner, signedIn, online, state.tabMode, state.gridShelf) {
        if (signedIn && online) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            repository.refreshVisible(firstVisibleRequest)
        }
    }
    val showCount = signedIn && online && state.tabMode != RequestsTabMode.MY_REQUESTS
    LaunchedEffect(repository, lifecycle, owner, showCount) {
        if (showCount) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { repository.refreshRequestCount() }
    }
    val poll = signedIn && online && state.tabMode == RequestsTabMode.MY_REQUESTS &&
        state.searchQuery.isBlank() && state.sheet == RequestSheetState.Hidden && state.myRequests.any { it.awaitingFulfillment }
    LaunchedEffect(repository, lifecycle, poll) {
        if (poll) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                delay(45_000)
                repository.pollMyRequests()
            }
        }
    }
    fun signIn(username: String, password: String, local: Boolean) {
        if (signingIn || !online) return
        signingIn = true
        signInError = null
        scope.launch {
            try {
                val result = if (local) repository.signInLocal(username, password)
                    else repository.signInWithJellyfin(username, password)
                signInError = result.exceptionOrNull()?.message
            } finally {
                signingIn = false
            }
        }
    }
    fun saveServerUrl(raw: String) {
        if (signingIn || !online || raw.isBlank()) return
        signingIn = true
        signInError = null
        scope.launch {
            try {
                signInError = repository.probeServer(raw)
                    .fold({ repository.saveServerUrl(raw).exceptionOrNull()?.message }, { it.message })
            } finally {
                signingIn = false
            }
        }
    }
    fun refresh() {
        if (!online || refreshing) return
        refreshing = true
        scope.launch {
            try { repository.refreshVisible(firstVisibleRequest) } finally { refreshing = false }
        }
    }
    val loaded = state.sheet as? RequestSheetState.Loaded
    var historyId by rememberSaveable(owner, state.baseUrl) { mutableStateOf<Int?>(null) }
    val detail = loaded?.detail
    val target = if (historyId == null) detail?.libraryTarget() else {
        state.myRequests.firstOrNull { row ->
            row.requestId == historyId && row.tmdbId == detail?.tmdbId && row.mediaType == detail.mediaType
        }?.let { row ->
            if (!row.is4k && detail?.mediaType == RequestMediaType.MOVIE) detail.libraryTarget()
            else row.libraryTarget()
        }
    }
    val verified = verifiedLibraryId(container, owner, target)
    val callbacks = RequestsCallbacks(
        onSignInJellyfin = { name, password -> signIn(name, password, local = false) },
        onSignInLocal = { email, password -> signIn(email, password, local = true) },
        onOpenSettings = { actions.onSelectRoute(AppRoute.SETTINGS) },
        onSaveServerUrl = ::saveServerUrl,
        onSearchQueryChange = { query ->
            searchJob?.cancel()
            searchJob = scope.launch { repository.search(query, online) }
        },
        onSelectTab = { mode ->
            searchJob?.cancel()
            scope.launch {
                val previous = repository.state.value
                repository.selectTab(mode)
                val current = repository.state.value
                if (online && previous.tabMode == current.tabMode && previous.gridShelf == current.gridShelf) {
                    repository.refreshVisible(firstVisibleRequest)
                }
            }
        },
        onOpenShelf = { shelf ->
            searchJob?.cancel()
            scope.launch { repository.openShelf(shelf) }
        },
        onLoadNextPage = { if (online) scope.launch { repository.loadNextPage() } },
        onRefresh = ::refresh,
        onRetry = { if (signedIn) refresh() else probeAttempt++ },
        onRetryVerification = { if (online) scope.launch { repository.verifySession() } },
        onOpenDetail = { id, type ->
            historyId = null
            if (online) scope.launch { repository.loadMediaDetail(id, type) }
        },
        onOpenHistoryDetail = { entry ->
            historyId = entry.requestId
            if (online) scope.launch { repository.loadMediaDetail(entry.tmdbId, entry.mediaType, entry.requestId) }
        },
        onFirstVisibleRequest = { firstVisibleRequest = it },
        historyLibraryLink = { entry -> HistoryLibraryLink(container, owner, entry, actions) },
        onCancelRequest = { id -> if (online) scope.launch { repository.cancelRequest(id) } },
        sheetActions = RequestDetailSheetActions(
            onDismiss = { scope.launch { repository.dismissSheet() } },
            onRetry = { if (online) scope.launch { repository.retrySheet() } },
            onToggleSeason = { scope.launch { repository.toggleSeason(it) } },
            onSelectAllSeasons = {
                val selectable = (loaded?.let(::requestAction) as? RequestAction.Seasons)?.regularSelection.orEmpty()
                scope.launch { repository.selectSeasons(selectable) }
            },
            onClearSeasons = { scope.launch { repository.selectSeasons(emptySet()) } },
            onRequestMovie = { id -> if (online) scope.launch { repository.requestMovie(id) } },
            onRequestTv = { id, seasons -> if (online) scope.launch { repository.requestTv(id, seasons) } },
            onCancelRequest = { id -> if (online) scope.launch { repository.cancelRequest(id) } },
            onOpenJellyfinItem = { id ->
                if (id == verified && container.auth.session.value?.accountKey == owner) {
                    scope.launch { repository.dismissSheet() }
                    if (loaded?.detail?.mediaType == RequestMediaType.MOVIE) actions.onPlayVideo(id, null)
                    else actions.onOpenItem(id)
                }
            },
        ),
    )
    CompositionLocalProvider(LocalRequestImageLoader provides container.imageLoader, LocalRequestsOffline provides !online) {
        RequestsContent(
            state = state,
            offline = !online,
            publicSettings = publicSettings,
            signInError = signInError,
            isSigningIn = signingIn,
            isRefreshing = refreshing,
            callbacks = callbacks,
            modifier = modifier,
            verifiedLibraryId = verified,
            showTitle = false,
        )
    }
}

@Composable
fun RequestsContent(
    state: RequestsUiState,
    offline: Boolean = false,
    publicSettings: JellyseerrPublicSettingsDto? = JellyseerrPublicSettingsDto(),
    signInError: String? = null,
    isSigningIn: Boolean = false,
    isRefreshing: Boolean = false,
    callbacks: RequestsCallbacks = RequestsCallbacks(),
    modifier: Modifier = Modifier,
    verifiedLibraryId: String? = null,
    showTitle: Boolean = true,
) {
    Box(modifier.fillMaxSize()) {
        if (!LocalJellyShellBackdrop.current) JellyBackdrop(Modifier.matchParentSize())
        when (val auth = state.authState) {
            RequestsAuthState.Unconfigured, is RequestsAuthState.SignedOut -> if (state.baseUrl.isBlank()) {
                key(state.ownerKey) { RequestsSetupContent(offline, signInError, isSigningIn, callbacks) }
            } else key(state.ownerKey, state.baseUrl) {
                RequestsSignInContent(
                    state.baseUrl, state.suggestedUsername, state.loginName, state.preferLocalLogin, publicSettings, offline,
                    signInError ?: (auth as? RequestsAuthState.SignedOut)?.message, isSigningIn, callbacks,
                )
            }
            is RequestsAuthState.SignedIn -> RequestsSignedInContent(state, offline, isRefreshing, callbacks, showTitle)
        }
    }
    RequestDetailSheet(state.sheet, offline, callbacks.sheetActions, verifiedLibraryId = verifiedLibraryId)
}
