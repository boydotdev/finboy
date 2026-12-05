package dev.boy.finboy.settings

import dev.boy.finboy.BuildConfig
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.data.AutoDeleteWatched
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.core.data.StreamingQuality
import dev.boy.finboy.core.data.ThemeMode
import dev.boy.finboy.update.UpdateFeed
import dev.boy.finboy.update.UpdateStatus
import dev.boy.finboy.update.UpdateUiState

internal val sampleUpdateFeed = UpdateFeed(
    versionCode = BuildConfig.VERSION_CODE.toLong() + 1,
    versionName = "0.4.1",
    sha256 = "a".repeat(64),
    url = "/downloads/Finboy.apk",
)

internal val sampleUpdate = UpdateUiState(
    installedVersionName = BuildConfig.VERSION_NAME,
    installedVersionCode = BuildConfig.VERSION_CODE.toLong(),
    status = UpdateStatus.Available(sampleUpdateFeed, 10_000_000),
    lastCheckedAtMs = 1_785_801_600_000,
    dismissedVersionCode = 0,
)

internal val sampleSettings = SettingsUiState(
    preferences = AppSettings(storageCapBytes = 10L shl 30),
    server = SettingsServerState(
        name = "Harbor Media",
        serverId = "harbor-fixture-server",
        route = Route.REMOTE,
        primaryUrl = "https://media.example",
        directUrl = "http://localhost:8096",
    ),
    accounts = listOf(
        SettingsAccountOption("harbor:alex", "Alex", "Harbor Media", active = true),
        SettingsAccountOption("studio:sam", "Sam", "Studio Jellyfin"),
    ),
    storage = SettingsStorageState(
        finboyBytes = 3_400_000_000,
        deviceFreeBytes = 41_200_000_000,
        deviceTotalBytes = 128_000_000_000,
        capBytes = 10L shl 30,
    ),
    lastServedVideoCodec = "h264",
    diagnostics = SettingsDiagnostics(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        packageName = "dev.boy.finboy.debug",
        deviceModel = "Pixel 8",
        androidRelease = "15",
        androidApi = 35,
        route = Route.REMOTE,
        serverName = "Harbor Media",
        serverId = "harbor-fixture-server",
        accountName = "Alex",
    ),
)

internal open class SampleSettingsActions : SettingsActions {
    val calls = mutableListOf<Pair<String, Any?>>()

    private fun record(action: String, value: Any? = null) { calls += action to value }

    override fun onPrimaryUrlChange(value: String) = record("primary", value)
    override fun onDirectUrlChange(value: String) = record("direct", value)
    override fun onEndpointEditorExpanded(expanded: Boolean) = record("editor", expanded)
    override fun onTestConnection() = record("test")
    override fun onSaveEndpoints() = record("save")
    override fun onSwitchAccount(accountKey: String) = record("account", accountKey)
    override fun onAddAccount() = record("add account")
    override fun onSignOut() = record("sign out")
    override fun onConfirmSignOut(confirmed: Boolean) = record("confirm", confirmed)
    override fun onVideoProfile(profile: QualityProfile) = record("video", profile)
    override fun onAudioProfile(profile: QualityProfile) = record("audio", profile)
    override fun onAlwaysUseDefault(enabled: Boolean) = record("default", enabled)
    override fun onWifiOnly(enabled: Boolean) = record("wifi", enabled)
    override fun onStorageCap(bytes: Long?) = record("cap", bytes)
    override fun onAutoDeleteWatched(mode: AutoDeleteWatched) = record("auto-delete", mode)
    override fun onDismissHevcTip() = record("hevc")
    override fun onSeekStep(seconds: Int) = record("seek", seconds)
    override fun onAutoPlayNext(enabled: Boolean) = record("auto-play", enabled)
    override fun onSubtitleScale(scale: Float) = record("subtitles", scale)
    override fun onStreamQuality(quality: StreamingQuality) = record("stream", quality)
    override fun onTheme(mode: ThemeMode) = record("theme", mode)
    override fun onClearCache() = record("cache")
    override fun onAutoCheckUpdates(enabled: Boolean) = record("auto-check updates", enabled)
    override fun onCheckForUpdates() = record("check for updates")
    override fun onDownloadUpdate() = record("download update")
    override fun onInstallUpdate() = record("install update")
    override fun onJellyseerrEditorExpanded(expanded: Boolean) = record("Jellyseerr editor", expanded)
    override fun onJellyseerrUrlChange(value: String) = record("Jellyseerr URL", value)
    override fun onTestJellyseerrConnection() = record("test Jellyseerr")
    override fun onSaveJellyseerrUrl() = record("save Jellyseerr")
    override fun onSignOutJellyseerr() = record("sign out Jellyseerr")
}
