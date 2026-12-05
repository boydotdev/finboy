package dev.boy.finboy.browse

import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.data.AudioPosition
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.downloads.ui.nextUnwatched
import dev.boy.finboy.player.playbackTime
import kotlin.math.roundToInt

data class ItemDetailUiState(
    val item: MediaItem? = null,
    val isLoading: Boolean = false,
    val isOffline: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    val isUpdatingUserData: Boolean = false,
    val audioIndex: Int? = null,
    val subtitleIndex: Int? = null,
    val seasons: List<MediaItem> = emptyList(),
    val selectedSeasonId: String? = null,
    val episodesBySeason: Map<String, List<MediaItem>> = emptyMap(),
    val isLoadingSeasons: Boolean = false,
    val seasonsError: String? = null,
    val episodeErrors: Map<String, String> = emptyMap(),
    val similar: List<MediaItem> = emptyList(),
    val downloads: Map<String, ItemDownloadState> = emptyMap(),
    val localPlayableIds: Set<String> = emptySet(),
    val resolvingNextBatch: Boolean = false,
    val nextBatchError: String? = null,
    val localHeroUri: String? = null,
    val hasTrailer: Boolean = false,
    val isLoadingTrailer: Boolean = false,
    val audioPosition: AudioPosition? = null,
)

data class ItemDetailCallbacks(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onDismissMessage: () -> Unit = {},
    val onOpenItem: (String) -> Unit = {},
    val onPlayVideo: (String, Long?) -> Unit = { _, _ -> },
    val onPlayAudio: (String) -> Unit = {},
    val onTogglePlayed: (Boolean) -> Unit = {},
    val onToggleFavorite: (Boolean) -> Unit = {},
    val onSelectAudio: (Int) -> Unit = {},
    val onSelectSubtitle: (Int?) -> Unit = {},
    val onSelectSeason: (String) -> Unit = {},
    val downloads: BrowseDownloadActions = NoOpBrowseDownloadActions,
    val onNextUnwatchedBatch: () -> Unit = {},
    val onPlayTrailer: () -> Unit = {},
    val onStartAudioOver: (String) -> Unit = {},
)

internal enum class DetailVariant { MOVIE, SERIES, EPISODE, YT, AUDIO, GENERIC }

internal fun MediaItem.detailVariant(): DetailVariant = when {
    type.equals("Movie", true) -> DetailVariant.MOVIE
    type.equals("Series", true) -> DetailVariant.SERIES
    type.equals("Episode", true) -> DetailVariant.EPISODE
    isAudio -> DetailVariant.AUDIO
    isHomeVideo(emptySet()) && !isFolder -> DetailVariant.YT
    else -> DetailVariant.GENERIC
}

internal fun MediaItem.canPlayInDetail(): Boolean {
    if (isFolder || type.lowercase() in setOf("musicalbum", "series", "season", "boxset")) return false
    return isAudio || mediaType.equals("Video", true) ||
        detailVariant() in setOf(DetailVariant.MOVIE, DetailVariant.EPISODE, DetailVariant.YT)
}

internal fun MediaItem.detailStreams(): List<MediaStream> =
    mediaSources.firstOrNull()?.mediaStreams?.ifEmpty { mediaStreams } ?: mediaStreams

internal fun MediaItem.detailRuntime(): Long? =
    runTimeTicks?.takeIf { it > 0 } ?: mediaSources.firstOrNull()?.runTimeTicks

