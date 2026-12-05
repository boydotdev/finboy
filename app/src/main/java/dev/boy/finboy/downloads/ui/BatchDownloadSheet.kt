package dev.boy.finboy.downloads.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.DownloadEstimate
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.core.data.TransferMode
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyModalSheet
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyStatusPill
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.jelly.JellyDivider
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.tabular
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

enum class BatchKind { NEXT_UNWATCHED, SEASON }

private val episodeOrder = compareBy<MediaItem> { it.parentIndexNumber ?: Int.MAX_VALUE }
    .thenBy { it.indexNumber ?: Int.MAX_VALUE }.thenBy { it.name }.thenBy { it.id }

fun seasonDownloadEpisodes(episodes: List<MediaItem>): List<MediaItem> = episodes.asSequence()
    .filter { it.type == "Episode" && !it.isFolder && !it.isAudio && it.id.isNotBlank() && it.canDownload != false }
    .distinctBy { it.id }
    .sortedWith(episodeOrder)
    .toList()

fun nextUnwatched(
    episodes: List<MediaItem>,
    count: Int = 3,
    snapshot: DownloadSnapshot = DownloadSnapshot(),
): List<MediaItem> {
    val existing = snapshot.entries.asSequence()
        .filter { it.status != DownloadStatus.CANCELED }
        .map { it.item.id }.toSet()
    return seasonDownloadEpisodes(episodes).asSequence()
        .filter { !it.userData.played && it.id !in existing }
        .take(count.coerceAtLeast(0))
        .toList()
}

data class BatchEpisode(
    val episode: MediaItem,
    val estimate: DownloadEstimate? = null,
    val loading: Boolean = estimate == null,
)

data class BatchStorageImpact(
    val totalBytes: Long,
    val freeBytesAfter: Long?,
    val unknownCount: Int,
    val capWarning: String?,
    val storageWarning: String?,
)

fun batchStorageImpact(
    episodes: List<BatchEpisode>,
    snapshot: DownloadSnapshot,
    capBytes: Long? = snapshot.storageCapBytes,
): BatchStorageImpact {
    val total = episodes.fold(0L) { bytes, row ->
        bytes.addBytes(row.estimate?.takeIf { it.available }?.maxEstimatedBytes ?: 0)
    }
    val first = episodes.firstNotNullOfOrNull { it.estimate?.takeIf { estimate -> estimate.freeBytesAfter != null } }
    val freeBefore = first?.freeBytesAfter?.let { it.addBytes(first.maxEstimatedBytes) }
    val headroom = capBytes?.let { capHeadroom(snapshot, it) }
    val capWarning = when {
        capBytes != null && headroom != null && total > headroom ->
            "Needs ~${formatBytes(total)}; your ${formatCap(capBytes)} cap has ${formatBytes(headroom)} left"
        episodes.any { it.estimate?.fitsBudget == false } -> "Exceeds your download storage cap"
        else -> null
    }
    val storageWarning = if ((freeBefore != null && total > freeBefore) ||
        episodes.any { it.estimate?.fitsStorage == false }
    ) "Not enough free space for these episodes" else null
    val unknown = episodes.count { it.estimate?.available != true }
    return BatchStorageImpact(
        totalBytes = total,
        freeBytesAfter = freeBefore?.takeIf { unknown == 0 }?.let { (it - total).coerceAtLeast(0) },
        unknownCount = unknown,
        capWarning = capWarning,
        storageWarning = storageWarning,
    )
}

data class BatchSheetState(
    val title: String,
    val episodes: List<BatchEpisode>,
    val profile: QualityProfile,
    val storage: BatchStorageImpact,
    val isSubmitting: Boolean = false,
    val error: String? = null,
) {
    val loading: Boolean get() = episodes.any { it.loading }
    val estimateFailed: Boolean get() = episodes.any { !it.loading && it.estimate == null }
    val canSubmit: Boolean get() = episodes.isNotEmpty() && !loading && !estimateFailed && !isSubmitting &&
        storage.capWarning == null && storage.storageWarning == null
}

