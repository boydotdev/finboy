package dev.boy.finboy.settings

import android.content.ClipData
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.LayoutBoundsHolder
import androidx.compose.ui.layout.layoutBounds
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.AutoDeleteWatched
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.core.data.StreamingQuality
import dev.boy.finboy.core.data.ThemeMode
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyBanner
import dev.boy.finboy.core.ui.FinboyIcon
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyMetaPill
import dev.boy.finboy.core.ui.FinboyOptionRow
import dev.boy.finboy.core.ui.FinboyPreferenceRow
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyStatusPill
import dev.boy.finboy.core.ui.FinboySurfaceCard
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.JellySignalDot
import dev.boy.finboy.core.ui.LoadingState
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.RouteBadge
import dev.boy.finboy.core.ui.StorageBar
import dev.boy.finboy.core.ui.jelly.Fin
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyBackdrop
import dev.boy.finboy.core.ui.jelly.JellyBodyStyle
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyDialog
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.JellySwitch
import dev.boy.finboy.core.ui.jelly.JellyTextField
import dev.boy.finboy.core.ui.jelly.LocalJellyPerformanceTier
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBackdrop
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import dev.boy.finboy.core.ui.jelly.jellyBody
import dev.boy.finboy.core.ui.jelly.jellyBodyContentColor
import dev.boy.finboy.core.ui.jelly.rememberJellyHaptics
import dev.boy.finboy.core.ui.tabular
import dev.boy.finboy.downloads.ui.profileLabel
import dev.boy.finboy.player.toStreamQuality
import dev.boy.finboy.requests.DEFAULT_JELLYSEERR_URL
import dev.boy.finboy.requests.RequestsVerification
import dev.boy.finboy.update.UpdateDownloadProgressBar
import dev.boy.finboy.update.FINBOY_RELEASES_URL
import dev.boy.finboy.update.UpdateStatus
import dev.boy.finboy.update.updateSizeLabel
import kotlinx.coroutines.launch

@Composable
fun SettingsContent(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    val previewViewport = remember { LayoutBoundsHolder() }
    val bottomInset = LocalJellyShellBottomInset.current
    Box(modifier.fillMaxSize()) {
        if (!LocalJellyShellBackdrop.current) JellyBackdrop(Modifier.matchParentSize())
        Box(Modifier.matchParentSize().padding(bottom = bottomInset).layoutBounds(previewViewport))
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState()).padding(FinboySpacing.medium)
                .padding(bottom = bottomInset),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.medium),
        ) {
            if (showTitle) Text("Settings", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
            if (state.server != null || state.accounts.isNotEmpty()) {
                ServerAndAccount(state, actions)
            }
            AppUpdates(state, actions)
            JellyseerrSettings(state.jellyseerr, actions)
            DownloadDefaults(state, actions)
            PlayerDefaults(state, actions)
            SettingsSection("Appearance & cache", FinboyIconKind.SPARKLE) {
                AppearancePreview(previewViewport)
                ChoiceField(
                    "Theme", state.preferences.theme, listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.SYSTEM),
                    ::themeLabel, actions::onTheme,
                )
                PreferenceDivider()
                MotionPreferences(state.preferences, actions, SettingsRowPadding)
                PreferenceError(state.preferencesError)
                PreferenceDivider()
                ActionPreference(
                    label = if (state.cacheClearing) "Clearing cache…" else "Clear image & API cache",
                    description = "Clear image & API cache",
                    enabled = !state.cacheClearing,
                    onClick = actions::onClearCache,
                )
                state.cacheMessage?.let { StatusText(it) }
            }
            DiagnosticsSection(state, previewViewport)
        }
    }
    if (state.confirmingSignOut) {
        JellyDialog(
            onDismissRequest = { actions.onConfirmSignOut(false) },
            title = { Text("Sign out?") },
            text = { Text("You’ll need to sign in again to use this account.") },
            confirmButton = {
                JellyButton(
                    label = "Sign out",
                    onClick = { actions.onConfirmSignOut(true) },
                    modifier = Modifier.labelled("Confirm sign out"),
                    style = JellyButtonStyle.Ghost,
                    contentColor = MaterialTheme.colorScheme.error,
                )
            },
            dismissButton = {
                JellyButton(
                    label = "Cancel",
                    onClick = { actions.onConfirmSignOut(false) },
                    modifier = Modifier.labelled("Cancel sign out"),
                    style = JellyButtonStyle.Ghost,
                )
            },
        )
    }
}

