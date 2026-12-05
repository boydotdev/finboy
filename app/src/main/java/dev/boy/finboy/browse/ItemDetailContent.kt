package dev.boy.finboy.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import dev.boy.finboy.core.data.backdropArtwork
import dev.boy.finboy.core.data.primaryArtwork
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.ui.BlurHash
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboyShimmerBox
import dev.boy.finboy.core.ui.FinboyShimmerScope
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyBackdrop
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyLoader
import dev.boy.finboy.core.ui.jelly.JellySnackbar
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset

@Composable
fun ItemDetailContent(
    state: ItemDetailUiState,
    callbacks: ItemDetailCallbacks,
    artwork: BrowseArtworkEnv = BrowseArtworkEnv(),
    modifier: Modifier = Modifier,
) {
    val item = state.item
    CompositionLocalProvider(LocalBrowseArtwork provides artwork) {
        val background = MaterialTheme.colorScheme.background
        BoxWithConstraints(modifier.fillMaxSize().background(background)) {
            val list = rememberLazyListState()
            val heroHeight = (maxHeight * 0.40f).coerceIn(210.dp, 460.dp)
            val artHash = item?.let { if (it.isAudio) it.primaryArtwork() else it.backdropArtwork() }?.blurHash
            val light = remember(artHash) { detailArtworkLight(artHash) }
            if (item != null) {
                val poolHeight = (heroHeight + 270.dp).coerceAtMost(maxHeight)
                JellyBackdrop(Modifier.fillMaxWidth().height(poolHeight), accentTint = light.tint)
                Box(Modifier.fillMaxWidth().height(poolHeight).background(neutralArtworkFade(0.60f, background)))
            }
            if (item == null) {
                DetailUnavailable(state, callbacks)
            } else {
                val variant = item.detailVariant()
                val seasons = remember(state.seasons) { orderedSeasons(state.seasons) }
                val selectedSeason = seasons.firstOrNull { it.id == state.selectedSeasonId }?.id
                    ?: defaultDetailSeason(seasons, state.episodesBySeason)
                val allEpisodes = remember(seasons, state.episodesBySeason) {
                    seasons.flatMap { orderedEpisodes(state.episodesBySeason[it.id].orEmpty()) }.distinctBy(MediaItem::id)
                }
                val seasonEpisodes = remember(selectedSeason, state.episodesBySeason) {
                    orderedEpisodes(state.episodesBySeason[selectedSeason].orEmpty())
                }
                LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxSize().testTag("item-detail"),
                    contentPadding = PaddingValues(bottom = FinboySpacing.large + LocalJellyShellBottomInset.current),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.medium),
                ) {
                    item("hero") {
                        DetailHero(item, variant, state.localHeroUri, heroHeight, state, callbacks)
                    }
                    if (variant == DetailVariant.SERIES) {
                        val season = seasons.firstOrNull { it.id == selectedSeason }
                        item("series-actions") {
                            SeriesActions(item, season, allEpisodes, seasonEpisodes, state, callbacks)
                        }
                    }
                    item("actions") {
                        DetailActions(item, state, callbacks, Modifier.padding(horizontal = FinboySpacing.medium))
                    }
                    if (variant == DetailVariant.EPISODE && !item.seriesId.isNullOrBlank()) {
                        item("series-link") {
                            JellyButton(
                                label = "Go to series",
                                onClick = { callbacks.onOpenItem(item.seriesId) },
                                modifier = Modifier.padding(horizontal = FinboySpacing.medium),
                                style = JellyButtonStyle.Ghost,
                            )
                        }
                    }
                    val tracks = item.detailStreams()
                    if (!item.isAudio && tracks.any { it.type.equals("Audio", true) || it.type.equals("Subtitle", true) }) {
                        item("tracks") {
                            DetailTrackSelectors(tracks, state, callbacks, Modifier.padding(horizontal = FinboySpacing.medium))
                        }
                    }
                    if (!item.overview.isNullOrBlank()) {
                        item("overview") { DetailOverview(item.overview, Modifier.padding(horizontal = FinboySpacing.medium)) }
                    }
                    if (variant == DetailVariant.SERIES) {
                        if (seasons.isNotEmpty()) item("season-tabs") {
                            val selectedIndex = seasons.indexOfFirst { it.id == selectedSeason }.coerceAtLeast(0)
                            val tabs = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
                            LaunchedEffect(selectedIndex) {
                                if (tabs.layoutInfo.visibleItemsInfo.none { it.index == selectedIndex }) {
                                    tabs.scrollToItem(selectedIndex)
                                }
                            }
                            LazyRow(
                                state = tabs,
                                contentPadding = PaddingValues(horizontal = FinboySpacing.medium, vertical = 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                            ) {
                                items(seasons, key = MediaItem::id) { tab ->
                                    PillChip(tab.seasonLabel(), tab.id == selectedSeason, { callbacks.onSelectSeason(tab.id) })
                                }
                            }
                        }
                        val episodeError = state.episodeErrors[selectedSeason]
                        val episodesLoaded = selectedSeason in state.episodesBySeason
                        if (state.seasonsError != null || episodeError != null) {
                            item("seasons-error") {
                                Box(Modifier.padding(horizontal = FinboySpacing.medium)) {
                                    EmptyState(
                                        title = "Episodes unavailable",
                                        message = episodeError ?: requireNotNull(state.seasonsError),
                                        actionLabel = "Retry",
                                        onAction = callbacks.onRetry,
                                        icon = FinboyIconKind.INFO,
                                    )
                                }
                            }
                        }
                        if (state.isLoadingSeasons && seasons.isEmpty() ||
                            selectedSeason != null && !episodesLoaded && episodeError == null
                        ) {
                            item("loading-episodes") { DetailLoading("Loading episodes") }
                        } else if (seasons.isNotEmpty() && episodesLoaded && seasonEpisodes.isEmpty() && episodeError == null) {
                            item("empty-episodes") {
                                Box(Modifier.padding(horizontal = FinboySpacing.medium)) {
                                    EmptyState("No episodes", "This season is empty.", icon = FinboyIconKind.TV)
                                }
                            }
                        } else if (seasons.isEmpty() && !state.isLoadingSeasons && state.seasonsError == null) {
                            item("empty-seasons") {
                                Box(Modifier.padding(horizontal = FinboySpacing.medium)) {
                                    EmptyState("No seasons", "This series has no seasons.", icon = FinboyIconKind.TV)
                                }
                            }
                        }
                        items(seasonEpisodes, key = { "episode:${it.id}" }, contentType = { "episode" }) { episode ->
                            DetailEpisodeRow(episode, state, callbacks, Modifier.padding(horizontal = FinboySpacing.medium))
                        }
                    }
                    if (item.type.equals("Season", ignoreCase = true)) {
                        val episodes = state.episodesBySeason[item.id].orEmpty()
                        val episodeError = state.episodeErrors[item.id]
                        item("season-download") {
                            Column(
                                modifier = Modifier.padding(horizontal = FinboySpacing.medium),
                                verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                            ) {
                                SeasonDownloadButton(episodes, item.name, state, callbacks)
                                if (episodeError != null) {
                                    EmptyState(
                                        title = "Episodes unavailable",
                                        message = episodeError,
                                        actionLabel = "Retry",
                                        onAction = callbacks.onRetry,
                                        icon = FinboyIconKind.INFO,
                                    )
                                }
                            }
                        }
                    }
                    if (variant == DetailVariant.AUDIO && item.chapters.isNotEmpty()) {
                        item("chapters") { DetailChapters(item.chapters) }
                    }
                    if (variant != DetailVariant.AUDIO && item.people.isNotEmpty()) {
                        item("cast") { DetailCast(item.people) }
                    }
                    if (state.similar.isNotEmpty()) {
                        item("similar") {
                            Shelf("Similar", state.similar, MediaItem::id) { similar ->
                                BrowseCard(
                                    item = similar,
                                    width = 124.dp,
                                    downloadState = state.downloadState(similar.id),
                                    onClick = { callbacks.onOpenItem(similar.id) },
                                )
                            }
                        }
                    }
                }
            }
            DetailStatusScrim(list, light, background)
            state.message?.let { message ->
                JellySnackbar(
                    message = message,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = LocalJellyShellBottomInset.current)
                        .padding(FinboySpacing.small),
                    actionLabel = "Dismiss",
                    onAction = callbacks.onDismissMessage,
                )
            }
        }
    }
}

