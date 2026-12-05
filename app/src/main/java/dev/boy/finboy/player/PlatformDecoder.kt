package dev.boy.finboy.player

import android.media.MediaCodecList
import android.media.MediaFormat
import androidx.media3.common.MimeTypes
import dev.boy.finboy.core.api.MediaStream

internal fun MediaStream.optionalAudioMimeType(): String? = when (codec?.lowercase()) {
    "ac3" -> MimeTypes.AUDIO_AC3
    "eac3" -> MimeTypes.AUDIO_E_AC3
    "dts" -> when (profile?.lowercase()) {
        "dts-hd ma", "dts-hd hra" -> MimeTypes.AUDIO_DTS_HD
        "dts express" -> MimeTypes.AUDIO_DTS_EXPRESS
        else -> MimeTypes.AUDIO_DTS
    }
    else -> null
}

internal fun MediaStream.optionalVideoCopyMimeType(): String? = when (codec?.lowercase()) {
    "av1" -> MimeTypes.VIDEO_AV1
    "vp9" -> MimeTypes.VIDEO_VP9
    else -> null
}

internal fun hasPlatformDecoder(mime: String, stream: MediaStream): Boolean = bestEffort(false) {
    val format = MediaFormat().apply {
        setString(MediaFormat.KEY_MIME, mime)
        stream.sampleRate?.takeIf { it > 0 }?.let { setInteger(MediaFormat.KEY_SAMPLE_RATE, it) }
        stream.channels?.takeIf { it > 0 }?.let { setInteger(MediaFormat.KEY_CHANNEL_COUNT, it) }
        stream.width?.takeIf { it > 0 }?.let { setInteger(MediaFormat.KEY_WIDTH, it) }
        stream.height?.takeIf { it > 0 }?.let { setInteger(MediaFormat.KEY_HEIGHT, it) }
    }
    MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format) != null
}
