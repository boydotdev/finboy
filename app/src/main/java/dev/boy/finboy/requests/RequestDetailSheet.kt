package dev.boy.finboy.requests

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboyShimmerBox
import dev.boy.finboy.core.ui.FinboyShimmerScope
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.LoadingState
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.jelly.BubblePopState
import dev.boy.finboy.core.ui.jelly.Fin
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyDivider
import dev.boy.finboy.core.ui.jelly.bubblePop
import dev.boy.finboy.core.ui.jelly.jellySurfaceCard
import dev.boy.finboy.core.ui.jelly.rememberBubblePop
import kotlinx.coroutines.delay

data class RequestDetailSheetActions(
    val onDismiss: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onToggleSeason: (Int) -> Unit = {},
    val onSelectAllSeasons: () -> Unit = {},
    val onClearSeasons: () -> Unit = {},
    val onRequestMovie: (Int) -> Unit = {},
    val onRequestTv: (Int, List<Int>) -> Unit = { _, _ -> },
    val onCancelRequest: (Int) -> Unit = {},
    val onOpenJellyfinItem: (String) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RequestDetailSheet(
    sheetState: RequestSheetState,
    offline: Boolean,
    actions: RequestDetailSheetActions,
    verifiedLibraryId: String? = null,
) {
    if (sheetState == RequestSheetState.Hidden) return
    ModalBottomSheet(
        onDismissRequest = actions.onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = FinboyShapes.sheetTop,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = Color.Black.copy(alpha = 0.68f),
        tonalElevation = 0.dp,
    ) {
        RequestDetailSheetContent(sheetState, offline, actions, verifiedLibraryId = verifiedLibraryId)
    }
}

@Composable
fun RequestDetailSheetContent(
    sheetState: RequestSheetState,
    offline: Boolean,
    actions: RequestDetailSheetActions,
    modifier: Modifier = Modifier,
    verifiedLibraryId: String? = null,
) {
    when (sheetState) {
        RequestSheetState.Hidden -> Unit
        is RequestSheetState.Loading -> FinboyShimmerScope {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(FinboySpacing.medium),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
            ) {
                FinboyShimmerBox(Modifier.fillMaxWidth().aspectRatio(2.2f), FinboyShapes.large)
                FinboyShimmerBox(Modifier.fillMaxWidth(0.65f).height(22.dp), FinboyShapes.pill)
                FinboyShimmerBox(Modifier.fillMaxWidth(0.45f).height(14.dp), FinboyShapes.pill)
                LoadingState("Loading title…", Modifier.padding(top = FinboySpacing.small))
            }
        }
        is RequestSheetState.Error -> Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(FinboySpacing.medium),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
        ) {
            ErrorState(
                message = sheetState.message.ifBlank { "Couldn’t load this title." },
                modifier = Modifier.fillMaxWidth(),
                actionLabel = if (offline) null else "Retry",
                onRetry = actions.onRetry,
            )
            JellyButton(
                label = "Close",
                onClick = actions.onDismiss,
                modifier = Modifier.align(Alignment.End),
                style = JellyButtonStyle.Tonal,
            )
        }
        is RequestSheetState.Loaded -> key(sheetState.detail.mediaType, sheetState.detail.tmdbId) {
            LoadedRequestContent(sheetState, offline, actions, modifier, verifiedLibraryId)
        }
    }
}

