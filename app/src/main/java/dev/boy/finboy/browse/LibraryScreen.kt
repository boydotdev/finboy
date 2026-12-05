package dev.boy.finboy.browse

import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.core.api.ItemPage
import dev.boy.finboy.core.api.LibraryView
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.BrowseQuery
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.data.AudioPosition
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyRefreshBox
import dev.boy.finboy.core.ui.FinboyShimmerScope
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.tabular
import dev.boy.finboy.core.ui.jelly.JellyMenu
import dev.boy.finboy.core.ui.jelly.JellyMenuItem
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import dev.boy.finboy.core.ui.jelly.jellyMotionLevel
import dev.boy.finboy.core.ui.jelly.jellyScroll
import dev.boy.finboy.core.ui.jelly.jellyShellPageBackground
import dev.boy.finboy.core.ui.jelly.rememberJellyScrollState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class LibraryUiState(
    val libraries: List<LibraryView> = emptyList(),
    val selectedLibraryId: String? = null,
    val sort: LibrarySort = LibrarySort.RECENT,
    val filter: LibraryFilter = LibraryFilter.ALL,
    val genre: String? = null,
    val genres: List<String> = emptyList(),
    val items: List<MediaItem> = emptyList(),
    val downloadedIds: Set<String> = emptySet(),
    val offline: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val nextOffset: Int? = null,
    val refreshing: Boolean = false,
    val libraryCounts: Map<String, Int> = emptyMap(),
    val audioPositions: Map<String, AudioPosition> = emptyMap(),
)

data class LibraryCallbacks(
    val onSelectLibrary: (String) -> Unit = {},
    val onSort: (LibrarySort) -> Unit = {},
    val onFilter: (LibraryFilter) -> Unit = {},
    val onGenre: (String?) -> Unit = {},
    val onOpenItem: (String) -> Unit = {},
    val onNextPage: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onOpenDownloads: () -> Unit = {},
    val onRefresh: (() -> Unit)? = null,
)

private class LibraryPager {
    var data by mutableStateOf(LibraryPages())
    var offsets by mutableStateOf(listOf(0))
    var missingCacheAt by mutableStateOf<Int?>(null)
    var failureAt by mutableStateOf<Int?>(null)
    var attempts by mutableStateOf(emptyMap<Int, Int>())
        private set

    var refreshing by mutableStateOf(false)

    fun refresh() {
        if (refreshing) return
        refreshing = true
        attempts = attempts + (0 to (attempts.getOrDefault(0, 0) + 1))
    }

    fun retry() {
        val offset = failureAt ?: return
        failureAt = null
        attempts = attempts + (offset to (attempts.getOrDefault(offset, 0) + 1))
    }

    fun accept(offset: Int, page: ItemPage) {
        if (offset !in offsets) return
        val refreshed = data.replace(offset, page)
        if (data.boundaryChanged(offset, page)) {
            offsets = offsets.filter { it <= offset }
            failureAt = null
            missingCacheAt = null
        }
        data = refreshed
        if (failureAt == offset) failureAt = null
        if (missingCacheAt == offset) missingCacheAt = null
    }

    fun request(offset: Int) {
        if (offset !in offsets) offsets += offset
    }
}

@Composable
private fun rememberLibraryPager(
    container: AppContainer,
    owner: String?,
    query: BrowseQuery?,
    offline: Boolean,
    onPage: (ItemPage) -> Unit,
): LibraryPager {
    val pager = remember(container, owner, query, offline) { LibraryPager() }
    if (query == null || owner == null) return pager
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val acceptPage by rememberUpdatedState(onPage)
    for (offset in pager.offsets) key(pager, offset) {
        val pageQuery = remember { query.copy(startIndex = offset) }
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val pages = withContext(Dispatchers.Default) { container.library.observeBrowse(pageQuery) }
                pages.distinctUntilChanged().collect { page ->
                    if (container.auth.session.value?.accountKey != owner || offset !in pager.offsets) return@collect
                    if (page != null) {
                        pager.accept(offset, page)
                        acceptPage(page)
                    } else if (offline) pager.missingCacheAt = offset
                }
            }
        }
        if (!offline) {
            val attempt = pager.attempts[offset]
            LaunchedEffect(attempt) {
                try {
                    withContext(Dispatchers.IO) {
                        if (container.auth.session.value?.accountKey == owner) container.library.browseLibrary(pageQuery)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (container.auth.session.value?.accountKey == owner && offset in pager.offsets) pager.failureAt = offset
                } finally {
                    if (offset == 0 && attempt == pager.attempts[0]) pager.refreshing = false
                }
            }
        }
    }
    return pager
}

