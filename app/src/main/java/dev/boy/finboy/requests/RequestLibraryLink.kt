package dev.boy.finboy.requests

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private val jellyfinGuid = Regex("(?i)([a-f0-9]{32}|[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})")

internal data class RequestLibraryTarget(val id: String, val tmdbId: Int, val type: RequestMediaType) {
    private val compactId = id.takeIf(jellyfinGuid::matches)?.replace("-", "")?.lowercase()

    val cacheIds: List<String> = compactId?.let { hex ->
        val dashed = "${hex.take(8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.drop(20)}"
        listOf(id, hex, dashed).distinct()
    } ?: listOf(id)

    fun matches(item: MediaItem?): Boolean {
        val expectedType = if (type == RequestMediaType.MOVIE) "Movie" else "Series"
        if (item == null || !item.type.equals(expectedType, ignoreCase = true)) return false
        if (id != item.id && (compactId == null || !jellyfinGuid.matches(item.id) ||
                !item.id.replace("-", "").equals(compactId, ignoreCase = true))) return false
        val tmdb = item.providerIds.entries.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }?.value
        return tmdb == null || tmdb == tmdbId.toString()
    }
}

private val MediaAvailability.hasContent: Boolean
    get() = this == MediaAvailability.AVAILABLE || this == MediaAvailability.PARTIALLY_AVAILABLE

internal fun RequestMediaDetail.libraryCandidate(): String? = jellyfinMediaId?.takeIf {
    it.isNotBlank() && availability != MediaAvailability.BLACKLISTED && availability != MediaAvailability.DELETED &&
        (availability.hasContent || seasons.any { season -> season.availability.hasContent })
}

internal fun RequestMediaDetail.libraryTarget(): RequestLibraryTarget? =
    libraryCandidate()?.let { RequestLibraryTarget(it, tmdbId, mediaType) }

internal fun UserRequestEntry.libraryTarget(): RequestLibraryTarget? =
    jellyfinMediaId?.takeIf { it.isNotBlank() && mediaAvailability.hasContent }
        ?.let { RequestLibraryTarget(it, tmdbId, mediaType) }

private fun cachedLibraryItem(container: AppContainer, target: RequestLibraryTarget): Flow<MediaItem?> =
    if (target.type == RequestMediaType.TV) {
        combine(target.cacheIds.map(container.library::observeItem)) { items -> items.firstOrNull(target::matches) }
    } else {
        container.downloads.snapshot
            .map { snapshot -> snapshot.entries.filter { it.status == DownloadStatus.COMPLETED && target.matches(it.item) } }
            .distinctUntilChanged()
            .map { copies -> copies.firstNotNullOfOrNull { container.downloads.localPlayableFor(it.item.id)?.item } }
            .flowOn(Dispatchers.IO)
    }

@Composable
internal fun verifiedLibraryId(container: AppContainer, owner: String, target: RequestLibraryTarget?): String? {
    val route by container.auth.routeState.collectAsStateWithLifecycle()
    var verified by remember(container, owner, target, route) { mutableStateOf<String?>(null) }
    LaunchedEffect(container, owner, target, route) {
        if (target == null || container.auth.session.value?.accountKey != owner) return@LaunchedEffect
        cachedLibraryItem(container, target).map { it?.takeIf(target::matches)?.id }.distinctUntilChanged().collectLatest { localId ->
            verified = null
            val resolved = localId ?: try {
                container.auth.credentialsFor(owner)?.let { credentials ->
                    container.api.item(credentials, target.id).takeIf(target::matches)?.id
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            if (container.auth.session.value?.accountKey == owner) verified = resolved
        }
    }
    return verified
}

@Composable
internal fun HistoryLibraryLink(container: AppContainer, owner: String, entry: UserRequestEntry, actions: AppRouteActions) {
    val target = remember(entry.jellyfinMediaId, entry.tmdbId, entry.mediaType, entry.mediaAvailability) { entry.libraryTarget() } ?: return
    val id = verifiedLibraryId(container, owner, target) ?: return
    val label = if (target.type == RequestMediaType.MOVIE) "Play ${entry.title}" else "Open ${entry.title}"
    LibraryAction(
        type = target.type,
        onOpen = {
            if (container.auth.session.value?.accountKey == owner) {
                if (target.type == RequestMediaType.MOVIE) actions.onPlayVideo(id, null)
                else actions.onOpenItem(id)
            }
        },
        modifier = Modifier.semantics { contentDescription = label },
    )
}
