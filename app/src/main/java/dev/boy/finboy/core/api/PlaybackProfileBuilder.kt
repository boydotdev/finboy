package dev.boy.finboy.core.api

import dev.boy.finboy.core.data.QualityProfile
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class DeviceProfile(
    @SerialName("Name") val name: String = "Finboy Android",
    @SerialName("MaxStreamingBitrate") val maxStreamingBitrate: Int = 120_000_000,
    @SerialName("MaxStaticBitrate") val maxStaticBitrate: Int = 120_000_000,
    @SerialName("MusicStreamingTranscodingBitrate") val musicStreamingTranscodingBitrate: Int = 160_000,
    @SerialName("DirectPlayProfiles") val directPlayProfiles: List<DirectPlayProfile> = emptyList(),
    @SerialName("TranscodingProfiles") val transcodingProfiles: List<TranscodingProfile> = emptyList(),
    @SerialName("CodecProfiles") val codecProfiles: List<CodecProfile> = emptyList(),
    @SerialName("SubtitleProfiles") val subtitleProfiles: List<SubtitleProfile> = emptyList(),
)

@Serializable
data class DirectPlayProfile(
    @SerialName("Container") val container: String,
    @SerialName("Type") val type: String,
    @SerialName("VideoCodec") val videoCodec: String? = null,
    @SerialName("AudioCodec") val audioCodec: String? = null,
)

@Serializable
data class TranscodingProfile(
    @SerialName("Container") val container: String = "ts",
    @SerialName("Type") val type: String = "Video",
    @SerialName("VideoCodec") val videoCodec: String? = "hevc,h264",
    @SerialName("AudioCodec") val audioCodec: String = "aac",
    @SerialName("Protocol") val protocol: String = "hls",
    @SerialName("Context") val context: String = "Streaming",
    @SerialName("MaxAudioChannels") val maxAudioChannels: String = "2",
    @SerialName("MinSegments") val minSegments: Int = 1,
    @SerialName("SegmentLength") val segmentLength: Int = 6,
    @SerialName("BreakOnNonKeyFrames") val breakOnNonKeyFrames: Boolean = false,
    @SerialName("CopyTimestamps") val copyTimestamps: Boolean = true,
    @SerialName("EnableSubtitlesInManifest") val enableSubtitlesInManifest: Boolean = false,
)

@Serializable
data class ProfileCondition(
    @SerialName("Condition") val condition: String = "LessThanEqual",
    @SerialName("Property") val property: String,
    @SerialName("Value") val value: String,
    @SerialName("IsRequired") val isRequired: Boolean = true,
)

@Serializable
data class CodecProfile(
    @SerialName("Type") val type: String,
    @SerialName("Codec") val codec: String,
    @SerialName("Conditions") val conditions: List<ProfileCondition> = emptyList(),
)

@Serializable
data class SubtitleProfile(@SerialName("Format") val format: String, @SerialName("Method") val method: String = "External")

@Serializable
data class PlaybackInfoRequest(
    @SerialName("UserId") val userId: String? = null,
    @SerialName("DeviceProfile") val deviceProfile: DeviceProfile = PlaybackProfileBuilder.streaming(),
    @SerialName("StartTimeTicks") val startTimeTicks: Long = 0,
    @SerialName("IsPlayback") val isPlayback: Boolean = true,
    @SerialName("AutoOpenLiveStream") val autoOpenLiveStream: Boolean = true,
    @SerialName("MediaSourceId") val mediaSourceId: String? = null,
    @SerialName("AudioStreamIndex") val audioStreamIndex: Int? = null,
    @SerialName("SubtitleStreamIndex") val subtitleStreamIndex: Int? = null,
    @SerialName("MaxStreamingBitrate") val maxStreamingBitrate: Int? = null,
    @SerialName("MaxAudioChannels") val maxAudioChannels: Int = 2,
    @SerialName("EnableDirectPlay") val enableDirectPlay: Boolean = true,
    @SerialName("EnableDirectStream") val enableDirectStream: Boolean = true,
    @SerialName("EnableTranscoding") val enableTranscoding: Boolean = true,
    @SerialName("AllowVideoStreamCopy") val allowVideoStreamCopy: Boolean = true,
    @SerialName("AllowAudioStreamCopy") val allowAudioStreamCopy: Boolean = true,
)

