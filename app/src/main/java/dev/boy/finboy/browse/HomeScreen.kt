package dev.boy.finboy.browse

import dev.boy.finboy.core.data.AudioPosition
import dev.boy.finboy.core.data.logoArtwork
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.core.api.LibraryView
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.HomeSnapshot
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyRefreshBox
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboyShimmerBox
import dev.boy.finboy.core.ui.FinboyShimmerScope
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyStripBanner
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.JellyIconButton
import dev.boy.finboy.core.ui.jelly.JellyIconButtonStyle
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.jellyShellPageBackground
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class HomeUiState(
    val serverName: String = "",
    val route: RoutePill = RoutePill.OFFLINE,
    val showStatusHeader: Boolean = true,
    val loading: Boolean = false,
    val error: String? = null,
    val continueWatching: List<MediaItem> = emptyList(),
    val nextUp: List<MediaItem> = emptyList(),
    val libraries: List<LibraryView> = emptyList(),
    val recentlyAdded: Map<String, List<MediaItem>> = emptyMap(),
    val downloads: Map<String, ItemDownloadState> = emptyMap(),
    val refreshing: Boolean = false,
    val audioPositions: Map<String, AudioPosition> = emptyMap(),
)

data class HomeCallbacks(
    val actions: BrowseActions = BrowseActions(AppRouteActions()),
    val onSelectLibrary: (String) -> Unit = {},
    val onRetry: () -> Unit = actions.app.onRefresh,
    val onRefresh: (() -> Unit)? = onRetry,
)

internal fun homeUiState(
    snapshot: HomeSnapshot,
    owner: String?,
    serverName: String,
    route: RoutePill,
    downloads: DownloadSnapshot,
    showStatusHeader: Boolean = true,
    refreshError: String? = null,
    audioPositions: Map<String, AudioPosition> = emptyMap(),
): HomeUiState {
    val base = HomeUiState(serverName, route, showStatusHeader)
    val unfinishedAudio = audioPositions.filterValues { !it.cleared }
    if (owner == null || snapshot.accountKey != owner && unfinishedAudio.isEmpty()) return base.copy(loading = true)
    val downloadStates = downloads.entries.groupBy { it.item.id }.mapValues { (id, entries) ->
        DownloadSnapshot(entries).stateFor(id)
    }
    val owned = base.copy(audioPositions = unfinishedAudio, downloads = downloadStates)
    if (snapshot.accountKey != owner) return owned.copy(loading = unfinishedAudio.isEmpty())
    val error = if (route == RoutePill.OFFLINE) {
        refreshError?.takeUnless { it == "Couldn’t refresh Home." }
            ?: snapshot.error?.takeUnless { it == "Unable to refresh. Showing saved library." }
    } else refreshError ?: snapshot.error
    val views = snapshot.librariesFor(owner).distinctBy { it.id }
    return owned.copy(
        loading = unfinishedAudio.isEmpty() && snapshot.updatedAtMillis == 0L && route != RoutePill.OFFLINE && error == null &&
            views.isEmpty() && snapshot.continueWatching.isEmpty() && snapshot.nextUp.isEmpty() &&
            snapshot.recentlyAdded.values.all { it.isEmpty() },
        error = error,
        refreshing = snapshot.isRefreshing,
        libraries = views,
        continueWatching = snapshot.continueWatching.filterNot { it.isAudio && it.id in audioPositions }.distinctBy { it.id },
        nextUp = snapshot.nextUp.distinctBy { it.id },
        recentlyAdded = views.associate { view -> view.id to snapshot.recentlyAdded[view.id].orEmpty().distinctBy { it.id } },
    )
}

