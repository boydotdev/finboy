package dev.boy.finboy.requests

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyEmptyState
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyMetaPill
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboyShimmerBox
import dev.boy.finboy.core.ui.FinboyShimmerScope
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyStatusPill
import dev.boy.finboy.core.ui.FinboySurfaceCard
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyDialog
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import dev.boy.finboy.core.ui.tabular

@Composable
internal fun MyRequestsContent(state: RequestsUiState, offline: Boolean, callbacks: RequestsCallbacks) {
    var confirmId by rememberSaveable { mutableStateOf<Int?>(null) }
    val page = state.myRequestsPage
    val list = rememberLazyListState()
    val onVisibleRequest by rememberUpdatedState(callbacks.onFirstVisibleRequest)
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { it.key as? Int } }
            .collect { onVisibleRequest(it) }
    }
    FinboyShimmerScope(loading = state.myRequests.isEmpty() && page.loading && !offline) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = FinboySpacing.medium,
                top = FinboySpacing.small,
                end = FinboySpacing.medium,
                bottom = FinboySpacing.large + LocalJellyShellBottomInset.current,
            ),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
        ) {
            if (state.myRequestsTotal > 0) {
                item(key = "total") {
                    Text(
                        text = if (state.myRequestsTotal == 1) "1 request" else "${state.myRequestsTotal} requests",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                }
            }
            state.verificationMessage?.let { message ->
                item(key = "verification") { SessionVerificationError(message, offline, callbacks.onRetryVerification) }
            }
            state.errorMessage?.takeIf { it != page.error && it != state.verificationMessage }?.let { error ->
                item(key = "message") { ErrorState(message = error, modifier = Modifier.fillMaxWidth()) }
            }
            if (state.myRequests.isEmpty() && page.loading && !offline) {
                items(3, key = { "skeleton-$it" }) { MyRequestSkeletonCard() }
            }
            if (state.myRequests.isEmpty() && page.error == null && !page.loading && (offline || page.loaded)) {
                item(key = "empty") {
                    FinboyEmptyState(
                        title = if (offline) "No saved requests" else "No requests yet",
                        message = if (offline) {
                            "Connect to view your requests."
                        } else {
                            "Find a movie or show to make your first request."
                        },
                        icon = if (offline) FinboyIconKind.CLOUD_OFF else FinboyIconKind.REQUESTS,
                        mood = if (offline) FinMood.Droop else FinMood.Float,
                        actionLabel = if (offline) null else "Browse titles",
                        onAction = { callbacks.onSelectTab(RequestsTabMode.DISCOVER) },
                    )
                }
            }
            items(state.myRequests, key = UserRequestEntry::requestId) { entry ->
                MyRequestCard(
                    entry = entry,
                    offline = offline,
                    onOpen = { callbacks.onOpenHistoryDetail(entry) },
                    libraryLink = { callbacks.historyLibraryLink(entry) },
                    onCancel = { confirmId = entry.requestId },
                )
            }
            item(key = "pagination") {
                RequestPageFooter(
                    page = page,
                    offline = offline,
                    showLoadingIndicator = state.myRequests.isNotEmpty(),
                    onLoadNextPage = callbacks.onLoadNextPage,
                )
            }
        }
    }
    val target = state.myRequests.firstOrNull { it.requestId == confirmId && it.canCancel }
    if (target != null && !offline) {
        CancelRequestDialog(
            title = target.title,
            is4k = target.is4k,
            seasons = target.seasons.takeIf { target.mediaType == RequestMediaType.TV },
            onConfirm = {
                confirmId = null
                callbacks.onCancelRequest(target.requestId)
            },
            onDismiss = { confirmId = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MyRequestCard(
    entry: UserRequestEntry,
    offline: Boolean,
    onOpen: () -> Unit,
    onCancel: () -> Unit,
    libraryLink: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    FinboySurfaceCard(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = FinboySpacing.medium, vertical = FinboySpacing.sm),
        onClick = if (offline) null else onOpen,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
            verticalAlignment = Alignment.Top,
        ) {
            RequestPoster(
                type = entry.mediaType,
                url = entry.posterUrl,
                modifier = Modifier.size(62.dp, 93.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
            ) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val type = if (entry.mediaType == RequestMediaType.MOVIE) "Movie" else "Series"
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = listOfNotNull(type, entry.year).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = colors.onSurfaceVariant,
                    )
                    if (entry.is4k) FinboyMetaPill("4K")
                    if (entry.seasons.isNotEmpty()) {
                        val prefix = if (entry.seasons.size == 1) "Season" else "Seasons"
                        FinboyMetaPill("$prefix ${entry.seasons.joinToString()}", wrap = true)
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    RequestApprovalPill(entry.requestStatus)
                    if (showAvailabilityPill(entry.requestStatus, entry.mediaAvailability)) {
                        RequestAvailabilityPill(entry.mediaAvailability)
                    }
                    if (entry.canCancel && !offline) {
                        CancelRequestAction(entry.title, onCancel, compact = true)
                    }
                }
                libraryLink()
            }
        }
    }
}

