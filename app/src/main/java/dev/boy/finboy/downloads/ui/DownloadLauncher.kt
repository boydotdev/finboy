package dev.boy.finboy.downloads.ui

import android.os.Bundle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.data.DownloadManager
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface DownloadLaunch {
    data class Quality(val item: MediaItem) : DownloadLaunch
    data class Enqueue(val request: DownloadRequest) : DownloadLaunch
}

class DownloadLauncher(private val settings: AppSettings) {
    fun onTap(item: MediaItem): DownloadLaunch =
        if (settings.alwaysUseDefaultProfile) DownloadLaunch.Enqueue(
            DownloadRequest(item, profile = settings.defaultProfile(item), mediaSourceId = item.firstSourceId()),
        ) else DownloadLaunch.Quality(item)

    fun onLongPress(item: MediaItem): DownloadLaunch = DownloadLaunch.Quality(item)
}

internal suspend fun DownloadManager.enqueueDownload(request: DownloadRequest): String =
    enqueue(request).also { check(it.isNotBlank()) }

internal suspend fun dispatchDownload(
    decision: DownloadLaunch,
    manager: DownloadManager,
    showQuality: (MediaItem) -> Unit,
) {
    when (decision) {
        is DownloadLaunch.Quality -> showQuality(decision.item)
        is DownloadLaunch.Enqueue -> manager.enqueueDownload(decision.request)
    }
}

internal sealed interface DownloadSheet {
    data class Restoring(val owner: String, val itemIds: List<String>, val batchTitle: String?) : DownloadSheet {
        suspend fun resolve(itemForId: suspend (String) -> MediaItem?): DownloadSheet? {
            val items = itemIds.map { id -> itemForId(id)?.takeIf { it.id == id } ?: return null }
            if (batchTitle == null) return items.singleOrNull()?.let { Quality(it) }
            if (seasonDownloadEpisodes(items).size != items.size) return null
            return Batch(batchTitle, items)
        }
    }
    data class Quality(val item: MediaItem) : DownloadSheet
    data class Batch(val title: String, val episodes: List<MediaItem>) : DownloadSheet
}

private const val MAX_SAVED_SHEET_CHARS = 16_384

/** Keep the activity bundle bounded even when the selection is a very large season. */
internal fun DownloadSheet.saveFor(owner: String): Bundle? {
    val draft = when (this) {
        is DownloadSheet.Quality -> DownloadSheet.Restoring(owner, listOf(item.id), null)
        is DownloadSheet.Batch -> DownloadSheet.Restoring(owner, episodes.map { it.id }, title)
        is DownloadSheet.Restoring -> this
    }
    val size = owner.length + draft.itemIds.sumOf { it.length.toLong() + 4 } + (draft.batchTitle?.length ?: 0)
    if (draft.owner != owner || size > MAX_SAVED_SHEET_CHARS) return null
    return Bundle().apply {
        putString("owner", owner)
        putStringArrayList("ids", ArrayList(draft.itemIds))
        putString("batch", draft.batchTitle)
    }
}

internal fun restoreDownloadSheet(saved: Bundle, owner: String?): DownloadSheet.Restoring? {
    if (owner == null || owner != saved.getString("owner")) return null
    val ids = saved.getStringArrayList("ids") ?: return null
    return DownloadSheet.Restoring(owner, ids, saved.getString("batch"))
}

class DownloadLauncherHandle internal constructor(
    private val container: AppContainer,
    private val scope: CoroutineScope,
) {
    internal var sheet by mutableStateOf<DownloadSheet?>(null)
    internal var error by mutableStateOf<String?>(null)
    private val enqueuing = mutableSetOf<DownloadRequest>()

    fun tap(item: MediaItem) = launch(DownloadLauncher(container.settings.settings.value).onTap(item))

    fun longPress(item: MediaItem) = launch(DownloadLauncher(container.settings.settings.value).onLongPress(item))

    fun batch(kind: BatchKind, episodes: List<MediaItem>, title: String? = null) {
        val selected = when (kind) {
            BatchKind.NEXT_UNWATCHED -> nextUnwatched(episodes, snapshot = container.downloads.snapshot.value)
            BatchKind.SEASON -> seasonDownloadEpisodes(episodes)
        }
        val heading = title ?: when (kind) {
            BatchKind.NEXT_UNWATCHED -> "Next 3 unwatched"
            BatchKind.SEASON -> selected.firstOrNull()?.let { episode ->
                episode.parentIndexNumber?.let { "Season $it" } ?: episode.seasonName
            } ?: "Download season"
        }
        sheet = DownloadSheet.Batch(heading, selected)
    }

    private fun launch(decision: DownloadLaunch) {
        val request = (decision as? DownloadLaunch.Enqueue)?.request
        if (request != null) {
            if (!enqueuing.add(request)) return
            error = null
        }
        scope.launch {
            try {
                dispatchDownload(decision, container.downloads) { sheet = DownloadSheet.Quality(it) }
            } catch (exception: Exception) {
                error = downloadError(exception, "Couldn’t queue this download. Try again.")
            } finally {
                if (request != null) enqueuing.remove(request)
            }
        }
    }
}

/** Remember in the account-scoped detail composition and place DownloadSheetsHost beside the detail UI. */
@Composable
fun rememberDownloadLauncher(container: AppContainer): DownloadLauncherHandle {
    val session by container.auth.session.collectAsStateWithLifecycle()
    val owner = session?.accountKey
    return key(owner) {
        val scope = rememberCoroutineScope()
        val saver = Saver<DownloadLauncherHandle, Bundle>(
            save = { handle -> owner?.let { handle.sheet?.saveFor(it) } },
            restore = { saved ->
                restoreDownloadSheet(saved, owner)?.let { draft ->
                    DownloadLauncherHandle(container, scope).apply { sheet = draft }
                }
            },
        )
        rememberSaveable(container, saver = saver) { DownloadLauncherHandle(container, scope) }
    }
}

@Composable
fun DownloadSheetsHost(container: AppContainer, handle: DownloadLauncherHandle) {
    val close = { handle.sheet = null }
    when (val sheet = handle.sheet) {
        is DownloadSheet.Quality -> DownloadQualitySheet(container, sheet.item, close) { close() }
        is DownloadSheet.Batch -> BatchDownloadSheet(container, sheet.title, sheet.episodes, close) { close() }
        is DownloadSheet.Restoring -> LaunchedEffect(handle, sheet) {
            if (container.auth.session.value?.accountKey != sheet.owner) return@LaunchedEffect
            val restored = withContext(Dispatchers.Default) {
                val local = container.downloads.snapshot.value.entries.associate { it.item.id to it.item }
                sheet.resolve { id -> container.library.observeItem(id).first() ?: local[id] }
            }
            if (handle.sheet !== sheet || container.auth.session.value?.accountKey != sheet.owner) return@LaunchedEffect
            handle.sheet = restored
            if (handle.sheet == null) handle.error = "Couldn’t restore the download options. Choose the download again."
        }
        null -> Unit
    }
    handle.error?.let { error ->
        val dismiss = { handle.error = null }
        JellyDialog(
            onDismissRequest = dismiss,
            title = { Text("Download couldn’t start") },
            text = { Text(error) },
            confirmButton = { JellyButton("Dismiss", dismiss) },
        )
    }
}
