package dev.boy.finboy.browse

import dev.boy.finboy.core.data.ArtworkRef
import dev.boy.finboy.core.data.AudioPosition
import dev.boy.finboy.core.data.AudioPositionRepository
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.request.ImageRequest
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.LocalPlayableMedia
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.downloads.ui.formatBytes as downloadFormatBytes
import dev.boy.finboy.downloads.ui.profileLabel

fun MediaItem.cardAspectRatio(): Float =
    primaryImageAspectRatio?.takeIf { it in 0.4..2.5 }?.toFloat() ?: when {
        isAudio -> 1f
        type.equals("Episode", true) || type.equals("Video", true) || type.equals("MusicVideo", true) -> 16f / 9f
        else -> 2f / 3f
    }

fun interface ArtworkResolver {
    fun request(ref: ArtworkRef, widthPx: Int): ImageRequest?
}

internal fun LocalPlayableMedia.artworkUri(wide: Boolean): String? =
    if (wide) backdropUri ?: posterUri else posterUri ?: backdropUri

data class BrowseArtworkEnv(
    val resolver: ArtworkResolver? = null,
    val imageLoader: ImageLoader? = null,
    val offlineCopies: Map<String, LocalPlayableMedia> = emptyMap(),
)

val LocalBrowseArtwork: ProvidableCompositionLocal<BrowseArtworkEnv> = staticCompositionLocalOf { BrowseArtworkEnv() }

@Composable
fun rememberBrowseArtworkEnv(
    container: AppContainer, accountKey: String, downloads: DownloadSnapshot? = null,
): BrowseArtworkEnv {
    val route by container.auth.routeState.collectAsStateWithLifecycle()
    val resolver = remember(container, accountKey, route) {
        ArtworkResolver { ref, width -> container.artwork.request(accountKey, ref, width) }
    }
    val offline = downloads.takeIf { route.route == Route.OFFLINE }
    return remember(resolver, offline, accountKey) {
        val copies = offline?.completed.orEmpty()
            .filter { "${it.request.serverId}:${it.request.userId}" == accountKey }
            .mapNotNull { it.localMedia }.associateBy { it.itemId }
        BrowseArtworkEnv(resolver, container.imageLoader, copies)
    }
}

data class ItemDownloadState(
    val activeTransfer: ActiveTransfer? = null,
    val completedCopy: CompletedCopy? = null,
) {
    data class ActiveTransfer(
        val downloadId: String,
        val status: DownloadStatus,
        val progress: Float,
        val bytesDownloaded: Long,
        val estimatedBytes: Long,
        val error: String?,
    )

    data class CompletedCopy(val downloadId: String, val onDiskBytes: Long, val profileLabel: String)
}

private val transferPriority = compareBy<DownloadEntry>(
    { it.status == DownloadStatus.DOWNLOADING }, { it.createdAtMillis }, { it.id },
)

/** Select independently so that a replacement transfer never hides the playable copy. */
fun DownloadSnapshot.stateFor(itemId: String): ItemDownloadState {
    var transfer: DownloadEntry? = null
    var copy: DownloadEntry? = null
    for (entry in entries) {
        if (entry.item.id != itemId) continue
        when (entry.status) {
            DownloadStatus.COMPLETED -> if (copy == null || entry.createdAtMillis >= copy.createdAtMillis) copy = entry
            DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED, DownloadStatus.FAILED ->
                if (transfer == null || transferPriority.compare(entry, transfer) > 0) transfer = entry
            DownloadStatus.CANCELED -> Unit
        }
    }
    return ItemDownloadState(
        activeTransfer = transfer?.let {
            ItemDownloadState.ActiveTransfer(it.id, it.status, it.progress, it.bytesDownloaded, it.estimatedBytes, it.error)
        },
        completedCopy = copy?.let { ItemDownloadState.CompletedCopy(it.id, it.onDiskBytes, it.profile.label()) },
    )
}

fun DownloadSnapshot.hasLocalCopy(itemId: String): Boolean =
    entries.any { it.item.id == itemId && it.status == DownloadStatus.COMPLETED }

fun DownloadSnapshot.downloadedItemIds(): Set<String> = completed.mapTo(mutableSetOf()) { it.item.id }

fun QualityProfile.label(): String = profileLabel(this)

fun formatBytes(bytes: Long): String = downloadFormatBytes(bytes)

private const val TICKS_PER_MINUTE = 600_000_000L

fun formatRuntime(ticks: Long?): String? {
    if (ticks == null || ticks <= 0) return null
    val minutes = (ticks / TICKS_PER_MINUTE).coerceAtLeast(1)
    return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
}

fun formatRemaining(item: MediaItem): String? {
    val runtime = item.detailRuntime() ?: return null
    val position = item.userData.playbackPositionTicks
    if (item.userData.played || position <= 0 || position >= runtime) return null
    return formatRuntime(runtime - position)?.let { "$it left" }
}

internal fun AudioPosition.timeLeft(): String? =
    formatRuntime((durationMs - positionMs).coerceIn(0, Long.MAX_VALUE / 10_000) * 10_000)?.let { "$it left" }

internal fun MediaItem.isLongAudio(): Boolean = AudioPositionRepository.isEligible(this, durationMs)

internal fun MediaItem.browseProgress(position: AudioPosition?): Float? =
    position?.fraction ?: if (isLongAudio()) null else progressFraction()

fun MediaItem.progressFraction(): Float? {
    val runtime = runTimeTicks ?: return null
    val position = userData.playbackPositionTicks
    if (runtime <= 0 || position <= 0 || userData.played) return null
    return (position.toDouble() / runtime).coerceAtMost(1.0).toFloat()
}

data class BrowseActions(
    val app: AppRouteActions,
    val downloads: BrowseDownloadActions = NoOpBrowseDownloadActions,
) {
    fun onOpenDownloads() = app.onSelectRoute(AppRoute.DOWNLOADS)
    fun onOpenSettings() = app.onSelectRoute(AppRoute.SETTINGS)
}

enum class RoutePill { DIRECT, REMOTE, OFFLINE }

fun Route.toPill(): RoutePill = when (this) {
    Route.DIRECT -> RoutePill.DIRECT
    Route.REMOTE -> RoutePill.REMOTE
    Route.OFFLINE -> RoutePill.OFFLINE
}
