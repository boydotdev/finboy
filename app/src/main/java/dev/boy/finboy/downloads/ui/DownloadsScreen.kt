package dev.boy.finboy.downloads.ui

import dev.boy.finboy.core.data.backdropArtwork
import dev.boy.finboy.core.data.primaryArtwork
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.browse.BrowseArtwork
import dev.boy.finboy.browse.LocalBrowseArtwork
import dev.boy.finboy.browse.artworkUri
import dev.boy.finboy.browse.cardAspectRatio
import dev.boy.finboy.browse.rememberBrowseArtworkEnv
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.data.AutoDeleteWatched
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.VideoTrackSelection
import dev.boy.finboy.core.ui.ErrorState
import dev.boy.finboy.core.ui.FinboyIconKind
import dev.boy.finboy.core.ui.FinboyMetaPill
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyStatusPill
import dev.boy.finboy.core.ui.FinboyStripBanner
import dev.boy.finboy.core.ui.FinboySurfaceCard
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.LocalReduceMotion
import dev.boy.finboy.core.ui.StorageBar
import dev.boy.finboy.core.ui.jelly.Fin
import dev.boy.finboy.core.ui.jelly.FinMood
import dev.boy.finboy.core.ui.jelly.JellyBackdrop
import dev.boy.finboy.core.ui.jelly.JellyBubbles
import dev.boy.finboy.core.ui.jelly.JellyButton
import dev.boy.finboy.core.ui.jelly.JellyButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyIconButton
import dev.boy.finboy.core.ui.jelly.JellyIconButtonStyle
import dev.boy.finboy.core.ui.jelly.JellyMotion
import dev.boy.finboy.core.ui.jelly.LiquidProgress
import dev.boy.finboy.core.ui.jelly.LiquidProgressIndeterminate
import dev.boy.finboy.core.ui.jelly.LiquidTone
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBackdrop
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBottomInset
import dev.boy.finboy.core.ui.jelly.posterEdgeHairline
import dev.boy.finboy.core.ui.jelly.rememberBubblePop
import dev.boy.finboy.core.ui.tabular
import kotlinx.coroutines.launch

data class DownloadStorageUi(
    val finboyBytes: Long,
    val otherBytes: Long,
    val freeBytes: Long,
    val totalBytes: Long,
    val capBytes: Long?,
    val overCap: Boolean,
    val autoDelete: AutoDeleteWatched,
    val cleanupBytes: Long?,
)

sealed interface DownloadLibraryRow {
    val key: String

    data class Header(override val key: String, val title: String, val depth: Int = 0) : DownloadLibraryRow

    data class Copy(val entry: DownloadEntry) : DownloadLibraryRow {
        override val key: String get() = entry.id
    }
}

data class DownloadsUiState(
    val storage: DownloadStorageUi,
    val queue: List<DownloadEntry>,
    val library: List<DownloadLibraryRow>,
    val offline: Boolean = false,
    val error: String? = null,
    val preparingDownloadId: String? = null,
    val waitingForWifi: Boolean = false,
    val unfinishedAudio: Set<String> = emptySet(),
)

data class DownloadsActions(
    val onPause: (String) -> Unit = {},
    val onResume: (String) -> Unit = {},
    val onCancel: (String) -> Unit = {},
    val onDelete: (String) -> Unit = {},
    val onPlayVideo: (String, Long?) -> Unit = { _, _ -> },
    val onPlayAudio: (String) -> Unit = {},
    val onCleanUpWatched: () -> Unit = {},
    val onBrowseLibrary: () -> Unit = {},
    val onDismissError: () -> Unit = {},
)

private enum class LibraryCategory(val label: String) {
    MOVIES("Movies"), SHOWS("Shows"), YT("YT"), AUDIO("Audio Sets"), OTHER("Other"),
}

private fun MediaItem.libraryCategory(): LibraryCategory = when {
    isAudio -> LibraryCategory.AUDIO
    type == "Movie" -> LibraryCategory.MOVIES
    type == "Episode" -> LibraryCategory.SHOWS
    type == "Video" -> LibraryCategory.YT
    else -> LibraryCategory.OTHER
}