object PlaybackProfileBuilder {
    fun streaming(maxBitrate: Int = 120_000_000): DeviceProfile = DeviceProfile(
        maxStreamingBitrate = maxBitrate,
        directPlayProfiles = listOf(
            DirectPlayProfile("mp4,m4v,mkv,webm,mov", "Video", "h264,hevc,av1,vp9", "aac,opus,mp3,flac,vorbis"),
            DirectPlayProfile("mp3,aac,m4a,flac,ogg,opus,wav", "Audio", audioCodec = "mp3,aac,flac,opus,vorbis,pcm_s16le"),
        ),
        transcodingProfiles = listOf(TranscodingProfile(container = "mp4"), TranscodingProfile(container = "mp4", type = "Audio", videoCodec = null)),
        subtitleProfiles = listOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt").map { SubtitleProfile(it) },
    )

    /** fMP4 HLS, stereo AAC, text subtitles external; bitmap burn-in requires explicit opt-in. */
    fun download(profile: QualityProfile, burnInBitmapSubtitles: Boolean = false, serverSupportsHevc: Boolean? = null): DeviceProfile {
        // Unknown capability negotiates hevc,h264 at the H.264 upper bound. The engine can
        // renegotiate with the returned codec to obtain the smaller HEVC target accurately.
        val videoCodec = when (serverSupportsHevc) { true -> "hevc"; false -> "h264"; null -> "hevc,h264" }
        val videoBps = if (serverSupportsHevc == true) profile.hevcVideoBps else profile.h264VideoBps
        val base = streaming(videoBps + profile.audioBps)
        if (profile.isOriginal) return streaming()
        val conditions = buildList {
            profile.maxWidth?.let { add(ProfileCondition(property = "Width", value = "$it")) }
            profile.maxHeight?.let { add(ProfileCondition(property = "Height", value = "$it")) }
        }
        return base.copy(
            name = "Finboy ${profile.name}", directPlayProfiles = emptyList(),
            musicStreamingTranscodingBitrate = profile.audioBps,
            transcodingProfiles = listOf(TranscodingProfile(container = "mp4", type = if (profile.isAudio) "Audio" else "Video", videoCodec = if (profile.isAudio) null else videoCodec)),
            codecProfiles = if (profile.isAudio) emptyList() else listOf(
                CodecProfile("Video", videoCodec, conditions + ProfileCondition(property = "VideoBitrate", value = "$videoBps")),
                CodecProfile("VideoAudio", "aac", listOf(ProfileCondition(property = "AudioChannels", value = "2"), ProfileCondition(property = "AudioBitrate", value = "${profile.audioBps}"))),
            ),
            subtitleProfiles = base.subtitleProfiles + if (burnInBitmapSubtitles) listOf(SubtitleProfile("pgssub", "Encode"), SubtitleProfile("dvdsub", "Encode")) else emptyList(),
        )
    }

    /** Build a final transfer request after selecting a source for video transcoding. */
    fun downloadRequest(profile: QualityProfile, mediaSourceId: String? = null, audioStreamIndex: Int? = null, subtitleStreamIndex: Int? = null, burnInBitmapSubtitles: Boolean = false, serverSupportsHevc: Boolean? = null): PlaybackInfoRequest {
        val videoTranscode = !profile.isOriginal && !profile.isAudio
        require(!videoTranscode || !mediaSourceId.isNullOrBlank()) { "Video transcoding requires the selected media source ID" }
        require(!burnInBitmapSubtitles || (videoTranscode && subtitleStreamIndex != null && subtitleStreamIndex >= 0)) {
            "Burn-in requires a video transcode and an explicit bitmap subtitle index"
        }
        return PlaybackInfoRequest(deviceProfile = download(profile, burnInBitmapSubtitles, serverSupportsHevc), mediaSourceId = mediaSourceId, audioStreamIndex = audioStreamIndex,
            subtitleStreamIndex = if (burnInBitmapSubtitles) subtitleStreamIndex else -1, isPlayback = false, enableDirectPlay = profile.isOriginal,
            enableDirectStream = profile.isOriginal, enableTranscoding = !profile.isOriginal, allowVideoStreamCopy = profile.isOriginal, allowAudioStreamCopy = profile.isOriginal,
            maxStreamingBitrate = if (profile.isOriginal) null else (if (serverSupportsHevc == true) profile.hevcVideoBps else profile.h264VideoBps) + profile.audioBps)
    }
}
