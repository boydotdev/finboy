package dev.boy.finboy.requests

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyEmptyState
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboySectionLabel
import dev.boy.finboy.core.ui.FinboyShimmerScope
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import dev.boy.finboy.core.ui.jelly.jellyScroll
import dev.boy.finboy.core.ui.jelly.rememberJellyScrollState

internal val RequestShelf.label: String get() = when (this) {
    RequestShelf.TRENDING -> "Trending"
    RequestShelf.MOVIES -> "Popular movies"
    RequestShelf.SHOWS -> "Popular shows"
    RequestShelf.UPCOMING_MOVIES -> "Upcoming movies"
    RequestShelf.UPCOMING_SHOWS -> "Upcoming shows"
}

@Composable
internal fun RequestDiscoverContent(state: RequestsUiState, offline: Boolean, callbacks: RequestsCallbacks) {
    val inset = FinboySpacing.medium
    val shelfWidth = 120.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.45f)
    FinboyShimmerScope(loading = state.isLoadingDiscover) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = FinboySpacing.xs, bottom = FinboySpacing.large + LocalJellyShellBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.lg),
        ) {
            state.verificationMessage?.let { message ->
                item(key = "verification") {
                    SessionVerificationError(
                        message = message,
                        offline = offline,
                        onVerify = callbacks.onRetryVerification,
                        modifier = Modifier.padding(horizontal = inset),
                    )
                }
            }
            val hasReadShelves = state.shelves.isNotEmpty() || offline
            val empty = state.shelves.values.all { it.isEmpty() } && state.shelfErrors.isEmpty()
            if (hasReadShelves && empty && !state.isLoadingDiscover) {
                item(key = "empty") {
                    FinboyEmptyState(
                        title = if (offline) "No saved titles" else "No titles yet",
                        message = if (offline) {
                            "Connect to browse movies and shows."
                        } else {
                            "Check back for new movies and shows."
                        },
                        icon = if (offline) FinboyIconKind.CLOUD_OFF else FinboyIconKind.MOVIE,
                        mood = if (offline) FinMood.Droop else FinMood.Float,
                        modifier = Modifier.padding(horizontal = inset),
                    )
                }
            }
            items(RequestShelf.entries, key = RequestShelf::name) { shelf ->
                val titles = state.shelves[shelf].orEmpty()
                val error = state.shelfErrors[shelf]
                if (titles.isNotEmpty() || error != null || state.isLoadingDiscover) {
                    Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
                        FinboySectionLabel(
                            text = shelf.label,
                            actionLabel = "See all",
                            onAction = if (titles.isNotEmpty() && !offline) {
                                { callbacks.onOpenShelf(shelf) }
                            } else {
                                null
                            },
                            actionContentDescription = "See all ${shelf.label.lowercase()}",
                            modifier = Modifier.padding(horizontal = inset),
                        )
                        if (error != null) {
                            ErrorState(
                                message = error,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = inset),
                                actionLabel = if (offline) null else "Retry",
                                onRetry = callbacks.onRetry,
                                compact = true,
                            )
                        }
                        if (titles.isNotEmpty() || (state.isLoadingDiscover && error == null)) {
                            val scroll = rememberJellyScrollState()
                            LazyRow(
                                modifier = Modifier.nestedScroll(scroll.connection),
                                contentPadding = PaddingValues(horizontal = inset),
                                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
                            ) {
                                items(titles, key = RequestCatalogItem::catalogKey) { item ->
                                    RequestPosterCard(
                                        item, offline, callbacks.onOpenDetail,
                                        Modifier.width(shelfWidth).jellyScroll(scroll, Orientation.Horizontal),
                                    )
                                }
                                if (state.isLoadingDiscover && titles.isEmpty() && error == null) {
                                    items(4) {
                                        RequestPosterSkeleton(Modifier.width(shelfWidth).jellyScroll(scroll, Orientation.Horizontal))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