fun downloadsUiState(
    snapshot: DownloadSnapshot,
    settings: AppSettings,
    offline: Boolean,
    error: String? = null,
    isNetworkMetered: Boolean = false,
    protectedAudio: Set<String> = emptySet(),
    unfinishedAudio: Set<String> = emptySet(),
): DownloadsUiState {
    val total = snapshot.deviceTotalBytes.coerceAtLeast(0)
    val finboy = snapshot.totalFinboyBytes.coerceAtLeast(0)
    val free = snapshot.deviceFreeBytes.coerceIn(0, total)
    val completed = snapshot.completed
    val watched = completed.filter { it.watchedAtMillis != null && !(it.item.isAudio && it.item.id in protectedAudio) }
    val library = buildList {
        val categories = completed.groupBy { it.item.libraryCategory() }
        for (category in LibraryCategory.entries) {
            val rows = categories[category] ?: continue
            val key = "library/${category.name}"
            add(DownloadLibraryRow.Header(key, category.label))
            if (category == LibraryCategory.SHOWS) addShowRows(key, rows)
            else rows.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.item.name })
                .forEach { add(DownloadLibraryRow.Copy(it)) }
        }
    }
    return DownloadsUiState(
        storage = DownloadStorageUi(
            finboyBytes = finboy,
            otherBytes = (total - free - finboy).coerceAtLeast(0),
            freeBytes = free,
            totalBytes = total,
            capBytes = snapshot.storageCapBytes ?: settings.storageCapBytes,
            overCap = snapshot.isOverStorageCap,
            autoDelete = settings.autoDeleteWatched,
            cleanupBytes = watched.takeIf { it.isNotEmpty() }
                ?.fold(0L) { bytes, row -> bytes.addBytes(row.onDiskBytes.coerceAtLeast(0)) },
        ),
        unfinishedAudio = unfinishedAudio,
        queue = snapshot.active + snapshot.queued + snapshot.paused + snapshot.failed,
        library = library,
        offline = offline,
        error = error,
        preparingDownloadId = snapshot.preparingDownloadId,
        waitingForWifi = !offline && settings.wifiOnly && isNetworkMetered && snapshot.queued.isNotEmpty(),
    )
}

private fun episodeGroups(
    rows: List<DownloadEntry>,
    id: (MediaItem) -> String?,
    label: (MediaItem) -> String?,
): Map<String, List<DownloadEntry>> {
    // List and detail metadata can differ. Resolve a missing ID only when the label identifies one group.
    val idsByLabel = rows.groupBy { label(it.item) }.mapValues { (_, copies) ->
        copies.mapNotNull { id(it.item)?.takeIf(String::isNotBlank) }.distinct().singleOrNull()
    }
    return rows.groupBy {
        val name = label(it.item)?.takeIf(String::isNotBlank)
        val resolved = id(it.item)?.takeIf(String::isNotBlank) ?: name?.let(idsByLabel::get)
        if (resolved != null) "id/$resolved" else "label/${name.orEmpty()}"
    }
}

private fun MutableList<DownloadLibraryRow>.addShowRows(key: String, rows: List<DownloadEntry>) {
    val shows = episodeGroups(rows, { it.seriesId }, { it.seriesName })
    val names = shows.mapValues { (_, episodes) ->
        episodes.firstNotNullOfOrNull { it.item.seriesName?.takeIf(String::isNotBlank) } ?: "Unknown series"
    }
    for ((id, episodes) in shows.entries.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { names.getValue(it.key) })) {
        val showKey = "$key/${id.length}:$id"
        add(DownloadLibraryRow.Header(showKey, names.getValue(id), depth = 1))
        val seasons = episodeGroups(episodes, { it.seasonId }, { it.parentIndexNumber?.let { n -> "Season $n" } ?: it.seasonName })
        val numbers = seasons.mapValues { (_, copies) -> copies.firstNotNullOfOrNull { it.item.parentIndexNumber } }
        for ((season, copies) in seasons.entries.sortedBy { numbers[it.key] ?: Int.MAX_VALUE }) {
            val label = numbers[season]?.let { "Season $it" }
                ?: copies.firstNotNullOfOrNull { it.item.seasonName?.takeIf(String::isNotBlank) }
                ?: "Unknown season"
            add(DownloadLibraryRow.Header("$showKey/season/$season", label, depth = 2))
            copies.sortedWith(compareBy<DownloadEntry> { it.item.indexNumber ?: Int.MAX_VALUE }
                .thenBy { it.item.name }).forEach { add(DownloadLibraryRow.Copy(it)) }
        }
    }
}

