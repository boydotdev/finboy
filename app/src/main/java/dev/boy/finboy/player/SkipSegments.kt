package dev.boy.finboy.player

import dev.boy.finboy.core.api.MediaSegment

internal class SkipSegments(segments: List<MediaSegment>) {
    private data class Range(val kind: SkipKind, val start: Long, val end: Long)
    private val ranges = segments.mapNotNull {
        val kind = when (it.type.lowercase()) {
            "intro" -> SkipKind.INTRO
            "outro", "credits" -> SkipKind.CREDITS
            "recap" -> SkipKind.RECAP
            "preview" -> SkipKind.PREVIEW
            "commercial" -> SkipKind.COMMERCIAL
            else -> return@mapNotNull null
        }
        Range(kind, (it.startTicks / 10_000).coerceAtLeast(0), it.endTicks / 10_000)
            .takeIf { r -> r.end > r.start }
    }.sortedBy { it.start }
    fun promptAt(positionMs: Long, dismissed: Set<Long> = emptySet()): SkipPrompt? =
        ranges.firstOrNull { it.end !in dismissed && it.end - it.start >= 5000 && positionMs in it.start until it.end - 1000 }
            ?.let { SkipPrompt(it.kind, it.end) }
    fun creditsAt(positionMs: Long) = ranges.any { it.kind == SkipKind.CREDITS && positionMs in it.start until it.end }
    fun markers(durationMs: Long) = if (durationMs <= 0) emptyList() else ranges.filter { it.start < durationMs }.map {
        SegmentMarker(it.kind, it.start.toFloat() / durationMs, (it.end.toFloat() / durationMs).coerceAtMost(1f))
    }
}