@Composable
fun HomeScreen(
    container: AppContainer,
    actions: AppRouteActions,
    browseSession: BrowseSession,
    modifier: Modifier = Modifier,
    showStatusHeader: Boolean = true,
) {
    val session by container.auth.session.collectAsStateWithLifecycle()
    val owner = session?.accountKey
    val route by container.auth.routeState.collectAsStateWithLifecycle()
    val online = route.route != Route.OFFLINE
    key(owner) {
        val home by container.library.home.collectAsStateWithLifecycle()
        val downloads by container.downloads.snapshot.collectAsStateWithLifecycle()
        val audioPositions by container.audioPositions.entries.collectAsStateWithLifecycle()
        var retry by remember { mutableIntStateOf(0) }
        var failure by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(online, retry) {
            if (owner != null && online) {
                failure = null
                try {
                    withContext(Dispatchers.IO) { container.library.refreshHome() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failure = "Couldn’t refresh Home."
                }
            }
        }
        val state = remember(home, owner, session?.server?.name, route.route, downloads, showStatusHeader, failure, audioPositions) {
            homeUiState(
                home, owner, session?.server?.name.orEmpty(), route.route.toPill(), downloads, showStatusHeader, failure, audioPositions,
            )
        }
        val artwork = rememberBrowseArtworkEnv(container, owner.orEmpty(), downloads)
        BrowseDownloadHost(container) { downloadActions ->
            HomeContent(
                state = state,
                callbacks = HomeCallbacks(
                    actions = BrowseActions(actions, downloadActions),
                    onSelectLibrary = { id ->
                        browseSession.selectedLibraryId = id
                        actions.onSelectRoute(AppRoute.LIBRARY)
                    },
                    onRetry = { if (online) retry++ else actions.onRefresh() },
                ),
                artwork = artwork,
                modifier = modifier,
            )
        }
    }
}

@Composable
fun HomeContent(
    state: HomeUiState,
    callbacks: HomeCallbacks,
    artwork: BrowseArtworkEnv = BrowseArtworkEnv(),
    modifier: Modifier = Modifier,
) {
    val actions = callbacks.actions
    val offline = state.route == RoutePill.OFFLINE
    CompositionLocalProvider(LocalBrowseArtwork provides artwork) {
        FinboyRefreshBox(
            refreshing = state.refreshing && !state.loading,
            onRefresh = callbacks.onRefresh,
            modifier = modifier.fillMaxSize(),
            offline = offline,
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val peek = if (state.continueWatching.size == 1) 0.dp else 10.dp
                val heroWidth = (maxWidth - 32.dp - peek).coerceAtMost(640.dp)
                val nextWidth = (maxWidth * 0.51f).coerceIn(148.dp, 290.dp)
                val posterWidth = ((maxWidth - 56.dp) / 3).coerceIn(80.dp, 152.dp)
                HomeShelves(state, callbacks, actions, offline, heroWidth, nextWidth, posterWidth)
            }
        }
    }
}

