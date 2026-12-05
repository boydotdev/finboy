@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.boy.finboy.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.DarkColors
import dev.boy.finboy.core.ui.DarkExtendedColors
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyModalSheet
import dev.boy.finboy.core.ui.FinboyOptionRow
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing as Space
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.LocalFinboyColors
import dev.boy.finboy.core.ui.jelly.JellyChip
import dev.boy.finboy.core.ui.jelly.JellyIconButton
import dev.boy.finboy.core.ui.jelly.JellyIconButtonStyle
import dev.boy.finboy.core.ui.jelly.jellySurfaceCard
import dev.boy.finboy.core.ui.jelly.rememberJellyHaptics
import dev.boy.finboy.core.ui.tabular

@Composable
fun AudioTrackSheetContent(state: VideoHudState, actions: VideoHudActions, modifier: Modifier = Modifier) =
    AudioTrackSheetContent(state.audioTracks, actions, modifier)

@Composable
private fun AudioTrackSheetContent(tracks: List<TrackOption>, actions: VideoHudActions, modifier: Modifier = Modifier) {
    PlayerSheetBody("Audio", modifier, onDismiss = actions.onDismissSheet) { AudioTrackChoices(tracks, actions) }
}

@Composable
private fun AudioTrackChoices(tracks: List<TrackOption>, actions: VideoHudActions) {
    if (tracks.isEmpty()) {
        Text(
            text = "No alternate audio tracks are available.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    } else {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.small)) {
            tracks.forEach { track ->
                FinboyOptionRow(
                    title = track.label,
                    detail = track.detail,
                    selected = track.selected,
                    onClick = { actions.onSelectAudio(track.id) },
                )
            }
        }
    }
}

@Composable
fun SubtitleSheetContent(state: VideoHudState, actions: VideoHudActions, modifier: Modifier = Modifier) =
    SubtitleSheetContent(state.subtitleTracks, state.subtitleScale, actions, modifier)

@Composable
private fun SubtitleSheetContent(
    tracks: List<TrackOption>,
    subtitleScale: Float,
    actions: VideoHudActions,
    modifier: Modifier = Modifier,
) {
    PlayerSheetBody("Subtitles", modifier, onDismiss = actions.onDismissSheet) {
        SubtitleChoices(tracks, subtitleScale, actions)
    }
}

@Composable
private fun ColumnScope.SubtitleChoices(tracks: List<TrackOption>, subtitleScale: Float, actions: VideoHudActions) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.small)) {
        FinboyOptionRow(
            title = "Off",
            selected = tracks.none { it.selected },
            onClick = { actions.onSelectSubtitle(null) },
        )
        tracks.forEach { track ->
            FinboyOptionRow(
                title = track.label,
                detail = track.detail,
                selected = track.selected,
                onClick = { actions.onSelectSubtitle(track.id) },
            )
        }
    }
    Text("Text size", style = MaterialTheme.typography.labelLarge)
    FlowRow(
        Modifier.selectableGroup(),
        maxItemsInEachRow = if (LocalDensity.current.fontScale >= 1.5f) 3 else Int.MAX_VALUE,
        horizontalArrangement = Arrangement.spacedBy(Space.small),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        SUBTITLE_SCALES.forEach { scale ->
            PlayerChoiceChip(multiplier(scale), subtitleScale == scale) { actions.onSubtitleScale(scale) }
        }
    }
}

@Composable
fun SpeedSheetContent(state: VideoHudState, actions: VideoHudActions, modifier: Modifier = Modifier) =
    SpeedSheetContent(state.speed, actions, modifier)

@Composable
private fun SpeedSheetContent(selectedSpeed: Float, actions: VideoHudActions, modifier: Modifier = Modifier) {
    PlayerSheetBody("Playback speed", modifier, onDismiss = actions.onDismissSheet) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.small)) {
            PLAYBACK_SPEEDS.forEach { speed ->
                FinboyOptionRow(
                    title = if (speed == 1f) "Normal" else multiplier(speed),
                    selected = selectedSpeed == speed,
                    onClick = { actions.onSelectSpeed(speed) },
                )
            }
        }
    }
}

@Composable
fun QualitySheetContent(state: VideoHudState, actions: VideoHudActions, modifier: Modifier = Modifier) =
    QualitySheetContent(state.quality, state.qualityDetail, state.isOffline, actions, modifier)

