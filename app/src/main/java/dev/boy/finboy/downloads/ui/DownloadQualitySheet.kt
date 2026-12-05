package dev.boy.finboy.downloads.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.data.DownloadEstimate
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.core.data.TransferMode
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyBanner
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyModalSheet
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyStatusPill
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyCheckbox
import dev.boy.finboy.core.ui.jelly.JellyDivider
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.downloads.engine.DownloadPlanner
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

data class QualityOption(
    val profile: QualityProfile,
    val estimate: DownloadEstimate? = null,
    val loading: Boolean = estimate == null,
    val exactOriginal: Boolean = false,
    val modeledEncodeBytes: Long? = null,
) {
    val upperSize: String? get() = estimate?.takeIf { it.available }?.let {
        val exact = (profile.isOriginal && exactOriginal) || it.transferMode == TransferMode.DIRECT_NO_BLOAT
        (if (exact) "" else "~") + formatBytes(it.maxEstimatedBytes)
    }

    val text: String get() = when {
        loading -> "Estimating…"
        estimate == null -> "Couldn’t check storage. Reopen to retry."
        !estimate.available -> "Size unknown"
        estimate.transferMode == TransferMode.DIRECT_NO_BLOAT -> {
            val comparison = when {
                modeledEncodeBytes == null || modeledEncodeBytes <= 0 -> ""
                estimate.maxEstimatedBytes <= modeledEncodeBytes -> " · already smaller"
                else -> " · about the same size"
            }
            "Direct copy$comparison ($upperSize)"
        }
        estimate.minEstimatedBytes != estimate.maxEstimatedBytes ->
            "~${bytePair(estimate.minEstimatedBytes, estimate.maxEstimatedBytes, "–")}"
        else -> requireNotNull(upperSize)
    }

    val freeAfter: String? get() = estimate?.takeIf { it.available }?.freeBytesAfter?.let { "${formatBytes(it)} free after" }
}

internal fun qualityOption(request: DownloadRequest, estimate: DownloadEstimate?, loading: Boolean): QualityOption {
    val first = request.item.mediaSources.firstOrNull()
    val source = if (request.mediaSourceId == null) first else request.item.mediaSources.find { it.id == request.mediaSourceId }
    val exactOriginal = (source?.sizeBytes ?: 0) > 0 ||
        ((request.mediaSourceId == null || (source != null && source === first)) && (request.item.sizeBytes ?: 0) > 0)
    // Ask the planner for the same encode with its direct-copy shortcut bypassed.
    val encoded = if (estimate?.transferMode == TransferMode.DIRECT_NO_BLOAT)
        DownloadPlanner.estimate(request.copy(burnInBitmapSubtitles = true)).minEstimatedBytes else null
    return QualityOption(request.profile, estimate, loading, exactOriginal, encoded)
}

data class TrackChoice(val index: Int, val label: String, val isBitmap: Boolean = false)

data class QualitySheetState(
    val title: String,
    val subtitle: String? = null,
    val isAudio: Boolean = false,
    val options: List<QualityOption>,
    val selectedProfile: QualityProfile,
    val mediaSourceId: String? = null,
    val audioTracks: List<TrackChoice> = emptyList(),
    val selectedAudioIndex: Int? = null,
    val subtitleTracks: List<TrackChoice> = emptyList(),
    val selectedSubtitleIndices: Set<Int> = emptySet(),
    val burnIn: Boolean = false,
    val rememberAsDefault: Boolean = false,
    val alwaysUseDefault: Boolean = false,
    val wifiOnly: Boolean = true,
    val showHevcTip: Boolean = false,
    val storageCapBytes: Long? = null,
    val isSubmitting: Boolean = false,
    val isSavingPreferences: Boolean = false,
    val error: String? = null,
) {
    val selectedOption: QualityOption? get() = options.firstOrNull { it.profile == selectedProfile }
    val selectedSubtitles: List<TrackChoice> get() = subtitleTracks.filter { it.index in selectedSubtitleIndices }
    val canBurnIn: Boolean get() = !isAudio && !selectedProfile.isAudio && !selectedProfile.isOriginal &&
        !mediaSourceId.isNullOrBlank() && selectedSubtitles.count { it.isBitmap } == 1
    val canSubmit: Boolean get() = !isSubmitting && !isSavingPreferences && options.none { it.loading } &&
        selectedProfile.isAudio == isAudio && selectedOption?.estimate?.let { it.fitsStorage && it.fitsBudget } == true
}