private fun showAvailabilityPill(status: RequestApprovalStatus, availability: MediaAvailability): Boolean {
    if (status == RequestApprovalStatus.PENDING ||
        status == RequestApprovalStatus.DECLINED ||
        status == RequestApprovalStatus.FAILED
    ) {
        return false
    }
    return availability == MediaAvailability.PROCESSING ||
        availability == MediaAvailability.PARTIALLY_AVAILABLE ||
        availability == MediaAvailability.AVAILABLE
}

@Composable
private fun RequestApprovalPill(status: RequestApprovalStatus) {
    val colors = MaterialTheme.colorScheme
    val extended = FinboyTheme.colors
    when (status) {
        RequestApprovalStatus.PENDING -> FinboyStatusPill(
            label = "Pending approval",
            accentColor = extended.accentTransfer,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        )
        RequestApprovalStatus.APPROVED -> FinboyStatusPill(
            label = "Approved",
            accentColor = extended.accentSuccess,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        )
        RequestApprovalStatus.COMPLETED -> FinboyStatusPill(
            label = "Completed",
            accentColor = extended.accentSuccess,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            icon = FinboyIconKind.CHECK_CIRCLE,
        )
        RequestApprovalStatus.DECLINED -> FinboyStatusPill(
            label = "Declined",
            accentColor = colors.error,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            icon = FinboyIconKind.CLOSE,
        )
        RequestApprovalStatus.FAILED -> FinboyStatusPill(
            label = "Failed",
            accentColor = colors.error,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            icon = FinboyIconKind.INFO,
        )
        RequestApprovalStatus.UNKNOWN -> FinboyMetaPill("Status unknown")
    }
}

@Composable
private fun RequestAvailabilityPill(availability: MediaAvailability) {
    val extended = FinboyTheme.colors
    when (availability) {
        MediaAvailability.AVAILABLE -> FinboyStatusPill(
            label = availability.label,
            accentColor = extended.accentSuccess,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            icon = FinboyIconKind.CHECK_CIRCLE,
        )
        MediaAvailability.PARTIALLY_AVAILABLE, MediaAvailability.PROCESSING -> FinboyStatusPill(
            label = availability.label,
            accentColor = extended.accentInfo,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            wrap = true,
        )
        else -> Unit
    }
}

@Composable
private fun MyRequestSkeletonCard() {
    FinboySurfaceCard(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = FinboySpacing.medium, vertical = FinboySpacing.sm),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm)) {
            FinboyShimmerBox(Modifier.size(62.dp, 93.dp), FinboyShapes.poster)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
            ) {
                FinboyShimmerBox(Modifier.fillMaxWidth(0.75f).height(16.dp), FinboyShapes.pill)
                FinboyShimmerBox(Modifier.fillMaxWidth(0.45f).height(12.dp), FinboyShapes.pill)
                FinboyShimmerBox(Modifier.width(84.dp).height(24.dp), FinboyShapes.pill)
            }
        }
    }
}

@Composable
internal fun CancelRequestDialog(title: String, is4k: Boolean, seasons: List<Int>?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val quality = if (is4k) "4K" else "standard quality"
    val selection = when {
        seasons == null -> quality
        seasons.isEmpty() -> "$quality · all seasons"
        else -> "$quality · " + seasons.distinct().sorted().joinToString(", ") { if (it == 0) "Specials" else "Season $it" }
    }
    JellyDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cancel request?") },
        text = { Text("Remove your pending request for $title ($selection)?") },
        confirmButton = {
            JellyButton("Cancel request", onConfirm, style = JellyButtonStyle.Danger)
        },
        dismissButton = {
            JellyButton("Keep request", onDismiss, style = JellyButtonStyle.Ghost)
        },
    )
}

@Composable
internal fun CancelRequestAction(
    title: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    JellyButton(
        label = "Cancel request",
        onClick = onCancel,
        modifier = modifier,
        style = JellyButtonStyle.Ghost,
        enabled = enabled,
        compact = compact,
        leadingIcon = FinboyIconKind.CLOSE,
        contentColor = MaterialTheme.colorScheme.error,
        contentDescription = "Cancel request for $title",
    )
}
