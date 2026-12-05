package dev.boy.finboy.player

import dev.boy.finboy.core.api.*
import dev.boy.finboy.core.data.DownloadManager
import dev.boy.finboy.core.data.LocalPlayableMedia
import dev.boy.finboy.core.data.VideoTrackSelection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

internal class PlaybackSourceResolver(
    private val repository: PlayerRepository, private val downloads: DownloadManager,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val ownerActive: () -> Boolean = { true },
    private val localProgress: suspend (MediaItem) -> MediaItem = { it },
    private val supportsDecoding: (String, MediaStream) -> Boolean = { _, _ -> false },
) {
    suspend fun resolve(itemId: String, quality: StreamQuality = StreamQuality.AUTO,
        audioStreamIndex: Int? = null, subtitleStreamIndex: Int? = null, mediaSourceId: String? = null,
        burnIn: Boolean = false): PlaybackPlan =
        resolve(itemId, VideoTrackSelection(mediaSourceId, audioStreamIndex, subtitleStreamIndex), quality, burnIn)

    suspend fun resolve(itemId: String, selection: VideoTrackSelection, quality: StreamQuality = StreamQuality.AUTO,
        burnIn: Boolean = false): PlaybackPlan = withContext(io) {
        if (itemId.isBlank()) throw PlaybackUnavailableException(REFUSED_MESSAGE)
        if (!ownerActive()) throw PlaybackUnavailableException(OFFLINE_MESSAGE)
        val (audioStreamIndex, subtitleStreamIndex, downloadId, localOnly) = selection
        val mediaSourceId = selection.mediaSourceId
        val local = if (downloadId == null) {
            downloads.localPlayableForPlayback(itemId)
        } else {
            downloads.localPlayableByDownloadId(downloadId)
                ?: if (localOnly) null else downloads.localPlayableFor(itemId)
        }?.takeIf { it.itemId == itemId }
        val file = local?.playableFile()
        if (!ownerActive()) throw PlaybackUnavailableException(OFFLINE_MESSAGE)
        if (file != null) return@withContext localPlan(local, file, audioStreamIndex, subtitleStreamIndex, mediaSourceId)
        if (localOnly) throw PlaybackUnavailableException("The download is missing or unavailable for offline playback.")
        if (!repository.isOnline()) throw PlaybackUnavailableException(OFFLINE_MESSAGE)
        val item = repository.item(itemId)
        if (item.id != itemId) throw PlaybackUnavailableException(REFUSED_MESSAGE)
        val original = if (mediaSourceId == null) item.mediaSources.firstOrNull()
            else item.mediaSources.firstOrNull { it.id == mediaSourceId }
        val streams = original?.mediaStreams.orEmpty().ifEmpty { item.mediaStreams }
        val bitmap = burnIn || streams.any { it.index == subtitleStreamIndex && it.type.equals("Subtitle", true) && !it.isTextSubtitle }
        val originalAudio = streams.selectedAudio(audioStreamIndex ?: original?.defaultAudioStreamIndex)
        val optionalAudioCodec = originalAudio?.let(::supportedOptionalAudioCodec)
        val allowAudioCopy = originalAudio?.optionalAudioMimeType() == null || optionalAudioCodec != null
        val allowVideoCopy = !bitmap && (item.isAudio || quality.permitsSource(original, streams))
        val copyCodec = if (allowVideoCopy && !item.isAudio) streams.sourceVideo()?.let { video ->
            val mime = video.optionalVideoCopyMimeType()
            video.codec?.lowercase()?.takeIf { mime != null && supportsDecoding(mime, video) }
        } else null
        val request = PlaybackInfoRequest(
            deviceProfile = profile(quality, bitmap, optionalAudioCodec, copyCodec),
            mediaSourceId = mediaSourceId ?: original?.id,
            audioStreamIndex = audioStreamIndex, subtitleStreamIndex = subtitleStreamIndex,
            maxStreamingBitrate = quality.maxBitrate, enableDirectPlay = allowVideoCopy && allowAudioCopy,
            enableDirectStream = allowVideoCopy, allowVideoStreamCopy = allowVideoCopy,
            allowAudioStreamCopy = allowAudioCopy,
        )
        val info = if (item.isAudio) bestEffort(null) { repository.playbackInfo(itemId, request) }
            else repository.playbackInfo(itemId, request)
        val source = info?.mediaSources?.let { sources ->
            sources.firstOrNull { it.id == request.mediaSourceId } ?: sources.firstOrNull()
        }
        if (info == null || source == null || info.errorCode != null) {
            if (item.isAudio) return@withContext audioFallback(item)
            throw PlaybackUnavailableException(REFUSED_MESSAGE)
        }
        val sameSource = source.id == original?.id
        val mediaStreams = source.mediaStreams.ifEmpty { if (sameSource || original == null) streams else emptyList() }
        val audio = mediaStreams.filter { it.type.equals("Audio", true) }
        val subs = mediaStreams.filter { it.type.equals("Subtitle", true) }
        val selectedAudio = audioStreamIndex ?: source.defaultAudioStreamIndex ?: original?.defaultAudioStreamIndex?.takeIf { sameSource }
            ?: mediaStreams.selectedAudio(null)?.index
        val negotiatedAudio = mediaStreams.selectedAudio(selectedAudio)
        val canUseAudio = negotiatedAudio?.optionalAudioMimeType() == null ||
            (optionalAudioCodec != null && negotiatedAudio?.let(::supportedOptionalAudioCodec) == optionalAudioCodec)
        val canUseVideo = allowVideoCopy && (item.isAudio || quality.permitsSource(
            source.copy(bitrate = source.bitrate ?: original?.bitrate?.takeIf { sameSource }), mediaStreams,
        ))
        val (kind, uri, method) = when {
            source.supportsDirectPlay && canUseVideo && canUseAudio && request.enableDirectPlay ->
                Triple(PlaybackSourceKind.REMOTE_DIRECT, repository.stream(item, source.id, info.playSessionId), "DirectPlay")
            // Jellyfin typically supplies its remux or audio-only transcode as a TranscodingUrl.
            !source.transcodingUrl.isNullOrBlank() -> remoteUrl(source.transcodingUrl, source.transcodingSubProtocol, "Transcode")
            canUseVideo && canUseAudio && source.supportsDirectStream && !source.directStreamUrl.isNullOrBlank() ->
                remoteUrl(source.directStreamUrl, null, "DirectStream")
            item.isAudio -> return@withContext audioFallback(item)
            else -> throw PlaybackUnavailableException(REFUSED_MESSAGE)
        }
        val selectedSub = (subtitleStreamIndex ?: source.defaultSubtitleStreamIndex)?.takeIf { n ->
            n == -1 || subs.any { it.index == n && (it.isTextSubtitle || bitmap) }
        }
        val sidecars = subs.filter { it.isTextSubtitle }.map {
            val delivery = it.deliveryUrl?.let { path -> bestEffort(null) { repository.resolveUrl(path) } }
                ?.takeIf { url -> url.toHttpUrlOrNull()?.encodedPath?.endsWith(".vtt", ignoreCase = true) == true }
            SidecarSubtitle(it.index.toString(), delivery ?: repository.subtitle(itemId, source.id, it.index), it.label(), it.language, "text/vtt", it.index, it.index == selectedSub)
        }
        PlaybackPlan(item, kind, uri, repository.accountKey, playSessionId = info.playSessionId, mediaSourceId = source.id,
            playMethod = method, mediaStreams = mediaStreams, sidecarSubtitles = sidecars, audioOptions = audio.map { it.option(selectedAudio) },
            subtitleOptions = subs.map { it.option(selectedSub, !it.isTextSubtitle) }, selectedAudioIndex = selectedAudio,
            selectedSubtitleIndex = selectedSub, burnedInSubtitle = bitmap, quality = quality, baseUrl = repository.baseUrl,
            qualityDetail = when (method) {
                "DirectPlay" -> "Direct play"
                "DirectStream" -> "Direct stream"
                else -> if (quality == StreamQuality.AUTO) "Transcoding" else "Transcoding · ${quality.label}"
            }, artworkUri = repository.artwork(item))
    }

    private fun audioFallback(item: MediaItem) = PlaybackPlan(item, PlaybackSourceKind.REMOTE_PROGRESSIVE,
        repository.audioFallback(item.id), repository.accountKey, playMethod = "Transcode",
        qualityDetail = "Streaming · AAC", baseUrl = repository.baseUrl, artworkUri = repository.artwork(item))

    private fun remoteUrl(path: String, protocol: String?, method: String): Triple<PlaybackSourceKind, String, String> {
        val uri = repository.resolveUrl(path)
        val hls = protocol.equals("hls", true) || uri.substringBefore('?').contains(".m3u8", true)
        return Triple(if (hls) PlaybackSourceKind.REMOTE_HLS else PlaybackSourceKind.REMOTE_PROGRESSIVE, uri, method)
    }

    private fun StreamQuality.permitsSource(source: MediaSourceInfo?, streams: List<MediaStream>): Boolean {
        val height = maxHeight ?: return true
        // A fixed preset can copy only when metadata establishes that the source fits.
        val bitrate = source?.bitrate ?: return false
        val video = streams.sourceVideo() ?: return false
        return bitrate in 1..requireNotNull(maxBitrate).toLong() &&
            (video.height ?: 0) in 1..height && (video.width ?: 0) in 1..requireNotNull(maxWidth)
    }

    private fun List<MediaStream>.sourceVideo() = firstOrNull { it.type.equals("Video", true) && !it.isExternal }

    private fun List<MediaStream>.selectedAudio(index: Int?): MediaStream? {
        val audio = filter { it.type.equals("Audio", true) }
        if (index != null) return audio.firstOrNull { it.index == index }
        return audio.firstOrNull { it.isDefault } ?: audio.firstOrNull()
    }

    private fun supportedOptionalAudioCodec(stream: MediaStream): String? {
        val mime = stream.optionalAudioMimeType() ?: return null
        return stream.codec?.lowercase()?.takeIf { supportsDecoding(mime, stream) }
    }

    private fun profile(quality: StreamQuality, bitmap: Boolean, optionalAudioCodec: String?, copyCodec: String?): DeviceProfile {
        val base = PlaybackProfileBuilder.streaming(quality.maxBitrate ?: 120_000_000)
        val height = quality.maxHeight
        val caps = if (height == null) emptyList() else listOf(CodecProfile("Video", "h264,hevc,av1,vp9", listOf(
            ProfileCondition(property = "Height", value = height.toString()),
            ProfileCondition(property = "Width", value = requireNotNull(quality.maxWidth).toString()))))
        val directProfiles = when {
            bitmap -> emptyList()
            optionalAudioCodec == null -> base.directPlayProfiles
            else -> base.directPlayProfiles.map { it.copy(audioCodec = "${it.audioCodec},$optionalAudioCodec") }
        }
        // Jellyfin can copy a source matching any listed codec, and prefers the first codec for encoding.
        val transcodeProfiles = if (copyCodec == null) base.transcodingProfiles else base.transcodingProfiles.map {
            if (it.videoCodec == null) it else it.copy(videoCodec = "${it.videoCodec},$copyCodec")
        }
        return base.copy(directPlayProfiles = directProfiles, maxStaticBitrate = quality.maxBitrate ?: base.maxStaticBitrate,
            transcodingProfiles = transcodeProfiles, codecProfiles = caps, subtitleProfiles = base.subtitleProfiles + if (bitmap)
                listOf("pgssub", "dvdsub", "hdmv_pgs_subtitle", "dvbsub").map { SubtitleProfile(it, "Encode") } else emptyList())
    }

    private suspend fun localPlan(
        local: LocalPlayableMedia, file: File, selectedAudio: Int?, selectedSub: Int?, selectedSource: String?,
    ): PlaybackPlan {
        val kind = if (file.extension.equals("m3u8", true)) PlaybackSourceKind.LOCAL_HLS else PlaybackSourceKind.LOCAL_FILE
        val entry = downloads.snapshot.value.completed.firstOrNull {
            it.item.id == local.itemId && (local.downloadId == null || it.id == local.downloadId)
        }
        val used = local.subtitles.mapNotNull { it.streamIndex }.toSet()
        var nextIndex = 0
        val subs = local.subtitles.mapIndexedNotNull { n, sub ->
            localFile(sub.path)?.let { subtitle ->
                while (nextIndex in used) nextIndex++
                val index = sub.streamIndex ?: nextIndex++
                SidecarSubtitle(index.toString(), subtitle.toURI().toString(), sub.label ?: sub.language ?: "Subtitle ${n + 1}",
                    sub.language, sub.mimeType, index, sub.isDefault)
            }
        }
        val source = local.item.mediaSources.firstOrNull { it.id == local.mediaSourceId } ?: local.item.mediaSources.firstOrNull()
        val streams = source?.mediaStreams.orEmpty().ifEmpty { local.item.mediaStreams }
        val audio = streams.filter { it.type.equals("Audio", true) }
        val sameSource = selectedSource == null || selectedSource == (local.mediaSourceId ?: source?.id)
        val defaultAudio = entry?.request?.selectedAudioStreamIndex ?: source?.defaultAudioStreamIndex ?: audio.firstOrNull()?.index
        // A transcoded HLS bundle has only the downloaded audio rendition.
        val audioIndex = selectedAudio?.takeIf { index ->
            sameSource && kind == PlaybackSourceKind.LOCAL_FILE && audio.any { it.index == index && !it.isExternal }
        } ?: defaultAudio
        val defaultSubtitle = subs.firstOrNull { it.isDefault }?.streamIndex
        val subtitleIndex = when {
            selectedSub == null -> defaultSubtitle
            selectedSub == -1 -> -1
            sameSource && subs.any { it.streamIndex == selectedSub } -> selectedSub
            sameSource && kind == PlaybackSourceKind.LOCAL_FILE && streams.any {
                it.index == selectedSub && it.type.equals("Subtitle", true) && !it.isExternal
            } -> selectedSub
            else -> {
                val selectedStreams = if (sameSource) streams
                    else local.item.mediaSources.firstOrNull { it.id == selectedSource }?.mediaStreams.orEmpty()
                val language = selectedStreams.firstOrNull {
                    it.index == selectedSub && it.type.equals("Subtitle", true) && it.isTextSubtitle
                }?.language?.takeIf(String::isNotBlank)
                language?.let { lang -> subs.singleOrNull { it.language.equals(lang, ignoreCase = true) }?.streamIndex }
                    ?: defaultSubtitle
            }
        }
        val item = localProgress(local.item)
        if (!ownerActive()) throw PlaybackUnavailableException(OFFLINE_MESSAGE)
        return PlaybackPlan(item, kind, file.toURI().toString(), repository.accountKey, isAudio = local.isAudio,
            mediaSourceId = local.mediaSourceId, mediaStreams = streams, sidecarSubtitles = subs, audioOptions = audio.map { it.option(audioIndex) },
            subtitleOptions = subs.map { TrackOption(it.id, it.label, selected = it.streamIndex == subtitleIndex) },
            selectedAudioIndex = audioIndex, selectedSubtitleIndex = subtitleIndex, qualityDetail = entry?.height?.let { "Downloaded · ${it}p" } ?: "Downloaded",
            artworkUri = local.posterUri ?: local.backdropUri)
    }

    private fun MediaStream.label() = displayTitle ?: title ?: language ?: "$type ${index + 1}"
    private fun MediaStream.option(selected: Int?, bitmap: Boolean = false) =
        TrackOption(index.toString(), label() + if (bitmap) " (burned in)" else "", codec, index == selected)
}