data class QualitySheetActions(
    val onSelectProfile: (QualityProfile) -> Unit = {},
    val onSelectAudio: (Int?) -> Unit = {},
    val onSelectSubtitles: (Set<Int>) -> Unit = {},
    val onBurnInChange: (Boolean) -> Unit = {},
    val onRememberDefaultChange: (Boolean) -> Unit = {},
    val onAlwaysUseDefaultChange: (Boolean) -> Unit = {},
    val onWifiOnlyChange: (Boolean) -> Unit = {},
    val onDismissHevcTip: () -> Unit = {},
    val onSubmit: () -> Unit = {},
)

private const val LARGE_ORIGINAL_BYTES = 4L shl 30
private val bitmapCodecs = setOf("pgssub", "pgs", "hdmv_pgs_subtitle", "dvdsub", "dvd_subtitle", "vobsub")

fun qualityWarnings(state: QualitySheetState): List<String> = buildList {
    val selected = state.selectedOption ?: return@buildList
    val estimate = selected.estimate ?: return@buildList
    if (!estimate.fitsBudget) {
        val cap = state.storageCapBytes?.let(::formatCap)
        add(if (cap == null) "Exceeds your storage cap" else "Exceeds your $cap storage cap")
    }
    if (!estimate.fitsStorage) add("Not enough free space on this device")
    if (state.selectedProfile.isOriginal && estimate.available && estimate.maxEstimatedBytes > LARGE_ORIGINAL_BYTES) {
        add("Large original file (${selected.upperSize})")
    }
}

fun subtitleNotes(state: QualitySheetState): List<String> = buildList {
    if (state.selectedSubtitles.any { it.isBitmap }) {
        add("PGS/VobSub subtitles are images. Burning them in re-encodes the video and they can’t be turned off.")
        if (!state.canBurnIn) add(when {
            state.selectedProfile.isOriginal || state.selectedProfile.isAudio || state.isAudio ->
                "Burn-in requires a video quality that re-encodes the source."
            state.mediaSourceId.isNullOrBlank() -> "Burn-in requires a media source from the server."
            else -> "Choose one bitmap subtitle to burn in."
        })
    }
    if (state.selectedSubtitles.any { !it.isBitmap }) {
        add("Saved as a separate subtitle file you can toggle offline.")
    }
}

internal fun MediaItem.firstSourceId(): String? = mediaSources.firstOrNull()?.id?.takeIf { it.isNotBlank() }

internal fun AppSettings.defaultProfile(item: MediaItem): QualityProfile =
    if (item.isAudio) defaultAudioProfile else defaultVideoProfile

private fun MediaItem.streamsFor(sourceId: String?): List<MediaStream> {
    val first = mediaSources.firstOrNull()
    val source = if (sourceId == null) first else mediaSources.firstOrNull { it.id == sourceId }
    return source?.mediaStreams.orEmpty().ifEmpty {
        if (sourceId == null || (source != null && source === first)) mediaStreams else emptyList()
    }
}

internal fun trackChoices(item: MediaItem, sourceId: String?): Pair<List<TrackChoice>, List<TrackChoice>> {
    val streams = item.streamsFor(sourceId)
    val audio = streams.filter { it.type.equals("Audio", ignoreCase = true) }
        .map { it.toChoice("Audio") }
    val subtitles = streams.filter { it.type.equals("Subtitle", ignoreCase = true) }
        .mapNotNull { stream ->
            when {
                stream.isTextSubtitle -> stream.toChoice("Subtitles")
                stream.codec?.lowercase() in bitmapCodecs -> stream.toChoice("Subtitles", isBitmap = true)
                else -> null
            }
        }
    return audio to subtitles
}