internal fun MediaItem.technicalChips(): List<String> {
    val source = mediaSources.firstOrNull()
    val streams = detailStreams()
    val video = streams.firstOrNull { it.type.equals("Video", true) }
    val audioTracks = streams.filter { it.type.equals("Audio", true) }
    val audio = audioTracks.firstOrNull { it.index == source?.defaultAudioStreamIndex }
        ?: audioTracks.firstOrNull { it.isDefault }
        ?: audioTracks.firstOrNull()
    return buildList {
        if (video != null) {
            val h = video.height ?: 0
            val w = video.width ?: 0
            when {
                w >= 7600 || h >= 4320 -> add("8K")
                w >= 3800 || h >= 2160 -> add("4K")
                h >= 1440 -> add("1440p")
                w >= 1900 || h >= 1080 -> add("1080p")
                w >= 1280 || h >= 720 -> add("720p")
                h > 0 -> add("${h}p")
            }
            video.codec?.takeIf { it.isNotBlank() }?.let { codec ->
                add(when (codec.lowercase()) {
                    "h265", "hevc", "hev1", "hvc1" -> "HEVC"
                    "h264", "avc", "avc1" -> "H.264"
                    "vc1", "vc-1", "wmv3" -> "VC-1"
                    else -> codec.uppercase()
                })
            }
        }
        when (audio?.channels) {
            1 -> add("Mono")
            2 -> add("Stereo")
            6 -> add("5.1")
            8 -> add("7.1")
            else -> audio?.channelLayout?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
        if (video != null && (video.videoRange.equals("HDR", true) ||
                video.videoRangeType?.uppercase()?.let { "HDR" in it || it in setOf("DOVI", "DV", "HLG", "DOLBYVISION") } == true)) {
            add("HDR")
        }
        if (isAudio) {
            (source?.bitrate?.takeIf { it > 0 } ?: audio?.bitRate)
                ?.takeIf { it > 0 }?.let { add("${(it / 1000.0).roundToInt()} kbps") }
        }
        (source?.sizeBytes?.takeIf { it > 0 } ?: sizeBytes)
            ?.takeIf { it > 0 }?.let { add(formatBytes(it)) }
    }
}

internal fun MediaItem.episodeContext(): String? {
    val position = listOfNotNull(parentIndexNumber?.let { "S$it" }, indexNumber?.let { "E$it" }).joinToString("")
    return listOfNotNull(seriesName?.takeIf { it.isNotBlank() }, position.ifBlank { null })
        .joinToString(" · ").ifBlank { null }
}

internal data class DetailPlay(val label: String, val startMs: Long?)

internal fun MediaItem.detailPlay(offlineReady: Boolean, audioPosition: AudioPosition? = null): DetailPlay {
    if (isAudio) {
        val verb = if (audioPosition != null) "Resume" else "Play"
        val gate = if (offlineReady) "$verb offline" else verb
        val label = audioPosition?.let { "$gate ${playbackTime(it.positionMs)}" } ?: gate
        return DetailPlay(label, null)
    }
    val runtime = detailRuntime()?.takeIf { it > 0 }
    val position = userData.playbackPositionTicks
    val startMs = when {
        userData.played -> 0L
        position <= 0 -> null
        position < 50_000_000L || (runtime != null && position > runtime * 0.95) -> 0L
        else -> position / 10_000L
    }
    val verb = if (startMs != null && startMs > 0) "Resume" else "Play"
    val label = if (offlineReady) "$verb offline" else verb
    val remaining = if (startMs != null && startMs > 0 && runtime != null) formatRuntime(runtime - position) else null
    return DetailPlay(if (remaining == null) label else "$label · $remaining left", startMs)
}

internal fun ItemDetailUiState.downloadState(itemId: String): ItemDownloadState =
    downloads[itemId] ?: ItemDownloadState()

internal fun ItemDetailUiState.hasLocalCopy(itemId: String): Boolean =
    itemId in localPlayableIds || downloadState(itemId).completedCopy != null

internal fun orderedSeasons(seasons: List<MediaItem>): List<MediaItem> =
    seasons.distinctBy(MediaItem::id).sortedBy { it.indexNumber ?: Int.MAX_VALUE }

internal fun orderedEpisodes(episodes: List<MediaItem>): List<MediaItem> =
    episodes.distinctBy(MediaItem::id).sortedBy { it.indexNumber ?: Int.MAX_VALUE }

internal fun nextUnwatchedEpisode(episodes: List<MediaItem>): MediaItem? =
    episodes.firstOrNull { it.id.isNotBlank() && it.detailVariant() == DetailVariant.EPISODE && !it.isFolder && !it.userData.played }

internal fun defaultDetailSeason(
    seasons: List<MediaItem>,
    episodesBySeason: Map<String, List<MediaItem>>,
): String? = seasons.firstOrNull { nextUnwatchedEpisode(episodesBySeason[it.id].orEmpty()) != null }?.id
    ?: seasons.firstOrNull()?.id

internal data class DetailDownloadPresentation(
    val label: String,
    val action: DownloadAction? = null,
    val progress: Float? = null,
)

internal fun ItemDownloadState.presentation(): DetailDownloadPresentation {
    val transfer = activeTransfer
    val progress = transfer?.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val percent = (progress * 100).roundToInt()
    return when (transfer?.status) {
        DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> DetailDownloadPresentation("$percent%", DownloadAction.PAUSE, progress)
        DownloadStatus.PAUSED -> DetailDownloadPresentation("Paused · $percent%", DownloadAction.RESUME, progress)
        DownloadStatus.FAILED -> DetailDownloadPresentation("Retry", DownloadAction.RESUME)
        else -> DetailDownloadPresentation(completedCopy?.let { "Downloaded · ${formatBytes(it.onDiskBytes)}" } ?: "Download")
    }
}

/** Only read another season if the preceding seasons cannot fill N5's batch. */
internal suspend fun resolveNextBatch(
    seasons: List<MediaItem>,
    snapshot: () -> DownloadSnapshot,
    episodes: suspend (MediaItem) -> List<MediaItem>,
): List<MediaItem> {
    val read = mutableListOf<MediaItem>()
    var candidates = emptyList<MediaItem>()
    for (season in orderedSeasons(seasons)) {
        read += episodes(season)
        candidates = nextUnwatched(read, 3, snapshot())
        if (candidates.size == 3) break
    }
    return candidates
}

internal data class UserDataMutation(val favorite: Boolean, val value: Boolean)

/** A successful write may precede its observable cache update. Track each field independently. */
internal data class DetailUserEdits(
    val played: Boolean? = null,
    val favorite: Boolean? = null,
    val inFlight: UserDataMutation? = null,
    private val echoedDuringWrite: Boolean = false,
) {
    fun begin(change: UserDataMutation): DetailUserEdits =
        if (inFlight == null) copy(inFlight = change) else this

    fun succeeded(): DetailUserEdits {
        val change = inFlight ?: return this
        val awaitingEcho = change.value.takeUnless { echoedDuringWrite }
        val saved = if (change.favorite) copy(favorite = awaitingEcho) else copy(played = awaitingEcho)
        return saved.copy(inFlight = null, echoedDuringWrite = false)
    }

    fun failed(): DetailUserEdits = copy(inFlight = null, echoedDuringWrite = false)

    fun observe(item: MediaItem?): DetailUserEdits {
        val data = item?.userData ?: return copy(echoedDuringWrite = false)
        return copy(
            played = played?.takeUnless { it == data.played },
            favorite = favorite?.takeUnless { it == data.isFavorite },
            echoedDuringWrite = inFlight?.let { (if (it.favorite) data.isFavorite else data.played) == it.value } == true,
        )
    }

    fun applyTo(item: MediaItem): MediaItem {
        val watched = inFlight?.takeUnless { it.favorite }?.value ?: played ?: item.userData.played
        val liked = inFlight?.takeIf { it.favorite }?.value ?: favorite ?: item.userData.isFavorite
        return item.copy(userData = item.userData.copy(played = watched, isFavorite = liked))
    }
}