@Composable
private fun HomeShelves(
    state: HomeUiState,
    callbacks: HomeCallbacks,
    actions: BrowseActions,
    offline: Boolean,
    heroWidth: Dp,
    nextWidth: Dp,
    posterWidth: Dp,
) {
    val extended = FinboyTheme.colors
    val listening = remember(state.audioPositions) { continueListening(state.audioPositions) }
    FinboyShimmerScope(loading = state.loading) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().background(jellyShellPageBackground()),
            contentPadding = PaddingValues(
                top = FinboySpacing.medium, bottom = FinboySpacing.medium + LocalJellyShellBottomInset.current,
            ),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (state.showStatusHeader) item("header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = FinboySpacing.medium),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                ) {
                    Text(
                        text = state.serverName.ifBlank { "Home" },
                        modifier = Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    RouteStatusPill(state.route, "")
                    JellyIconButton(
                        icon = FinboyIconKind.SETTINGS,
                        contentDescription = "Settings",
                        onClick = actions::onOpenSettings,
                        style = JellyIconButtonStyle.Glass,
                    )
                }
            }
            if (state.showStatusHeader && offline) item("offline") {
                FinboyStripBanner(
                    title = "Offline mode",
                    supporting = "Downloads still play",
                    accentColor = extended.routeOffline,
                    icon = FinboyIconKind.CLOUD_OFF,
                    actionLabel = "Downloads",
                    actionContentDescription = "Open Downloads",
                    onAction = actions::onOpenDownloads,
                    modifier = Modifier.padding(horizontal = FinboySpacing.medium),
                )
            }
            state.error?.let { message ->
                item("error") {
                    ErrorState(
                        message = message,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = FinboySpacing.medium),
                        actionLabel = "Retry",
                        onRetry = callbacks.onRetry,
                    )
                }
            }
            if (state.loading) {
                for (title in listOf("Continue watching", "Next up")) item("loading-$title") {
                    val hero = title == "Continue watching"
                    Shelf(title, listOf(0, 1), { it }) {
                        BrowseSkeleton(
                            16f / 9f,
                            Modifier.width(if (hero) heroWidth else nextWidth),
                            hero = hero,
                        )
                    }
                }
            } else {
                if (state.continueWatching.isNotEmpty()) item("continue") {
                    Shelf("Continue watching", state.continueWatching, { it.id }, onAction = null, snap = true) { media ->
                        HomePlayableCard(
                            media = media,
                            download = state.downloads[media.id] ?: ItemDownloadState(),
                            actions = actions,
                            nextUp = false,
                            audioPosition = state.audioPositions[media.id],
                            width = heroWidth,
                            offline = offline,
                        )
                    }
                }
                if (listening.isNotEmpty()) item("listening") {
                    Shelf("Continue listening", listening, { it.item.id }) { position ->
                        val media = position.item
                        val download = state.downloads[media.id] ?: ItemDownloadState()
                        BrowseCard(
                            item = media,
                            aspectRatio = LibraryFormat.MUSIC.aspect,
                            width = 200.dp,
                            subtitle = position.timeLeft(),
                            progress = position.fraction,
                            downloadState = download,
                            onClick = {
                                if (!offline || download.completedCopy != null) actions.app.onPlayAudio(media.id)
                                else actions.app.onOpenItem(media.id)
                            },
                        )
                    }
                }
                if (state.nextUp.isNotEmpty()) item("next") {
                    Shelf("Next up", state.nextUp, { it.id }) { media ->
                        HomePlayableCard(
                            media = media,
                            download = state.downloads[media.id] ?: ItemDownloadState(),
                            actions = actions,
                            nextUp = true,
                            audioPosition = state.audioPositions[media.id],
                            width = nextWidth,
                            offline = offline,
                        )
                    }
                }
                if (state.libraries.isNotEmpty()) item("libraries") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = FinboySpacing.medium),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.libraries, key = { it.id }) { view ->
                            HomeLibraryShortcut(view) { callbacks.onSelectLibrary(view.id) }
                        }
                    }
                }
                for (view in state.libraries) {
                    val recent = state.recentlyAdded[view.id].orEmpty()
                    if (recent.isNotEmpty()) item("recent-${view.id}") {
                        Shelf(
                            title = if (state.recentlyAdded.count { it.value.isNotEmpty() } == 1) "Recently added"
                            else "Recently added in ${view.name}",
                            items = recent,
                            key = { it.id },
                            onAction = { callbacks.onSelectLibrary(view.id) },
                        ) { media ->
                            val aspect = view.libraryFormat().aspect
                            BrowseCard(
                                item = media,
                                aspectRatio = aspect,
                                width = when {
                                    aspect > 1f -> 200.dp
                                    aspect == 1f -> 144.dp
                                    else -> posterWidth
                                },
                                subtitle = media.productionYear?.toString().orEmpty(),
                                downloadState = state.downloads[media.id] ?: ItemDownloadState(),
                                progress = media.browseProgress(state.audioPositions[media.id]),
                                onClick = { actions.app.onOpenItem(media.id) },
                            )
                        }
                    }
                }
                if (state.continueWatching.isEmpty() && listening.isEmpty() && state.nextUp.isEmpty() &&
                    state.libraries.isEmpty() && state.error == null
                ) {
                    item("empty") {
                        Box(Modifier.padding(horizontal = FinboySpacing.medium)) {
                            EmptyState(
                                title = "Nothing here yet",
                                message = if (state.route == RoutePill.OFFLINE) {
                                    "Connect to load your Home shelves."
                                } else {
                                    "Your libraries and recently added titles will appear here."
                                },
                                icon = if (state.route == RoutePill.OFFLINE) FinboyIconKind.CLOUD_OFF else FinboyIconKind.HOME,
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun continueListening(positions: Map<String, AudioPosition>): List<AudioPosition> =
    positions.values.toList().asReversed().sortedByDescending { it.updatedAt }.take(20)

@Composable
private fun HomePlayableCard(
    media: MediaItem,
    download: ItemDownloadState,
    actions: BrowseActions,
    nextUp: Boolean,
    audioPosition: AudioPosition?,
    offline: Boolean,
    width: Dp,
) {
    val local = download.completedCopy != null
    val play = media.detailPlay(local, audioPosition)
    val playbackDescription = "${play.label.substringBefore(" · ")} ${media.name}"
    val canPlay = !offline || local
    val playItem = {
        if (media.isAudio) actions.app.onPlayAudio(media.id)
        else actions.app.onPlayVideo(media.id, play.startMs)
    }
    val openItem = { actions.app.onOpenItem(media.id) }

    if (nextUp) {
        val runtime = formatRuntime(media.detailRuntime())?.let { if ('h' in it) it else "${it.removeSuffix("m")} min" }
        Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            PosterArtwork(
                item = media,
                aspect = 16f / 9f,
                progress = media.browseProgress(audioPosition),
                download = download.copy(activeTransfer = null),
                modifier = Modifier
                    .semantics { contentDescription = playbackDescription }
                    .clickable(enabled = canPlay, role = Role.Button, onClick = playItem),
            ) {
                val episode = listOfNotNull(media.parentIndexNumber?.let { "S$it" }, media.indexNumber?.let { "E$it" })
                    .joinToString(" · ")
                if (episode.isNotBlank()) {
                    MediaGlassPill(episode, Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 9.dp))
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = openItem),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = media.seriesName ?: media.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOfNotNull(media.name.takeIf { media.seriesName != null }, runtime).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DownloadStateButton(
                    state = download,
                    onDownload = { actions.downloads.onDownload(media) },
                    onLongPressDownload = { actions.downloads.onDownloadOptions(media) },
                    onAction = actions.downloads::onTransferAction,
                    compact = true,
                    contentDescription = "Download ${media.name}",
                    allowNewDownload = !offline,
                )
            }
        }
    } else {
        val largeType = LocalDensity.current.fontScale >= 1.5f
        val source = remember { MutableInteractionSource() }
        PosterArtwork(
            item = media,
            aspect = 16f / 9f,
            progress = media.browseProgress(audioPosition),
            download = download,
            modifier = Modifier.width(width).height(if (largeType) 248.dp else 220.dp)
                .jelly(source, depth = JellyDepth.Medium)
                .clickable(source, LocalIndication.current, role = Role.Button, onClick = openItem),
            hero = true,
        ) {
            HomeResumeText(
                media,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .padding(start = 16.dp, end = 78.dp, bottom = 29.dp),
                largeType = largeType,
            )
            JellyIconButton(
                icon = FinboyIconKind.PLAY,
                contentDescription = playbackDescription,
                onClick = playItem,
                enabled = canPlay,
                style = JellyIconButtonStyle.Primary,
                contentColor = Color.White,
                visualSize = 52.dp,
                iconSize = 22.dp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 13.dp, bottom = 15.dp),
            )
        }
    }
}

@Composable
private fun HomeResumeText(media: MediaItem, modifier: Modifier = Modifier, largeType: Boolean) {
    val series = media.seriesName?.takeIf { it.isNotBlank() && media.type.equals("Episode", true) }
    val title = series ?: media.name.ifBlank { "Untitled item" }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        ClearLogoArtwork(
            ref = media.logoArtwork(),
            title = title,
            style = if (largeType) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
            color = Color.White,
            height = 64.dp,
            maxLines = 2,
        )
        val remaining = formatRemaining(media)
        if (series == null) {
            remaining?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.90f), maxLines = 1)
            }
        } else {
            val number = listOfNotNull(media.parentIndexNumber?.let { "S$it" }, media.indexNumber?.let { "E$it" })
                .joinToString(" · ")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(number.takeIf(String::isNotBlank), media.name).joinToString("  "),
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.90f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (remaining != null) Text("· $remaining", style = MaterialTheme.typography.bodySmall, color = Color.White, maxLines = 1)
            }
        }
    }
}

