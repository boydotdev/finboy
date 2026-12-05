package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.data.primaryArtwork
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.core.api.ApiCredentials
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.JellyfinApiException
import dev.boy.finboy.core.api.MediaHttpRequest
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.api.PlaybackInfoRequest
import dev.boy.finboy.core.api.PlaybackProfileBuilder
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.LocalPlayableMedia
import dev.boy.finboy.core.data.LocalSubtitle
import dev.boy.finboy.core.data.TransferMode
import dev.boy.finboy.core.data.offlineMetadata
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl

internal class DownloadRouteUnavailable : IOException("Download account or route unavailable")

class EngineTransfer internal constructor(
    private val api: JellyfinApi,
    private val credentialsFor: (String) -> ApiCredentials?,
) {
    constructor(container: AppContainer) : this(container.api, container.auth::credentialsFor)

    suspend fun run(entry: DownloadEntry, folder: File, onProgress: suspend (DownloadEntry) -> Unit): DownloadEntry =
        withContext(Dispatchers.IO) {
            val request = entry.request
            require(request.serverId.isNotBlank() && !request.userId.isNullOrBlank()) { "Missing download owner" }
            require(request.item.serverId.isNullOrBlank() || request.item.serverId == request.serverId) { "Download server mismatch" }
            val owner = "${request.serverId}:${request.userId}"
            val phase = DownloadTransferPhase()
            val credentials = credentialsFor(owner) ?: throw DownloadRouteUnavailable().also(phase::logTransient)
            require(credentials.userId == request.userId) { "Download account mismatch" }
            val http = TransferHttp(api, credentials, phase) {
                if (credentialsFor(owner) != credentials) throw DownloadRouteUnavailable()
            }
            folder.makeDirectory()
            recoverEncodingSessions(folder, api) { credentials }
            val progress = TransferProgress(entry.copy(status = DownloadStatus.DOWNLOADING, error = null,
                bytesPerSecond = 0L, localMedia = null), folder, http.checkOwner, onProgress)
            val sessions = EncodingSessions(folder, api, credentials, progress)
            val result = try {
                transfer(http, progress, folder, sessions)
            } catch (failure: IOException) {
                phase.logTransient(failure)
                throw failure
            } finally {
                withContext(NonCancellable) { sessions.finish() }
            }
            result.copy(onDiskBytes = progress.diskBytes)
        }

    private suspend fun transfer(http: TransferHttp, progress: TransferProgress, folder: File, sessions: EncodingSessions): DownloadEntry {
        var request = progress.entry.request
        val c = http.credentials
        var item = request.item
        fun selected(): MediaSourceInfo? = if (request.mediaSourceId == null) item.mediaSources.firstOrNull()
            else item.mediaSources.firstOrNull { it.id == request.mediaSourceId }
        var source = selected()
        val planned = DownloadPlanner.estimate(request)
        require(!request.burnInBitmapSubtitles || !request.mediaSourceId.isNullOrBlank()) { "Burn-in requires a selected source" }
        val needsSource = source?.id.isNullOrBlank() && (planned.transferMode == TransferMode.HLS ||
            request.mediaSourceId != null || request.selectedSubtitleStreamIndices.isNotEmpty())
        val needsTracks = request.selectedSubtitleStreamIndices.isNotEmpty() && source?.mediaStreams.isNullOrEmpty() && item.mediaStreams.isEmpty()
        if (needsSource || needsTracks) {
            http.phase.begin("playback-info")
            http.checkOwner()
            val info = api.playbackInfo(c, item.id, PlaybackInfoRequest(isPlayback = false, autoOpenLiveStream = false))
            info.playSessionId?.takeIf(String::isNotBlank)?.let { sessions.add(it) }
            item = item.copy(mediaSources = info.mediaSources)
            source = selected() ?: throw IOException("Selected media source is unavailable")
            require(source.id.isNotBlank()) { "Missing media source ID" }
        }
        val original = source ?: MediaSourceInfo(id = item.id, container = item.container, sizeBytes = item.sizeBytes, mediaStreams = item.mediaStreams)
        request = request.copy(item = item.offlineMetadata(), mediaSourceId = original.id)
        val streams = original.mediaStreams.ifEmpty {
            if (item.mediaSources.firstOrNull()?.id == original.id || item.mediaSources.isEmpty()) item.mediaStreams else emptyList()
        }
        val selectedSubs = request.selectedSubtitleStreamIndices.distinct().map { index ->
            streams.firstOrNull { it.type.equals("Subtitle", true) && it.index == index }
                ?: throw IOException("Selected subtitle is unavailable")
        }
        val bitmap = if (request.burnInBitmapSubtitles) selectedSubs.singleOrNull {
            !it.isTextSubtitle && it.codec?.lowercase() in bitmapCodecs
        } ?: throw IOException("Burn-in requires one selected bitmap subtitle") else null
        val estimate = if (source == null) planned else DownloadPlanner.estimate(request)
        var mode = estimate.transferMode
        require(bitmap == null || mode == TransferMode.HLS) { "Burn-in requires video transcoding" }
        progress.entry = progress.entry.copy(request = request, transferMode = mode, estimatedBytes = estimate.estimatedBytes)
        progress.report()
        val hls = HlsSegmentDownloader(http, progress)
        val playlist = if (mode == TransferMode.HLS) prepareVideo(http, hls, progress, original.id, bitmap?.index, sessions) else null
        mode = progress.entry.transferMode
        val video = streams.firstOrNull { it.type.equals("Video", true) }
        val audio = streams.firstOrNull { it.type.equals("Audio", true) && it.index == request.selectedAudioStreamIndex }
            ?: streams.firstOrNull { it.type.equals("Audio", true) }
        val identity = listOf(request.serverId, request.userId, item.id, original.id, original.eTag, original.sizeBytes,
            request.profile, request.selectedAudioStreamIndex, bitmap?.index, mode).joinToString("|")
        val local: File
        val mime: String?
        when (mode) {
            TransferMode.HLS -> {
                val final = playlist ?: throw IOException("Missing download playlist")
                val size = DownloadPlanner.estimate(request, final.codec?.let { it == "hevc" })
                progress.entry = progress.entry.copy(codec = final.codec, width = final.width, height = final.height,
                    estimatedBytes = size.estimatedBytes)
                pruneOtherMode(folder, progress, hls = true)
                local = hls.download(final, File(folder, "hls"), identity)
                mime = "application/x-mpegURL"
            }
            else -> {
                val encodeAudio = mode == TransferMode.AUDIO
                val extension = if (encodeAudio) "m4a" else fileExtension(original.container ?: item.container, item.isAudio)
                val url = if (encodeAudio) {
                    val id = UUID.randomUUID().toString().also { sessions.add(it) }
                    api.audioStreamUrl(c, item.id, request.profile.audioBps, universal = false).newBuilder()
                        .addQueryParameter("PlaySessionId", id).addQueryParameter("MediaSourceId", original.id).apply {
                            request.selectedAudioStreamIndex?.let { addQueryParameter("AudioStreamIndex", it.toString()) }
                        }.build()
                } else if (item.mediaSources.isNotEmpty() && original.id != item.mediaSources.first().id) {
                    // /Items/{id}/Download addresses the default file only. Static stream selects an alternate version.
                    require(item.id.isNotBlank() && item.id !in setOf(".", "..") && item.id.none { it in "/\\?#" }) { "Invalid item ID" }
                    api.url(c.baseUrl, if (item.isAudio) "Audio" else "Videos").newBuilder()
                        .addPathSegment(item.id).addPathSegment("stream").addQueryParameter("Static", "true")
                        .addQueryParameter("MediaSourceId", original.id).build()
                } else api.downloadUrl(c, item.id)
                val expected = if (encodeAudio) null else original.sizeBytes?.takeIf { it > 0 }
                    ?: item.sizeBytes?.takeIf { it > 0 && (item.mediaSources.isEmpty() || item.mediaSources.first().id == original.id) }
                progress.entry = progress.entry.copy(codec = if (encodeAudio) "aac" else (video ?: audio)?.codec,
                    width = video?.width, height = video?.height)
                pruneOtherMode(folder, progress, hls = false)
                progress.entry = progress.entry.copy(completedSegments = 0, totalSegments = 0)
                val mediaRequest = if (encodeAudio) MediaHttpRequest.TRANSCODED else MediaHttpRequest.STATIC
                local = DirectFileDownloader(http, progress).download(url, File(folder, "media.$extension"), identity, expected, mediaRequest)
                mime = when (extension) {
                    "mp4", "m4v" -> if (item.isAudio) "audio/mp4" else "video/mp4"
                    "m4a" -> "audio/mp4"
                    "mp3" -> "audio/mpeg"
                    "mkv" -> "video/x-matroska"
                    "webm" -> if (item.isAudio) "audio/webm" else "video/webm"
                    else -> null
                }
            }
        }
        val subtitles = sidecars(http, folder, progress, request, original.id, selectedSubs)
        artwork(http, folder, progress, item)
        val metadata = request.item
        progress.save(File(folder, "meta.json"), api.json.encodeToString(metadata).toByteArray())
        progress.report()
        val media = LocalPlayableMedia(item.id, request.serverId, local.toURI().toASCIIString(), metadata, subtitles, mime,
            mediaSourceId = original.id,
            posterUri = File(folder, "poster.jpg").takeIf(File::isFile)?.toURI()?.toASCIIString(),
            backdropUri = File(folder, "backdrop.jpg").takeIf(File::isFile)?.toURI()?.toASCIIString())
        return progress.entry.copy(status = DownloadStatus.COMPLETED, completedAtMillis = System.currentTimeMillis(),
            bytesPerSecond = 0, localMedia = media, lastRetryReason = null)
    }

    private suspend fun prepareVideo(
        http: TransferHttp, hls: HlsSegmentDownloader, progress: TransferProgress, sourceId: String,
        bitmapIndex: Int?, sessions: EncodingSessions,
    ): HlsPlaylist? {
        val request = progress.entry.request
        val c = http.credentials
        suspend fun negotiate(hevc: Boolean?): Pair<HttpUrl, String> {
            http.phase.begin("playback-info")
            http.checkOwner()
            val query = PlaybackProfileBuilder.downloadRequest(request.profile, sourceId, request.selectedAudioStreamIndex,
                bitmapIndex, bitmapIndex != null, hevc)
            val info = api.playbackInfo(c, request.item.id, query)
            val session = info.playSessionId?.takeIf(String::isNotBlank)
            session?.let { sessions.add(it) }
            val result = info.mediaSources.firstOrNull { it.id == sourceId } ?: throw IOException("Server changed the selected media source")
            val url = http.url(result.transcodingUrl ?: throw IOException("Server did not offer video transcoding"))
            val urlSession = url.queryValue("PlaySessionId")?.takeIf(String::isNotBlank)
            val activeSession = urlSession ?: session ?: UUID.randomUUID().toString()
            sessions.add(activeSession)
            val scopedUrl = if (urlSession != null) url else url.newBuilder().setQueryParameter("PlaySessionId", activeSession).build()
            return scopedUrl to activeSession
        }
        val (initial, initialSession) = negotiate(null)
        // A HEVC-only response needs the lower bitrate before fetching segments. Otherwise
        // inspect the rendition. A codec list describes capabilities and is ambiguous.
        val explicitHevc = videoCodec(initial.queryValue("VideoCodec")) == "hevc"
        val playlist = if (explicitHevc) null else hls.inspect(initial, request.profile)
        val detected = if (explicitHevc) "hevc" else playlist?.codec
        if (detected == null) return playlist
        val known = DownloadPlanner.estimate(request, detected == "hevc")
        progress.entry = progress.entry.copy(transferMode = known.transferMode, estimatedBytes = known.estimatedBytes)
        if (known.transferMode != TransferMode.HLS) return null
        if (detected == "h264") return playlist
        sessions.stop(initialSession)
        return hls.inspect(negotiate(true).first, request.profile)
    }

    private fun pruneOtherMode(folder: File, progress: TransferProgress, hls: Boolean) {
        val stale = if (hls) folder.listFiles().orEmpty().filter { it.name.startsWith("media.") || it.name == ".direct-resume" }
            else listOf(File(folder, "hls")).filter { it.exists() }
        for (root in stale) for (file in root.walkBottomUp()) {
            Files.delete(file.toPath())
            progress.changed(file)
        }
    }

    private suspend fun sidecars(http: TransferHttp, folder: File, progress: TransferProgress, request: DownloadRequest,
        sourceId: String, selected: List<MediaStream>): List<LocalSubtitle> = selected.filter { it.isTextSubtitle }.map { stream ->
        val url = api.subtitleUrl(http.credentials, request.item.id, sourceId, stream.index)
        val language = stream.language?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,35}")) } ?: "und"
        val dir = File(folder, "subs").also { it.makeDirectory() }
        val file = File(dir, "sub_${stream.index}_$language.vtt")
        http.read(http.request(url), phaseName = "subtitle") { response ->
            if (response.code != 200) throw JellyfinApiException(response.code)
            val body = response.body ?: throw IOException("Missing WebVTT subtitle")
            progress.save(file, body.byteStream()) { bytes, count ->
                val header = String(bytes, 0, minOf(12, count), Charsets.UTF_8).removePrefix("\uFEFF")
                if (!header.startsWith("WEBVTT") || header.getOrNull(6)?.isWhitespace() == false) {
                    throw IOException("Invalid WebVTT subtitle")
                }
            }
        }
        LocalSubtitle(file.absolutePath, stream.language, stream.displayTitle ?: stream.title, stream.index, isDefault = stream.isDefault)
    }

    private suspend fun artwork(http: TransferHttp, folder: File, progress: TransferProgress, item: MediaItem) {
        suspend fun fetch(id: String?, tag: String?, type: String, file: String, width: Int) {
            if (id.isNullOrBlank() || tag.isNullOrBlank()) return
            val url = http.url(api.imageUrl(http.credentials.baseUrl, id, type, tag, width, quality = 75))
                .newBuilder().addQueryParameter("format", "jpg").build()
            val data = try { http.small(url, 150_000) } catch (failure: IOException) {
                // Optional artwork may be missing, oversized, or temporarily unavailable.
                http.checkOwner()
                http.phase.logTransient(failure)
                return
            }
            if (data.size >= 3 && data[0] == 0xff.toByte() && data[1] == 0xd8.toByte() && data[2] == 0xff.toByte()) {
                progress.save(File(folder, file), data)
            }
        }
        when {
            item.isAudio -> item.primaryArtwork()?.let { fetch(it.itemId, it.tag, it.imageType, "poster.jpg", 320) }
            "Primary" in item.imageTags -> fetch(item.id, item.imageTags["Primary"], "Primary", "poster.jpg", 320)
            item.parentPrimaryImageTag != null -> fetch(item.parentPrimaryImageItemId, item.parentPrimaryImageTag, "Primary", "poster.jpg", 320)
            item.seriesPrimaryImageTag != null -> fetch(item.seriesId, item.seriesPrimaryImageTag, "Primary", "poster.jpg", 320)
            else -> fetch(item.albumId, item.albumPrimaryImageTag, "Primary", "poster.jpg", 320)
        }
        if (item.backdropImageTags.isNotEmpty()) fetch(item.id, item.backdropImageTags.first(), "Backdrop", "backdrop.jpg", 640)
        else fetch(item.parentBackdropItemId, item.parentBackdropImageTags.firstOrNull(), "Backdrop", "backdrop.jpg", 640)
    }

    private fun fileExtension(container: String?, audio: Boolean): String = when (val ext = container?.substringBefore(',')?.lowercase()) {
        "matroska" -> "mkv"
        "mpegts" -> "ts"
        null -> if (audio) "audio" else "video"
        else -> ext.takeIf { it.matches(Regex("[a-z0-9]{1,8}")) } ?: "bin"
    }

    private companion object {
        val bitmapCodecs = setOf("pgssub", "pgs", "hdmv_pgs_subtitle", "dvdsub", "dvd_subtitle", "vobsub")
    }
}