private fun MediaStream.toChoice(fallback: String, isBitmap: Boolean = false): TrackChoice {
    val label = listOf(displayTitle, title, language).firstOrNull { !it.isNullOrBlank() } ?: "$fallback $index"
    val bitmapFormat = if (codec?.lowercase() in setOf("pgssub", "pgs", "hdmv_pgs_subtitle")) "PGS" else "VobSub"
    val detail = if (isBitmap && !label.contains(bitmapFormat, ignoreCase = true)) "$label · $bitmapFormat" else label
    return TrackChoice(index, detail, isBitmap)
}

fun buildDownloadRequest(item: MediaItem, state: QualitySheetState): DownloadRequest {
    require(state.selectedProfile.isAudio == item.isAudio) { "Profile does not match media type" }
    val sourceId = state.mediaSourceId?.takeIf { it.isNotBlank() } ?: item.firstSourceId()
    val selected = state.selectedSubtitles
    val bitmap = selected.singleOrNull { it.isBitmap }
    return DownloadRequest(
        item = item,
        profile = state.selectedProfile,
        mediaSourceId = sourceId,
        selectedAudioStreamIndex = state.selectedAudioIndex,
        selectedSubtitleStreamIndices = (selected.filterNot { it.isBitmap } + listOfNotNull(bitmap))
            .map { it.index }.sorted(),
        burnInBitmapSubtitles = state.copy(mediaSourceId = sourceId).canBurnIn && state.burnIn,
    )
}

internal fun adjustQualityEstimate(
    request: DownloadRequest,
    base: DownloadEstimate,
    snapshot: DownloadSnapshot,
    capBytes: Long?,
): DownloadEstimate {
    val changesSource = request.mediaSourceId != request.item.firstSourceId()
    if (!request.burnInBitmapSubtitles && !changesSource && request.selectedAudioStreamIndex == null &&
        request.selectedSubtitleStreamIndices.isEmpty()
    ) return base

    val plan = DownloadPlanner.estimate(request)
    val delta = plan.maxEstimatedBytes - base.maxEstimatedBytes
    val free = base.freeBytesAfter
    val adjustedFree = when {
        free == null -> null
        !base.fitsStorage -> free
        delta <= 0 -> free.addBytes(-delta)
        else -> (free - delta).coerceAtLeast(0)
    }
    return plan.copy(
        freeBytesAfter = adjustedFree,
        fitsStorage = base.fitsStorage && (free == null || delta <= free),
        fitsBudget = base.fitsBudget &&
            (delta <= 0 || capBytes == null || plan.maxEstimatedBytes <= capHeadroom(snapshot, capBytes)),
    )
}

