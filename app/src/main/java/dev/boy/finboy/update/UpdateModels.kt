package dev.boy.finboy.update

import kotlinx.serialization.Serializable

@Serializable
data class UpdateFeed(
    val versionCode: Long,
    val versionName: String,
    val sha256: String,
    val url: String,
    val notes: String = "",
)

@Serializable
internal data class UpdateStoreData(
    val lastSuccessAtMs: Long = 0,
    val checkFailedAtMs: Long? = null,
    val downloadFailedAtMs: Long? = null,
    val dismissedVersionCode: Long = 0,
    val dismissedReadyVersionCode: Long = 0,
    val offer: UpdateFeed? = null,
    val offerSizeBytes: Long? = null,
    val verifiedFeed: UpdateFeed? = null,
    val pendingVerifiedFeed: UpdateFeed? = null,
    val rejectedApk: RejectedApk? = null,
    val install: InstallAttempt? = null,
    val installFailure: InstallFailure? = null,
    val whatsNew: UpdateFeed? = null,
)

@Serializable
internal data class InstallAttempt(
    val sessionId: Int,
    val feed: UpdateFeed,
    val startedAtMs: Long,
    val needsConfirmation: Boolean = false,
    val succeeded: Boolean = false,
    val succeededAtMs: Long? = null,
)

@Serializable
internal data class RejectedApk(val versionCode: Long, val sha256: String) {
    fun matches(feed: UpdateFeed) = versionCode == feed.versionCode && sha256.equals(feed.sha256, ignoreCase = true)
}

@Serializable
internal data class InstallFailure(val versionCode: Long, val message: String)

const val FINBOY_RELEASES_URL = "https://github.com/boydotdev/finboy/releases/latest"
internal const val UPDATES_NOT_CONFIGURED = "This build doesn’t check for updates. Get new versions from GitHub Releases."

sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(val feed: UpdateFeed, val sizeBytes: Long?) : UpdateStatus
    data class Downloading(
        val feed: UpdateFeed,
        val bytesRead: Long = 0,
        val totalBytes: Long? = null,
    ) : UpdateStatus
    data class ReadyToInstall(val feed: UpdateFeed, val replacement: Available? = null) : UpdateStatus
    data class Installing(val feed: UpdateFeed) : UpdateStatus
    data class AwaitingConfirmation(val feed: UpdateFeed) : UpdateStatus
}

data class UpdateUiState(
    val installedVersionName: String,
    val installedVersionCode: Long,
    val status: UpdateStatus = UpdateStatus.Idle,
    val lastCheckedAtMs: Long = 0,
    val dismissedVersionCode: Long = 0,
    val dismissedReadyVersionCode: Long = 0,
    val message: String? = null,
    val whatsNew: UpdateFeed? = null,
    /** False when this build has no update origin. Settings then points to GitHub Releases. */
    val configured: Boolean = true,
) {
    val bannerFeed: UpdateFeed? get() = bannerFeed(honorDismissal = true)

    internal fun bannerFeed(honorDismissal: Boolean): UpdateFeed? = when (val current = status) {
        is UpdateStatus.Available -> current.feed.takeUnless { honorDismissal && it.versionCode == dismissedVersionCode }
        is UpdateStatus.ReadyToInstall -> current.feed.takeUnless { honorDismissal && it.versionCode == dismissedReadyVersionCode }
        is UpdateStatus.AwaitingConfirmation -> current.feed.takeUnless { honorDismissal && it.versionCode == dismissedReadyVersionCode }
        else -> null
    }
}
