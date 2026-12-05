package dev.boy.finboy.core.data

import dev.boy.finboy.core.api.MediaItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** Shared value type; downloads.engine owns planning and execution, not this public contract. */
@Serializable
enum class QualityProfile(
    val maxWidth: Int?, val maxHeight: Int?, val hevcVideoBps: Int, val h264VideoBps: Int,
    val audioBps: Int, val isAudio: Boolean = false, val isOriginal: Boolean = false,
) {
    MICRO(640, 360, 500_000, 750_000, 64_000),
    COMPACT(854, 480, 850_000, 1_200_000, 96_000),
    BALANCED(1280, 720, 1_500_000, 2_200_000, 128_000),
    HIGH(1920, 1080, 3_000_000, 4_500_000, 160_000),
    ORIGINAL(null, null, 0, 0, 0, isOriginal = true),
    COMPACT_AUDIO(null, null, 0, 0, 96_000, isAudio = true),
    BALANCED_AUDIO(null, null, 0, 0, 160_000, isAudio = true),
    ORIGINAL_AUDIO(null, null, 0, 0, 0, isAudio = true, isOriginal = true),
}

@Serializable enum class TransferMode { DIRECT, DIRECT_NO_BLOAT, HLS, AUDIO }
@Serializable enum class DownloadStatus { QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELED }

@Serializable
data class DownloadRequest(
    val item: MediaItem,
    val profile: QualityProfile = if (item.isAudio) QualityProfile.COMPACT_AUDIO else QualityProfile.COMPACT,
    val serverId: String = item.serverId.orEmpty(),
    val userId: String? = null,
    val mediaSourceId: String? = null,
    val selectedAudioStreamIndex: Int? = null,
    val selectedSubtitleStreamIndices: List<Int> = emptyList(),
    val burnInBitmapSubtitles: Boolean = false,
)

@Serializable
data class DownloadEstimate(
    val estimatedBytes: Long = 0,
    val minEstimatedBytes: Long = estimatedBytes,
    val maxEstimatedBytes: Long = estimatedBytes,
    val originalBytes: Long? = null,
    val freeBytesAfter: Long? = null,
    val transferMode: TransferMode = TransferMode.HLS,
    val fitsStorage: Boolean = true,
    val fitsBudget: Boolean = true,
    val available: Boolean = true,
)

@Serializable
data class LocalSubtitle(val path: String, val language: String? = null, val label: String? = null, val streamIndex: Int? = null, val mimeType: String = "text/vtt", val isDefault: Boolean = false)

@Serializable
data class LocalPlayableMedia(
    val itemId: String, val serverId: String, val uri: String, val item: MediaItem,
    val subtitles: List<LocalSubtitle> = emptyList(), val mimeType: String? = null,
    val isAudio: Boolean = item.isAudio, val mediaSourceId: String? = null,
    val posterUri: String? = null, val backdropUri: String? = null,
    val downloadId: String? = null,
)

@Serializable
data class DownloadEntry(
    val id: String, val request: DownloadRequest,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val bytesDownloaded: Long = 0, val estimatedBytes: Long = 0, val onDiskBytes: Long = 0,
    val bytesPerSecond: Long = 0, val completedSegments: Int = 0, val totalSegments: Int = 0,
    val transferMode: TransferMode = TransferMode.HLS,
    val codec: String? = null, val width: Int? = null, val height: Int? = null,
    val error: String? = null, val localMedia: LocalPlayableMedia? = null,
    val createdAtMillis: Long = 0, val completedAtMillis: Long? = null, val watchedAtMillis: Long? = null,
    val lastRetryReason: String? = null,
) {
    val item: MediaItem get() = request.item
    val profile: QualityProfile get() = request.profile
    val hasBurnedInSubtitles: Boolean get() = status == DownloadStatus.COMPLETED &&
        transferMode == TransferMode.HLS && request.burnInBitmapSubtitles
    val progress: Float get() = when {
        status == DownloadStatus.COMPLETED -> 1f
        totalSegments > 0 -> (completedSegments.toFloat() / totalSegments).coerceIn(0f, 1f)
        estimatedBytes > 0 -> (bytesDownloaded.toFloat() / estimatedBytes).coerceIn(0f, 1f)
        else -> 0f
    }
}

