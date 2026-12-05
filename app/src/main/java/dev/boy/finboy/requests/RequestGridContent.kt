package dev.boy.finboy.requests

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyEmptyState
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyShimmerScope
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.LoadingState
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import dev.boy.finboy.core.ui.jelly.jellyScroll
import dev.boy.finboy.core.ui.jelly.rememberJellyScrollState

@Composable
internal fun RequestGridContent(
    title: String,
    items: List<RequestCatalogItem>,
    page: RequestPageState,
    emptyTitle: String,
    emptyMessage: String,
    offline: Boolean,
    verificationMessage: String?,
    callbacks: RequestsCallbacks,
) {
    // Grow cards with the text while keeping two columns at 360dp.
    val minWidth = 112.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
    val scroll = rememberJellyScrollState()
    FinboyShimmerScope(loading = items.isEmpty() && page.loading && !offline) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minWidth),
            modifier = Modifier.fillMaxSize().nestedScroll(scroll.connection),
            contentPadding = PaddingValues(
                start = FinboySpacing.medium,
                top = FinboySpacing.small,
                end = FinboySpacing.medium,
                bottom = FinboySpacing.large + LocalJellyShellBottomInset.current,
            ),
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.medium),
        ) {
            item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
            }
            verificationMessage?.let { message ->
                item(key = "verification", span = { GridItemSpan(maxLineSpan) }) {
                    SessionVerificationError(message, offline, callbacks.onRetryVerification)
                }
            }
            if (items.isEmpty() && page.loading && !offline) {
                items(6, key = { "skeleton-$it" }) {
                    RequestPosterSkeleton(Modifier.jellyScroll(scroll, Orientation.Vertical))
                }
            } else {
                items(items, key = RequestCatalogItem::catalogKey) { item ->
                    RequestPosterCard(
                        item, offline, callbacks.onOpenDetail,
                        Modifier.jellyScroll(scroll, Orientation.Vertical),
                    )
                }
            }
            if (items.isEmpty() && page.loaded && !page.loading && page.error == null && !page.hasMore) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    FinboyEmptyState(
                        title = emptyTitle,
                        message = emptyMessage,
                        icon = FinboyIconKind.SEARCH,
                        mood = if (offline) FinMood.Droop else FinMood.Float,
                    )
                }
            }
            item(key = "pagination", span = { GridItemSpan(maxLineSpan) }) {
                RequestPageFooter(
                    page = page,
                    offline = offline,
                    showLoadingIndicator = items.isNotEmpty(),
                    onLoadNextPage = callbacks.onLoadNextPage,
                )
            }
        }
    }
}

@Composable
internal fun RequestPageFooter(
    page: RequestPageState,
    offline: Boolean,
    onLoadNextPage: () -> Unit,
    showLoadingIndicator: Boolean = true,
) {
    val message = page.error
    when {
        message != null -> ErrorState(
            message = message,
            modifier = Modifier.fillMaxWidth(),
            actionLabel = if (offline) null else "Retry",
            onRetry = onLoadNextPage,
        )
        page.loading && !offline && showLoadingIndicator -> LoadingState(
            label = "Loading titles…",
            modifier = Modifier.padding(vertical = FinboySpacing.small),
        )
        page.loaded && page.hasMore && !offline -> {
            // This footer enters composition as the lazy viewport approaches the next page.
            LaunchedEffect(page) { onLoadNextPage() }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                JellyButton(
                    label = "Load more",
                    onClick = onLoadNextPage,
                    style = JellyButtonStyle.Tonal,
                )
            }
        }
    }
}