/** Keep scrolling text out of the system chrome while preserving the hero's edge-to-edge art. */
@Composable
private fun DetailStatusScrim(list: LazyListState, light: DetailArtworkLight, background: Color) {
    val statusHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    if (statusHeight == 0.dp) return
    val dark = background.luminance() < 0.5f
    val shade = if (dark) Color.Black else Color.White
    val opacity = if (dark) (0.16f + 0.45f * light.peak).coerceAtMost(0.45f)
        else (0.16f + 0.45f * (1f - light.low)).coerceAtMost(0.55f)
    Box(
        Modifier.fillMaxWidth().height(100.dp).drawWithCache {
            val chrome = statusHeight.toPx().coerceAtMost(size.height)
            val hero = Brush.verticalGradient(
                0f to shade.copy(alpha = opacity),
                chrome / size.height to shade.copy(alpha = opacity),
                1f to Color.Transparent,
            )
            val scrolled = Brush.verticalGradient(
                0f to background,
                chrome / size.height to background,
                ((chrome + 12.dp.toPx()) / size.height).coerceAtMost(1f) to Color.Transparent,
            )
            onDrawBehind {
                val atTop = list.firstVisibleItemIndex == 0
                val scrolledAlpha = if (atTop) (list.firstVisibleItemScrollOffset / size.height).coerceIn(0f, 1f) else 1f
                if (scrolledAlpha < 1f) drawRect(hero, alpha = 1f - scrolledAlpha)
                if (scrolledAlpha > 0f) drawRect(scrolled, alpha = scrolledAlpha)
            }
        },
    )
}

