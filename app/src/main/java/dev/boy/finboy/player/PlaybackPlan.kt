package dev.boy.finboy.player

import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.LocalPlayableMedia
import dev.boy.finboy.core.data.PendingPlaybackEvent
import java.io.File
import java.io.IOException
import java.net.URI

internal enum class PlaybackSourceKind { LOCAL_HLS, LOCAL_FILE, REMOTE_DIRECT, REMOTE_HLS, REMOTE_PROGRESSIVE }

internal data class SidecarSubtitle(
    val id: String, val uri: String, val label: String, val language: String?,
    val mimeType: String, val streamIndex: Int?, val isDefault: Boolean,
)

internal data class PlaybackPlan(
    val item: MediaItem, val kind: PlaybackSourceKind, val uri: String, val accountKey: String,
    val isOffline: Boolean = kind == PlaybackSourceKind.LOCAL_HLS || kind == PlaybackSourceKind.LOCAL_FILE,
    val isAudio: Boolean = item.isAudio, val playSessionId: String? = null, val mediaSourceId: String? = null,
    val playMethod: String = "DirectPlay", val sidecarSubtitles: List<SidecarSubtitle> = emptyList(),
    val audioOptions: List<TrackOption> = emptyList(), val subtitleOptions: List<TrackOption> = emptyList(),
    val selectedAudioIndex: Int? = null, val selectedSubtitleIndex: Int? = null, val burnedInSubtitle: Boolean = false,
    val quality: StreamQuality = StreamQuality.AUTO, val qualityDetail: String = "Direct play",
    val baseUrl: String? = null, val artworkUri: String? = null,
    val mediaStreams: List<dev.boy.finboy.core.api.MediaStream> = emptyList(),
)

internal val PlaybackPlan.selectedSidecar get() = sidecarSubtitles.firstOrNull {
    !burnedInSubtitle && selectedSubtitleIndex != null && it.streamIndex == selectedSubtitleIndex
}

internal fun MediaItem.playerSubtitle(next: Boolean = false): String? {
    if (!type.equals("Episode", true)) return productionYear?.toString()
    val number = listOfNotNull(parentIndexNumber?.let { "S$it" }, indexNumber?.let { "E$it" }).joinToString(" ")
    val parts = listOfNotNull(seriesName?.takeIf { it.isNotBlank() }, number.ifEmpty { null })
    return (if (next) parts.reversed() else parts).joinToString(" · ").ifEmpty { null }
}

internal class PlaybackUnavailableException(val userMessage: String) : IOException(userMessage)
internal const val OFFLINE_MESSAGE = "You're offline and this title isn't downloaded."
internal const val REFUSED_MESSAGE = "The server couldn't provide a playable version of this title."

internal fun localFile(path: String): File? {
    val file = if (path.startsWith("file:", true)) runCatching { File(URI(path)) }.getOrNull() else File(path)
    return file?.takeIf { it.isAbsolute && it.isFile && it.length() > 0 }
}
internal fun LocalPlayableMedia.playableFile() = localFile(uri)

/** The immutable bundle may predate an offline watch. The durable queue is already in memory. */
internal fun MediaItem.withPendingProgress(owner: String, pending: List<PendingPlaybackEvent>): MediaItem {
    val events = pending.filter { it.accountKey == owner && it.itemId == id && it.terminalStatusCode == null }
    val latest = events.lastOrNull() ?: return this
    return copy(userData = userData.copy(playbackPositionTicks = if (latest.completed) 0 else latest.positionTicks,
        played = userData.played || events.any { it.completed }))
}

internal fun resumePosition(item: MediaItem): Long {
    val position = item.userData.playbackPositionTicks / 10_000
    return position.takeIf { it >= 5000 && (item.durationMs <= 0 || it <= item.durationMs * 0.95) } ?: 0L
}
internal fun boundedPosition(position: Long, duration: Long) =
    position.coerceIn(0L, duration.takeIf { it > 0 } ?: Long.MAX_VALUE)

