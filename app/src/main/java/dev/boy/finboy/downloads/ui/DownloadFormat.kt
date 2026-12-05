package dev.boy.finboy.downloads.ui

import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.core.data.TransferMode
import java.util.Locale

/** Decimal units. GB always has one decimal; smaller units omit a trailing zero. */
fun formatBytes(bytes: Long): String = byteAmount(bytes.coerceAtLeast(0)).let { (value, unit) -> "$value $unit" }

fun formatSpeed(bytesPerSecond: Long): String = "${formatBytes(bytesPerSecond)}/s"

fun profileLabel(profile: QualityProfile): String = when (profile) {
    QualityProfile.MICRO -> "Micro · 360p"
    QualityProfile.COMPACT -> "Compact · 480p"
    QualityProfile.BALANCED -> "Balanced · 720p"
    QualityProfile.HIGH -> "High · 1080p"
    QualityProfile.ORIGINAL -> "Original · Source"
    QualityProfile.COMPACT_AUDIO -> "Compact Audio · 96 kbps"
    QualityProfile.BALANCED_AUDIO -> "Balanced Audio · 160 kbps"
    QualityProfile.ORIGINAL_AUDIO -> "Original Audio · Source"
}

fun qualityBadges(entry: DownloadEntry): List<String> = buildList {
    add(when (entry.transferMode) {
        TransferMode.DIRECT, TransferMode.DIRECT_NO_BLOAT -> if (entry.profile.isOriginal) "Original" else "Direct"
        TransferMode.HLS -> {
            val height = entry.height?.takeIf { it > 0 } ?: entry.profile.maxHeight
            val codec = when (entry.codec?.lowercase()) {
                "hevc", "h265", "h.265" -> "HEVC"
                "h264", "avc", "h.264" -> "H.264"
                else -> null
            }
            listOfNotNull(height?.let { "${it}p" }, codec).joinToString(" ").ifEmpty { "Video" }
        }
        TransferMode.AUDIO -> "AAC ${entry.profile.audioBps / 1_000} kbps"
    })
    if (entry.hasBurnedInSubtitles) add("Burned-in subs")
}

internal fun bytePair(first: Long, second: Long, separator: String): String {
    val (value, unit) = byteAmount(first.coerceAtLeast(0))
    val (end, endUnit) = byteAmount(second.coerceAtLeast(0))
    val start = if (unit == endUnit) value else "$value $unit"
    return "$start$separator$end $endUnit"
}

private fun byteAmount(bytes: Long): Pair<String, String> = when {
    bytes >= 1_000_000_000 -> decimal(bytes / 1_000_000_000.0) to "GB"
    bytes >= 100_000_000 -> String.format(Locale.US, "%.0f", bytes / 1_000_000.0) to "MB"
    bytes >= 1_000_000 -> decimal(bytes / 1_000_000.0).removeSuffix(".0") to "MB"
    bytes >= 1_000 -> decimal(bytes / 1_000.0).removeSuffix(".0") to "KB"
    else -> bytes.toString() to "B"
}

private fun decimal(value: Double): String = String.format(Locale.US, "%.1f", value)

internal fun formatCap(bytes: Long): String = formatBytes(bytes).replace(".0 GB", " GB")

internal fun capUsageText(usedBytes: Long, capBytes: Long): String =
    "${bytePair(usedBytes, capBytes, " / ").replace(".0 GB", " GB")} cap"