@Composable
private fun LoadedRequestContent(
    sheet: RequestSheetState.Loaded,
    offline: Boolean,
    actions: RequestDetailSheetActions,
    modifier: Modifier,
    verifiedLibraryId: String?,
) {
    val detail = sheet.detail
    val action = remember(sheet.detail, sheet.permissions, sheet.quota, sheet.settings, sheet.refreshFailed, sheet.checking) { requestAction(sheet) }
    val cancelTarget = sheet.cancelTarget
    var confirmCancel by rememberSaveable(cancelTarget?.id) { mutableStateOf(false) }
    val buttonPop = rememberBubblePop()
    val horizontal = Modifier.padding(horizontal = FinboySpacing.medium)
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(bottom = FinboySpacing.small),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        ) {
            item("title") { RequestTitleHeader(detail) }
            if (sheet.errorMessage != null) item("error") {
                ErrorState(
                    message = sheet.errorMessage,
                    modifier = horizontal.fillMaxWidth(),
                    actionLabel = if (sheet.refreshFailed && !offline) "Retry refresh" else null,
                    onRetry = actions.onRetry,
                    compact = true,
                )
            }
            if (detail.seasons.isNotEmpty()) {
                val picker = action as? RequestAction.Seasons
                item("season-header") {
                    if (picker != null) {
                        SeasonSelectionHeader(picker, sheet.selectedSeasons, !offline && !sheet.submitting, actions)
                    } else {
                        Text(
                            text = "Seasons",
                            modifier = horizontal.padding(top = FinboySpacing.xs).semantics { heading() },
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.onSurface,
                        )
                    }
                }
                items(detail.seasons, key = { "season-${it.seasonNumber}" }) { season ->
                    val canPick = picker != null && season.seasonNumber in picker.eligible
                    val selected = season.seasonNumber in sheet.selectedSeasons
                    SeasonOptionContent(
                        season = season,
                        selected = selected,
                        selectable = canPick,
                        enabled = !offline && !sheet.submitting && (
                            selected || picker?.maxCount == null || sheet.selectedSeasons.size < picker.maxCount
                        ),
                        title = detail.title,
                        onToggle = actions.onToggleSeason,
                    )
                }
            }
            if (verifiedLibraryId != null && action != RequestAction.Available) item("library") {
                LibraryAction(
                    type = detail.mediaType,
                    onOpen = { actions.onOpenJellyfinItem(verifiedLibraryId) },
                    modifier = horizontal.padding(top = FinboySpacing.xs),
                    style = JellyButtonStyle.Tonal,
                )
            }
            if (cancelTarget != null) item("cancel") {
                CancelRequestAction(
                    title = detail.title,
                    onCancel = { confirmCancel = true },
                    modifier = horizontal,
                    enabled = !offline && !sheet.submitting,
                )
            }
        }
        SuccessConfirmation(sheet.feedbackMessage, detail.existingRequestId, buttonPop)
        JellyDivider(Modifier.padding(horizontal = FinboySpacing.medium))
        // Keep the burst anchored to the action area as the submit button turns into a status.
        Box(Modifier.fillMaxWidth().bubblePop(buttonPop, scaleContent = false)) {
            RequestDetailFooter(sheet, action, verifiedLibraryId, offline, actions)
        }
    }
    if (confirmCancel && cancelTarget != null) {
        CancelRequestDialog(
            title = detail.title,
            is4k = cancelTarget.is4k,
            seasons = if (detail.mediaType == RequestMediaType.TV) cancelTarget.seasons.map { it.seasonNumber } else null,
            onConfirm = {
                confirmCancel = false
                actions.onCancelRequest(cancelTarget.id)
            },
            onDismiss = { confirmCancel = false },
        )
    }
}

@Composable
private fun SuccessConfirmation(message: String?, requestId: Int?, buttonPop: BubblePopState) {
    val haptics = LocalHapticFeedback.current
    val reduceMotion = LocalReduceMotion.current
    val extended = FinboyTheme.colors
    var shown by rememberSaveable(message, requestId) { mutableStateOf(false) }
    var visible by remember(message, requestId) { mutableStateOf(message != null && !shown) }
    LaunchedEffect(message, requestId) {
        if (message != null && !shown) {
            shown = true
            if (!reduceMotion) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            buttonPop.fire()
            delay(3000)
            visible = false
        }
    }
    if (visible && message != null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = FinboySpacing.medium, vertical = FinboySpacing.xs)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                .jellySurfaceCard(FinboyShapes.card)
                .padding(horizontal = FinboySpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        ) {
            Fin(mood = FinMood.Happy, size = 56.dp)
            Text(message, style = MaterialTheme.typography.titleMedium, color = extended.accentSuccess)
        }
    }
}