@Composable
private fun QualitySheetContent(
    selectedQuality: StreamQuality,
    detail: String?,
    offline: Boolean,
    actions: VideoHudActions,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val extended = FinboyTheme.colors
    PlayerSheetBody("Streaming quality", modifier, onDismiss = actions.onDismissSheet) {
        if (offline || detail != null) {
            val material = if (offline) Modifier.jellySurfaceCard(
                FinboyShapes.poster, extended.routeOfflineContainer, extended.routeOffline.copy(alpha = 0.36f),
            ) else Modifier.jellySurfaceCard(FinboyShapes.poster)
            val kickerColor = if (offline) extended.routeOffline else colors.onSurfaceVariant
            val titleColor = if (offline) extended.onRouteOfflineContainer else colors.onSurface
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(material)
                    .padding(horizontal = Space.medium, vertical = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                Text("Now playing", color = kickerColor, style = MaterialTheme.typography.labelSmall)
                Text(detail ?: "Downloaded", color = titleColor, style = MaterialTheme.typography.bodyMedium.tabular())
                if (offline) {
                    Text(
                        text = "Playing your downloaded copy — no streaming needed",
                        color = titleColor.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.small)) {
            StreamQuality.entries.forEach { quality ->
                val hint = when (quality) {
                    StreamQuality.AUTO -> "Original when supported"
                    StreamQuality.P1080 -> "Full HD · up to 8 Mbps"
                    StreamQuality.P720 -> "HD · up to 4 Mbps"
                    StreamQuality.P480 -> "SD · up to 1.8 Mbps"
                    StreamQuality.P360 -> "Low data · up to 900 kbps"
                }
                FinboyOptionRow(
                    title = quality.label,
                    detail = hint,
                    selected = !offline && quality == selectedQuality,
                    enabled = !offline,
                    onClick = { actions.onSelectQuality(quality) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSheetHost(state: VideoHudState, actions: VideoHudActions) {
    if (state.isInPictureInPicture || state.sheet == PlayerSheet.NONE) return
    MaterialTheme(colorScheme = DarkColors) {
        CompositionLocalProvider(LocalFinboyColors provides DarkExtendedColors, LocalContentColor provides HudInk) {
            FinboyModalSheet(
                onDismissRequest = actions.onDismissSheet,
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                glassOpacity = 0.98f,
            ) {
                when (state.sheet) {
                    PlayerSheet.AUDIO -> AudioTrackSheetContent(state, actions)
                    PlayerSheet.SUBTITLES -> SubtitleSheetContent(state, actions)
                    PlayerSheet.SPEED -> SpeedSheetContent(state, actions)
                    PlayerSheet.QUALITY -> QualitySheetContent(state, actions)
                    PlayerSheet.TRACKS -> CombinedTrackSheet(state, actions)
                    PlayerSheet.SETTINGS -> PlaybackSettingsSheet(state, actions)
                    PlayerSheet.NONE -> Unit
                }
            }
        }
    }
}

@Composable
private fun CombinedTrackSheet(state: VideoHudState, actions: VideoHudActions) {
    PlayerSheetBody("Audio · Subtitles", onDismiss = actions.onDismissSheet) {
        Text("Audio", style = MaterialTheme.typography.titleSmall)
        AudioTrackChoices(state.audioTracks, actions)
        Text("Subtitles", style = MaterialTheme.typography.titleSmall)
        SubtitleChoices(state.subtitleTracks, state.subtitleScale, actions)
    }
}

@Composable
internal fun PlaybackSettingsSheet(state: VideoHudState, actions: VideoHudActions) {
    PlayerSheetBody("Playback settings", onDismiss = actions.onDismissSheet, sectionSpacing = Space.xs) {
        PlayerSettingRow("Speed", multiplier(state.speed), PlayerGlyph.SPEED) { actions.onOpenSheet(PlayerSheet.SPEED) }
        PlayerSettingRow(
            "Quality", if (state.isOffline) "Offline" else state.quality.label,
            PlayerGlyph.QUALITY, enabled = !state.isOffline,
        ) { actions.onOpenSheet(PlayerSheet.QUALITY) }
        PlayerSettingRow("Zoom mode", state.zoomMode.label, PlayerGlyph.FIT, onClick = actions.onCycleZoom)
        PlayerSettingRow("Rotate screen", null, PlayerGlyph.ROTATE) {
            actions.onDismissSheet()
            actions.onRotate()
        }
        PlayerSettingRow("Lock controls", null, PlayerGlyph.LOCK, onClick = actions.onToggleLock)
    }
}

@Composable
internal fun PlayerSettingRow(
    label: String, summary: String?, glyph: PlayerGlyph, enabled: Boolean = true, onClick: () -> Unit,
) {
    val ink = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(FinboyShapes.card)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = listOfNotNull(label, summary?.let { if (enabled) it else it.lowercase() }).joinToString(", ") }
            .padding(horizontal = Space.small, vertical = Space.xs),
        horizontalArrangement = Arrangement.spacedBy(Space.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerIcon(glyph, Modifier.size(20.dp), ink)
        Text(label, Modifier.weight(1f), color = ink, style = MaterialTheme.typography.bodyMedium)
        summary?.let { Text(it, color = ink, style = MaterialTheme.typography.labelLarge.tabular()) }
    }
}

@Composable
internal fun PlayerSheetBody(
    title: String,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    sectionSpacing: Dp = Space.medium,
    headerActions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = Space.large, end = Space.large, bottom = Space.large),
        verticalArrangement = Arrangement.spacedBy(sectionSpacing),
    ) {
        if (onDismiss == null && headerActions == null) {
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.titleMedium,
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    style = if (onDismiss == null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                headerActions?.invoke(this)
                if (onDismiss != null) {
                    JellyIconButton(FinboyIconKind.CLOSE, "Close sheet", onDismiss, style = JellyIconButtonStyle.Ghost)
                }
            }
        }
        content()
    }
}

@Composable
internal fun PlayerChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val haptics = rememberJellyHaptics()
    JellyChip(
        selected = selected,
        onClick = {
            haptics.tick()
            onClick()
        },
        label = label,
        role = Role.RadioButton,
    )
}
