package dev.boy.finboy.browse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.BrowseQuery
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyStripBanner
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.Fin
import dev.boy.finboy.core.data.AudioPosition
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyIconButton
import dev.boy.finboy.core.ui.jelly.JellyIconButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.LiquidProgressIndeterminate
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.jellyShellPageBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

data class SearchCallbacks(
    val onQueryChange: (String) -> Unit = {},
    val onSelectFilter: (SearchFilter) -> Unit = {},
    val onOpenItem: (String) -> Unit = {},
    val onRetry: () -> Unit = {},
)

@Composable
fun SearchScreen(container: AppContainer, actions: AppRouteActions, modifier: Modifier = Modifier) {
    val session by container.auth.session.collectAsStateWithLifecycle()
    val accountKey = session?.accountKey ?: return
    key(accountKey) {
        val route by container.auth.routeState.collectAsStateWithLifecycle()
        val snapshot by container.downloads.snapshot.collectAsStateWithLifecycle()
        val positions by container.audioPositions.positions.collectAsStateWithLifecycle()
        val views by container.library.views.collectAsStateWithLifecycle()
        val offline = route.route == Route.OFFLINE
        val scope = rememberCoroutineScope()
        val controller = remember(container, scope) {
            SearchController(
                scope = scope,
                search = { term, local ->
                    withContext(Dispatchers.IO) {
                        if (container.auth.session.value?.accountKey != accountKey) return@withContext emptyList()
                        val rows = container.library.search(term, offlineOnly = local)
                        if (container.auth.session.value?.accountKey == accountKey) rows else emptyList()
                    }
                },
                downloadedItems = { container.downloads.snapshot.value.completed.map { it.item } },
            )
        }
        var query by rememberSaveable { mutableStateOf("") }
        var recentQueries by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
        var filter by rememberSaveable { mutableStateOf(SearchFilter.ALL) }
        val current by controller.state.collectAsStateWithLifecycle()
        val completed = remember(snapshot) { snapshot.completed.map { it.item } }
        LaunchedEffect(controller, query, offline, if (offline) completed else emptyList()) {
            controller.submit(query, offline)
        }
        LaunchedEffect(current.status, current.query, query) {
            val term = current.query
            if (current.status == SearchStatus.RESULTS && term.isNotBlank() && term == query.trim()) {
                recentQueries = ArrayList(listOf(term) + recentQueries.filterNot { it.equals(term, ignoreCase = true) }.take(4))
            }
        }
        // Online search uses a stale-while-revalidate page. Follow its later cache updates.
        val observedTerm = current.query.takeIf {
            !offline && !current.isOffline && current.status == SearchStatus.RESULTS && it == query.trim()
        }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(observedTerm, lifecycle) {
            if (observedTerm != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                flow { emitAll(container.library.observeBrowse(BrowseQuery(searchTerm = observedTerm, limit = 100))) }
                    .flowOn(Dispatchers.Default).collect { page ->
                        if (page != null && container.auth.session.value?.accountKey == accountKey) {
                            controller.updateOnlineResults(observedTerm, page.items)
                        }
                    }
            }
        }
        SearchContent(
            state = remember(current, query, filter, offline, completed) {
                current.withCatalog(query, filter, offline, completed)
            }.copy(
                recentQuery = recentQueries.firstOrNull(),
                audioPositions = positions,
                videoLibraryIds = remember(views) {
                    views.filter { it.collectionType.equals("homevideos", true) }.mapTo(mutableSetOf(), MediaItem::id)
                },
            ),
            callbacks = SearchCallbacks(
                onQueryChange = {
                    query = it
                    controller.submit(it, offline)
                },
                onSelectFilter = { filter = it },
                onOpenItem = actions.onOpenItem,
                onRetry = controller::retry,
            ),
            recentQueries = recentQueries,
            artwork = rememberBrowseArtworkEnv(container, accountKey, snapshot),
            modifier = modifier,
        )
    }
}

