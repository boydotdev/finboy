package dev.boy.finboy.settings

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.boy.finboy.BuildConfig
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.data.AuthSession
import dev.boy.finboy.core.data.AutoDeleteWatched
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.core.data.StreamingQuality
import dev.boy.finboy.core.data.ThemeMode
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.requests.DEFAULT_JELLYSEERR_URL
import androidx.compose.runtime.LaunchedEffect
import dev.boy.finboy.requests.RequestsVerification
import dev.boy.finboy.requests.RequestsAuthState
import dev.boy.finboy.update.rememberUpdateInstallAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    container: AppContainer,
    actions: AppRouteActions = AppRouteActions(),
    modifier: Modifier = Modifier,
    onInstallUpdate: (() -> Unit)? = null,
    showTitle: Boolean = true,
    jellyseerrReady: Boolean = true,
) {
    val session by container.auth.session.collectAsStateWithLifecycle()
    val install = onInstallUpdate ?: rememberUpdateInstallAction(container.updateRepository)
    key(container, session?.accountKey) {
        AccountSettingsScreen(container, session, actions, modifier, install, showTitle, jellyseerrReady)
    }
}

@Composable
private fun AccountSettingsScreen(
    container: AppContainer,
    session: AuthSession?,
    routeActions: AppRouteActions,
    modifier: Modifier,
    installUpdate: () -> Unit,
    showTitle: Boolean,
    jellyseerrReady: Boolean,
) {
    val preferences by container.settings.settings.collectAsStateWithLifecycle()
    val snapshot by container.downloads.snapshot.collectAsStateWithLifecycle()
    val accounts by container.auth.accounts.collectAsStateWithLifecycle()
    val route by container.auth.routeState.collectAsStateWithLifecycle()
    val updateRepository = container.updateRepository
    val update by updateRepository.state.collectAsStateWithLifecycle()
    val checkedAt = update.lastCheckedAtMs
    val updateLastCheckedLabel by produceState(updateCheckLabel(checkedAt), checkedAt) {
        value = updateCheckLabel(checkedAt)
        while (checkedAt > 0) {
            delay(60_000)
            value = updateCheckLabel(checkedAt)
        }
    }
    val jellyseerrRepository = container.jellyseerrRepository
    val requests by jellyseerrRepository.state.collectAsStateWithLifecycle()
    val jellyseerrUrl = if (jellyseerrReady) requests.baseUrl else DEFAULT_JELLYSEERR_URL
    val jellyseerrUser = requests.authState.takeIf { jellyseerrReady } as? RequestsAuthState.SignedIn
    LaunchedEffect(jellyseerrRepository, jellyseerrReady, requests.baseUrl, jellyseerrUser?.userId) {
        if (jellyseerrReady && jellyseerrUser != null) jellyseerrRepository.verifySession()
    }
    val server = session?.server
    val accountKey = session?.accountKey
    val currentRoute = route.route.takeIf { route.serverId == server?.serverId } ?: Route.OFFLINE
    val connection = remember(container) { SettingsConnection(container.auth) }
    val scope = rememberCoroutineScope()

    var primaryUrl by remember(server?.primaryUrl) { mutableStateOf(server?.primaryUrl.orEmpty()) }
    var directUrl by remember(server?.directUrl) { mutableStateOf(server?.directUrl.orEmpty()) }
    var editorExpanded by rememberSaveable { mutableStateOf(false) }
    var probe by remember { mutableStateOf<ConnectionProbeState>(ConnectionProbeState.Idle) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var saveMessage by remember { mutableStateOf<String?>(null) }
    var accountError by remember { mutableStateOf<String?>(null) }
    var accountChanging by remember { mutableStateOf(false) }
    var confirmingSignOut by rememberSaveable { mutableStateOf(false) }
    var preferencesError by remember { mutableStateOf<String?>(null) }
    var cacheClearing by remember { mutableStateOf(false) }
    var cacheMessage by remember { mutableStateOf<String?>(null) }
    var jellyseerrDraft by rememberSaveable(jellyseerrUrl) { mutableStateOf(jellyseerrUrl) }
    var jellyseerrEditorExpanded by rememberSaveable { mutableStateOf(false) }
    var jellyseerrBusy by remember { mutableStateOf(false) }
    var jellyseerrMessage by remember { mutableStateOf<String?>(null) }
    var jellyseerrError by remember { mutableStateOf<String?>(null) }
    val jellyseerrEnabled = jellyseerrReady && accountKey != null && requests.ownerKey == accountKey

    fun resetEndpointFeedback() {
        probe = ConnectionProbeState.Idle
        saveError = null
        saveMessage = null
    }

    fun savePreference(save: suspend () -> Unit) {
        scope.launch {
            preferencesError = null
            try {
                save()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                preferencesError = "Couldn’t save this preference. Try again."
            }
        }
    }

    fun updatePreferences(transform: (AppSettings) -> AppSettings) =
        savePreference { container.settings.update(transform) }

    fun updateJellyseerr(failureMessage: String, operation: suspend () -> String) {
        if (!jellyseerrEnabled || jellyseerrBusy || container.auth.session.value?.accountKey != accountKey) return
        jellyseerrBusy = true
        jellyseerrMessage = null
        jellyseerrError = null
        scope.launch {
            try {
                jellyseerrMessage = operation()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                jellyseerrError = failure.message ?: failureMessage
            } finally {
                jellyseerrBusy = false
            }
        }
    }

    fun changeAccount(error: String, operation: suspend () -> Unit) {
        if (accountChanging || saving || probe == ConnectionProbeState.Testing) return
        if (container.auth.session.value?.accountKey != accountKey) return
        accountChanging = true
        accountError = null
        scope.launch {
            try {
                operation()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                accountError = error
            } finally {
                accountChanging = false
            }
        }
    }

    val callbacks = object : SettingsActions {
        override fun onPrimaryUrlChange(value: String) {
            primaryUrl = value
            resetEndpointFeedback()
        }

        override fun onDirectUrlChange(value: String) {
            directUrl = value
            resetEndpointFeedback()
        }

        override fun onEndpointEditorExpanded(expanded: Boolean) {
            editorExpanded = expanded
        }

        override fun onTestConnection() {
            if (server == null || accountChanging || saving || probe == ConnectionProbeState.Testing) return
            resetEndpointFeedback()
            when (val validation = validateEndpoints(primaryUrl, directUrl)) {
                is EndpointValidation.Invalid -> probe = ConnectionProbeState.Error(validation.message)
                is EndpointValidation.Valid -> {
                    probe = ConnectionProbeState.Testing
                    scope.launch { probe = connection.test(server.serverId, validation.endpoints) }
                }
            }
        }

        override fun onSaveEndpoints() {
            if (server == null || accountKey == null || accountChanging || saving || probe == ConnectionProbeState.Testing) return
            resetEndpointFeedback()
            when (val validation = validateEndpoints(primaryUrl, directUrl)) {
                is EndpointValidation.Invalid -> saveError = validation.message
                is EndpointValidation.Valid -> {
                    saving = true
                    scope.launch {
                        try {
                            saveError = connection.save(accountKey, server, validation.endpoints)
                            if (saveError == null) {
                                primaryUrl = validation.endpoints.primaryUrl
                                directUrl = validation.endpoints.directUrl.orEmpty()
                                saveMessage = "Endpoints saved"
                                routeActions.onRefresh()
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            saveError = "Couldn’t save the server endpoints. Try again."
                        } finally {
                            saving = false
                        }
                    }
                }
            }
        }

        override fun onSwitchAccount(accountKey: String) {
            changeAccount("Couldn’t switch accounts. Try again.") {
                // The new session removes this composition before the repository finishes resolving its route.
                withContext(NonCancellable) { container.auth.switchAccount(accountKey) }
            }
        }

        override fun onSignOut() {
            confirmingSignOut = true
        }

        override fun onAddAccount() = routeActions.onAddAccount()

        override fun onConfirmSignOut(confirmed: Boolean) {
            confirmingSignOut = false
            if (confirmed && accountKey != null) changeAccount("Couldn’t sign out. Try again.") {
                jellyseerrRepository.forgetOwner(accountKey)
                withContext(NonCancellable) {
                    container.auth.signOut()
                    container.audioPositions.forget(accountKey)
                }
            }
        }

        override fun onVideoProfile(profile: QualityProfile) = updatePreferences { it.copy(defaultVideoProfile = profile) }
        override fun onAudioProfile(profile: QualityProfile) = updatePreferences { it.copy(defaultAudioProfile = profile) }
        override fun onAlwaysUseDefault(enabled: Boolean) = updatePreferences { it.copy(alwaysUseDefaultProfile = enabled) }
        override fun onWifiOnly(enabled: Boolean) = updatePreferences { it.copy(wifiOnly = enabled) }
        override fun onStorageCap(bytes: Long?) = updatePreferences { it.copy(storageCapBytes = bytes) }
        override fun onAutoDeleteWatched(mode: AutoDeleteWatched) = updatePreferences { it.copy(autoDeleteWatched = mode) }
        override fun onDismissHevcTip() = updatePreferences { it.copy(hevcTipDismissed = true) }
        override fun onSeekStep(seconds: Int) = updatePreferences { it.copy(skipSeconds = seconds) }
        override fun onAutoPlayNext(enabled: Boolean) = updatePreferences { it.copy(autoPlayNext = enabled) }
        override fun onSubtitleScale(scale: Float) = updatePreferences { it.copy(subtitleScale = scale) }
        override fun onStreamQuality(quality: StreamingQuality) = updatePreferences { it.copy(defaultStreamQuality = quality) }
        override fun onTheme(mode: ThemeMode) = updatePreferences { it.copy(theme = mode) }
        override fun onMotionLevel(level: JellyMotionLevel) = updatePreferences { it.copy(motionLevel = level) }
        override fun onTiltEffects(enabled: Boolean) = updatePreferences { it.copy(tiltEffects = enabled) }

        override fun onAutoCheckUpdates(enabled: Boolean) =
            savePreference { container.settings.setAutoCheckUpdates(enabled) }

        override fun onCheckForUpdates() {
            scope.launch { updateRepository.checkManually() }
        }

        override fun onDownloadUpdate() {
            scope.launch { updateRepository.downloadManually() }
        }

        override fun onInstallUpdate() = installUpdate()

        override fun onJellyseerrEditorExpanded(expanded: Boolean) {
            jellyseerrEditorExpanded = expanded
        }

        override fun onJellyseerrUrlChange(value: String) {
            jellyseerrDraft = value
            jellyseerrMessage = null
            jellyseerrError = null
        }

        override fun onTestJellyseerrConnection() {
            val draft = jellyseerrDraft
            updateJellyseerr("Couldn’t reach Jellyseerr. Check the URL and try again.") {
                jellyseerrRepository.probeServer(draft).getOrThrow()
                "Jellyseerr is reachable"
            }
        }

        override fun onSaveJellyseerrUrl() {
            val draft = jellyseerrDraft
            updateJellyseerr("Couldn’t save the Jellyseerr URL. Try again.") {
                jellyseerrDraft = jellyseerrRepository.saveServerUrl(draft).getOrThrow()
                "Jellyseerr URL saved"
            }
        }

        override fun onSignOutJellyseerr() {
            updateJellyseerr("Couldn’t complete sign-out on the Jellyseerr server.") {
                jellyseerrRepository.signOut().getOrThrow()
                "Signed out of Jellyseerr"
            }
        }

        override fun onClearCache() {
            if (cacheClearing) return
            cacheClearing = true
            cacheMessage = null
            scope.launch {
                try {
                    updateRepository.clearCache {
                        clearSettingsCache(container.appContext.cacheDir, container.imageLoader)
                    }
                    cacheMessage = "Cache cleared"
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    cacheMessage = "Couldn’t clear all cached files. Try again."
                } finally {
                    cacheClearing = false
                }
            }
        }
    }

    SettingsContent(
        state = SettingsUiState(
            preferences = preferences,
            server = server?.let {
                SettingsServerState(
                    name = it.name,
                    serverId = it.serverId,
                    route = currentRoute,
                    primaryUrl = primaryUrl,
                    directUrl = directUrl,
                    editorExpanded = editorExpanded,
                    probe = probe,
                    saving = saving,
                    saveError = saveError,
                    saveMessage = saveMessage,
                )
            },
            accounts = accounts.map {
                SettingsAccountOption(it.accountKey, it.userName, it.server.name, it.accountKey == accountKey)
            },
            accountError = accountError,
            confirmingSignOut = confirmingSignOut,
            accountChangeInProgress = accountChanging,
            storage = SettingsStorageState(
                finboyBytes = snapshot.totalFinboyBytes,
                deviceFreeBytes = snapshot.deviceFreeBytes,
                deviceTotalBytes = snapshot.deviceTotalBytes,
                capBytes = snapshot.storageCapBytes ?: preferences.storageCapBytes,
            ),
            lastServedVideoCodec = snapshot.lastServedVideoCodec,
            diagnostics = SettingsDiagnostics(
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE,
                packageName = container.appContext.packageName,
                deviceModel = Build.MODEL,
                androidRelease = Build.VERSION.RELEASE,
                androidApi = Build.VERSION.SDK_INT,
                route = currentRoute,
                serverName = server?.name,
                serverId = server?.serverId,
                accountName = session?.userName,
            ),
            cacheClearing = cacheClearing,
            cacheMessage = cacheMessage,
            preferencesError = preferencesError,
            update = update,
            updateLastCheckedLabel = updateLastCheckedLabel,
            jellyseerr = JellyseerrSettingsState(
                serverUrl = jellyseerrUrl,
                draftUrl = jellyseerrDraft,
                signedIn = jellyseerrUser != null,
                userName = jellyseerrUser?.userName,
                verification = if (jellyseerrReady) requests.verification else RequestsVerification.UNVERIFIED,
                editorExpanded = jellyseerrEditorExpanded,
                enabled = jellyseerrEnabled,
                busy = jellyseerrBusy,
                message = jellyseerrMessage,
                error = jellyseerrError,
            ),
        ),
        actions = callbacks,
        modifier = modifier,
        showTitle = showTitle,
    )
}