internal fun MediaItem.episodeContext(): String? = listOfNotNull(
    seriesName?.takeIf { it.isNotBlank() },
    listOfNotNull(parentIndexNumber?.let { "S$it" }, indexNumber?.let { "E$it" }).joinToString("")
        .takeIf { it.isNotEmpty() },
).joinToString(" · ").ifEmpty { null }

internal fun MediaItem.episodeTitle(): String =
    if (type == "Episode") listOfNotNull(episodeContext(), name).joinToString(" · ") else name

internal fun queueStatusLine(entry: DownloadEntry, preparing: Boolean = false): String = buildList {
    if (entry.status == DownloadStatus.DOWNLOADING && preparing) {
        add("Preparing on server…")
    } else if (entry.status == DownloadStatus.DOWNLOADING && entry.bytesPerSecond > 0) {
        add(formatSpeed(entry.bytesPerSecond))
    }
    if (entry.estimatedBytes > 0) {
        add(bytePair(entry.bytesDownloaded, entry.estimatedBytes, " / "))
    } else if (entry.bytesDownloaded > 0) {
        add(formatBytes(entry.bytesDownloaded))
    }
    if (entry.totalSegments > 0) add("${entry.completedSegments} of ${entry.totalSegments} segments")
}.joinToString(" · ")

@Composable
fun DownloadsContent(
    state: DownloadsUiState,
    actions: DownloadsActions,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
) {
    DownloadsContent(
        state = state,
        actions = actions,
        playback = AppRouteActions(onPlayVideo = actions.onPlayVideo, onPlayAudio = actions.onPlayAudio),
        modifier = modifier,
        listState = listState,
        showTitle = true,
    )
}

