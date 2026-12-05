package dev.boy.finboy.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.annotation.VisibleForTesting
import dev.boy.finboy.BuildConfig
import dev.boy.finboy.app.FinboyApplication
import dev.boy.finboy.core.data.DownloadManager
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.PlaybackController
import dev.boy.finboy.core.data.SettingsRepository
import dev.boy.finboy.player.AudioTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

/** JVM tests set this to exercise a configured updater. Production builds read `BuildConfig.UPDATE_ORIGIN`. */
@VisibleForTesting
internal var updateOriginOverride: String? = null

internal fun processUpdates(context: Context): UpdateRuntime =
    (context.applicationContext as FinboyApplication).updates

internal class UpdateRuntime(
    private val context: Context,
    private val activities: UpdateActivities,
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val downloadWorkRunning = MutableStateFlow<Boolean?>(null)
    private val media = MutableStateFlow<MediaActivity?>(null)

    private val origin = (updateOriginOverride ?: BuildConfig.UPDATE_ORIGIN).takeIf(String::isNotBlank)?.toHttpUrl()
    val settings = SettingsRepository(context.filesDir.resolve("settings.json"))
    val repository = UpdateRepository(
        filesDir = context.filesDir,
        cache = UpdateCache(context.cacheDir, AndroidApkVerifier(context), context.packageName, BuildConfig.VERSION_CODE.toLong()),
        installedVersionName = BuildConfig.VERSION_NAME,
        installedVersionCode = BuildConfig.VERSION_CODE.toLong(),
        network = UpdateNetwork(origin),
        configured = origin != null,
        installer = AndroidUpdateInstaller(context),
        automaticEnabled = { settings.settings.value.autoCheckUpdates },
        connected = { activeNetworkCapabilities()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true },
        unmetered = { activeNetworkCapabilities()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true },
        idle = ::canInstallAutomatically,
        launchConfirmation = activities::confirm,
    )

    fun attachMedia(playback: PlaybackController, downloads: DownloadManager) {
        media.value = MediaActivity(playback, downloads)
    }

    fun start(scope: CoroutineScope) {
        scope.launch {
            downloadWorkerRunning(context).catch { failure ->
                Log.w("FinboyUpdates", "Couldn’t observe downloads (${failure.javaClass.simpleName})")
                emit(true)
            }.collect { downloadWorkRunning.value = it }
        }
        scope.launch {
            observeUpdatePreference(
                settings.settings.map { it.autoCheckUpdates }.distinctUntilChanged(),
                schedule = { setPeriodicUpdateWork(context, it && origin != null) },
                enabled = { scope.launch { repository.runAutomatic() } },
                disabled = {
                    repository.stopAutomatic()
                    scope.launch { repository.runAutomatic(install = false) } // Restore local offers even when disabled.
                },
            )
        }
        scope.launch {
            activities.foreground.filter { it }.collect {
                repository.runAutomatic(install = false)
            }
        }
        scope.launch { retryWhenIdle { repository.runAutomatic(check = false) } }
    }

    internal suspend fun retryWhenIdle(
        workerRunning: StateFlow<Boolean?> = downloadWorkRunning,
        retry: suspend () -> Unit,
    ) {
        val activity = media.filterNotNull().first()
        combine(
            activities.visible, activity.playback.nowPlayingAudio, activity.audioBuffering, activity.downloads.snapshot, workerRunning,
        ) { _, _, _, _, _ ->
            activity.isIdle(activities.visible.value, workerRunning.value)
        }.distinctUntilChanged().filter { it }.collect { retry() }
    }

    private fun canInstallAutomatically(): Boolean =
        media.value?.isIdle(activities.visible.value, downloadWorkRunning.value) == true

    private fun activeNetworkCapabilities(): NetworkCapabilities? =
        connectivity?.let { manager -> manager.activeNetwork?.let(manager::getNetworkCapabilities) }

    private class MediaActivity(val playback: PlaybackController, val downloads: DownloadManager) {
        val audioBuffering = (playback as? AudioTransport)?.audioBuffering ?: MutableStateFlow(false)

        fun isIdle(visible: Boolean, workerRunning: Boolean?) = isInstallIdle(
            visible = visible,
            playing = playback.nowPlayingAudio.value?.isPlaying == true || audioBuffering.value,
            downloading = workerRunning != false || downloads.snapshot.value.entries.any { it.status == DownloadStatus.DOWNLOADING },
        )
    }
}

internal fun isInstallIdle(visible: Boolean, playing: Boolean, downloading: Boolean): Boolean =
    !visible && !playing && !downloading
