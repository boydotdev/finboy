package dev.boy.finboy.browse

import dev.boy.finboy.core.data.ArtworkRef
import dev.boy.finboy.core.data.backdropArtwork
import dev.boy.finboy.core.data.primaryArtwork
import dev.boy.finboy.core.data.logoArtwork
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.api.ChapterInfo
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.api.PersonInfo
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyStatusPill
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyDepth
import dev.boy.finboy.core.ui.jelly.JellyIconButton
import dev.boy.finboy.core.ui.jelly.JellyIconButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyMenu
import dev.boy.finboy.core.ui.jelly.JellyMenuItem
import dev.boy.finboy.core.ui.jelly.LiquidProgress
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.jelly
import dev.boy.finboy.core.ui.jelly.posterEdgeHairline
import dev.boy.finboy.core.ui.jelly.jellyMotionLevel
import dev.boy.finboy.core.ui.jelly.jellySurfaceCard
import dev.boy.finboy.core.ui.tabular
import java.util.Locale

@Composable
internal fun DetailHero(
    item: MediaItem,
    variant: DetailVariant,
    localUri: String?,
    height: Dp,
    state: ItemDetailUiState,
    callbacks: ItemDetailCallbacks,
) {
    val audio = variant == DetailVariant.AUDIO
    val dark = MaterialTheme.colorScheme.background == BrowseInk
    val cover = item.primaryArtwork() ?: item.backdropArtwork()
    val titleSpacing = if (dark && !audio) (-22).dp else 8.dp
    Column(verticalArrangement = Arrangement.spacedBy(titleSpacing)) {
        if (audio) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                DetailTopControls(item, state, callbacks)
                Box(
                    Modifier.padding(horizontal = 12.dp)
                        .widthIn(max = 360.dp).fillMaxWidth(0.88f).aspectRatio(16f / 9f)
                        .posterEdgeHairline(FinboyShapes.hero).clip(FinboyShapes.hero).testTag("audio-detail-cover"),
                ) {
                    ArtworkFill(cover, Modifier.matchParentSize(), 600, localUri)
                }
            }
        } else {
            Box(Modifier.fillMaxWidth().height(height)) {
                ArtworkFill(item.backdropArtwork(), Modifier.matchParentSize(), 1200, localUri)
                Box(Modifier.matchParentSize().background(neutralArtworkFade(0.67f)))
                DetailTopControls(item, state, callbacks)
            }
        }
        DetailHeroText(item, variant, Modifier.padding(horizontal = FinboySpacing.medium))
    }
}

@Composable
private fun DetailTopControls(item: MediaItem, state: ItemDetailUiState, callbacks: ItemDetailCallbacks) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        DetailBackButton(callbacks.onBack)
        DetailMoreButton(item, state, callbacks)
    }
}