data class BatchSheetActions(
    val onSelectProfile: (QualityProfile) -> Unit = {},
    val onSubmit: () -> Unit = {},
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchDownloadSheetContent(
    state: BatchSheetState,
    actions: BatchSheetActions,
    insideModal: Boolean = false,
) {
    var selectingProfile by rememberSaveable { mutableStateOf(false) }
    val profiles = QualityProfile.entries.filterNot { it.isAudio }
    val count = state.episodes.size
    val colors = MaterialTheme.colorScheme
    val extended = FinboyTheme.colors
    val reduceMotion = LocalReduceMotion.current

    DownloadSheetSurface(
        error = state.error,
        submitLabel = when {
            state.isSubmitting -> "Queuing…"
            count == 0 -> "Download"
            count == 1 -> "Download 1 episode"
            else -> "Download $count episodes"
        },
        canSubmit = state.canSubmit,
        onSubmit = actions.onSubmit,
        insideModal = insideModal,
    ) {
        Text(state.title, style = MaterialTheme.typography.headlineSmall)
        DownloadSupportingText(if (count == 1) "1 episode" else "$count episodes")
        Column(
            modifier = if (reduceMotion) Modifier else Modifier.animateContentSize(JellyMotion.goo()),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        ) {
            DownloadExpandableHeader(
                title = "Quality · ${profileLabel(state.profile)}",
                expanded = selectingProfile,
                enabled = !state.isSubmitting,
                onClick = { selectingProfile = !selectingProfile },
            )
            if (selectingProfile) {
                DownloadPickerPanel {
                    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
                        for (profile in profiles) {
                            val badge: (@Composable () -> Unit)? = if (profile == QualityProfile.COMPACT) {
                                {
                                    FinboyStatusPill(
                                        label = "Recommended",
                                        accentColor = colors.primary,
                                        containerColor = colors.primaryContainer,
                                        contentColor = colors.onPrimaryContainer,
                                    )
                                }
                            } else null
                            DownloadChoice(
                                title = profileLabel(profile),
                                selected = profile == state.profile,
                                enabled = !state.isSubmitting,
                                onClick = {
                                    actions.onSelectProfile(profile)
                                    selectingProfile = false
                                },
                                badge = badge,
                            )
                        }
                    }
                }
            }
        }
        when {
            count == 0 -> DownloadSupportingText("There are no episodes to download.")
            state.loading -> DownloadSupportingText("Estimating storage…")
            state.estimateFailed -> ErrorState(
                message = "Couldn’t check storage for these episodes. Reopen to retry.",
                modifier = Modifier.fillMaxWidth(),
                compact = true,
            )
            else -> {
                val unknown = state.storage.unknownCount
                if (unknown < count) {
                    val detail = if (unknown > 0) " for ${count - unknown} of $count episodes"
                    else state.storage.freeBytesAfter?.let { " · leaves ${formatBytes(it)} free" }.orEmpty()
                    Text(
                        text = "Uses ~${formatBytes(state.storage.totalBytes)}$detail",
                        style = MaterialTheme.typography.titleMedium.tabular(),
                    )
                    DownloadSpaceMeter(
                        bytes = state.storage.totalBytes,
                        freeAfter = state.storage.freeBytesAfter,
                        fits = state.storage.capWarning == null && state.storage.storageWarning == null,
                    )
                }
                if (unknown > 0) {
                    DownloadSupportingText(if (unknown == 1) "1 episode size unknown" else "$unknown episode sizes unknown")
                }
                listOfNotNull(state.storage.capWarning, state.storage.storageWarning).forEach { warning ->
                    ErrorState(message = warning, modifier = Modifier.fillMaxWidth(), compact = true)
                }
            }
        }
        for (row in state.episodes) {
            JellyDivider()
            Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs)) {
                Text(row.episode.episodeTitle(), style = MaterialTheme.typography.titleMedium)
                val option = if (!row.loading && row.estimate != null) {
                    qualityOption(DownloadRequest(row.episode, state.profile), row.estimate, loading = false)
                } else null
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    DownloadSupportingText(when {
                        row.loading -> "Estimating…"
                        row.estimate == null -> "Storage check failed"
                        else -> requireNotNull(option).text
                    })
                    if (row.estimate?.available == true && row.estimate.transferMode == TransferMode.DIRECT_NO_BLOAT) {
                        val alreadySmaller = option?.modeledEncodeBytes != null && option.modeledEncodeBytes > 0 &&
                            row.estimate.maxEstimatedBytes <= option.modeledEncodeBytes
                        FinboyStatusPill(
                            label = if (alreadySmaller) "Already smaller" else "Direct copy",
                            accentColor = extended.accentSuccess,
                            containerColor = extended.accentSuccessContainer,
                            contentColor = extended.onAccentSuccessContainer,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchDownloadSheet(
    container: AppContainer,
    title: String,
    episodes: List<MediaItem>,
    onDismiss: () -> Unit,
    onEnqueued: (List<String>) -> Unit,
) {
    val items = remember(episodes) { seasonDownloadEpisodes(episodes) }
    key(container.auth.session.collectAsStateWithLifecycle().value?.accountKey, items.map { it.id }) {
        val notifyEnqueued by rememberUpdatedState(onEnqueued)
        val snapshot by container.downloads.snapshot.collectAsStateWithLifecycle()
        val settings by container.settings.settings.collectAsStateWithLifecycle()
        val scope = key(container) { rememberCoroutineScope() }
        var profile by rememberSaveable { mutableStateOf(settings.defaultVideoProfile) }
        var submitting by remember(container) { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        val keys = remember(items, profile) { items.map { EstimateKey(it, profile) } }
        val estimates = rememberDownloadEstimates(container.downloads, keys, settings.storageCapBytes, snapshot)
        val rows = keys.map { BatchEpisode(it.item, estimates[it], loading = it !in estimates) }
        val state = BatchSheetState(
            title = title,
            episodes = rows,
            profile = profile,
            storage = batchStorageImpact(rows, snapshot, settings.storageCapBytes),
            isSubmitting = submitting,
            error = error,
        )

        FinboyModalSheet(
            onDismissRequest = { if (!submitting) onDismiss() },
            sheetState = rememberModalBottomSheetState(
                skipPartiallyExpanded = true,
                confirmValueChange = { it != SheetValue.Hidden || !submitting },
            ),
            sheetGesturesEnabled = !submitting,
        ) {
            BatchDownloadSheetContent(state, BatchSheetActions(
                onSelectProfile = { profile = it },
                onSubmit = submit@{
                    if (submitting || !state.canSubmit) return@submit
                    submitting = true
                    error = null
                    val requests = items.map { DownloadRequest(it, profile = state.profile, mediaSourceId = it.firstSourceId()) }
                    scope.launch {
                        try {
                            val ids = try {
                                container.downloads.enqueueBatch(requests).also {
                                    check(it.size == requests.size && it.none(String::isBlank))
                                }
                            } catch (exception: Exception) {
                                error = downloadError(exception, "Couldn’t queue these episodes. Try again.")
                                return@launch
                            }
                            ensureActive()
                            notifyEnqueued(ids)
                        } finally {
                            submitting = false
                        }
                    }
                },
            ), insideModal = true)
        }
    }
}