@Composable
private fun ServerAndAccount(state: SettingsUiState, actions: SettingsActions) {
    SettingsSection("Server & account", FinboyIconKind.LIBRARY) {
        state.server?.let { server ->
            Text(server.name, style = MaterialTheme.typography.titleLarge)
            BodyText("Server ID · ${server.serverId}")
            Row(
                Modifier.semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val status = when (server.route) {
                    Route.DIRECT -> "Connected locally"
                    Route.REMOTE -> "Connected remotely"
                    Route.OFFLINE -> "Offline"
                }
                if (server.route == Route.OFFLINE) {
                    FinboyIcon(FinboyIconKind.CLOUD_OFF, Modifier.size(16.dp), tint = FinboyTheme.colors.routeOffline)
                } else {
                    JellySignalDot(FinboyTheme.colors.accentInfo)
                }
                Text(status, style = MaterialTheme.typography.labelLarge)
            }
            val busy = server.saving || server.probe == ConnectionProbeState.Testing || state.accountChangeInProgress
            val editorLabel = if (server.editorExpanded) "Hide endpoint editor" else "Edit server endpoints"
            Column(
                modifier = if (LocalReduceMotion.current) Modifier else Modifier.animateContentSize(JellyMotion.goo()),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
            ) {
                ActionPreference(editorLabel, enabled = !busy) {
                    actions.onEndpointEditorExpanded(!server.editorExpanded)
                }
                if (server.editorExpanded) {
                    EndpointField("Primary HTTPS URL", server.primaryUrl, !busy, actions::onPrimaryUrlChange)
                    EndpointField("Direct / local server URL (optional)", server.directUrl, !busy, actions::onDirectUrlChange)
                    EndpointActions(
                        testDescription = "Test connection",
                        saveLabel = if (server.saving) "Saving endpoints…" else "Save endpoints",
                        saveDescription = "Save endpoints",
                        enabled = !busy,
                        onTest = actions::onTestConnection,
                        onSave = actions::onSaveEndpoints,
                    )
                    ProbeResult(server.probe)
                    server.saveError?.let { ErrorState(it, Modifier.fillMaxWidth()) }
                    server.saveMessage?.let { StatusText(it) }
                }
            }
            PreferenceDivider()
        }
        val accountControlsEnabled = !state.accountChangeInProgress &&
            state.server?.saving != true && state.server?.probe != ConnectionProbeState.Testing
        if (state.accounts.isNotEmpty()) {
            Text("Saved accounts", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
                state.accounts.forEach { account ->
                    ChoiceRow(
                        label = account.userName,
                        detail = account.serverName,
                        selected = account.active,
                        enabled = accountControlsEnabled,
                        leading = { AccountAvatar(account.userName) },
                        onClick = { if (!account.active) actions.onSwitchAccount(account.accountKey) },
                    )
                }
            }
        }
        ActionPreference(
            "Add account or server",
            enabled = accountControlsEnabled,
            onClick = actions::onAddAccount,
        )
        if (state.accounts.any { it.active }) {
            JellyButton(
                label = "Sign out",
                onClick = actions::onSignOut,
                enabled = accountControlsEnabled,
                style = JellyButtonStyle.Ghost,
                contentColor = MaterialTheme.colorScheme.error,
                modifier = Modifier.labelled("Sign out"),
            )
        }
        state.accountError?.let { ErrorState(it, Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun EndpointField(label: String, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs)) {
        BodyText(label)
        JellyTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).labelled(label),
            singleLine = true,
            enabled = enabled,
            shape = FinboyShapes.medium,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EndpointActions(
    testDescription: String,
    saveLabel: String,
    saveDescription: String,
    enabled: Boolean,
    onTest: () -> Unit,
    onSave: () -> Unit,
) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
    ) {
        JellyButton(
            label = "Test connection",
            onClick = onTest,
            enabled = enabled,
            style = JellyButtonStyle.Tonal,
            modifier = Modifier.labelled(testDescription),
        )
        JellyButton(
            label = saveLabel,
            onClick = onSave,
            enabled = enabled,
            modifier = Modifier.labelled(saveDescription),
        )
    }
}

@Composable
private fun ProbeResult(probe: ConnectionProbeState) {
    when (probe) {
        ConnectionProbeState.Idle -> Unit
        ConnectionProbeState.Testing -> LoadingState("Testing connection…", Modifier.semantics {
            liveRegion = LiveRegionMode.Polite
        })
        is ConnectionProbeState.Success -> Column(
            Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
        ) {
            BodyText("Test result")
            RouteBadge(routeLabel(probe.route), direct = probe.route == ConnectionRoute.DIRECT)
            BodyText(latencyLabel(probe.latencyMs))
        }
        is ConnectionProbeState.Error -> Surface(
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            shape = FinboyShapes.sm,
            color = MaterialTheme.colorScheme.errorContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f)),
        ) {
            Column(Modifier.padding(FinboySpacing.sm), verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
                RouteBadge(routeLabel(ConnectionRoute.ERROR), offline = true)
                Text(probe.message, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun AppUpdates(state: SettingsUiState, actions: SettingsActions) {
    val update = state.update
    val status = update?.status ?: UpdateStatus.Idle
    val colors = MaterialTheme.colorScheme
    val extended = FinboyTheme.colors
    val reduceMotion = LocalReduceMotion.current
    if (update?.configured == false) {
        ManualUpdates(state)
        return
    }
    val checkFailed = !update?.message.isNullOrBlank() &&
        (status == UpdateStatus.Idle || status == UpdateStatus.UpToDate)
    SettingsSection("App updates", FinboyIconKind.UPDATE) {
        when {
            checkFailed -> FinboyStatusPill(
                label = "Check failed",
                accentColor = colors.error,
                containerColor = colors.errorContainer,
                contentColor = colors.onErrorContainer,
                icon = FinboyIconKind.INFO,
            )
            status == UpdateStatus.Idle -> FinboyMetaPill("Not checked")
            status == UpdateStatus.Checking -> FinboyStatusPill(
                label = "Checking…",
                accentColor = extended.accentInfo,
                containerColor = extended.accentInfoContainer,
                contentColor = extended.onAccentInfoContainer,
            )
            status == UpdateStatus.UpToDate -> FinboyStatusPill(
                label = "Up to date",
                accentColor = extended.accentSuccess,
                containerColor = extended.accentSuccessContainer,
                contentColor = extended.onAccentSuccessContainer,
                icon = FinboyIconKind.CHECK_CIRCLE,
            )
            status is UpdateStatus.Available -> FinboyStatusPill(
                label = "${status.feed.versionName} available",
                accentColor = extended.accentInfo,
                containerColor = extended.accentInfoContainer,
                contentColor = extended.onAccentInfoContainer,
                tabular = true,
            )
            status is UpdateStatus.Downloading -> FinboyStatusPill(
                label = "Downloading…",
                accentColor = extended.accentTransfer,
                containerColor = extended.accentTransferContainer,
                contentColor = extended.onAccentTransferContainer,
            )
            status is UpdateStatus.ReadyToInstall -> FinboyStatusPill(
                label = "Ready to install",
                accentColor = extended.accentSuccess,
                containerColor = extended.accentSuccessContainer,
                contentColor = extended.onAccentSuccessContainer,
                icon = FinboyIconKind.CHECK_CIRCLE,
            )
            status is UpdateStatus.AwaitingConfirmation -> FinboyStatusPill(
                label = "Confirmation needed",
                accentColor = extended.accentInfo,
                containerColor = extended.accentInfoContainer,
                contentColor = extended.onAccentInfoContainer,
            )
            status is UpdateStatus.Installing -> FinboyStatusPill(
                label = "Installing…",
                accentColor = extended.accentTransfer,
                containerColor = extended.accentTransferContainer,
                contentColor = extended.onAccentTransferContainer,
            )
        }
        val versionName = update?.installedVersionName ?: state.diagnostics.versionName
        val versionCode = update?.installedVersionCode ?: state.diagnostics.versionCode.toLong()
        val installed = versionName.takeIf { it.isNotBlank() }?.let { "$it ($versionCode)" } ?: "—"
        KeyValueRow("Installed version", installed)
        PreferenceDivider()
        KeyValueRow("Last successful check", state.updateLastCheckedLabel)
        PreferenceDivider()
        ToggleRow(
            label = "Automatic updates",
            checked = state.preferences.autoCheckUpdates,
            onChange = actions::onAutoCheckUpdates,
            detail = if (state.preferences.autoCheckUpdates) {
                "Downloads on Wi-Fi and installs when Finboy isn't in use"
            } else {
                "Off · check manually below"
            },
        )
        PreferenceError(state.preferencesError)
        PreferenceError(update?.message)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (reduceMotion) Modifier else Modifier.animateContentSize(JellyMotion.goo())),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        ) {
            when (status) {
                UpdateStatus.Checking -> LoadingState("Checking for updates…")
                is UpdateStatus.Installing -> LoadingState("Installing update…")
                is UpdateStatus.Available -> UpdateDownloadAction("Download", status.sizeBytes, actions::onDownloadUpdate)
                is UpdateStatus.ReadyToInstall -> {
                    JellyButton(
                        label = "Install update",
                        onClick = actions::onInstallUpdate,
                        modifier = actionTarget("Install update"),
                    )
                    Text(
                        text = "Finboy will close to finish updating.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    status.replacement?.let {
                        UpdateDownloadAction("Download Finboy ${it.feed.versionName}", it.sizeBytes, actions::onDownloadUpdate, JellyButtonStyle.Tonal)
                    }
                }
                is UpdateStatus.AwaitingConfirmation -> {
                    JellyButton("Continue", actions::onInstallUpdate, actionTarget("Continue"))
                    Text(
                        text = "Android needs your confirmation to finish installing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is UpdateStatus.Downloading -> {
                    Text(
                        text = "Downloading Finboy ${status.feed.versionName}…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    UpdateDownloadProgressBar(
                        progress = status.totalBytes?.takeIf { it > 0 }?.let { status.bytesRead.toFloat() / it },
                    )
                }
                else -> Unit
            }
            if (status != UpdateStatus.Checking && status !is UpdateStatus.Installing &&
                status !is UpdateStatus.AwaitingConfirmation && status !is UpdateStatus.Downloading
            ) {
                JellyButton(
                    "Check for updates", actions::onCheckForUpdates, actionTarget("Check for updates"),
                    style = JellyButtonStyle.Tonal,
                )
            }
        }
    }
}

@Composable
private fun ManualUpdates(state: SettingsUiState) {
    val uriHandler = LocalUriHandler.current
    SettingsSection("App updates", FinboyIconKind.UPDATE) {
        FinboyMetaPill("Manual updates")
        val versionName = state.update?.installedVersionName ?: state.diagnostics.versionName
        val versionCode = state.update?.installedVersionCode ?: state.diagnostics.versionCode.toLong()
        val installed = versionName.takeIf { it.isNotBlank() }?.let { "$it ($versionCode)" } ?: "—"
        KeyValueRow("Installed version", installed)
        Text(
            text = "This build doesn’t check for updates. Download new versions from GitHub Releases.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        JellyButton(
            "Open GitHub Releases",
            { runCatching { uriHandler.openUri(FINBOY_RELEASES_URL) } },
            actionTarget("Open GitHub Releases"),
            style = JellyButtonStyle.Tonal,
        )
    }
}

@Composable
private fun UpdateDownloadAction(
    label: String,
    sizeBytes: Long?,
    onDownload: () -> Unit,
    style: JellyButtonStyle = JellyButtonStyle.Primary,
) {
    JellyButton(label, onDownload, actionTarget(label), style = style, leadingIcon = FinboyIconKind.DOWNLOADS)
    if (sizeBytes != null) {
        Text(
            text = "${updateSizeLabel(sizeBytes)} download",
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun JellyseerrSettings(state: JellyseerrSettingsState, actions: SettingsActions) {
    val enabled = state.enabled && !state.busy
    val colors = MaterialTheme.colorScheme
    val extended = FinboyTheme.colors
    SettingsSection("Requests", FinboyIconKind.REQUESTS) {
        val configured = state.serverUrl.isNotBlank()
        when {
            !configured -> FinboyMetaPill("Not set up")
            !state.signedIn -> FinboyMetaPill("Signed out")
            state.verification == RequestsVerification.CONNECTED -> FinboyStatusPill(
                label = "Connected",
                accentColor = extended.accentSuccess,
                containerColor = extended.accentSuccessContainer,
                contentColor = extended.onAccentSuccessContainer,
                icon = FinboyIconKind.CHECK_CIRCLE,
            )
            state.verification == RequestsVerification.UNREACHABLE -> FinboyStatusPill(
                label = "Unreachable",
                accentColor = extended.accentTransfer,
                containerColor = extended.accentTransferContainer,
                contentColor = extended.onAccentTransferContainer,
            )
            state.verification == RequestsVerification.FAILED -> FinboyStatusPill(
                label = "Verification failed",
                accentColor = colors.error,
                containerColor = colors.errorContainer,
                contentColor = colors.onErrorContainer,
                icon = FinboyIconKind.INFO,
            )
            else -> FinboyStatusPill(
                label = "Checking connection…",
                accentColor = extended.accentInfo,
                containerColor = extended.accentInfoContainer,
                contentColor = extended.onAccentInfoContainer,
            )
        }
        BodyText(state.serverUrl.ifBlank { "Optional. Add your Jellyseerr URL to request movies and shows." })
        state.userName?.takeIf { it.isNotBlank() }?.let { KeyValueRow("Signed in as", it) }
        PreferenceDivider()
        Column(
            modifier = if (LocalReduceMotion.current) Modifier else Modifier.animateContentSize(JellyMotion.goo()),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
        ) {
            val editorLabel = when {
                state.editorExpanded -> "Hide URL editor"
                configured -> "Edit Jellyseerr URL"
                else -> "Add Jellyseerr URL"
            }
            ActionPreference(editorLabel, enabled = enabled) {
                actions.onJellyseerrEditorExpanded(!state.editorExpanded)
            }
            if (state.editorExpanded) {
                EndpointField("Jellyseerr URL", state.draftUrl, enabled, actions::onJellyseerrUrlChange)
                if (DEFAULT_JELLYSEERR_URL.isNotBlank()) {
                    JellyButton(
                        label = "Use default",
                        onClick = { actions.onJellyseerrUrlChange(DEFAULT_JELLYSEERR_URL) },
                        enabled = enabled,
                        style = JellyButtonStyle.Ghost,
                        modifier = Modifier.labelled("Use default"),
                    )
                }
                EndpointActions(
                    testDescription = "Test Jellyseerr connection",
                    saveLabel = "Save URL",
                    saveDescription = "Save URL",
                    enabled = enabled,
                    onTest = actions::onTestJellyseerrConnection,
                    onSave = actions::onSaveJellyseerrUrl,
                )
            }
        }
        if (state.signedIn) {
            PreferenceDivider()
            JellyButton(
                label = "Sign out",
                onClick = actions::onSignOutJellyseerr,
                enabled = enabled,
                style = JellyButtonStyle.Ghost,
                contentColor = MaterialTheme.colorScheme.error,
                modifier = Modifier.labelled("Sign out of Jellyseerr"),
            )
        }
        if (state.busy) LoadingState("Working…")
        state.message?.let { StatusText(it) }
        PreferenceError(state.error)
    }
}

@Composable
private fun DownloadDefaults(state: SettingsUiState, actions: SettingsActions) {
    val preferences = state.preferences
    val storage = state.storage
    SettingsSection("Download defaults", FinboyIconKind.DOWNLOADS) {
        StorageBar(
            finboyBytes = storage.finboyBytes,
            otherBytes = (storage.deviceTotalBytes - storage.deviceFreeBytes - storage.finboyBytes).coerceAtLeast(0),
            totalBytes = storage.deviceTotalBytes,
            showLegend = true,
        )
        BodyText(hevcStatus(state.lastServedVideoCodec))
        if (showHevcTip(state.lastServedVideoCodec, preferences.hevcTipDismissed)) {
            val extended = FinboyTheme.colors
            FinboyBanner(
                title = "Smaller downloads with HEVC",
                message = "This server sent H.264. If you manage it, open Dashboard → Playback → Transcoding and turn on “Allow encoding in HEVC format”. New downloads will then be about 35–45% smaller. Finboy never changes server settings.",
                accentColor = extended.accentTransfer,
                containerColor = extended.accentTransferContainer,
                contentColor = extended.onAccentTransferContainer,
                icon = FinboyIconKind.INFO,
                secondaryActionLabel = "Got it",
                secondaryActionContentDescription = "Dismiss HEVC tip",
                onSecondaryAction = actions::onDismissHevcTip,
            )
        }
        PreferenceDivider()
        ChoiceField(
            "Default video quality", preferences.defaultVideoProfile, QualityProfile.entries.filterNot { it.isAudio },
            ::profileLabel, actions::onVideoProfile,
        )
        PreferenceDivider()
        ChoiceField(
            "Default audio quality", preferences.defaultAudioProfile, QualityProfile.entries.filter { it.isAudio },
            ::profileLabel, actions::onAudioProfile,
        )
        PreferenceDivider()
        ToggleRow(
            "Always use default", preferences.alwaysUseDefaultProfile, actions::onAlwaysUseDefault,
            detail = if (preferences.alwaysUseDefaultProfile) null else "Ask each time",
        )
        PreferenceDivider()
        ToggleRow("Wi-Fi only", preferences.wifiOnly, actions::onWifiOnly)
        PreferenceDivider()
        ChoiceField("Storage cap", preferences.storageCapBytes, storageCapOptions, ::storageCapLabel, actions::onStorageCap)
        PreferenceDivider()
        ChoiceField(
            "Auto-delete watched", preferences.autoDeleteWatched, AutoDeleteWatched.entries,
            ::autoDeleteLabel, actions::onAutoDeleteWatched,
            detail = { if (it == AutoDeleteWatched.AFTER_24_HOURS) "Checked while Finboy is running." else null },
        )
        PreferenceError(state.preferencesError)
    }
}

@Composable
private fun PlayerDefaults(state: SettingsUiState, actions: SettingsActions) {
    val preferences = state.preferences
    SettingsSection("Player defaults", FinboyIconKind.PLAY) {
        ChoiceField("Seek step", preferences.skipSeconds, listOf(10, 15, 30), { "$it seconds" }, actions::onSeekStep)
        PreferenceDivider()
        ToggleRow("Auto-play next episode", preferences.autoPlayNext, actions::onAutoPlayNext)
        PreferenceDivider()
        ChoiceField(
            "Subtitle text size", preferences.subtitleScale, subtitleScaleOptions,
            ::subtitleScaleLabel, actions::onSubtitleScale,
        )
        PreferenceDivider()
        ChoiceField(
            "Default stream quality", preferences.defaultStreamQuality, StreamingQuality.entries,
            { it.toStreamQuality().label }, actions::onStreamQuality,
        )
        PreferenceError(state.preferencesError)
    }
}

@Composable
private fun SettingsSection(title: String, icon: FinboyIconKind, content: @Composable () -> Unit) {
    FinboySurfaceCard(
        Modifier.fillMaxWidth(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentPadding = PaddingValues(FinboySpacing.medium),
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FinboySpacing.small)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = FinboySpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FinboyIcon(icon, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            }
            content()
        }
    }
}

@Composable
private fun AccountAvatar(userName: String) {
    Box(Modifier.size(34.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, FinboyShapes.pill), contentAlignment = Alignment.Center) {
        Text(
            userName.trim().take(1).uppercase(),
            modifier = Modifier.clearAndSetSemantics {},
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
    }
}

@Composable
private fun AppearancePreview(viewport: LayoutBoundsHolder) {
    var visible by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxWidth().height(96.dp)
            .onVisibilityChanged(minFractionVisible = 0f, viewportBounds = viewport) { visible = it }
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, FinboyShapes.landscapeCard)
            .clip(FinboyShapes.landscapeCard),
    ) {
        JellyBackdrop(Modifier.matchParentSize(), ambient = visible)
        Row(
            modifier = Modifier.matchParentSize().padding(horizontal = FinboySpacing.large),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Fin(FinMood.Float, size = 56.dp, interactive = true, ambient = visible)
            Box(
                Modifier.size(76.dp, 34.dp).jellyBody(),
                contentAlignment = Alignment.Center,
            ) {
                FinboyIcon(
                    FinboyIconKind.SPARKLE, Modifier.size(16.dp), tint = jellyBodyContentColor(JellyBodyStyle.Primary),
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsSection(state: SettingsUiState, viewport: LayoutBoundsHolder) {
    val rows = diagnosticsRows(state.diagnostics, state.storage, LocalJellyPerformanceTier.current)
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    SettingsSection("About & diagnostics", FinboyIconKind.INFO) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Fin(
                FinMood.Float, size = 64.dp, interactive = true, ambient = visible,
                modifier = Modifier.onVisibilityChanged(minFractionVisible = 0f, viewportBounds = viewport) { visible = it },
            )
            Text("Finboy ${state.diagnostics.versionName}", style = MaterialTheme.typography.titleLarge)
        }
        rows.forEachIndexed { index, (label, value) ->
            if (index > 0) PreferenceDivider()
            KeyValueRow(label, value)
        }
        JellyButton(
            "Copy diagnostics",
            onClick = {
                val report = rows.joinToString("\n") { (label, value) -> "$label: $value" }
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Finboy diagnostics", report))) }
            },
            style = JellyButtonStyle.Ghost,
        )
    }
}

@Composable
private fun KeyValueRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BodyText(label, Modifier.weight(1f))
        Text(
            value,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium.tabular(),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun PreferenceDivider() {
    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

private val SettingsRowPadding = PaddingValues(vertical = FinboySpacing.sm)

@Composable
private fun ActionPreference(label: String, description: String = label, enabled: Boolean = true, onClick: () -> Unit) {
    FinboyPreferenceRow(
        title = label,
        onClick = onClick.takeIf { enabled },
        contentPadding = SettingsRowPadding,
        modifier = Modifier.heightIn(min = 52.dp).semantics {
            contentDescription = description
            if (!enabled) disabled()
        },
    )
}

@Composable
private fun <T> ChoiceField(
    title: String, selected: T, options: List<T>, label: (T) -> String, onSelect: (T) -> Unit,
    detail: (T) -> String? = { null },
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val currentLabel = label(selected)
    val detailLabel = detail(selected)
    FinboyPreferenceRow(
        title = title,
        subtitle = detailLabel ?: currentLabel,
        value = currentLabel.takeIf { detailLabel != null },
        onClick = { open = true },
        contentPadding = SettingsRowPadding,
        modifier = Modifier.heightIn(min = 52.dp).labelled(title).semantics { stateDescription = currentLabel },
    )
    if (open) {
        val close = { open = false }
        JellyDialog(
            onDismissRequest = close,
            title = { Text(title) },
            confirmButton = { JellyButton("Cancel", close, style = JellyButtonStyle.Ghost) },
            text = {
                Column(
                    Modifier.fillMaxWidth().selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
                ) {
                    options.forEach { option ->
                        ChoiceRow(label(option), option == selected, detail(option)) {
                            close()
                            if (option != selected) onSelect(option)
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun ChoiceRow(
    label: String,
    selected: Boolean,
    detail: String? = null,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    FinboyOptionRow(
        title = label,
        detail = detail,
        selected = selected,
        enabled = enabled,
        leading = leading,
        onClick = onClick,
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, detail: String? = null) {
    val haptics = rememberJellyHaptics()
    FinboyPreferenceRow(
        title = label,
        subtitle = detail,
        contentPadding = SettingsRowPadding,
        modifier = Modifier.heightIn(min = 52.dp)
            .toggleable(checked, role = Role.Switch) {
                haptics.toggle(it)
                onChange(it)
            }
            .labelled(label),
        trailing = { JellySwitch(checked, onCheckedChange = null) },
    )
}

private fun actionTarget(label: String): Modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).labelled(label)

private fun Modifier.labelled(label: String): Modifier = semantics { contentDescription = label }

@Composable
private fun BodyText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun StatusText(message: String) {
    BodyText(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun PreferenceError(error: String?) {
    error?.let { ErrorState(it, Modifier.fillMaxWidth()) }
}
