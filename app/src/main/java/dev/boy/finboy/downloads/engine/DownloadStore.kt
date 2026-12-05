package dev.boy.finboy.downloads.engine

import android.content.Context
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.data.DiskStore
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.TransferMode
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json

internal class DownloadStore(val root: File) {
    constructor(context: Context) : this(context.getExternalFilesDir("finboy-downloads")
        ?: File(context.filesDir, "finboy-downloads"))

    private val index = File(root, "index.json")
    private val format = Json(JellyfinJson) { encodeDefaults = false }
    private val rows = ListSerializer(DownloadEntry.serializer())
    private val disk = DiskStore(index, rows.nullable, null, format)
    val indexBytes: Long get() = index.length()

    fun folder(id: String): File {
        require(id.matches(safeId) && id != index.name) { "Invalid download ID" }
        return File(root, id)
    }

    fun recover(): List<DownloadEntry> {
        Files.createDirectories(root.toPath())
        val saved = if (Files.notExists(index.toPath(), NOFOLLOW_LINKS)) emptyList() else {
            disk.read() ?: throw IOException("Unable to read the downloads index")
        }
        // Validate the entire catalog before removing any data. An unreadable or damaged
        // index cannot establish which directories are orphans.
        saved.forEach { folder(it.id) }
        require(saved.distinctBy { it.id }.size == saved.size) { "Duplicate download IDs in index" }
        // A committed deletion can precede the writer join and remote stop. Keep the owner
        // and markers together until the manager finishes that interrupted deletion.
        val retained = saved.filter { it.status != DownloadStatus.CANCELED || hasEncodingMarkers(folder(it.id)) }
        val ids = retained.mapTo(mutableSetOf()) { it.id }
        val children = root.listFiles() ?: throw IOException("Unable to list downloads")
        children.filter { it.name !in ids && (it.isDirectory || Files.isSymbolicLink(it.toPath()) ||
            (it.name.startsWith(".index.json.") && it.name.endsWith(".tmp"))) }
            .forEach { if (it != index) removeTree(it) }
        return retained.map { entry ->
            val dir = folder(entry.id)
            if (Files.isSymbolicLink(dir.toPath())) throw IOException("Invalid download directory")
            val recovered = when {
                entry.status == DownloadStatus.DOWNLOADING -> entry.copy(status = DownloadStatus.QUEUED)
                entry.status == DownloadStatus.COMPLETED && !completeBundle(entry) ->
                    entry.copy(status = DownloadStatus.FAILED, localMedia = null, error = "Downloaded media is missing")
                else -> entry
            }
            settled(recovered)
        }
    }

    // An interrupted HLS write may have reported a partial segment which was then unlinked.
    // Count published segments with receipts. The next transfer verifies their hashes before reuse.
    fun settled(entry: DownloadEntry): DownloadEntry {
        val dir = folder(entry.id)
        val measured = entry.copy(onDiskBytes = bytesIn(dir), bytesPerSecond = 0)
        if (entry.status == DownloadStatus.COMPLETED || entry.status == DownloadStatus.CANCELED) return measured
        val hls = File(dir, "hls")
        if (Files.isDirectory(hls.toPath(), NOFOLLOW_LINKS) && entry.totalSegments > 0) {
            val receipts = (File(hls, ".segments").length() / 32 - 1).coerceAtLeast(0)
            var count = 0
            var bytes = File(hls, "init.mp4").length()
            while (count < minOf(receipts, entry.totalSegments.toLong())) {
                val segment = File(hls, segmentName(count))
                if (!Files.isRegularFile(segment.toPath(), NOFOLLOW_LINKS) || segment.length() == 0L) break
                bytes += segment.length()
                count++
            }
            return measured.copy(bytesDownloaded = bytes, completedSegments = count)
        }
        val media = dir.listFiles()?.filter { it.name.startsWith("media.") && Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) }
        return measured.copy(bytesDownloaded = media?.maxOfOrNull { it.length() } ?: 0L, completedSegments = 0)
    }

    private fun completeBundle(entry: DownloadEntry): Boolean {
        if (!hasLocalFile(entry)) return false
        val dir = folder(entry.id)
        if (entry.totalSegments == 0 || entry.transferMode != TransferMode.HLS) return true
        val hls = File(dir, "hls")
        val init = File(hls, "init.mp4")
        if (!Files.isRegularFile(init.toPath(), NOFOLLOW_LINKS) || init.length() == 0L) return false
        var bytes = init.length()
        for (i in 0 until entry.totalSegments) {
            val file = File(hls, segmentName(i))
            if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() == 0L) return false
            bytes += file.length()
        }
        return entry.bytesDownloaded == 0L || bytes == entry.bytesDownloaded
    }

    fun hasLocalFile(entry: DownloadEntry): Boolean {
        val local = entry.localMedia ?: return false
        if (local.serverId != entry.request.serverId || local.itemId != entry.item.id) return false
        return try {
            val uri = URI(local.uri)
            val file = if (uri.scheme == null) File(local.uri) else File(uri)
            file.isFile && file.length() > 0 && file.canonicalFile.toPath().startsWith(folder(entry.id).canonicalFile.toPath()) &&
                (entry.totalSegments > 0 || entry.bytesDownloaded == 0L || file.length() == entry.bytesDownloaded)
        } catch (_: IllegalArgumentException) { false }
        catch (_: java.net.URISyntaxException) { false }
        catch (_: IOException) { false }
    }

    fun encodedBytes(entries: List<DownloadEntry>): Long =
        format.encodeToString(rows, entries).toByteArray(Charsets.UTF_8).size.toLong()

    fun retryReasonBytes(entries: List<DownloadEntry>): Long {
        val retrying = entries.filter { it.lastRetryReason != null }
        if (retrying.isEmpty()) return 0L
        return encodedBytes(retrying) - encodedBytes(retrying.map { it.copy(lastRetryReason = null) })
    }

    suspend fun write(entries: List<DownloadEntry>) = disk.write(entries)

    fun bytesIn(dir: File): Long {
        if (!Files.exists(dir.toPath(), NOFOLLOW_LINKS)) return 0
        return Files.walk(dir.toPath()).use { paths ->
            paths.filter { Files.isRegularFile(it, NOFOLLOW_LINKS) }.mapToLong { Files.size(it) }.sum()
        }
    }

    fun remove(id: String) = removeTree(folder(id))

    private fun removeTree(file: File) {
        if (!Files.exists(file.toPath(), NOFOLLOW_LINKS)) return
        Files.walk(file.toPath()).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    companion object {
        private val safeId = Regex("[a-zA-Z0-9_-]{1,128}")
    }
}