@Composable
private fun DownloadsContent(
    state: DownloadsUiState,
    actions: DownloadsActions,
    playback: AppRouteActions,
    modifier: Modifier,
    listState: LazyListState = rememberLazyListState(),
    showTitle: Boolean = true,
) {
    val extended = FinboyTheme.colors
    val pop = rememberBubblePop()
    var popOffset by remember { mutableIntStateOf(0) }
    val queuedIds = remember(state.queue) { state.queue.mapTo(mutableSetOf()) { it.id } }
    val completedIds = remember(state.library) {
        state.library.mapNotNullTo(mutableSetOf()) { (it as? DownloadLibraryRow.Copy)?.entry?.id }
    }
    val latestQueued = rememberUpdatedState(queuedIds)
    val latestCompleted = rememberUpdatedState(completedIds)
    val animate = !LocalReduceMotion.current
    LaunchedEffect(listState, animate) {
        if (!animate) return@LaunchedEffect
        var visibleQueue = emptyMap<String, Int>()
        snapshotFlow {
            val queued = latestQueued.value
            val layout = listState.layoutInfo
            val visible = layout.visibleItemsInfo.mapNotNull { item ->
                val id = item.key as? String ?: return@mapNotNull null
                if (id !in queued) return@mapNotNull null
                val top = maxOf(item.offset, layout.viewportStartOffset)
                val bottom = minOf(item.offset + item.size, layout.viewportEndOffset)
                if (top >= bottom) null else id to ((top + bottom) / 2 - layout.viewportStartOffset)
            }.toMap()
            visible to latestCompleted.value
        }.collect { (visible, completed) ->
            visibleQueue.entries.firstOrNull { (id, _) -> id in completed && id !in visible }?.let {
                popOffset = it.value
                pop.fire()
            }
            visibleQueue = visible
        }
    }
    Box(modifier.fillMaxSize()) {
        if (!LocalJellyShellBackdrop.current) JellyBackdrop(Modifier.matchParentSize())
        Column {
            if (state.error != null) {
                ErrorState(
                    message = state.error,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FinboySpacing.medium, vertical = FinboySpacing.small),
                    actionLabel = "Dismiss",
                    onRetry = actions.onDismissError,
                )
            }
            Box(Modifier.weight(1f)) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(
                        start = FinboySpacing.medium,
                        top = FinboySpacing.medium,
                        end = FinboySpacing.medium,
                        bottom = FinboySpacing.large + LocalJellyShellBottomInset.current,
                    ),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
                ) {
                    if (showTitle) {
                        item("downloads/title") {
                            Text(
                                text = "Downloads",
                                modifier = Modifier.semantics { heading() },
                                style = MaterialTheme.typography.headlineLarge,
                            )
                        }
                    }
                    if (state.offline) item("downloads/offline") {
                        FinboyStripBanner(
                            title = "Offline mode",
                            supporting = "You’re offline. Downloaded titles still play.",
                            accentColor = extended.routeOffline,
                            icon = FinboyIconKind.CLOUD_OFF,
                        )
                    }
                    item("downloads/storage") { StorageHeader(state.storage, actions.onCleanUpWatched) }
                    if (state.queue.isNotEmpty()) {
                        item("downloads/queue") { SectionHeading("Active queue") }
                        if (state.waitingForWifi) item("downloads/wifi-wait") {
                            FinboyStripBanner(
                                title = "Waiting for unmetered Wi-Fi",
                                supporting = "Starts automatically on Wi-Fi, or turn off Wi-Fi only in Settings.",
                                accentColor = extended.accentInfo,
                                icon = FinboyIconKind.INFO,
                            )
                        }
                        items(state.queue, key = { it.id }) { entry ->
                            QueueCard(entry, actions, offline = state.offline, preparing = state.preparingDownloadId == entry.id)
                        }
                    }
                    if (state.library.isNotEmpty()) {
                        item("downloads/library") { SectionHeading("Downloaded library") }
                        items(state.library, key = { it.key }) { row ->
                            when (row) {
                                is DownloadLibraryRow.Header -> Text(
                                    text = row.title,
                                    modifier = Modifier
                                        .padding(start = FinboySpacing.small * row.depth, top = FinboySpacing.xs)
                                        .semantics { heading() },
                                    style = if (row.depth < 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                                    color = if (row.depth < 2) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                is DownloadLibraryRow.Copy -> DownloadedCard(
                                    row.entry, playback, actions.onDelete, state.offline,
                                    showWatched = !row.entry.item.isAudio || row.entry.item.id !in state.unfinishedAudio,
                                )
                            }
                        }
                    }
                    if (state.queue.isEmpty() && state.library.isEmpty()) {
                        item("downloads/empty") {
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = FinboySpacing.lg),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
                            ) {
                                Fin(FinMood.Float, size = 104.dp)
                                Text("No downloads yet", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                                Text(
                                    "Download a title from your library to watch or listen offline.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                JellyButton("Browse library", actions.onBrowseLibrary)
                            }
                        }
                    }
                }
                JellyBubbles(
                    pop,
                    Modifier.align(Alignment.TopEnd)
                        .padding(end = FinboySpacing.large)
                        .offset { IntOffset(0, (popOffset - 24.dp.roundToPx()).coerceAtLeast(0)) },
                )
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String) {
    Text(
        text = title,
        modifier = Modifier.padding(top = FinboySpacing.sm, start = FinboySpacing.xs).semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
    )
}

@Composable
private fun StorageHeader(storage: DownloadStorageUi, onCleanUp: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val extended = FinboyTheme.colors
    val cap = storage.capBytes
    val fraction = if (cap != null && cap > 0) storage.finboyBytes.toDouble() / cap else 0.0
    val policy = when (storage.autoDelete) {
        AutoDeleteWatched.NEVER -> "Off"
        AutoDeleteWatched.IMMEDIATELY -> "Immediately"
        AutoDeleteWatched.AFTER_24_HOURS -> "After 24 h"
    }
    FinboySurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = colors.surfaceContainer,
        contentPadding = PaddingValues(FinboySpacing.medium),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.sm)) {
            Text("Storage", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (cap != null) {
                val ink = when {
                    storage.overCap || fraction > 1.0 -> colors.error
                    fraction >= 0.9 -> extended.accentTransfer
                    else -> colors.onSurface
                }
                Text(capUsageText(storage.finboyBytes, cap), style = MaterialTheme.typography.headlineSmall.tabular(), color = ink)
            }
            if (storage.totalBytes == 0L) {
                DownloadSupportingText("Checking storage…")
            } else {
                StorageBar(
                    finboyBytes = storage.finboyBytes,
                    otherBytes = storage.otherBytes,
                    totalBytes = storage.totalBytes,
                    showLegend = true,
                )
            }
            FinboyMetaPill("Auto-delete watched: $policy", wrap = true)
            storage.cleanupBytes?.let {
                JellyButton(
                    label = "Clean up watched · frees ${formatBytes(it)}",
                    onClick = onCleanUp,
                    modifier = Modifier.fillMaxWidth(),
                    style = JellyButtonStyle.Tonal,
                    leadingIcon = FinboyIconKind.DELETE,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QueueCard(entry: DownloadEntry, actions: DownloadsActions, offline: Boolean, preparing: Boolean) {
    val title = entry.item.episodeTitle()
    val status = when (entry.status) {
        DownloadStatus.DOWNLOADING -> "Downloading"
        DownloadStatus.QUEUED -> "Queued"
        DownloadStatus.PAUSED -> "Paused"
        DownloadStatus.FAILED -> "Failed"
        else -> return
    }

    val colors = MaterialTheme.colorScheme
    val extended = FinboyTheme.colors
    val retryReason = entry.lastRetryReason?.takeIf { entry.status == DownloadStatus.QUEUED && it.isNotBlank() }
    val hasKnownProgress = entry.totalSegments > 0 || entry.estimatedBytes > 0
    DownloadCard(animateSize = true) {
        Row(horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm), verticalAlignment = Alignment.CenterVertically) {
            DownloadThumbnail(entry, offline)
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.small),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
        ) {
            when (entry.status) {
                DownloadStatus.DOWNLOADING -> FinboyStatusPill(
                    label = status,
                    accentColor = extended.accentTransfer,
                    containerColor = colors.surfaceContainer,
                    icon = FinboyIconKind.DOWNLOADS,
                )
                DownloadStatus.QUEUED -> FinboyStatusPill(
                    label = status,
                    accentColor = colors.primary,
                    containerColor = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer,
                )
                DownloadStatus.FAILED -> FinboyStatusPill(
                    label = status,
                    accentColor = colors.error,
                    containerColor = colors.surfaceContainer,
                    icon = FinboyIconKind.INFO,
                )
                else -> FinboyMetaPill(status)
            }
            FinboyMetaPill(profileLabel(entry.profile), tabular = true)
        }
        queueStatusLine(entry, preparing = preparing).takeIf { it.isNotEmpty() }?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = colors.onSurfaceVariant,
            )
        }
        if (entry.status == DownloadStatus.DOWNLOADING && (preparing || !hasKnownProgress)) {
            LiquidProgressIndeterminate(height = 5.dp, tone = LiquidTone.Transfer)
        } else if (hasKnownProgress && entry.status != DownloadStatus.FAILED) {
            LiquidProgress(
                { entry.progress }, height = 5.dp,
                tone = if (entry.status == DownloadStatus.DOWNLOADING) LiquidTone.Transfer else LiquidTone.Jelly,
            )
        }
        if (entry.status == DownloadStatus.FAILED && entry.error != null) {
            Text(entry.error, style = MaterialTheme.typography.bodyMedium, color = colors.error)
        } else if (retryReason != null) {
            Text(retryReason, style = MaterialTheme.typography.bodyMedium, color = extended.accentTransfer)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(if (retryReason != null) 6.dp else FinboySpacing.small),
            verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
        ) {
            when {
                retryReason != null -> {
                    TransferActionButton(
                        label = "Retry now",
                        description = "Retry now $title",
                        icon = FinboyIconKind.REFRESH,
                        compact = true,
                    ) { actions.onResume(entry.id) }
                    TransferActionButton(
                        label = "Pause",
                        description = "Pause $title",
                        icon = FinboyIconKind.PAUSE,
                        compact = true,
                    ) { actions.onPause(entry.id) }
                }
                entry.status == DownloadStatus.DOWNLOADING || entry.status == DownloadStatus.QUEUED ->
                    TransferActionButton("Pause", "Pause $title", FinboyIconKind.PAUSE) { actions.onPause(entry.id) }
                entry.status == DownloadStatus.PAUSED ->
                    TransferActionButton("Resume", "Resume $title", FinboyIconKind.PLAY) { actions.onResume(entry.id) }
                entry.status == DownloadStatus.FAILED ->
                    TransferActionButton("Retry", "Retry $title", FinboyIconKind.REFRESH) { actions.onResume(entry.id) }
                else -> Unit
            }
            if (entry.status == DownloadStatus.FAILED) {
                DestructiveActionButton("Delete", "Delete $title", FinboyIconKind.DELETE) { actions.onDelete(entry.id) }
            } else {
                SecondaryActionButton(
                    label = "Cancel",
                    description = "Cancel $title",
                    icon = FinboyIconKind.CLOSE,
                    compact = retryReason != null,
                ) { actions.onCancel(entry.id) }
            }
        }
    }
}

@Composable
private fun DownloadThumbnail(entry: DownloadEntry, offline: Boolean) {
    val aspect = entry.item.cardAspectRatio()
    val wide = aspect > 1f && !entry.item.isAudio
    val art = if (wide) entry.item.backdropArtwork() else entry.item.primaryArtwork() ?: entry.item.backdropArtwork()
    val localUri = entry.localMedia?.takeIf { offline }?.artworkUri(wide = wide)
    if (art == null && localUri == null) return
    val shape = FinboyShapes.poster
    val width = if (LocalDensity.current.fontScale >= 1.5f) 48.dp else 60.dp
    BrowseArtwork(
        art, aspect, null, Modifier.width(width).posterEdgeHairline(shape).clip(shape),
        widthPx = 200, localUri = localUri,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadedCard(
    entry: DownloadEntry, actions: AppRouteActions, onDelete: (String) -> Unit, offline: Boolean, showWatched: Boolean,
) {
    val title = entry.item.episodeTitle()
    val extended = FinboyTheme.colors
    DownloadCard {
        Row(
            horizontalArrangement = Arrangement.spacedBy(FinboySpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DownloadThumbnail(entry, offline)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(FinboySpacing.small),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(FinboySpacing.xs),
                ) {
                    FinboyStatusPill(
                        label = "Offline ready",
                        accentColor = extended.accentSuccess,
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        icon = FinboyIconKind.CHECK_CIRCLE,
                    )
                    FinboyMetaPill(formatBytes(entry.onDiskBytes), tabular = true)
                    for (badge in qualityBadges(entry)) FinboyMetaPill(badge, tabular = true, wrap = true)
                    if (showWatched && (entry.watchedAtMillis != null || entry.item.userData.played)) {
                        FinboyStatusPill(
                            label = "Watched",
                            accentColor = extended.accentSuccess,
                            containerColor = extended.accentSuccessContainer,
                            contentColor = extended.onAccentSuccessContainer,
                            icon = FinboyIconKind.CHECK_CIRCLE,
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                JellyIconButton(
                    icon = FinboyIconKind.PLAY,
                    contentDescription = "Play $title (${profileLabel(entry.profile)})",
                    style = JellyIconButtonStyle.Tonal,
                    onClick = {
                        if (entry.item.isAudio) actions.onPlayAudio(entry.item.id)
                        else actions.onPlayVideoWithTracks(
                            entry.item.id, null, VideoTrackSelection(downloadId = entry.id, localOnly = true),
                        )
                    },
                )
                JellyIconButton(
                    icon = FinboyIconKind.DELETE,
                    contentDescription = "Delete $title",
                    onClick = { onDelete(entry.id) },
                    style = JellyIconButtonStyle.Ghost,
                    contentColor = MaterialTheme.colorScheme.error,
                    iconSize = 18.dp,
                )
            }
        }
    }
}

@Composable
private fun DownloadCard(
    animateSize: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    FinboySurfaceCard(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (animateSize && !reduceMotion) Modifier.animateContentSize(JellyMotion.goo()) else Modifier),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentPadding = PaddingValues(horizontal = FinboySpacing.medium, vertical = FinboySpacing.sm),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(FinboySpacing.small), content = content)
    }
}

@Composable
private fun TransferActionButton(
    label: String,
    description: String,
    icon: FinboyIconKind,
    compact: Boolean = false,
    onClick: () -> Unit,
) = JellyButton(
    label, onClick, style = JellyButtonStyle.Tonal,
    leadingIcon = icon, compact = compact, contentDescription = description,
)

@Composable
private fun SecondaryActionButton(
    label: String,
    description: String,
    icon: FinboyIconKind,
    compact: Boolean = false,
    onClick: () -> Unit,
) = JellyButton(
    label, onClick, style = JellyButtonStyle.Ghost, contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    leadingIcon = icon, compact = compact, contentDescription = description,
)

@Composable
private fun DestructiveActionButton(label: String, description: String, icon: FinboyIconKind, onClick: () -> Unit) =
    JellyButton(label, onClick, style = JellyButtonStyle.Ghost, contentColor = MaterialTheme.colorScheme.error, leadingIcon = icon, contentDescription = description)

@Composable
private fun rememberIsNetworkMetered(context: Context): Boolean {
    val connectivity = remember(context) {
        runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
    }
    var metered by remember(connectivity) { mutableStateOf(connectivity.isCurrentlyMetered()) }
    DisposableEffect(connectivity) {
        if (connectivity == null) return@DisposableEffect onDispose {}
        val mainHandler = Handler(Looper.getMainLooper())
        var active = true
        fun refresh() {
            val next = connectivity.isCurrentlyMetered()
            if (Looper.myLooper() == Looper.getMainLooper()) {
                if (active) metered = next
            } else {
                mainHandler.post { if (active) metered = next }
            }
        }
        refresh()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refresh()
            override fun onLost(network: Network) = refresh()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refresh()
        }
        val registered = runCatching {
            connectivity.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)
        onDispose {
            active = false
            if (registered) {
                runCatching { connectivity.unregisterNetworkCallback(callback) }
            }
        }
    }
    return metered
}

private fun ConnectivityManager?.isCurrentlyMetered(): Boolean = runCatching {
    this?.isActiveNetworkMetered == true
}.getOrDefault(false)

@Composable
fun DownloadsScreen(container: AppContainer, actions: AppRouteActions, modifier: Modifier = Modifier) {
    val snapshot by container.downloads.snapshot.collectAsStateWithLifecycle()
    val protectedAudio by container.audioPositions.protectedItemIds.collectAsStateWithLifecycle()
    val audioPositions by container.audioPositions.positions.collectAsStateWithLifecycle()
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val route by container.auth.routeState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var error by remember(container) { mutableStateOf<String?>(null) }
    val manager = container.downloads
    val isNetworkMetered = rememberIsNetworkMetered(container.appContext)
    val state = remember(snapshot, settings, route.route, error, isNetworkMetered, protectedAudio, audioPositions) {
        downloadsUiState(
            snapshot = snapshot,
            settings = settings,
            offline = route.route == Route.OFFLINE,
            error = error,
            isNetworkMetered = isNetworkMetered,
            protectedAudio = protectedAudio,
            unfinishedAudio = audioPositions.keys,
        )
    }

    fun command(operation: suspend () -> Unit) {
        error = null
        scope.launch {
            try {
                operation()
            } catch (exception: Exception) {
                error = downloadError(exception, "Couldn’t update your downloads. Try again.")
            }
        }
    }

    val session by container.auth.session.collectAsStateWithLifecycle()
    val artwork = rememberBrowseArtworkEnv(container, session?.accountKey.orEmpty())
    CompositionLocalProvider(LocalBrowseArtwork provides artwork) {
        DownloadsContent(
            state = state,
            actions = DownloadsActions(
                onPause = { command { manager.pause(it) } },
                onResume = { command { manager.resume(it) } },
                onCancel = { command { manager.cancel(it) } },
                onDelete = { command { manager.delete(it) } },
                onCleanUpWatched = { command { manager.deleteWatched() } },
                onBrowseLibrary = { actions.onSelectRoute(AppRoute.LIBRARY) },
                onDismissError = { error = null },
            ),
            playback = actions,
            modifier = modifier,
            showTitle = false,
        )
    }
}