@Composable
private fun HomeLibraryShortcut(view: LibraryView, onClick: () -> Unit) {
    val icon = when (view.libraryFormat()) {
        LibraryFormat.MOVIES -> FinboyIconKind.MOVIE
        LibraryFormat.SHOWS -> FinboyIconKind.TV
        LibraryFormat.MUSIC -> FinboyIconKind.MUSIC
        LibraryFormat.VIDEO, LibraryFormat.MUSIC_VIDEOS -> FinboyIconKind.VIDEO
        LibraryFormat.MIXED -> FinboyIconKind.LIBRARY
    }
    Row(
        Modifier.heightIn(min = 48.dp).browseMatte().clip(FinboyShapes.pill)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FinboyIcon(icon, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(view.name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun BrowseSkeleton(aspect: Float, modifier: Modifier = Modifier, hero: Boolean = false) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
        val shape = when {
            hero -> FinboyShapes.hero
            aspect > 1f -> FinboyShapes.landscapeCard
            else -> FinboyShapes.poster
        }
        val artSize = if (hero) Modifier.height(220.dp) else Modifier.aspectRatio(aspect)
        FinboyShimmerBox(Modifier.fillMaxWidth().then(artSize), shape)
        if (!hero) {
            FinboyShimmerBox(Modifier.fillMaxWidth(0.72f).height(14.dp), FinboyShapes.pill)
            FinboyShimmerBox(Modifier.fillMaxWidth(0.43f).height(10.dp), FinboyShapes.pill)
        }
    }
}
