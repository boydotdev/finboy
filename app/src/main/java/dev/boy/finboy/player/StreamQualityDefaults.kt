package dev.boy.finboy.player

import dev.boy.finboy.core.data.StreamingQuality

fun StreamingQuality.toStreamQuality(): StreamQuality = when (this) {
    StreamingQuality.AUTO -> StreamQuality.AUTO
    StreamingQuality.FHD_1080 -> StreamQuality.P1080
    StreamingQuality.HD_720 -> StreamQuality.P720
    StreamingQuality.SD_480 -> StreamQuality.P480
    StreamingQuality.LOW_360 -> StreamQuality.P360
}