@Composable
private fun DetailHeroText(item: MediaItem, variant: DetailVariant, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val ratingColor = FinboyTheme.colors.accentTransfer
    val largeType = LocalDensity.current.fontScale >= 1.5f
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ClearLogoArtwork(
            ref = item.logoArtwork(),
            title = item.name.ifBlank { "Untitled item" },
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
            color = colors.onBackground,
            maxLines = if (largeType) 4 else 3,
        )
        val context = when (variant) {
            DetailVariant.EPISODE -> item.episodeContext()
            DetailVariant.AUDIO -> item.artists.takeIf { it.isNotEmpty() }?.joinToString(", ")
            else -> null
        }
        if (context != null) {
            Text(context, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
        val metadata = listOfNotNull(
            item.productionYear?.toString(),
            formatRuntime(item.detailRuntime()),
            item.officialRating?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        val rating = item.communityRating?.takeIf { it.isFinite() && it > 0 }
        if (metadata.isNotEmpty() || rating != null) {
            Text(
                text = buildAnnotatedString {
                    append(metadata)
                    if (rating != null) {
                        if (metadata.isNotEmpty()) append(" · ")
                        withStyle(SpanStyle(color = ratingColor)) {
                            append("★ ")
                            append(String.format(Locale.getDefault(), "%.1f", rating))
                        }
                    }
                },
                color = colors.onSurface,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                maxLines = if (largeType) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val technical = remember(item) {
            val specs = item.technicalChips()
            val atmos = item.detailStreams().any { stream ->
                stream.type.equals("Audio", true) && listOf(stream.title, stream.displayTitle, stream.profile)
                    .any { it?.contains("Atmos", ignoreCase = true) == true }
            }
            val details = if (atmos) specs.take(1) + "Dolby Atmos" else specs
            (item.genres.filter(String::isNotBlank).take(2) + details).joinToString(" · ")
        }
        if (technical.isNotEmpty()) {
            Text(technical, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                maxLines = if (largeType) 2 else 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun DetailBackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
    JellyIconButton(
        icon = FinboyIconKind.BACK,
        contentDescription = "Back",
        onClick = onBack,
        modifier = modifier.statusBarsPadding(),
        style = JellyIconButtonStyle.Glass,
        visualSize = 44.dp,
    )
}

@Composable
private fun DetailMoreButton(item: MediaItem, state: ItemDetailUiState, callbacks: ItemDetailCallbacks) {
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    val canToggle = !state.isOffline && !state.isUpdatingUserData
    val played = item.userData.played
    val favorite = item.userData.isFavorite
    Box {
        JellyIconButton(
            icon = FinboyIconKind.MORE,
            contentDescription = "More",
            onClick = { expanded = true },
            style = JellyIconButtonStyle.Glass,
            visualSize = 44.dp,
        )
        JellyMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            JellyMenuItem(
                text = { Text(if (favorite) "Remove from favorites" else "Add to favorites") },
                enabled = canToggle,
                onClick = { expanded = false; callbacks.onToggleFavorite(!favorite) },
            )
            JellyMenuItem(
                text = { Text(if (played) "Mark unwatched" else "Mark watched") },
                enabled = canToggle,
                onClick = { expanded = false; callbacks.onTogglePlayed(!played) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DetailActions(
    item: MediaItem,
    state: ItemDetailUiState,
    callbacks: ItemDetailCallbacks,
    modifier: Modifier = Modifier,
) {
    val playable = item.canPlayInDetail()
    val local = state.hasLocalCopy(item.id)
    val audioPosition = state.audioPosition
    val canPlay = !state.isOffline || local
    val play = item.detailPlay(local, audioPosition)
    val download = state.downloadState(item.id)
    val canToggle = !state.isOffline && !state.isUpdatingUserData
    val played = item.userData.played
    val favorite = item.userData.isFavorite
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
        if (playable) {
            PlayDownloadRow(play.label, canPlay, onPlay = {
                if (item.isAudio) callbacks.onPlayAudio(item.id) else callbacks.onPlayVideo(item.id, play.startMs)
            }) {
                DetailDownloadControl(item, download, state.isOffline, callbacks.downloads)
            }
        }
        if (playable && audioPosition != null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    audioPosition.timeLeft()?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    LiquidProgress(progress = { audioPosition.fraction })
                }
                JellyButton(
                    label = "Start over",
                    onClick = { callbacks.onStartAudioOver(item.id) },
                    enabled = canPlay,
                    style = JellyButtonStyle.Ghost,
                )
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            DetailToggle(
                label = "Favourite",
                icon = FinboyIconKind.HEART,
                selected = favorite,
                enabled = canToggle,
                description = if (favorite) "Remove from favorites" else "Add to favorites",
                status = if (favorite) "Favorite" else "Not a favorite",
                onChange = callbacks.onToggleFavorite,
            )
            DetailToggle(
                label = "Watched",
                icon = FinboyIconKind.CHECK_CIRCLE,
                selected = played,
                enabled = canToggle,
                description = if (played) "Mark unwatched" else "Mark watched",
                status = if (played) "Watched" else "Unwatched",
                onChange = callbacks.onTogglePlayed,
            )
            if (state.hasTrailer) {
                Row(
                    Modifier.heightIn(min = 48.dp).clickable(
                        enabled = !state.isOffline && !state.isLoadingTrailer,
                        role = Role.Button,
                        onClick = callbacks.onPlayTrailer,
                    ).padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ink = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (state.isOffline) 0.60f else 1f)
                    FinboyIcon(FinboyIconKind.MOVIE, Modifier.size(20.dp), tint = ink)
                    Text(if (state.isLoadingTrailer) "Opening trailer…" else "Trailer",
                        style = MaterialTheme.typography.labelLarge, color = ink)
                }
            }
        }
        val reason = when {
            playable && state.isOffline && !local -> "Connect to play or download this item."
            playable && state.isOffline && download.activeTransfer == null && download.completedCopy == null ->
                "Connect to start a download."
            else -> null
        }
        reason?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun DetailToggle(
    label: String,
    icon: FinboyIconKind,
    selected: Boolean,
    enabled: Boolean,
    description: String,
    status: String,
    onChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ink = when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.60f)
        selected -> colors.primary
        else -> colors.onSurfaceVariant
    }
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier.heightIn(min = 48.dp)
            .toggleable(value = selected, enabled = enabled, role = Role.Checkbox) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onChange(it)
            }
            .semantics {
                contentDescription = description
                stateDescription = status
            }
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FinboyIcon(icon, Modifier.size(20.dp), filled = selected, tint = ink)
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
    }
}

@Composable
private fun PlayDownloadRow(label: String, enabled: Boolean, onPlay: () -> Unit, download: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 320.dp || LocalDensity.current.fontScale >= 1.5f) {
            Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
                DetailPlayButton(label, enabled, Modifier.fillMaxWidth(), onPlay)
                download()
            }
        } else {
            val downloadWidth = maxWidth * 0.55f
            Row(
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DetailPlayButton(label, enabled, Modifier.weight(1f), onPlay)
                Box(Modifier.widthIn(max = downloadWidth)) { download() }
            }
        }
    }
}

@Composable
private fun DetailPlayButton(label: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    JellyButton(
        label = label,
        onClick = onClick,
        enabled = enabled,
        leadingIcon = FinboyIconKind.PLAY,
        contentColor = Color.White,
        modifier = modifier.heightIn(min = 56.dp),
    )
}

@Composable
internal fun DetailOfflineBadge(label: String = "Offline ready") {
    val extended = FinboyTheme.colors
    FinboyStatusPill(
        label = label,
        accentColor = extended.accentSuccess,
        containerColor = extended.accentSuccessContainer,
        contentColor = extended.onAccentSuccessContainer,
        icon = FinboyIconKind.CHECK,
    )
}

@Composable
private fun DetailDownloadControl(
    item: MediaItem,
    state: ItemDownloadState,
    offline: Boolean,
    downloads: BrowseDownloadActions,
    compact: Boolean = false,
) {
    val transfer = state.activeTransfer
    val copy = state.completedCopy
    val ui = state.presentation()
    val existing = transfer != null || copy != null
    val enabled = existing || !offline
    val canChooseQuality = !offline && transfer == null
    val episodeLabel = if (compact) {
        listOfNotNull(item.episodeContext(), item.name.takeIf(String::isNotBlank)).joinToString(" · ").ifBlank { "Episode" }
    } else null
    var menu by remember(transfer?.downloadId, copy?.downloadId) { mutableStateOf(false) }
    val name = when {
        !enabled -> "Download unavailable offline"
        transfer?.status == DownloadStatus.QUEUED -> "Pause queued download"
        transfer?.status == DownloadStatus.DOWNLOADING -> "Pause download"
        transfer?.status == DownloadStatus.PAUSED -> "Resume download"
        transfer?.status == DownloadStatus.FAILED -> "Retry download"
        copy != null -> ui.label
        else -> "Download"
    }
    val haptics = LocalHapticFeedback.current
    val click = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        when {
            transfer != null && ui.action != null -> downloads.onTransferAction(transfer.downloadId, ui.action)
            copy != null -> menu = true
            else -> downloads.onDownload(item)
        }
    }
    val longAction: (() -> Unit)? = when {
        compact && transfer != null -> ({ menu = true })
        canChooseQuality -> ({ downloads.onDownloadOptions(item) })
        else -> null
    }
    val longLabel = when {
        compact && transfer != null -> "Download actions · $episodeLabel"
        canChooseQuality -> "Choose download quality"
        else -> null
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs)) {
        val label = if (copy != null && transfer == null) {
            ui.label.substringBeforeLast(' ') + '\u00A0' + ui.label.substringAfterLast(' ')
        } else ui.label
        TransferGel(
            enabled = enabled,
            completed = copy != null && transfer == null,
            progress = ui.progress,
            label = label.takeIf { !compact || transfer != null },
            compact = compact,
            onClick = click,
            onLongClick = longAction,
            onLongClickLabel = longLabel,
            onClickLabel = name,
            actionIcon = when (transfer?.status) {
                DownloadStatus.DOWNLOADING -> FinboyIconKind.PAUSE
                DownloadStatus.PAUSED -> FinboyIconKind.PLAY
                DownloadStatus.FAILED -> FinboyIconKind.REFRESH
                else -> FinboyIconKind.DOWNLOADS
            },
            height = if (compact) 48.dp else 56.dp,
            modifier = Modifier
                .then(if (!compact && existing) Modifier.weight(1f, fill = false) else Modifier)
                .semantics {
                    if (episodeLabel != null) contentDescription = "$name · $episodeLabel"
                    else if (!enabled) contentDescription = name
                    if (transfer != null) stateDescription = ui.label
                },
        )

        if (existing) {
            Box {
                if (!compact) JellyIconButton(
                    icon = FinboyIconKind.MORE,
                    contentDescription = episodeLabel?.let { "Download actions · $it" } ?: "Download actions",
                    onClick = { menu = true },
                    visualSize = 42.dp,
                    style = JellyIconButtonStyle.Ghost,
                )
                JellyMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (transfer != null && transfer.status != DownloadStatus.FAILED) {
                        JellyMenuItem(text = { Text("Cancel transfer") }, onClick = {
                            menu = false
                            downloads.onTransferAction(transfer.downloadId, DownloadAction.CANCEL)
                        })
                    }
                    if (transfer?.status == DownloadStatus.FAILED) {
                        JellyMenuItem(text = { Text("Delete failed download") }, onClick = {
                            menu = false
                            downloads.onTransferAction(transfer.downloadId, DownloadAction.DELETE)
                        })
                    }
                    if (copy != null) {
                        JellyMenuItem(text = { Text("Delete downloaded copy") }, onClick = {
                            menu = false
                            downloads.onTransferAction(copy.downloadId, DownloadAction.DELETE)
                        })
                        if (transfer == null) {
                            JellyMenuItem(
                                text = { Text("Change quality") },
                                onClick = { menu = false; downloads.onDownloadOptions(item) },
                                enabled = !offline,
                            )
                            if (offline) {
                                Text(
                                    text = "Connect to start a download.",
                                    modifier = Modifier.padding(horizontal = FinboySpacing.sm, vertical = FinboySpacing.xs),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DetailTrackSelectors(
    streams: List<MediaStream>,
    state: ItemDetailUiState,
    callbacks: ItemDetailCallbacks,
    modifier: Modifier = Modifier,
) {
    val audio = streams.filter { it.type.equals("Audio", true) }
    val subtitles = streams.filter { it.type.equals("Subtitle", true) }
    val audioTrack = audio.firstOrNull { it.index == state.audioIndex } ?: audio.firstOrNull()
    val subtitleTrack = subtitles.firstOrNull { it.index == state.subtitleIndex }
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).browseMatte(FinboyShapes.landscapeCard)
                .clip(FinboyShapes.landscapeCard)
                .semantics { contentDescription = if (audio.isEmpty()) "Subtitles" else "Audio · Subtitles" }
                .clickable(role = Role.Button, onClick = { expanded = true })
                .padding(horizontal = 13.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CaptionsIcon(colors.primary)
            Column(Modifier.weight(1f)) {
                if (audioTrack != null) {
                    Text(audioTrack.trackSummary(), style = MaterialTheme.typography.titleSmall, color = colors.onSurface,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    subtitleTrack?.let { "Subtitles · ${it.trackSummary()}" } ?: "Subtitles off",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FinboyIcon(FinboyIconKind.CHEVRON_RIGHT, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
        }
        JellyMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (audio.isNotEmpty()) {
                TrackMenuHeading("Audio")
                for (track in audio) TrackMenuOption(track.trackLabel(), track.index == audioTrack?.index) {
                    expanded = false
                    callbacks.onSelectAudio(track.index)
                }
            }
            if (subtitles.isNotEmpty()) {
                TrackMenuHeading("Subtitles")
                TrackMenuOption("Off", subtitleTrack == null) {
                    expanded = false
                    callbacks.onSelectSubtitle(null)
                }
                for (track in subtitles) TrackMenuOption(track.trackLabel(), track.index == subtitleTrack?.index) {
                    expanded = false
                    callbacks.onSelectSubtitle(track.index)
                }
            }
        }
    }
}

@Composable
private fun CaptionsIcon(ink: Color) {
    Canvas(Modifier.size(20.dp)) {
        val stroke = 1.6.dp.toPx()
        val unit = size.width / 20f
        drawRoundRect(
            ink,
            topLeft = Offset(unit, 3f * unit),
            size = Size(18f * unit, 14f * unit),
            cornerRadius = CornerRadius(2f * unit),
            style = Stroke(stroke),
        )
        for ((start, end, y) in listOf(Triple(5f, 8f, 8f), Triple(11f, 15f, 8f), Triple(5f, 15f, 12f))) {
            drawLine(ink, Offset(start * unit, y * unit), Offset(end * unit, y * unit), stroke, StrokeCap.Round)
        }
    }
}

@Composable
private fun TrackMenuHeading(label: String) {
    Text(label, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun TrackMenuOption(label: String, selected: Boolean, onSelect: () -> Unit) {
    JellyMenuItem(
        text = { Text(label) },
        selected = selected,
        onClick = onSelect,
        trailingIcon = if (selected) ({
            FinboyIcon(FinboyIconKind.CHECK, contentDescription = "Selected")
        }) else null,
    )
}

private fun MediaStream.trackSummary(): String {
    val languageName = language?.takeIf(String::isNotBlank)?.let {
        Locale.forLanguageTag(it).getDisplayLanguage().ifBlank { it }
    }
    val atmos = listOf(title, displayTitle, profile).any { it?.contains("Atmos", ignoreCase = true) == true }
    val layout = when (channels) {
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> channelLayout
    }
    val audio = listOfNotNull("Atmos".takeIf { atmos }, layout).joinToString(" ").ifBlank { null }
    return listOfNotNull(languageName, audio).joinToString(" · ").ifBlank { trackLabel() }
}

private fun MediaStream.trackLabel(): String = displayTitle?.takeIf { it.isNotBlank() }
    ?: listOfNotNull(title?.takeIf { it.isNotBlank() }, language?.takeIf { it.isNotBlank() }, codec?.uppercase())
        .joinToString(" · ").ifBlank { "Track ${index + 1}" }

@Composable
internal fun DetailOverview(overview: String, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(overview) { mutableStateOf(false) }
    var truncated by remember(overview) { mutableStateOf(false) }
    val resize = if (jellyMotionLevel() == JellyMotionLevel.Still) Modifier else Modifier.animateContentSize(JellyMotion.goo())
    Column(modifier.then(resize), verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
        Text(
            text = overview,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) truncated = it.hasVisualOverflow },
        )
        if (expanded || truncated) {
            Box(
                Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { expanded = !expanded },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(if (expanded) "Less" else "More", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
internal fun DetailCast(people: List<PersonInfo>) {
    val cast = remember(people) {
        people.filter { it.type.equals("Actor", true) || it.type.equals("Director", true) || it.type.isNullOrBlank() }
            .distinctBy { it.id.ifBlank { it.name } }
    }
    if (cast.isEmpty()) return
    Shelf("Cast", cast, { it.id.ifBlank { it.name } }) { person ->
        Column(
            modifier = Modifier.width(69.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
        ) {
            val ref = person.primaryImageTag?.takeIf(String::isNotBlank)?.let { tag ->
                ArtworkRef(person.id, "Primary", tag, person.imageBlurHashes["Primary"]?.get(tag))
            }
            val shape = FinboyShapes.pill
            Box(Modifier.size(64.dp).posterEdgeHairline(shape).clip(shape), contentAlignment = Alignment.Center) {
                if (ref != null) {
                    ArtworkFill(ref, Modifier.matchParentSize(), 200, localUri = null)
                } else {
                    val names = person.name.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
                    val initials = listOfNotNull(names.firstOrNull(), names.lastOrNull()?.takeIf { names.size > 1 })
                        .joinToString("") { it.take(1).uppercase() }
                    Box(
                        modifier = Modifier.matchParentSize().background(MaterialTheme.colorScheme.primaryContainer, shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(initials, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }

            Text(
                text = person.name,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

        }
    }
}

@Composable
internal fun DetailChapters(chapters: List<ChapterInfo>) {
    val indexed = remember(chapters) { chapters.withIndex().toList() }
    Shelf("Chapters", indexed, key = { it.index }) { (index, chapter) ->
        val seconds = (chapter.startPositionTicks / 10_000_000L).coerceAtLeast(0)
        val stamp = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
        Box(
            Modifier.width(194.dp).heightIn(min = 64.dp).jellySurfaceCard()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = "$stamp · ${chapter.name ?: "Chapter ${index + 1}"}",
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun MediaItem.seasonLabel(): String = name.ifBlank { indexNumber?.let { "Season $it" } ?: "Season" }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeriesActions(
    series: MediaItem,
    season: MediaItem?,
    allEpisodes: List<MediaItem>,
    seasonEpisodes: List<MediaItem>,
    state: ItemDetailUiState,
    callbacks: ItemDetailCallbacks,
) {
    val next = nextUnwatchedEpisode(allEpisodes)
    val offlineReady = next != null && state.hasLocalCopy(next.id)
    val seasonLabel = season?.indexNumber?.let { "Season $it" } ?: season?.seasonLabel() ?: "Season"
    val downloadSeason = @Composable {
        SeasonDownloadButton(seasonEpisodes, "${series.name} · $seasonLabel", state, callbacks)
    }
    Column(Modifier.padding(horizontal = FinboySpacing.medium), verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
        if (next != null) {
            val play = next.detailPlay(offlineReady)
            PlayDownloadRow(
                label = if (offlineReady) "Play next unwatched offline" else "Play next unwatched",
                enabled = !state.isOffline || offlineReady,
                onPlay = { callbacks.onPlayVideo(next.id, play.startMs) },
                download = downloadSeason,
            )
            Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs)) {
                val color = MaterialTheme.colorScheme.onSurfaceVariant
                val style = MaterialTheme.typography.bodySmall
                Text(next.name, style = style, color = color, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if ((play.startMs ?: 0L) > 0) Text(play.label, style = style, color = color)
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
        ) {
            JellyButton(
                label = if (state.nextBatchError != null) "Retry next 3 unwatched" else "Next 3 unwatched",
                onClick = callbacks.onNextUnwatchedBatch,
                style = JellyButtonStyle.Tonal,
                enabled = !state.isOffline && state.seasons.isNotEmpty(),
                loading = state.resolvingNextBatch,
            )
            if (next == null) downloadSeason()
        }
        state.nextBatchError?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (state.isOffline) {
            Text(
                text = "Connect to start new downloads.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SeasonDownloadButton(
    episodes: List<MediaItem>,
    title: String,
    state: ItemDetailUiState,
    callbacks: ItemDetailCallbacks,
) {
    JellyButton(
        label = "Download season",
        onClick = { callbacks.downloads.onBatchDownload(BrowseBatchKind.SEASON, episodes, title) },
        style = JellyButtonStyle.Tonal,
        enabled = !state.isOffline && episodes.any { it.canPlayInDetail() },
    )
}

@Composable
internal fun DetailEpisodeRow(
    episode: MediaItem,
    state: ItemDetailUiState,
    callbacks: ItemDetailCallbacks,
    modifier: Modifier = Modifier,
) {
    val download = state.downloadState(episode.id)
    val offlineReady = state.hasLocalCopy(episode.id)
    val play = episode.detailPlay(offlineReady)
    val canPlay = !state.isOffline || offlineReady
    val thumbnail = @Composable {
        Box(Modifier.width(112.dp)) {
            PosterArtwork(
                item = episode,
                aspect = 16f / 9f,
                progress = episode.progressFraction(),
                download = ItemDownloadState(),
            ) {
                episode.indexNumber?.let {
                    MediaGlassPill("E$it", Modifier.align(Alignment.TopStart).padding(4.dp))
                }
                JellyIconButton(
                    icon = FinboyIconKind.PLAY,
                    contentDescription = "${play.label} · ${episode.name}",
                    onClick = { callbacks.onPlayVideo(episode.id, play.startMs) },
                    enabled = canPlay,
                    modifier = Modifier.align(Alignment.CenterEnd),
                    style = JellyIconButtonStyle.Glass,
                    visualSize = 33.dp,
                    iconSize = 18.dp,
                )
            }
        }
    }
    val downloadControl = @Composable {
        DetailDownloadControl(episode, download, state.isOffline, callbacks.downloads, compact = true)
    }
    val source = remember { MutableInteractionSource() }
    val open = modifier.fillMaxWidth()
        .jelly(source, depth = JellyDepth.Soft)
        .jellySurfaceCard()
        .clip(FinboyShapes.card)
        .clickable(source, LocalIndication.current, role = Role.Button) { callbacks.onOpenItem(episode.id) }
        .padding(10.dp)
    if (LocalDensity.current.fontScale >= 1.5f) {
        Column(open, verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                thumbnail()
                downloadControl()
            }
            EpisodeSummary(episode)
        }
    } else {
        Row(
            open,
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            thumbnail()
            EpisodeSummary(episode, Modifier.weight(1f))
            downloadControl()
        }
    }
}

@Composable
private fun EpisodeSummary(episode: MediaItem, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FinboySpacing.xxs)) {
        val title = episode.indexNumber?.let { "$it. ${episode.name}" } ?: episode.name
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        val runtime = formatRuntime(episode.detailRuntime())
        if (runtime != null || episode.userData.played) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (episode.userData.played) {
                    WatchedBead()
                }
                if (runtime != null) {
                    Text(runtime, style = MaterialTheme.typography.bodySmall.tabular(), color = colors.onSurfaceVariant)
                }
            }
        }
        episode.overview?.takeIf(String::isNotBlank)?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