@Composable
fun DownloadQualitySheetContent(
    state: QualitySheetState,
    actions: QualitySheetActions,
    insideModal: Boolean = false,
) {
    val selected = state.selectedOption
    val size = selected?.upperSize?.let { " · $it" }.orEmpty()
    val editable = !state.isSubmitting
    val canEditPreferences = editable && !state.isSavingPreferences
    var pickingAudio by rememberSaveable { mutableStateOf(false) }
    var pickingSubtitles by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val extended = FinboyTheme.colors
    val reduceMotion = LocalReduceMotion.current

    DownloadSheetSurface(
        error = state.error,
        submitLabel = if (state.isSubmitting) "Queuing…" else "Download$size",
        canSubmit = state.canSubmit,
        onSubmit = actions.onSubmit,
        insideModal = insideModal,
    ) {
        Text("Download quality", style = MaterialTheme.typography.headlineSmall)
        Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs)) {
            Text(state.title, style = MaterialTheme.typography.titleLarge)
            state.subtitle?.let { DownloadSupportingText(it) }
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
            for (option in state.options) {
                val isSelected = option.profile == state.selectedProfile
                val estimate = option.estimate
                val isDirectBypass = estimate?.available == true &&
                    estimate.transferMode == TransferMode.DIRECT_NO_BLOAT
                val isRecommended = !isDirectBypass && (
                    (!state.isAudio && option.profile == QualityProfile.COMPACT) ||
                        (state.isAudio && option.profile == QualityProfile.COMPACT_AUDIO)
                    )
                val badge: (@Composable () -> Unit)? = when {
                    isDirectBypass -> {
                        val alreadySmaller = option.modeledEncodeBytes != null && option.modeledEncodeBytes > 0 &&
                            estimate.maxEstimatedBytes <= option.modeledEncodeBytes
                        {
                            FinboyStatusPill(
                                label = if (alreadySmaller) "Already smaller" else "Direct copy",
                                accentColor = extended.accentSuccess,
                                containerColor = extended.accentSuccessContainer,
                                contentColor = extended.onAccentSuccessContainer,
                            )
                        }
                    }
                    isRecommended -> {
                        {
                            FinboyStatusPill(
                                label = "Recommended",
                                accentColor = colors.primary,
                                containerColor = colors.primaryContainer,
                                contentColor = colors.onPrimaryContainer,
                            )
                        }
                    }
                    else -> null
                }
                DownloadChoice(
                    title = profileLabel(option.profile),
                    selected = isSelected,
                    enabled = editable,
                    onClick = { actions.onSelectProfile(option.profile) },
                    detail = option.text,
                    supporting = option.freeAfter,
                    badge = badge,
                )
                if (isSelected && estimate?.available == true) {
                    DownloadSpaceMeter(
                        bytes = estimate.maxEstimatedBytes,
                        freeAfter = estimate.freeBytesAfter,
                        fits = estimate.fitsBudget && estimate.fitsStorage,
                        modifier = Modifier.padding(horizontal = FinboySpacing.medium),
                    )
                }
            }
        }
        for (warning in qualityWarnings(state)) {
            ErrorState(message = warning, modifier = Modifier.fillMaxWidth(), compact = true)
        }
        if (state.audioTracks.isNotEmpty() || (!state.isAudio && state.subtitleTracks.isNotEmpty())) {
            JellyDivider()
            Column(
                modifier = if (reduceMotion) Modifier else Modifier.animateContentSize(JellyMotion.goo()),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
            ) {
                if (state.audioTracks.isNotEmpty()) {
                    val current = state.audioTracks.firstOrNull { it.index == state.selectedAudioIndex }?.label
                    DownloadExpandableHeader(
                        title = "Audio track",
                        current = current ?: "Default",
                        expanded = pickingAudio,
                        enabled = editable,
                        onClick = {
                            pickingAudio = !pickingAudio
                            if (pickingAudio) pickingSubtitles = false
                        },
                    )
                    if (pickingAudio) {
                        DownloadPickerPanel {
                            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
                                for ((index, label) in listOf(null to "Default") + state.audioTracks.map { it.index to it.label }) {
                                    DownloadChoice(label, state.selectedAudioIndex == index, editable, onClick = {
                                        actions.onSelectAudio(index)
                                        pickingAudio = false
                                    })
                                }
                            }
                        }
                    }
                }
                if (!state.isAudio && state.subtitleTracks.isNotEmpty()) {
                    val current = state.selectedSubtitles.joinToString { it.label }.ifEmpty { "None" }
                    DownloadExpandableHeader(
                        title = "Subtitles",
                        current = current,
                        expanded = pickingSubtitles,
                        enabled = editable,
                        onClick = {
                            pickingSubtitles = !pickingSubtitles
                            if (pickingSubtitles) pickingAudio = false
                        },
                    )
                    if (pickingSubtitles) {
                        DownloadPickerPanel {
                            DownloadChoice("None", state.selectedSubtitleIndices.isEmpty(), editable, onClick = {
                                actions.onSelectSubtitles(emptySet())
                                pickingSubtitles = false
                            })
                            for (track in state.subtitleTracks) {
                                val checked = track.index in state.selectedSubtitleIndices
                                Surface(
                                    shape = FinboyShapes.small,
                                    color = if (checked) colors.primaryContainer else colors.surfaceContainerHigh,
                                    contentColor = if (checked) colors.onPrimaryContainer else colors.onSurface,
                                    border = BorderStroke(
                                        width = if (checked) 1.5.dp else 1.dp,
                                        color = if (checked) colors.primary else colors.outlineVariant,
                                    ),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .toggleable(checked, enabled = editable, role = Role.Checkbox, onValueChange = { select ->
                                                val currentSet = state.selectedSubtitleIndices
                                                val otherBitmaps = state.subtitleTracks.filter { it.isBitmap }.map { it.index }
                                                val next = when {
                                                    !select -> currentSet - track.index
                                                    track.isBitmap -> (currentSet - otherBitmaps.toSet()) + track.index
                                                    else -> currentSet + track.index
                                                }
                                                actions.onSelectSubtitles(next)
                                            })
                                            .padding(horizontal = FinboySpacing.sm, vertical = FinboySpacing.xs),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                                    ) {
                                        JellyCheckbox(checked, onCheckedChange = null, enabled = editable)
                                        Text(track.label, style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                            JellyButton(
                                label = "Done",
                                onClick = { pickingSubtitles = false },
                                modifier = Modifier.align(Alignment.End),
                                style = JellyButtonStyle.Ghost,
                            )
                        }
                    }
                    if (state.selectedSubtitles.any { it.isBitmap }) {
                        DownloadSwitch(
                            label = "Burn in subtitles",
                            checked = state.burnIn && state.canBurnIn,
                            onChange = actions.onBurnInChange,
                            enabled = editable && state.canBurnIn,
                        )
                    }
                    subtitleNotes(state).forEach { DownloadSupportingText(it) }
                }
            }
        }
        if (state.showHevcTip && !state.isAudio) {
            FinboyBanner(
                title = "Smaller downloads with HEVC",
                message = "This server sent H.264. If you manage it, open Dashboard → Playback → Transcoding and turn on " +
                    "“Allow encoding in HEVC format”. Compared with H.264, HEVC can make encoded video downloads about 35–45% smaller. " +
                    "Finboy never changes server settings.",
                accentColor = extended.accentTransfer,
                containerColor = extended.accentTransferContainer,
                contentColor = extended.onAccentTransferContainer,
                icon = FinboyIconKind.INFO,
                secondaryActionLabel = "Dismiss",
                onSecondaryAction = { if (canEditPreferences) actions.onDismissHevcTip() },
            )
        }
        JellyDivider()
        Column {
            DownloadSwitch("Remember as default", state.rememberAsDefault, actions.onRememberDefaultChange, editable)
            DownloadSwitch(
                label = "Always use default",
                checked = state.alwaysUseDefault,
                onChange = actions.onAlwaysUseDefaultChange,
                enabled = canEditPreferences,
                note = "Long-press Download to open the quality picker.",
            )
            DownloadSwitch("Wi-Fi only", state.wifiOnly, actions.onWifiOnlyChange, canEditPreferences)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadQualitySheet(
    container: AppContainer,
    item: MediaItem,
    onDismiss: () -> Unit,
    onEnqueued: (String) -> Unit,
) = key(container.auth.session.collectAsStateWithLifecycle().value?.accountKey, item.id, item.isAudio) {
    val notifyEnqueued by rememberUpdatedState(onEnqueued)
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val snapshot by container.downloads.snapshot.collectAsStateWithLifecycle()
    val scope = key(container) { rememberCoroutineScope() }
    val sourceId = remember(item) { item.firstSourceId() }
    val (audioTracks, subtitleTracks) = remember(item, sourceId) { trackChoices(item, sourceId) }
    val keys = remember(item) { QualityProfile.entries.filter { it.isAudio == item.isAudio }.map { EstimateKey(item, it) } }
    val estimates = rememberDownloadEstimates(container.downloads, keys, settings.storageCapBytes, snapshot)

    var selectedProfile by rememberSaveable { mutableStateOf(settings.defaultProfile(item)) }
    var selectedAudioIndex by key(sourceId, audioTracks) { rememberSaveable { mutableStateOf<Int?>(null) } }
    var selectedSubtitleIndices by key(sourceId, subtitleTracks) { rememberSaveable { mutableStateOf(intArrayOf()) } }
    var burnIn by key(sourceId, subtitleTracks) { rememberSaveable { mutableStateOf(false) } }
    var rememberDefault by rememberSaveable { mutableStateOf(false) }
    var submitting by remember(container, item.id) { mutableStateOf(false) }
    var savingPreferences by remember(container, item.id) { mutableStateOf(false) }
    var error by remember(item.id) { mutableStateOf<String?>(null) }

    val input = QualitySheetState(
        title = item.name,
        subtitle = if (item.type == "Episode") item.episodeContext() else item.productionYear?.toString(),
        isAudio = item.isAudio,
        options = emptyList(),
        selectedProfile = selectedProfile,
        mediaSourceId = sourceId,
        audioTracks = audioTracks,
        selectedAudioIndex = selectedAudioIndex,
        subtitleTracks = subtitleTracks,
        selectedSubtitleIndices = selectedSubtitleIndices.toSet(),
        burnIn = burnIn,
        rememberAsDefault = rememberDefault,
        alwaysUseDefault = settings.alwaysUseDefaultProfile,
        wifiOnly = settings.wifiOnly,
        showHevcTip = !item.isAudio && snapshot.lastServedVideoCodec == "h264" && !settings.hevcTipDismissed,
        storageCapBytes = settings.storageCapBytes,
        isSubmitting = submitting,
        isSavingPreferences = savingPreferences,
        error = error,
    )
    val state = input.copy(options = keys.map { key ->
        val base = estimates[key]
        val request = buildDownloadRequest(item, input.copy(selectedProfile = key.profile))
        qualityOption(
            request = request,
            estimate = base?.let { adjustQualityEstimate(request, it, snapshot, settings.storageCapBytes) },
            loading = key !in estimates,
        )
    })

    fun updatePreference(transform: (AppSettings) -> AppSettings) {
        if (savingPreferences || submitting) return
        savingPreferences = true
        error = null
        scope.launch {
            try {
                container.settings.update(transform)
            } catch (exception: Exception) {
                error = downloadError(exception, "Couldn’t save your download preference. Try again.")
            } finally {
                savingPreferences = false
            }
        }
    }

    FinboyModalSheet(
        onDismissRequest = { if (!submitting) onDismiss() },
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { it != SheetValue.Hidden || !submitting },
        ),
        sheetGesturesEnabled = !submitting,
    ) {
        DownloadQualitySheetContent(state, QualitySheetActions(
            onSelectProfile = { selectedProfile = it },
            onSelectAudio = { selectedAudioIndex = it },
            onSelectSubtitles = {
                val bitmaps = subtitleTracks.filter { track -> track.isBitmap }.map { track -> track.index }.toSet()
                if (it.intersect(bitmaps) != selectedSubtitleIndices.toSet().intersect(bitmaps)) burnIn = false
                selectedSubtitleIndices = it.toIntArray()
            },
            onBurnInChange = { burnIn = it },
            onRememberDefaultChange = { rememberDefault = it },
            onAlwaysUseDefaultChange = { enabled -> updatePreference { it.copy(alwaysUseDefaultProfile = enabled) } },
            onWifiOnlyChange = { enabled -> updatePreference { it.copy(wifiOnly = enabled) } },
            onDismissHevcTip = { updatePreference { it.copy(hevcTipDismissed = true) } },
            onSubmit = submit@{
                if (submitting || savingPreferences || !state.canSubmit) return@submit
                submitting = true
                error = null
                val request = buildDownloadRequest(item, state)
                scope.launch {
                    try {
                        if (state.rememberAsDefault) {
                            try {
                                container.settings.update {
                                    if (item.isAudio) it.copy(defaultAudioProfile = request.profile)
                                    else it.copy(defaultVideoProfile = request.profile)
                                }
                            } catch (exception: Exception) {
                                error = downloadError(exception, "Couldn’t save the default quality. Try again.")
                                return@launch
                            }
                        }
                        ensureActive()
                        val id = try {
                            container.downloads.enqueueDownload(request)
                        } catch (exception: Exception) {
                            error = downloadError(exception, "Couldn’t queue this download. Try again.")
                            return@launch
                        }
                        ensureActive()
                        notifyEnqueued(id)
                    } finally {
                        submitting = false
                    }
                }
            },
        ), insideModal = true)
    }
}
