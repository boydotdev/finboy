package dev.boy.finboy.requests

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyRefreshBox
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.jelly.JellyChip
import dev.boy.finboy.core.ui.jelly.jellyScroll
import dev.boy.finboy.core.ui.jelly.rememberJellyScrollState

private val modes = listOf(
    RequestsTabMode.DISCOVER to "Discover",
    RequestsTabMode.MY_REQUESTS to "My requests",
    RequestsTabMode.MOVIES to "Movies",
    RequestsTabMode.SHOWS to "Shows",
)

@Composable
internal fun RequestsSignedInContent(
    state: RequestsUiState,
    offline: Boolean,
    isRefreshing: Boolean,
    callbacks: RequestsCallbacks,
    showTitle: Boolean = true,
) {
    val searching = state.searchQuery.isNotBlank()
    val shelf = state.gridShelf
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    BackHandler(
        enabled = state.sheet == RequestSheetState.Hidden && (searching || shelf != null),
    ) {
        focus.clearFocus()
        if (searching) callbacks.onSearchQueryChange("") else callbacks.onSelectTab(RequestsTabMode.DISCOVER)
    }
    Column(Modifier.fillMaxSize()) {
        if (showTitle) {
            Text(
                text = "Requests",
                style = MaterialTheme.typography.headlineSmall,
                color = colors.onSurface,
                modifier = Modifier
                    .padding(
                        start = FinboySpacing.medium,
                        top = FinboySpacing.sm,
                        end = FinboySpacing.medium,
                        bottom = FinboySpacing.xs,
                    )
                    .semantics { heading() },
            )
        }
        RequestSearchField(
            query = state.searchQuery,
            onChange = callbacks.onSearchQueryChange,
            online = !offline,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = FinboySpacing.medium,
                    end = FinboySpacing.medium,
                    top = if (showTitle) FinboySpacing.xs else FinboySpacing.sm,
                ),
        )
        val modeScroll = rememberJellyScrollState()
        LazyRow(
            modifier = Modifier.nestedScroll(modeScroll.connection),
            contentPadding = PaddingValues(horizontal = FinboySpacing.medium, vertical = FinboySpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        ) {
            items(modes, key = { it.first.name }) { (mode, label) ->
                val selected = !searching && state.tabMode == mode
                JellyChip(
                    selected = selected,
                    onClick = {
                        focus.clearFocus()
                        callbacks.onSelectTab(mode)
                    },
                    label = label,
                    role = Role.Checkbox,
                    modifier = Modifier.jellyScroll(modeScroll, Orientation.Horizontal),
                    badge = state.myRequestsTotal.takeIf {
                        mode == RequestsTabMode.MY_REQUESTS && it > 0
                    }?.toString(),
                )
            }
        }
        FinboyRefreshBox(
            refreshing = isRefreshing,
            onRefresh = callbacks.onRefresh,
            offline = offline,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            when {
                searching -> key("search", state.searchQuery.trim()) {
                    RequestGridContent(
                        title = "Search results",
                        items = state.searchResults,
                        page = state.searchPage,
                        emptyTitle = "No matches",
                        emptyMessage = "Try a different title.",
                        offline = offline,
                        verificationMessage = state.verificationMessage,
                        callbacks = callbacks,
                    )
                }
                shelf != null -> key(shelf) {
                    RequestGridContent(
                        title = shelf.label,
                        items = state.gridItems,
                        page = state.gridPage,
                        emptyTitle = "No titles",
                        emptyMessage = "New titles will appear here.",
                        offline = offline,
                        verificationMessage = state.verificationMessage,
                        callbacks = callbacks,
                    )
                }
                state.tabMode == RequestsTabMode.MY_REQUESTS -> MyRequestsContent(state, offline, callbacks)
                else -> RequestDiscoverContent(state, offline, callbacks)
            }
        }
    }
}

@Composable
internal fun SessionVerificationError(
    message: String,
    offline: Boolean,
    onVerify: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ErrorState(
        message = message,
        modifier = modifier.fillMaxWidth(),
        actionLabel = if (offline) null else "Check connection",
        onRetry = onVerify,
    )
}
