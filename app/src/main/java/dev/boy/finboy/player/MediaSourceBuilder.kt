package dev.boy.finboy.player

import android.net.Uri
import androidx.media3.common.*
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.*
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import dev.boy.finboy.core.api.MediaHttpRequest
import okhttp3.Call

internal data class MediaSourceSpec(val fileOnly: Boolean, val hls: Boolean, val subtitles: Int)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class MediaSourceBuilder(private val http: (String, MediaHttpRequest) -> Call.Factory) {
    fun describe(plan: PlaybackPlan) = MediaSourceSpec(plan.isOffline, plan.kind == PlaybackSourceKind.LOCAL_HLS ||
        plan.kind == PlaybackSourceKind.REMOTE_HLS, if (plan.selectedSidecar == null) 0 else 1)

    fun build(plan: PlaybackPlan): MediaSource {
        val spec = describe(plan)
        // Remote HLS, including DirectStream remuxes, runs through Jellyfin's FFmpeg on the server.
        val mediaRequest = if (spec.hls || plan.playMethod == "Transcode") MediaHttpRequest.TRANSCODED else MediaHttpRequest.STATIC
        val data = if (spec.fileOnly) FileDataSource.Factory() else OkHttpDataSource.Factory(http(plan.accountKey, mediaRequest))
        val metadata = MediaMetadata.Builder().setTitle(plan.item.name)
            .setArtist(plan.item.artists.joinToString().ifEmpty { plan.item.seriesName }).setAlbumTitle(plan.item.album)
            .setArtworkUri(plan.artworkUri?.let(Uri::parse)).build()
        val item = MediaItem.Builder().setMediaId(plan.item.id).setUri(plan.uri).setMediaMetadata(metadata).build()
        val main = if (spec.hls) HlsMediaSource.Factory(data).createMediaSource(item)
            else ProgressiveMediaSource.Factory(data, progressiveExtractors(plan.isAudio)).createMediaSource(item)
        val sub = plan.selectedSidecar ?: return main
        val extractors = ExtractorsFactory { arrayOf(subtitleExtractor(sub)) }
        val subtitleData = if (spec.fileOnly) data else OkHttpDataSource.Factory(http(plan.accountKey, MediaHttpRequest.BASE))
        val captions = ProgressiveMediaSource.Factory(subtitleData, extractors).createMediaSource(MediaItem.fromUri(sub.uri))
        return MergingMediaSource(main, captions)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun progressiveExtractors(audio: Boolean): ExtractorsFactory =
    DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(audio)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun subtitleExtractor(sub: SidecarSubtitle): SubtitleExtractor {
    val format = Format.Builder().setId("finboy-sub-${sub.id}").setLabel(sub.label).setLanguage(sub.language)
        .setSelectionFlags(if (sub.isDefault) C.SELECTION_FLAG_DEFAULT else 0).setSampleMimeType(sub.mimeType).build()
    return SubtitleExtractor(DefaultSubtitleParserFactory().create(format), format)
}