@Serializable
data class DownloadSnapshot(
    val entries: List<DownloadEntry> = emptyList(), val totalFinboyBytes: Long = 0,
    val deviceFreeBytes: Long = 0, val deviceTotalBytes: Long = 0,
    val storageCapBytes: Long? = null, val isOverStorageCap: Boolean = false,
    @Transient val preparingDownloadId: String? = null,
) {
    /** Latest completed video transcode for the visible account. Direct copies cannot establish server capability. */
    val lastServedVideoCodec: String? get() = entries.asSequence()
        .filter { it.status == DownloadStatus.COMPLETED && it.transferMode == TransferMode.HLS && it.codec != null }
        .maxByOrNull { it.completedAtMillis ?: it.createdAtMillis }?.codec
    val active: List<DownloadEntry> get() = entries.filter { it.status == DownloadStatus.DOWNLOADING }
    val queued: List<DownloadEntry> get() = entries.filter { it.status == DownloadStatus.QUEUED }
    val paused: List<DownloadEntry> get() = entries.filter { it.status == DownloadStatus.PAUSED }
    val failed: List<DownloadEntry> get() = entries.filter { it.status == DownloadStatus.FAILED }
    val completed: List<DownloadEntry> get() = entries.filter { it.status == DownloadStatus.COMPLETED }
}

interface DownloadManager {
    val snapshot: StateFlow<DownloadSnapshot>
    suspend fun estimate(item: MediaItem, profile: QualityProfile): DownloadEstimate
    suspend fun enqueue(request: DownloadRequest): String
    suspend fun enqueueBatch(requests: List<DownloadRequest>): List<String>
    suspend fun pause(id: String)
    suspend fun resume(id: String)
    suspend fun cancel(id: String)
    suspend fun delete(id: String)
    suspend fun deleteWatched()
    /** Returns the newest valid completed copy for the active account, if available. */
    fun localPlayableFor(itemId: String): LocalPlayableMedia?
    suspend fun localPlayableForPlayback(itemId: String): LocalPlayableMedia? = localPlayableFor(itemId)
    /** Returns the named completed copy for the active account, if available. */
    fun localPlayableByDownloadId(downloadId: String): LocalPlayableMedia? = null
}

/** Stand-in reports unavailable estimates and never claims a transfer has been scheduled. */
class NoOpDownloadManager : DownloadManager {
    override val snapshot: StateFlow<DownloadSnapshot> = MutableStateFlow(DownloadSnapshot()).asStateFlow()
    override suspend fun estimate(item: MediaItem, profile: QualityProfile) = DownloadEstimate(available = false)
    override suspend fun enqueue(request: DownloadRequest): String = ""
    override suspend fun enqueueBatch(requests: List<DownloadRequest>): List<String> = emptyList()
    override suspend fun pause(id: String) = Unit
    override suspend fun resume(id: String) = Unit
    override suspend fun cancel(id: String) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun deleteWatched() = Unit
    override fun localPlayableFor(itemId: String): LocalPlayableMedia? = null
}

data class AudioNowPlaying(
    val item: MediaItem, val isPlaying: Boolean = false, val positionMs: Long = 0,
    val durationMs: Long = item.durationMs, val isOffline: Boolean = false,
    val artworkUri: String? = null, val sleepTimerEndsAtMillis: Long? = null,
)

/** Track and download choices for a video launch. A null index follows the default. A subtitle index of -1 turns subtitles off. */
data class VideoTrackSelection(
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null,
    val downloadId: String? = null,
    val localOnly: Boolean = false,
) {
    // Keep carrying the media source for existing detail-page launches.
    var mediaSourceId: String? = null
        internal set

    constructor(mediaSourceId: String?, audioStreamIndex: Int? = null, subtitleStreamIndex: Int? = null) :
        this(audioStreamIndex, subtitleStreamIndex) {
        this.mediaSourceId = mediaSourceId
    }
}

interface PlaybackController {
    val nowPlayingAudio: StateFlow<AudioNowPlaying?>
    /** User-facing playback failures such as an audio start that failed. Default: none. */
    val playbackErrors: Flow<String> get() = emptyFlow()
    fun openVideo(itemId: String, startPositionMs: Long? = null)
    /** Additive overload; the default ignores the selection. */
    fun openVideo(itemId: String, startPositionMs: Long?, selection: VideoTrackSelection?) = openVideo(itemId, startPositionMs)
    fun playAudio(itemId: String)
    /** Null resumes automatically. Zero clears the saved position and starts from the beginning. */
    fun playAudio(itemId: String, startPositionMs: Long?) = playAudio(itemId)
    fun toggleAudioPlayPause()
    fun stopAudio()
}

class NoOpPlaybackController : PlaybackController {
    override val nowPlayingAudio: StateFlow<AudioNowPlaying?> = MutableStateFlow<AudioNowPlaying?>(null).asStateFlow()
    override fun openVideo(itemId: String, startPositionMs: Long?) = Unit
    override fun playAudio(itemId: String) = Unit
    override fun toggleAudioPlayPause() = Unit
    override fun stopAudio() = Unit
}
