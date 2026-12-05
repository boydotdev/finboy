package dev.boy.finboy.player

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntRect
import dev.boy.finboy.core.api.TrickplayInfo
import kotlinx.coroutines.*
import kotlin.math.abs

internal data class TileFrame(val tile: Int, val rect: IntRect)
private fun PlaybackPlan.trickplayGrid() = item.trickplay.entries.firstOrNull { it.key == mediaSourceId }
    ?: item.trickplay.entries.firstOrNull()

internal fun PlaybackPlan.trickplayInfo(): TrickplayInfo? {
    return trickplayGrid()?.value?.values?.filter { it.width > 0 && it.height > 0 &&
        it.tileWidth > 0 && it.tileHeight > 0 && it.interval > 0 && it.thumbnailCount > 0 &&
        it.width.toLong() * it.tileWidth <= Int.MAX_VALUE && it.height.toLong() * it.tileHeight <= Int.MAX_VALUE
    }?.minByOrNull { abs(it.width - 320) }
}
internal fun TrickplayInfo.frameAt(timeMs: Long): TileFrame {
    val frame = (timeMs.coerceAtLeast(0) / interval).coerceAtMost(thumbnailCount - 1L)
    val size = tileWidth.toLong() * tileHeight
    val offset = frame % size
    val x = (offset % tileWidth).toInt() * width
    val y = (offset / tileWidth).toInt() * height
    return TileFrame((frame / size).toInt(), IntRect(x, y, x + width, y + height))
}

/** Called on the session dispatcher. Scrub cancellation detaches one waiter, not the shared fetch. */
internal class TrickplayLoader(
    private val plan: PlaybackPlan, private val repository: PlayerRepository, private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val decode: (ByteArray) -> ImageBitmap? = { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() },
) {
    private val info = plan.trickplayInfo()
    private val sourceId = plan.trickplayGrid()?.key
    private val unavailable = mutableSetOf<Int>()
    private val sheets = LinkedHashMap<Int, ImageBitmap>(4, 0.75f, true)
    private val loading = mutableMapOf<Int, Deferred<ImageBitmap?>>()

    suspend fun frameAt(timeMs: Long): TrickplayFrame? {
        val info = info ?: return null
        if (!repository.isOnline()) return null
        val (tile, rect) = info.frameAt(timeMs)
        if (tile in unavailable) return null
        val sheet = sheets[tile] ?: loading.getOrPut(tile) {
            scope.async(start = CoroutineStart.LAZY) {
                try {
                    val image = withContext(io) { bestEffort(null) { repository.trickplayTile(plan.item.id, info.width, tile, sourceId)?.let(decode) } }
                    if (image == null) unavailable += tile else {
                        sheets[tile] = image
                        if (sheets.size > 3) sheets.remove(sheets.keys.first())
                    }
                    image
                } finally { loading.remove(tile) }
            }
        }.await() ?: return null
        return TrickplayFrame(sheet, rect).takeIf { rect.right <= sheet.width && rect.bottom <= sheet.height }
    }
}