private data class DetailArtworkLight(val tint: Color?, val peak: Float = 1f, val low: Float = 0f)

private fun detailArtworkLight(hash: String?): DetailArtworkLight {
    val preview = BlurHash.decode(hash, 12, 12) ?: return DetailArtworkLight(null)
    var peak = 0f
    var low = 1f
    var weight = 0f
    var red = 0f
    var green = 0f
    var blue = 0f
    for (y in 0 until preview.height) {
        for (x in 0 until preview.width) {
            val color = Color(preview.getPixel(x, y))
            if (y < preview.height / 3) {
                val luminance = color.luminance()
                peak = maxOf(peak, luminance)
                low = minOf(low, luminance)
            }
            val chroma = maxOf(color.red, color.green, color.blue) - minOf(color.red, color.green, color.blue)
            weight += chroma
            red += color.red * chroma
            green += color.green * chroma
            blue += color.blue * chroma
        }
    }
    val tint = if (weight > 0f) Color(red / weight, green / weight, blue / weight) else null
    return DetailArtworkLight(tint, peak, low)
}

@Composable
private fun DetailUnavailable(state: ItemDetailUiState, callbacks: ItemDetailCallbacks) {
    if (state.isLoading) {
        FinboyShimmerScope {
            Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.medium)) {
                Box(Modifier.fillMaxWidth().padding(horizontal = FinboySpacing.medium).aspectRatio(16f / 9f)) {
                    FinboyShimmerBox(Modifier.matchParentSize(), FinboyShapes.hero)
                    DetailBackButton(callbacks.onBack, Modifier.padding(FinboySpacing.small))
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FinboySpacing.medium)
                        .semantics { contentDescription = "Loading item" },
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
                ) {
                    FinboyShimmerBox(Modifier.fillMaxWidth(0.64f).height(32.dp), FinboyShapes.small)
                    FinboyShimmerBox(Modifier.fillMaxWidth(0.38f).height(16.dp), FinboyShapes.small)
                    Row(horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
                        repeat(2) { FinboyShimmerBox(Modifier.weight(1f).height(56.dp), FinboyShapes.pill) }
                    }
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FinboySpacing.medium, vertical = FinboySpacing.sm)
                .padding(bottom = LocalJellyShellBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.medium),
        ) {
            DetailBackButton(callbacks.onBack)
            EmptyState(
                title = "Item unavailable",
                message = state.error ?: "This item couldn’t be opened.",
                actionLabel = "Retry",
                onAction = callbacks.onRetry,
                icon = FinboyIconKind.INFO,
                mood = FinMood.Droop,
            )
        }
    }
}

@Composable
internal fun DetailLoading(label: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = FinboySpacing.medium, vertical = FinboySpacing.small),
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        JellyLoader(Modifier.size(30.dp, 24.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
