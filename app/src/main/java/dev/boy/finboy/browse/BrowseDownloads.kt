package dev.boy.finboy.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.ui.jelly.JellySnackbar
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import dev.boy.finboy.downloads.ui.BatchKind
import dev.boy.finboy.downloads.ui.DownloadSheetsHost
import dev.boy.finboy.downloads.ui.rememberDownloadLauncher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class BrowseBatchKind { NEXT_UNWATCHED, SEASON }
enum class DownloadAction { PAUSE, RESUME, CANCEL, DELETE, RETRY }

interface BrowseDownloadActions {
    fun onDownload(item: MediaItem)
    fun onDownloadOptions(item: MediaItem)
    fun onBatchDownload(kind: BrowseBatchKind, episodes: List<MediaItem>, title: String? = null)
    fun onTransferAction(downloadId: String, action: DownloadAction)
}

object NoOpBrowseDownloadActions : BrowseDownloadActions {
    override fun onDownload(item: MediaItem) = Unit
    override fun onDownloadOptions(item: MediaItem) = Unit
    override fun onBatchDownload(kind: BrowseBatchKind, episodes: List<MediaItem>, title: String?) = Unit
    override fun onTransferAction(downloadId: String, action: DownloadAction) = Unit
}

/** Remembers N5's launcher, renders content, and mounts N5's DownloadSheetsHost once. */
@Composable
fun BrowseDownloadHost(container: AppContainer, content: @Composable (BrowseDownloadActions) -> Unit) {
    val session by container.auth.session.collectAsStateWithLifecycle()
    key(session?.accountKey) {
        val handle = rememberDownloadLauncher(container)
        val scope = rememberCoroutineScope()
        var lastError by remember { mutableStateOf<String?>(null) }
        val actions = remember(handle, scope) {
            object : BrowseDownloadActions {
                override fun onDownload(item: MediaItem) = handle.tap(item)
                override fun onDownloadOptions(item: MediaItem) = handle.longPress(item)

                override fun onBatchDownload(kind: BrowseBatchKind, episodes: List<MediaItem>, title: String?) {
                    val batch = when (kind) {
                        BrowseBatchKind.NEXT_UNWATCHED -> BatchKind.NEXT_UNWATCHED
                        BrowseBatchKind.SEASON -> BatchKind.SEASON
                    }
                    handle.batch(batch, episodes, title)
                }

                override fun onTransferAction(downloadId: String, action: DownloadAction) {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                when (action) {
                                    DownloadAction.PAUSE -> container.downloads.pause(downloadId)
                                    DownloadAction.RESUME, DownloadAction.RETRY -> container.downloads.resume(downloadId)
                                    DownloadAction.CANCEL -> container.downloads.cancel(downloadId)
                                    DownloadAction.DELETE -> container.downloads.delete(downloadId)
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            lastError = "Couldn’t ${action.name.lowercase()} the download. Try again."
                        }
                    }
                }
            }
        }
        Box {
            content(actions)
            lastError?.let { message ->
                JellySnackbar(
                    message = message,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = LocalJellyShellBottomInset.current)
                        .padding(8.dp),
                    actionLabel = "Dismiss",
                    onAction = { lastError = null },
                )
            }
        }
        DownloadSheetsHost(container, handle)
    }
}