@Composable
fun SearchContent(
    state: SearchUiState,
    callbacks: SearchCallbacks,
    artwork: BrowseArtworkEnv = BrowseArtworkEnv(),
    modifier: Modifier = Modifier,
    recentQueries: List<String> = listOfNotNull(state.recentQuery),
) {
    val showingResults = state.status == SearchStatus.RESULTS || state.results.isNotEmpty()
    val listState = key(state.query.trim(), state.filter.name, showingResults) {
        rememberLazyListState()
    }
    val filterListState = rememberLazyListState(initialFirstVisibleItemIndex = state.filter.ordinal)
    val rows = remember(state.results, state.filter, state.downloadedIds, state.videoLibraryIds) {
        state.filteredResults()
    }
    CompositionLocalProvider(LocalBrowseArtwork provides artwork) {
        Column(modifier.fillMaxSize().background(jellyShellPageBackground())) {
            LibrarySearchField(
                value = state.query,
                onValueChange = callbacks.onQueryChange,
                modifier = Modifier.padding(
                    start = FinboySpacing.medium,
                    end = FinboySpacing.medium,
                    top = FinboySpacing.sm,
                ),
            )
            LazyRow(
                state = filterListState,
                contentPadding = PaddingValues(horizontal = FinboySpacing.medium, vertical = FinboySpacing.small),
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
            ) {
                items(SearchFilter.entries, key = { it.name }) { filter ->
                    PillChip(filter.label, state.filter == filter, { callbacks.onSelectFilter(filter) })
                }
            }
            if (state.isOffline) {
                FinboyStripBanner(
                    title = "Searching downloads & cached items",
                    accentColor = FinboyTheme.colors.routeOffline,
                    icon = FinboyIconKind.CLOUD_OFF,
                    modifier = Modifier.padding(horizontal = FinboySpacing.medium),
                )
            }
            Box(Modifier.fillMaxWidth().height(4.dp).padding(horizontal = FinboySpacing.medium)) {
                if (state.status == SearchStatus.LOADING) {
                    LiquidProgressIndeterminate(height = 4.dp)
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(
                    start = FinboySpacing.medium, top = FinboySpacing.sm, end = FinboySpacing.medium,
                    bottom = FinboySpacing.sm + LocalJellyShellBottomInset.current,
                ),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
            ) {
                when {
                    state.status == SearchStatus.IDLE -> item("idle") {
                        if (recentQueries.isEmpty()) {
                            SearchEmpty("Find in your library", "Search for a title, series, or artist.")
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs)) {
                                Text(
                                    text = if (recentQueries.size == 1) "Recent search" else "Recent searches",
                                    modifier = Modifier.semantics { heading() },
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
                                    items(recentQueries) { recent ->
                                        Box(Modifier.widthIn(max = 260.dp)) {
                                            PillChip(
                                                label = recent,
                                                selected = false,
                                                onClick = { callbacks.onQueryChange(recent) },
                                                role = Role.Button,
                                                leadingContent = { ink -> RecentSearchClock(ink) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    state.status == SearchStatus.ERROR -> item("error") {
                        EmptyState(
                            title = "Search unavailable",
                            message = "Couldn’t complete the search.",
                            actionLabel = "Retry",
                            onAction = callbacks.onRetry,
                            icon = FinboyIconKind.INFO,
                            mood = FinMood.Droop,
                        )
                    }
                    state.status == SearchStatus.RESULTS && rows.isEmpty() -> item("empty") {
                        SearchEmpty(
                            "No matches for “${state.query.trim()}”",
                            "Try a different search or filter.",
                            if (state.isOffline) FinMood.Droop else FinMood.Float,
                        )
                    }
                }
                if (state.status != SearchStatus.IDLE) {
                    items(rows, key = { "result:${it.id}" }) { item ->
                        val downloaded = item.id in state.downloadedIds
                        SearchResultRow(item, downloaded, state.videoLibraryIds, state.audioPositions[item.id]) {
                            callbacks.onOpenItem(item.id)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibrarySearchField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        shape = FinboyShapes.pill,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh,
            unfocusedContainerColor = colors.surfaceContainer,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        placeholder = {
            Text("Search library", color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        leadingIcon = { FinboyIcon(FinboyIconKind.SEARCH, tint = colors.onSurfaceVariant) },
        trailingIcon = if (value.isEmpty()) null else ({
            JellyIconButton(
                FinboyIconKind.CLOSE,
                contentDescription = "Clear search",
                onClick = { onValueChange("") },
                style = JellyIconButtonStyle.Ghost,
                visualSize = 32.dp,
                iconSize = 18.dp,
            )
        }),
    )
}

@Composable
private fun SearchEmpty(title: String, message: String, mood: FinMood = FinMood.Float) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 35.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Fin(mood = mood, size = 90.dp, modifier = Modifier.alpha(0.72f))
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center)
    }
}

@Composable
private fun RecentSearchClock(ink: Color) {
    Canvas(Modifier.size(16.dp).semantics { contentDescription = "Search again" }) {
        val radius = size.minDimension * 0.38f
        val stroke = 1.3.dp.toPx()
        val top = center - Offset(0f, radius * 0.61f)
        val end = center + Offset(radius * 0.45f, radius * 0.23f)
        drawCircle(ink, radius = radius, style = Stroke(stroke))
        drawLine(ink, top, center, stroke, StrokeCap.Round)
        drawLine(ink, center, end, stroke, StrokeCap.Round)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchResultRow(
    item: MediaItem,
    downloaded: Boolean,
    videoLibraryIds: Set<String>,
    audioPosition: AudioPosition?,
    onOpen: () -> Unit,
) {
    val episode = item.type.equals("Episode", true)
    val video = item.isHomeVideo(videoLibraryIds)
    val person = item.type.equals("Person", true)
    val ratio = when {
        episode || video || item.isAudio -> 16f / 9f
        person -> 1f
        else -> 2f / 3f
    }
    val subtitle = if (episode) item.episodeContext() else null
    val type = when {
        item.isAudio -> "Set"
        video -> "YT"
        else -> item.type.ifBlank { null }
    }
    val interactionSource = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .jelly(interactionSource, depth = JellyDepth.Soft)
            .browseMatte(FinboyShapes.landscapeCard)
            .clip(FinboyShapes.landscapeCard)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onOpen,
            )
            .padding(FinboySpacing.small),
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(84.dp), contentAlignment = Alignment.Center) {
            PosterArtwork(
                item = item,
                aspect = ratio,
                progress = item.browseProgress(audioPosition),
                download = ItemDownloadState(),
                modifier = Modifier.width(if (ratio < 1f) 55.dp else 84.dp),
                widthPx = 240,
            )

        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs)) {
            Text(
                text = item.name.ifBlank { "Untitled item" },
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                maxLines = if (LocalDensity.current.fontScale >= 1.5f) 4 else 3,
                overflow = TextOverflow.Ellipsis,
            )
            val metadata = listOfNotNull(type, subtitle ?: item.productionYear?.toString()).joinToString(" · ")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (metadata.isNotEmpty()) {
                    Text(
                        text = metadata,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (downloaded) DetailOfflineBadge()
            }
        }
    }
}
