package dev.boy.finboy.requests

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.jellySurfaceCard
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun RequestDetailFooter(
    sheet: RequestSheetState.Loaded,
    action: RequestAction,
    libraryId: String?,
    offline: Boolean,
    callbacks: RequestDetailSheetActions,
) {
    val detail = sheet.detail
    val colors = MaterialTheme.colorScheme
    val extended = FinboyTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(FinboySpacing.medium),
        verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
    ) {
        when (action) {
            RequestAction.Movie, is RequestAction.WholeSeries, is RequestAction.Seasons -> {
                val seasons = when (action) {
                    is RequestAction.WholeSeries -> action.eligible.sorted()
                    is RequestAction.Seasons -> sheet.selectedSeasons.intersect(action.eligible).sorted()
                    else -> emptyList()
                }
                val allowed = action == RequestAction.Movie || seasons.isNotEmpty() &&
                    (action !is RequestAction.Seasons || action.maxCount == null || seasons.size <= action.maxCount)
                val label = when {
                    sheet.submitting -> "Requesting…"
                    action == RequestAction.Movie -> "Request movie"
                    action is RequestAction.WholeSeries -> "Request whole series"
                    seasons.isEmpty() -> "Select seasons to request"
                    seasons.size == 1 -> "Request 1 season"
                    else -> "Request ${seasons.size} seasons"
                }
                JellyButton(
                    label = label,
                    onClick = {
                        if (action == RequestAction.Movie) callbacks.onRequestMovie(detail.tmdbId)
                        else callbacks.onRequestTv(detail.tmdbId, seasons)
                    },
                    enabled = (allowed && !offline) || sheet.submitting,
                    loading = sheet.submitting,
                    leadingIcon = FinboyIconKind.REQUESTS,
                    disabledContentColor = colors.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                )
            }
            RequestAction.Available -> if (libraryId != null) {
                LibraryAction(detail.mediaType, { callbacks.onOpenJellyfinItem(libraryId) })
            } else {
                DetailStatus(
                    label = "Available",
                    icon = FinboyIconKind.CHECK_CIRCLE,
                    contentColor = extended.accentSuccess,
                )
            }
            RequestAction.Checking -> JellyButton(
                label = "Checking…",
                onClick = {},
                loading = true,
                style = JellyButtonStyle.Tonal,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            )
            RequestAction.Requested -> DetailStatus(
                label = "Requested · Pending approval",
                icon = FinboyIconKind.REQUESTS,
                contentColor = extended.accentTransfer,
            )
            RequestAction.Processing -> DetailStatus(
                label = "Approved · Processing",
                icon = FinboyIconKind.INFO,
                contentColor = extended.accentInfo,
            )
            is RequestAction.Recorded -> when (action.status) {
                RequestApprovalStatus.COMPLETED -> DetailStatus(
                    label = "Request completed",
                    icon = FinboyIconKind.CHECK_CIRCLE,
                    contentColor = extended.accentSuccess,
                )
                RequestApprovalStatus.FAILED -> DetailStatus(
                    label = "Request failed",
                    icon = FinboyIconKind.INFO,
                    contentColor = colors.error,
                )
                RequestApprovalStatus.DECLINED -> DetailStatus(
                    label = "Request declined",
                    icon = FinboyIconKind.CLOSE,
                    contentColor = colors.error,
                )
                else -> DetailStatus(
                    label = "Request received · Status unavailable",
                    icon = FinboyIconKind.INFO,
                    contentColor = colors.onSurface,
                )
            }
            is RequestAction.NotPermitted -> {
                DetailStatus(
                    label = if (action.retryable) "Request unavailable" else "Not permitted",
                    reason = action.reason,
                    icon = FinboyIconKind.INFO,
                    contentColor = colors.onSurface,
                )
                if (action.retryable && !offline && !sheet.refreshFailed) {
                    JellyButton(
                        label = "Retry refresh",
                        onClick = callbacks.onRetry,
                        style = JellyButtonStyle.Tonal,
                    )
                }
            }
            is RequestAction.QuotaReached -> DetailStatus(
                label = "Quota reached",
                reason = action.reset?.let { "Resets ${formatReset(it)}" },
                icon = FinboyIconKind.INFO,
                contentColor = extended.accentTransfer,
            )
        }
    }
}

@Composable
private fun DetailStatus(
    label: String,
    reason: String? = null,
    icon: FinboyIconKind = FinboyIconKind.INFO,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .jellySurfaceCard(FinboyShapes.card)
            .padding(horizontal = FinboySpacing.medium, vertical = FinboySpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
        verticalAlignment = if (reason == null) Alignment.CenterVertically else Alignment.Top,
    ) {
        FinboyIcon(
            kind = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = contentColor,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
        ) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = contentColor)
            if (reason != null) {
                Text(text = reason, style = MaterialTheme.typography.bodySmall, color = contentColor)
            }
        }
    }
}

@Composable
internal fun LibraryAction(
    type: RequestMediaType,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    style: JellyButtonStyle = JellyButtonStyle.Primary,
) {
    val movie = type == RequestMediaType.MOVIE
    JellyButton(
        label = if (movie) "Play in Finboy" else "Open series",
        onClick = onOpen,
        style = style,
        leadingIcon = if (movie) FinboyIconKind.PLAY else FinboyIconKind.ARROW_UP_RIGHT,
        modifier = modifier.fillMaxWidth(),
    )
}

private fun formatReset(reset: String): String = runCatching {
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withZone(ZoneId.systemDefault()).format(Instant.parse(reset))
}.getOrDefault(reset)
