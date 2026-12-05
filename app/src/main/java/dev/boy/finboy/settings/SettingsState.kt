package dev.boy.finboy.settings

import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.data.AutoDeleteWatched
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.core.data.StreamingQuality
import dev.boy.finboy.core.data.ThemeMode
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.requests.DEFAULT_JELLYSEERR_URL
import dev.boy.finboy.requests.RequestsVerification
import dev.boy.finboy.update.UpdateUiState

data class SettingsUiState(
    val preferences: AppSettings = AppSettings(),
    val server: SettingsServerState? = null,
    val accounts: List<SettingsAccountOption> = emptyList(),
    val accountError: String? = null,
    val confirmingSignOut: Boolean = false,
    val accountChangeInProgress: Boolean = false,
    val storage: SettingsStorageState = SettingsStorageState(),
    val lastServedVideoCodec: String? = null,
    val diagnostics: SettingsDiagnostics = SettingsDiagnostics(),
    val cacheClearing: Boolean = false,
    val cacheMessage: String? = null,
    val preferencesError: String? = null,
    val update: UpdateUiState? = null,
    val updateLastCheckedLabel: String = "Never",
    val jellyseerr: JellyseerrSettingsState = JellyseerrSettingsState(),
)

data class JellyseerrSettingsState(
    val serverUrl: String = DEFAULT_JELLYSEERR_URL,
    val draftUrl: String = serverUrl,
    val signedIn: Boolean = false,
    val userName: String? = null,
    val verification: RequestsVerification = RequestsVerification.UNVERIFIED,
    val editorExpanded: Boolean = false,
    val enabled: Boolean = true,
    val busy: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

data class SettingsServerState(
    val name: String,
    val serverId: String,
    val route: Route = Route.OFFLINE,
    val primaryUrl: String = "",
    val directUrl: String = "",
    val editorExpanded: Boolean = false,
    val probe: ConnectionProbeState = ConnectionProbeState.Idle,
    val saving: Boolean = false,
    val saveError: String? = null,
    val saveMessage: String? = null,
)

data class SettingsAccountOption(
    val accountKey: String,
    val userName: String,
    val serverName: String,
    val active: Boolean = false,
)

data class SettingsDiagnostics(
    val versionName: String = "",
    val versionCode: Int = 0,
    val packageName: String = "",
    val deviceModel: String = "",
    val androidRelease: String = "",
    val androidApi: Int = 0,
    val route: Route = Route.OFFLINE,
    val serverName: String? = null,
    val serverId: String? = null,
    val accountName: String? = null,
)

data class SettingsStorageState(
    val finboyBytes: Long = 0,
    val deviceFreeBytes: Long = 0,
    val deviceTotalBytes: Long = 0,
    val capBytes: Long? = null,
)

sealed interface ConnectionProbeState {
    data object Idle : ConnectionProbeState
    data object Testing : ConnectionProbeState
    data class Success(val route: ConnectionRoute, val latencyMs: Long) : ConnectionProbeState
    data class Error(val message: String) : ConnectionProbeState
}

enum class ConnectionRoute { DIRECT, REMOTE, ERROR }

interface SettingsActions {
    fun onPrimaryUrlChange(value: String)
    fun onDirectUrlChange(value: String)
    fun onEndpointEditorExpanded(expanded: Boolean)
    fun onTestConnection()
    fun onSaveEndpoints()
    fun onSwitchAccount(accountKey: String)
    fun onAddAccount()
    fun onSignOut()
    fun onConfirmSignOut(confirmed: Boolean)
    fun onVideoProfile(profile: QualityProfile)
    fun onAudioProfile(profile: QualityProfile)
    fun onAlwaysUseDefault(enabled: Boolean)
    fun onWifiOnly(enabled: Boolean)
    fun onStorageCap(bytes: Long?)
    fun onAutoDeleteWatched(mode: AutoDeleteWatched)
    fun onDismissHevcTip()
    fun onSeekStep(seconds: Int)
    fun onAutoPlayNext(enabled: Boolean)
    fun onSubtitleScale(scale: Float)
    fun onStreamQuality(quality: StreamingQuality)
    fun onTheme(mode: ThemeMode)
    fun onMotionLevel(level: JellyMotionLevel) {}
    fun onTiltEffects(enabled: Boolean) {}
    fun onClearCache()
    fun onAutoCheckUpdates(enabled: Boolean) {}
    fun onCheckForUpdates() {}
    fun onDownloadUpdate() {}
    fun onInstallUpdate() {}
    fun onJellyseerrEditorExpanded(expanded: Boolean) {}
    fun onJellyseerrUrlChange(value: String) {}
    fun onTestJellyseerrConnection() {}
    fun onSaveJellyseerrUrl() {}
    fun onSignOutJellyseerr() {}
}