/** Inspect saved pages without invoking browseLibrary, which would also request server revalidation. */
@Composable
private fun rememberCachedMembers(
    container: AppContainer,
    owner: String?,
    view: LibraryView?,
    parentIds: Set<String>,
): Set<String> {
    var members by remember(container, owner, view?.id) { mutableStateOf(emptySet<String>()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(container, owner, view?.id, parentIds, lifecycle) {
        if (view == null || owner == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val ids = withContext(Dispatchers.Default) {
                val pages = buildSet {
                    add(view.id)
                    for (sort in LibrarySort.entries) {
                        val query = libraryQuery(view, sort, LibraryFilter.ALL, null)
                        var offset = 0
                        do {
                            if (container.auth.session.value?.accountKey != owner) return@buildSet
                            val page = container.library.observeBrowse(query.copy(startIndex = offset)).first() ?: break
                            if (page.items.isEmpty()) break
                            page.items.forEach { add(it.id) }
                            offset += page.items.size
                        } while (if (page.totalRecordCount > 0) offset < page.totalRecordCount else page.items.size == query.limit)
                    }
                }
                pages + cachedAncestorMembers(parentIds, pages) { id ->
                    if (container.auth.session.value?.accountKey == owner) container.library.observeItem(id).first() else null
                }
            }
            if (container.auth.session.value?.accountKey == owner) members = ids
        }
    }
    return members
}

@Composable
fun LibraryScreen(
    container: AppContainer,
    actions: AppRouteActions,
    browseSession: BrowseSession,
    modifier: Modifier = Modifier,
) = LibraryScreen(container, actions, browseSession, modifier, showTitle = false)

@Composable
internal fun LibraryScreen(
    container: AppContainer,
    actions: AppRouteActions,
    browseSession: BrowseSession,
    modifier: Modifier = Modifier,
    showTitle: Boolean = false,
) {
    val session by container.auth.session.collectAsStateWithLifecycle()
    val owner = session?.accountKey
    val route by container.auth.routeState.collectAsStateWithLifecycle()
    val offline = route.route == Route.OFFLINE
    key(owner) {
        val home by container.library.home.collectAsStateWithLifecycle()
        val views = home.librariesFor(owner)
        val view = views.find { it.id == browseSession.selectedLibraryId } ?: views.firstOrNull()
        // An empty owner-mismatched/loading snapshot must not discard a restored selection.
        if (view != null || (owner != null && home.accountKey == owner && home.updatedAtMillis > 0L)) {
            SideEffect { browseSession.selectedLibraryId = view?.id }
        }
        var homeRetry by remember { mutableIntStateOf(0) }
        var homeFailure by remember { mutableStateOf<String?>(null) }
        // A deep link may enter Library before Home has populated the library switcher.
        LaunchedEffect(offline, homeRetry) {
            if (!offline && owner != null && views.isEmpty() && (home.accountKey != owner || home.updatedAtMillis == 0L || homeRetry > 0)) {
                homeFailure = null
                try {
                    withContext(Dispatchers.IO) { container.library.refreshHome() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    homeFailure = "Couldn’t load your libraries."
                }
            }
        }
        val snapshot by container.downloads.snapshot.collectAsStateWithLifecycle()
        val positions by container.audioPositions.positions.collectAsStateWithLifecycle()
        var sort by rememberSaveable { mutableStateOf(LibrarySort.RECENT) }
        var filter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
        var genre by key(view?.id) { rememberSaveable { mutableStateOf<String?>(null) } }
        var availableGenres by remember(view?.id) { mutableStateOf(emptySet<String>()) }
        val localOnly = filter == LibraryFilter.DOWNLOADED
        val query = view?.takeUnless { localOnly }?.let { libraryQuery(it, sort, filter, genre) }
        var seenMembers by remember(view?.id) { mutableStateOf(emptySet<String>()) }
        val pager = rememberLibraryPager(container, owner, query, offline) { page ->
            seenMembers = seenMembers + page.items.map { it.id }
        }
        val loaded = pager.data.items
        val parentIds = remember(localOnly, snapshot) {
            if (localOnly) snapshot.completed.flatMapTo(mutableSetOf()) { it.item.libraryParentIds() } else emptySet()
        }
        val cachedMembers = rememberCachedMembers(container, owner, view.takeIf { localOnly }, parentIds)
        val local = remember(localOnly, view, views, snapshot, seenMembers, cachedMembers, home.recentlyAdded) {
            if (localOnly && view != null) {
                val shelf = home.recentlyAdded[view.id].orEmpty().map { it.id }
                libraryDownloadItems(view, views, snapshot, seenMembers + cachedMembers + shelf)
            } else emptyList()
        }
        LaunchedEffect(loaded, local) {
            availableGenres = availableGenres + (loaded + local).flatMap { it.genres }.filter { it.isNotBlank() }
        }
        val downloaded = remember(snapshot) { snapshot.downloadedItemIds() }
        val visible = remember(loaded, filter, local, view, sort, genre) {
            if (localOnly && view != null) local.sortedDownloads(view, sort, genre)
            else loaded.matchingUserFilter(filter)
        }
        val error = when {
            view == null && home.accountKey == owner -> homeFailure ?: home.error
            !localOnly && pager.failureAt != null -> "Couldn’t load this page."
            else -> null
        }
        val loading = !localOnly && error == null && when {
            view == null -> !offline && (owner == null || home.accountKey != owner || home.updatedAtMillis == 0L)
            else -> pager.data.pages.isEmpty() && pager.missingCacheAt == null
        }
        val next = pager.data.nextOffset(query?.limit ?: 100)?.takeUnless {
            localOnly || pager.missingCacheAt == it || pager.failureAt != null
        }
        var counts by remember { mutableStateOf(emptyMap<String, Int>()) }
        val countQueries = views.filter { it.childCount == null && it.recursiveItemCount == null }
            .associate { it.id to libraryQuery(it, LibrarySort.RECENT, LibraryFilter.ALL, null) }
        LaunchedEffect(offline, countQueries, home.updatedAtMillis) {
            if (offline || owner == null) return@LaunchedEffect
            countQueries.forEach { (id, countQuery) ->
                launch {
                    try {
                        val count = withContext(Dispatchers.IO) { container.library.libraryCount(owner, countQuery) }
                        if (count != null && container.auth.session.value?.accountKey == owner) {
                            counts = counts + (id to count)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Counts are supplementary. Keep the library available if a count request fails.
                    }
                }
            }
        }
        LibraryContent(
            state = LibraryUiState(
                libraries = views,
                selectedLibraryId = view?.id,
                sort = sort,
                filter = filter,
                genre = genre,
                genres = availableGenres.sorted(),
                items = visible,
                downloadedIds = downloaded,
                offline = offline,
                loading = loading,
                error = error,
                nextOffset = next,
                refreshing = if (view == null) home.isRefreshing else pager.refreshing,
                libraryCounts = counts,
                audioPositions = positions,
            ),
            callbacks = LibraryCallbacks(
                onSelectLibrary = { browseSession.selectedLibraryId = it },
                onSort = { sort = it },
                onFilter = { filter = it },
                onGenre = { genre = it },
                onOpenItem = actions.onOpenItem,
                onNextPage = { next?.let(pager::request) },
                onRetry = { if (view == null) homeRetry++ else pager.retry() },
                onOpenDownloads = { actions.onSelectRoute(AppRoute.DOWNLOADS) },
                onRefresh = when {
                    offline || localOnly || owner == null -> null
                    view == null -> ({ homeRetry += 1 })
                    else -> pager::refresh
                },
            ),
            artwork = rememberBrowseArtworkEnv(container, owner.orEmpty(), snapshot),
            modifier = modifier,
            showTitle = showTitle,
        )
    }
}

@Composable
fun LibraryContent(
    state: LibraryUiState,
    callbacks: LibraryCallbacks,
    artwork: BrowseArtworkEnv = BrowseArtworkEnv(),
    modifier: Modifier = Modifier,
) = LibraryContent(state, callbacks, artwork, modifier, showTitle = true)

@Composable
internal fun LibraryContent(
    state: LibraryUiState,
    callbacks: LibraryCallbacks,
    artwork: BrowseArtworkEnv = BrowseArtworkEnv(),
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    val view = state.libraries.find { it.id == state.selectedLibraryId } ?: state.libraries.firstOrNull()
    val downloadedShows = state.filter == LibraryFilter.DOWNLOADED && view?.libraryFormat() == LibraryFormat.SHOWS
    val aspect = if (downloadedShows) 16f / 9f else view?.libraryFormat()?.aspect ?: (2f / 3f)
    // Keep the first reveal across filtered grids and the tab's SaveableStateProvider.
    val hasRevealedGrid = rememberSaveable { mutableStateOf(false) }
    var largerTiles by rememberSaveable { mutableStateOf(false) }
    CompositionLocalProvider(LocalBrowseArtwork provides artwork) {
        Column(modifier.fillMaxSize().background(jellyShellPageBackground())) {
            if (showTitle) {
                Text(
                    text = "Library",
                    modifier = Modifier
                        .padding(
                            start = FinboySpacing.medium,
                            top = FinboySpacing.sm,
                            end = FinboySpacing.medium,
                            bottom = FinboySpacing.xs,
                        )
                        .semantics { heading() },
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (state.libraries.isNotEmpty()) {
                LibraryTabs(state, view, callbacks.onSelectLibrary)
                Row(
                    Modifier.fillMaxWidth().padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(start = FinboySpacing.medium, end = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        item("sort") { SortPicker(state.sort, state.filter, callbacks.onSort, callbacks.onFilter) }
                        item("genre") { GenrePicker(state, callbacks.onGenre) }
                        item("unwatched") {
                            val selected = state.filter == LibraryFilter.UNPLAYED
                            PillChip("Unwatched", selected, {
                                callbacks.onFilter(if (selected) LibraryFilter.ALL else LibraryFilter.UNPLAYED)
                            }, showCheck = true)
                        }
                    }
                    LibraryLayoutToggle(largerTiles, aspect > 1f) { largerTiles = !largerTiles }
                }
            }
            state.error?.let {
                ErrorState(
                    message = it,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FinboySpacing.medium, vertical = FinboySpacing.small),
                    actionLabel = "Retry",
                    onRetry = callbacks.onRetry,
                )
            }
            key(view?.id, state.sort.name, state.filter.name, state.genre) {
                FinboyRefreshBox(
                    refreshing = state.refreshing,
                    onRefresh = callbacks.onRefresh,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    offline = state.offline,
                ) {
                    LibraryGrid(state, callbacks, aspect, downloadedShows, largerTiles, hasRevealedGrid, Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun LibraryTabs(state: LibraryUiState, view: LibraryView?, onSelectLibrary: (String) -> Unit) {
    val selectedIndex = state.libraries.indexOf(view).coerceAtLeast(0)
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
    LaunchedEffect(selectedIndex) {
        if (scroll.layoutInfo.visibleItemsInfo.none { it.index == selectedIndex }) scroll.scrollToItem(selectedIndex)
    }
    val colors = MaterialTheme.colorScheme
    val palette = FinboyTheme.colors
    LazyRow(
        modifier = Modifier.selectableGroup(),
        state = scroll,
        contentPadding = PaddingValues(horizontal = FinboySpacing.medium, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(state.libraries, key = { it.id }) { library ->
            val selected = library.id == view?.id
            val count = state.libraryCounts[library.id] ?: library.childCount ?: library.recursiveItemCount
            Box(
                Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .then(
                        if (selected) Modifier.liquidTabUnderline(
                            Brush.horizontalGradient(listOf(palette.liquidStart, palette.liquidMid, palette.liquidEnd)),
                        ) else Modifier,
                    )
                    .selectable(selected, role = Role.Tab, onClick = { onSelectLibrary(library.id) }),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    Modifier.padding(bottom = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(library.name, style = MaterialTheme.typography.titleMedium,
                        color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (count != null) {
                        Text(count.toString(), style = MaterialTheme.typography.labelSmall.tabular(),
                            color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun Modifier.liquidTabUnderline(brush: Brush) = drawWithCache {
    val thickness = 2.dp.toPx()
    onDrawBehind {
        drawRoundRect(brush, Offset(0f, size.height - thickness), Size(size.width, thickness), CornerRadius(thickness / 2f))
    }
}

private fun libraryGridColumns(largerTiles: Boolean, landscape: Boolean) =
    (if (landscape) 2 else 3) - if (largerTiles) 1 else 0

@Composable
private fun LibraryLayoutToggle(largerTiles: Boolean, landscape: Boolean, onToggle: () -> Unit) {
    val ink = if (largerTiles) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.size(48.dp).semantics {
            contentDescription = if (largerTiles) "Show compact grid" else "Show larger tiles"
        }.clickable(role = Role.Button, onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(19.dp)) {
            val gap = 3.dp.toPx()
            val columns = libraryGridColumns(largerTiles, landscape)
            val width = (size.width - (columns - 1) * gap) / columns
            val height = (size.height - gap) / 2
            repeat(2) { row ->
                repeat(columns) { column ->
                    drawRoundRect(ink, Offset(column * (width + gap), row * (height + gap)),
                        Size(width, height), CornerRadius(1.3.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                }
            }
        }
    }
}

@Composable
private fun SortPicker(
    selected: LibrarySort,
    filter: LibraryFilter,
    onSort: (LibrarySort) -> Unit,
    onFilter: (LibraryFilter) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val otherFilter = filter == LibraryFilter.DOWNLOADED || filter == LibraryFilter.FAVORITES
    Box {
        BrowseMenuTrigger(
            label = if (otherFilter) filter.label else selected.label,
            expanded = open,
            onClick = { open = true },
            selected = otherFilter,
            description = "Sort and more filters",
        )
        JellyMenu(expanded = open, onDismissRequest = { open = false }) {
            Text("Sort by", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (sort in LibrarySort.entries) {
                JellyMenuItem(
                    text = { Text(sort.label) },
                    selected = sort == selected,
                    onClick = { open = false; onSort(sort) },
                    trailingIcon = if (sort == selected) ({
                        FinboyIcon(FinboyIconKind.CHECK, contentDescription = "Selected")
                    }) else null,
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text("Show", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (choice in listOf(LibraryFilter.ALL, LibraryFilter.DOWNLOADED, LibraryFilter.FAVORITES)) {
                JellyMenuItem(
                    text = { Text(if (choice == LibraryFilter.ALL) "All titles" else choice.label) },
                    selected = choice == filter,
                    onClick = { open = false; onFilter(choice) },
                )
            }
        }
    }
}

@Composable
private fun GenrePicker(state: LibraryUiState, onGenre: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        BrowseMenuTrigger(
            label = state.genre ?: "Genre",
            expanded = open,
            onClick = { open = true },
            selected = state.genre != null,
        )
        JellyMenu(expanded = open, onDismissRequest = { open = false }) {
            for (genre in listOf(null) + state.genres) {
                JellyMenuItem(
                    text = { Text(genre ?: "All genres") },
                    selected = genre == state.genre,
                    onClick = { open = false; onGenre(genre) },
                )
            }
        }
    }
}

@Composable
private fun LibraryGrid(
    state: LibraryUiState,
    callbacks: LibraryCallbacks,
    aspect: Float,
    downloadedShows: Boolean,
    largerTiles: Boolean,
    hasRevealedGrid: MutableState<Boolean>,
    modifier: Modifier,
) {
    val grid = rememberLazyGridState()
    val showPlaceholders = state.loading || state.items.isEmpty()
    val scroll = rememberJellyScrollState()
    val entrance = remember { if (hasRevealedGrid.value) null else LibraryGridEntrance() }
    val animateEntrance = jellyMotionLevel() == JellyMotionLevel.Lively
    LaunchedEffect(showPlaceholders, animateEntrance) {
        if (!showPlaceholders && entrance != null && !hasRevealedGrid.value) {
            if (animateEntrance) {
                entrance.initialItems = snapshotFlow {
                    grid.layoutInfo.visibleItemsInfo.filter { it.contentType == "title" }
                }.first { it.isNotEmpty() }.mapIndexed { rank, item -> item.key to rank }.toMap()
            }
            hasRevealedGrid.value = true
            if (animateEntrance) entrance.play() else entrance.finish()
        } else if (!animateEntrance || showPlaceholders && hasRevealedGrid.value) {
            entrance?.finish()
        }
    }
    val latestCallbacks by rememberUpdatedState(callbacks)
    var target by remember { mutableStateOf<Char?>(null) }
    val nearEnd by remember(state.items.size) {
        derivedStateOf {
            state.items.isEmpty() || (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= state.items.size - 20
        }
    }
    LaunchedEffect(target, state.items, state.nextOffset, nearEnd) {
        val letter = target
        val index = letter?.let { scrubberIndex(state.items, it, bySeries = downloadedShows) } ?: -1
        when {
            index >= 0 -> { grid.scrollToItem(index); target = null }
            letter != null && state.nextOffset != null -> latestCallbacks.onNextPage()
            letter != null -> target = null
            nearEnd && state.nextOffset != null -> latestCallbacks.onNextPage()
        }
    }
    val showIndex = state.sort == LibrarySort.TITLE && state.items.isNotEmpty()
    Box(modifier.fillMaxWidth()) {
        val empty = state.items.isEmpty() && !state.loading && state.nextOffset == null
        if (empty) {
            if (state.error == null) Box(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(FinboySpacing.medium)
                    .padding(bottom = LocalJellyShellBottomInset.current),
            ) {
                if (state.offline) {
                    EmptyState(
                        title = "No saved titles here",
                        message = "Open Downloads to see everything available offline.",
                        actionLabel = "Open Downloads",
                        onAction = callbacks.onOpenDownloads,
                        icon = FinboyIconKind.CLOUD_OFF,
                    )
                } else {
                    EmptyState(
                        title = "No titles here",
                        message = if (state.libraries.isEmpty()) "Your libraries will appear here."
                        else "Try another library or filter.",
                        icon = FinboyIconKind.LIBRARY,
                    )
                }
            }
        } else {
            FinboyShimmerScope(loading = showPlaceholders) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(libraryGridColumns(largerTiles, aspect > 1f)),
                    modifier = Modifier.fillMaxSize().nestedScroll(scroll.connection),
                    state = if (showPlaceholders) rememberLazyGridState() else grid,
                    contentPadding = PaddingValues(
                        start = FinboySpacing.medium,
                        top = 5.dp,
                        end = if (showIndex) 48.dp else FinboySpacing.medium,
                        bottom = FinboySpacing.sm + LocalJellyShellBottomInset.current,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (showPlaceholders) items(8, key = { "skeleton-$it" }) {
                        BrowseSkeleton(aspect, Modifier.fillMaxWidth())
                    } else items(state.items, key = { it.id }, contentType = { "title" }) { item ->
                        LibraryTile(
                            item, aspect, item.id in state.downloadedIds, state.audioPositions[item.id], callbacks.onOpenItem,
                            Modifier.jellyScroll(scroll, Orientation.Vertical, strength = 0.52f)
                                .then(if (animateEntrance) entrance?.modifier(item.id) ?: Modifier else Modifier),
                        )
                    }
                }
            }
            if (showIndex) {
                Box(Modifier.align(Alignment.CenterEnd).padding(bottom = LocalJellyShellBottomInset.current)) {
                    AlphaScrubber { letter -> target = letter }
                }
            }
        }
    }
}

/** Shares one clock across the first visible set. Recycled and appended tiles draw immediately. */
private class LibraryGridEntrance {
    var initialItems by mutableStateOf<Map<Any, Int>?>(null)
    private var elapsed by mutableLongStateOf(0L)
    private val rise = TargetBasedAnimation(JellyMotion.Goo, Float.VectorConverter, 0f, 1f)

    suspend fun play() {
        val count = initialItems?.size ?: 0
        val duration = rise.durationNanos + (count * STEP).coerceAtMost(MAX_DELAY)
        elapsed = 0L
        val start = withFrameNanos { it }
        while (elapsed < duration) {
            elapsed = withFrameNanos { it - start }
        }
    }

    fun finish() {
        if (initialItems == null) initialItems = emptyMap()
        elapsed = Long.MAX_VALUE
    }

    fun modifier(key: Any) = Modifier.graphicsLayer {
        val items = initialItems
        val rank = items?.get(key)
        if (items == null) {
            alpha = 0.78f
        } else if (rank != null) {
            val delay = (rank * STEP).coerceAtMost(MAX_DELAY)
            val time = (elapsed - delay).coerceIn(0L, rise.durationNanos)
            val position = rise.getValueFromNanos(time)
            alpha = 0.78f + 0.22f * (time / 180_000_000f).coerceIn(0f, 1f)
            scaleX = 0.965f + 0.035f * position
            scaleY = scaleX
            translationY = 9.dp.toPx() * (1f - position)
        }
    }

    private companion object {
        const val STEP = 24_000_000L
        const val MAX_DELAY = 216_000_000L
    }
}

@Composable
private fun LibraryTile(
    item: MediaItem,
    aspect: Float,
    offlineReady: Boolean,
    audioPosition: AudioPosition?,
    onOpen: (String) -> Unit,
    modifier: Modifier,
) {
    val subtitle = listOfNotNull(
        item.takeIf { it.type == "Episode" }?.episodeContext(),
        item.productionYear?.toString(),
    ).joinToString("\n")
    BrowseCard(
        item = item,
        aspectRatio = aspect,
        modifier = modifier.fillMaxWidth(),
        subtitle = subtitle,
        progress = item.browseProgress(audioPosition),
        offlineReady = offlineReady,
        showWatched = audioPosition == null,
        onClick = { onOpen(item.id) },
    )
}
