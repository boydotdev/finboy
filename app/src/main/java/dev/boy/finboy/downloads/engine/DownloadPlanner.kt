package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.data.DownloadEstimate
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.TransferMode
import java.math.BigDecimal
import java.math.RoundingMode

object DownloadPlanner {
    private val encodeOverhead = BigDecimal("1.05")
    private val directLimit = BigDecimal("1.15")

    fun estimate(request: DownloadRequest, serverSupportsHevc: Boolean? = null): DownloadEstimate {
        val item = request.item
        val profile = request.profile
        val primarySource = item.mediaSources.firstOrNull()
        val source = if (request.mediaSourceId == null) primarySource else {
            item.mediaSources.firstOrNull { it.id == request.mediaSourceId }
        }
        val useItemMetadata = request.mediaSourceId == null ||
            (source != null && source === primarySource)
        val duration = (source?.runTimeTicks?.takeIf { it > 0 } ?: item.runTimeTicks ?: 0)
            .coerceAtLeast(0)
        val exactSize = source?.sizeBytes?.takeIf { it > 0 }
            ?: item.sizeBytes?.takeIf { useItemMetadata && it > 0 }
        val originalSize = exactSize ?: source?.bitrate?.takeIf { it > 0 }
            ?.let { bytesFor(duration, it) }?.takeIf { it > 0 }

        if (profile.isOriginal) {
            return DownloadEstimate(
                estimatedBytes = originalSize ?: 0,
                originalBytes = originalSize,
                transferMode = TransferMode.DIRECT,
                available = originalSize != null,
            )
        }

        val hevcSize = bytesFor(duration, profile.hevcVideoBps.toLong() + profile.audioBps, encodeOverhead)
        val h264Size = bytesFor(duration, profile.h264VideoBps.toLong() + profile.audioBps, encodeOverhead)
        val min = if (serverSupportsHevc == false) h264Size else hevcSize
        val max = if (serverSupportsHevc == true) hevcSize else h264Size
        val compatibilitySource = if (useItemMetadata) {
            MediaSourceInfo(container = source?.container ?: item.container,
                mediaStreams = source?.mediaStreams.orEmpty().ifEmpty { item.mediaStreams })
        } else source

        // The smallest possible encode is the conservative comparison when codec support is unknown.
        if (!request.burnInBitmapSubtitles && exactSize != null && min > 0 &&
            exactSize.toBigDecimal() <= min.toBigDecimal() * directLimit && compatibilitySource?.isDirectlyPlayableOnAndroid() == true
        ) {
            return DownloadEstimate(
                estimatedBytes = exactSize,
                originalBytes = exactSize,
                transferMode = TransferMode.DIRECT_NO_BLOAT,
            )
        }

        return DownloadEstimate(
            estimatedBytes = max,
            minEstimatedBytes = min,
            maxEstimatedBytes = max,
            originalBytes = originalSize,
            transferMode = if (profile.isAudio) TransferMode.AUDIO else TransferMode.HLS,
            available = max > 0,
        )
    }

    private fun bytesFor(ticks: Long, bitsPerSecond: Long, overhead: BigDecimal = BigDecimal.ONE): Long =
        (ticks.toBigDecimal().movePointLeft(7) * bitsPerSecond.toBigDecimal() * overhead)
            .divide(BigDecimal.valueOf(8), 0, RoundingMode.HALF_UP)
            .min(Long.MAX_VALUE.toBigDecimal()).toLong()
}
