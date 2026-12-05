package dev.boy.finboy.app

import android.content.Context
import dev.boy.finboy.downloads.engine.DownloadNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One repository graph for the activity, workers, and download notification actions. */
internal object ProcessAppContainer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val notificationPermissionChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    @Volatile var current: AppContainer? = null
        private set

    val wifiOnly: Boolean? get() = current?.settings?.settings?.value?.wifiOnly

    fun refreshDownloadNotifications() {
        notificationPermissionChanged.tryEmit(Unit)
    }

    suspend fun get(context: Context): AppContainer {
        return current ?: withContext(Dispatchers.IO) { (context.applicationContext as FinboyApplication).container }
    }

    /** Called once by the synchronized application lazy, including on cold player entry. */
    fun start(container: AppContainer) {
        SessionSync(container, defaultNetworkEvents(container.appContext), scope)
        observePlaybackSync(container, scope)
        observePausedDownloads(container)
        current = container
        container.updateRuntime.attachMedia(container.playback, container.downloads)
    }

    private fun observePausedDownloads(container: AppContainer) {
        scope.launch {
            val notifications = DownloadNotifications(container.appContext)
            val pausedChanged = container.downloads.snapshot.map { it.paused.firstOrNull() }
                .distinctUntilChanged().map { Unit }
            merge(pausedChanged, notificationPermissionChanged).collect {
                notifications.updatePaused(container.downloads.snapshot.value.paused.firstOrNull())
            }
        }
    }
}
