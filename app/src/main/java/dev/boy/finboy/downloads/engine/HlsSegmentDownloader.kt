package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.JellyfinApiException
import dev.boy.finboy.core.api.MediaHttpRequest.TRANSCODED
import dev.boy.finboy.core.data.QualityProfile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.Locale
import okhttp3.HttpUrl

internal data class HlsPlaylist(
    val init: ByteArray, val segments: List<HttpUrl>, val localIndex: String,
    val codec: String?, val width: Int?, val height: Int?,
)

internal fun videoCodec(value: String?): String? {
    val codecs = value.orEmpty().lowercase().split(',').map { it.trim().substringBefore('.') }
    val hevc = codecs.any { it in setOf("h265", "hevc", "hev1", "hvc1") }
    val avc = codecs.any { it in setOf("h264", "avc", "avc1", "avc3") }
    return when {
        hevc && !avc -> "hevc"
        avc && !hevc -> "h264"
        else -> null
    }
}

internal fun HttpUrl.queryValue(name: String): String? =
    queryParameterNames.firstOrNull { it.equals(name, ignoreCase = true) }?.let { queryParameter(it) }


internal fun segmentName(index: Int): String = String.format(Locale.ROOT, "seg_%05d.m4s", index)

internal class HlsSegmentDownloader(private val http: TransferHttp, private val progress: TransferProgress) {
    suspend fun inspect(url: HttpUrl, profile: QualityProfile): HlsPlaylist {
        var base = url
        var lines = playlistLines(url)
        var codec: String? = null
        var width: Int? = null
        var height: Int? = null
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF:") }) {
            val externalAudio = lines.filter { it.startsWith("#EXT-X-MEDIA:") && attr(it, "TYPE") == "AUDIO" && attr(it, "URI") != null }
                .mapNotNull { attr(it, "GROUP-ID") }.toSet()
            data class Variant(val url: HttpUrl, val bandwidth: Long, val codec: String?, val width: Int?, val height: Int?)
            val variants = lines.mapIndexedNotNull { index, line ->
                if (!line.startsWith("#EXT-X-STREAM-INF:") || attr(line, "AUDIO") in externalAudio) return@mapIndexedNotNull null
                val ref = lines.getOrNull(index + 1)?.takeUnless { it.startsWith('#') } ?: throw IOException("Missing HLS variant")
                val resolution = attr(line, "RESOLUTION")?.split('x')
                Variant(http.url(ref, base), attr(line, "BANDWIDTH")?.toLongOrNull() ?: 0, videoCodec(attr(line, "CODECS")),
                    resolution?.getOrNull(0)?.toIntOrNull(), resolution?.getOrNull(1)?.toIntOrNull())
            }
            val variant = variants.filter { (it.width ?: 0) <= (profile.maxWidth ?: Int.MAX_VALUE) &&
                (it.height ?: 0) <= (profile.maxHeight ?: Int.MAX_VALUE) }.maxByOrNull { it.bandwidth }
                ?: throw IOException("No muxed HLS variant fits the download profile")
            codec = variant.codec
            width = variant.width
            height = variant.height
            base = variant.url
            lines = playlistLines(base)
        }

        val segments = mutableListOf<HttpUrl>()
        var initUrl: HttpUrl? = null
        var duration: String? = null
        var ended = false
        var hasTarget = false
        val local = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:7")
            for (line in lines.drop(1)) {
                when {
                    ended -> if (!line.startsWith('#')) throw IOException("Unexpected segment after ENDLIST")
                    line.startsWith("#EXT-X-MAP:") -> {
                        val ref = attr(line, "URI") ?: throw IOException("Missing HLS initialization URL")
                        val resolved = http.url(ref, base)
                        if (attr(line, "BYTERANGE") != null || initUrl != null && resolved != initUrl) throw IOException("Unsupported HLS map")
                        initUrl = resolved
                        appendLine("#EXT-X-MAP:URI=\"init.mp4\"")
                    }
                    line.startsWith("#EXTINF:") -> {
                        val seconds = line.substringAfter(':').substringBefore(',').trim()
                        if (duration != null || seconds.toDoubleOrNull()?.let { it.isFinite() && it > 0 } != true) throw IOException("Invalid segment duration")
                        duration = seconds
                    }
                    line.startsWith("#EXT-X-TARGETDURATION:") || line.startsWith("#EXT-X-MEDIA-SEQUENCE:") ||
                        line.startsWith("#EXT-X-DISCONTINUITY-SEQUENCE:") -> {
                        val value = line.substringAfter(':').toLongOrNull() ?: throw IOException("Invalid HLS sequence or duration")
                        if (value < 0) throw IOException("Invalid HLS sequence or duration")
                        if (line.startsWith("#EXT-X-TARGETDURATION:")) hasTarget = value > 0
                        appendLine(line)
                    }
                    line == "#EXT-X-INDEPENDENT-SEGMENTS" || line == "#EXT-X-DISCONTINUITY" -> appendLine(line)
                    line == "#EXT-X-ENDLIST" -> { ended = true; appendLine(line) }
                    line.startsWith("#EXT-X-KEY:") -> if (attr(line, "METHOD") != "NONE") throw IOException("Encrypted HLS is unsupported")
                    line.startsWith("#EXT-X-BYTERANGE:") || line == "#EXT-X-GAP" -> throw IOException("Incomplete or byte-range HLS is unsupported")
                    !line.startsWith('#') -> {
                        if (initUrl == null || duration == null) throw IOException("Expected a mapped fMP4 segment")
                        appendLine("#EXTINF:$duration,")
                        appendLine(segmentName(segments.size))
                        segments += http.url(line, base)
                        duration = null
                    }
                }
            }
        }
        if (!hasTarget || !ended || duration != null || segments.isEmpty()) throw IOException("Incomplete HLS playlist")
        val init = http.small(initUrl ?: throw IOException("Missing initialization segment"), 4 * 1024 * 1024, TRANSCODED, "init")
        if (init.isEmpty()) throw IOException("Empty initialization segment")
        val video = sampleDescription(init)
        return HlsPlaylist(init, segments, local, video?.codec ?: codec ?: videoCodec(base.queryValue("VideoCodec"))
            ?: videoCodec(url.queryValue("VideoCodec")), video?.width ?: width, video?.height ?: height)
    }

    suspend fun download(playlist: HlsPlaylist, dir: File, identity: String): File {
        dir.makeDirectory()
        val index = File(dir, "index.m3u8")
        val journal = File(dir, ".segments")
        val digest = sha256()
        digest.update(identity.toByteArray())
        digest.update(playlist.init)
        digest.update(playlist.localIndex.toByteArray())
        for (segment in playlist.segments) {
            val stable = segment.newBuilder().apply {
                for (key in segment.queryParameterNames) {
                    if (key.equals("PlaySessionId", true) || key.equals("DeviceId", true)) removeAllQueryParameters(key)
                }
            }.build()
            digest.update(stable.encodedPath.toByteArray())
            digest.update(stable.encodedQuery.orEmpty().toByteArray())
            digest.update(0.toByte())
        }
        val signature = digest.digest()
        for (part in dir.listFiles().orEmpty().filter { it.name.endsWith(".part") }) {
            Files.delete(part.toPath())
            progress.changed(part)
        }
        Files.deleteIfExists(index.toPath())
        progress.changed(index)
        val init = File(dir, "init.mp4")
        val initBytes = playlist.init.size.toLong()
        var bytes = 0L
        var completed = 0
        RandomAccessFile(journal, "rw").use { log ->
            val same = log.length() >= 32 && ByteArray(32).also { log.readFully(it) }.contentEquals(signature)
            if (!same) {
                for (file in dir.listFiles().orEmpty().filter { it.name.startsWith("seg_") }) {
                    Files.delete(file.toPath())
                    progress.changed(file)
                }
                log.setLength(0)
                checkDownloadGrowth(dir, 32)
                log.write(signature)
            }
            progress.changed(journal)
            progress.entry = progress.entry.copy(totalSegments = playlist.segments.size)
            val initReusable = init.isFile && init.length() == initBytes && init.readBytes().contentEquals(playlist.init)
            val reusable = BooleanArray(playlist.segments.size)
            if (same) {
                val hash = ByteArray(signature.size)
                val receiptCount = ((log.length() - signature.size) / signature.size).coerceAtMost(reusable.size.toLong()).toInt()
                for (i in 0 until receiptCount) {
                    log.readFully(hash)
                    val file = File(dir, segmentName(i))
                    if (!file.isFile || file.length() == 0L) continue
                    val check = sha256()
                    file.inputStream().use { input -> input.chunks { buffer, count -> check.update(buffer, 0, count) } }
                    if (check.digest().contentEquals(hash)) {
                        reusable[i] = true
                        bytes += file.length()
                        completed++
                    }
                }
            }
            progress.report(bytes + if (same && initReusable) initBytes else 0L, completed)
            if (!initReusable) progress.save(init, playlist.init)
            bytes += initBytes
            if (completed == playlist.segments.size) progress.mediaAvailable()
            for ((i, url) in playlist.segments.withIndex()) {
                if (reusable[i]) continue
                val file = File(dir, segmentName(i))
                val pos = (i + 1L) * signature.size
                // Later receipts have fixed offsets and remain valid for this playlist.
                // Release the unusable segment before charging its replacement to the cap.
                Files.deleteIfExists(file.toPath())
                progress.changed(file)
                log.seek(pos)
                val part = File(dir, "${file.name}.part")
                try {
                    val segmentHash = sha256()
                    http.read(http.request(url), TRANSCODED, "segment[$i]") { response ->
                        if (response.code != 200) throw JellyfinApiException(response.code)
                        val body = response.body ?: throw IOException("Missing HLS segment")
                        var written = 0L
                        var lastReport = 0L
                        FileOutputStream(part).use { out ->
                            progress.readMedia(body.byteStream()) { buffer, count ->
                                checkDownloadGrowth(dir, count.toLong())
                                out.write(buffer, 0, count)
                                segmentHash.update(buffer, 0, count)
                                written += count
                                if (written - lastReport >= WRITE_INTERVAL) {
                                    progress.changed(part)
                                    progress.report(bytes + written, completed)
                                    lastReport = written
                                }
                            }
                            if (written == 0L || body.contentLength().let { it >= 0 && it != written }) throw IOException("Incomplete HLS segment")
                            out.fd.sync()
                        }
                    }
                    part.publishTo(file)
                    checkDownloadGrowth(dir, (pos + signature.size - log.length()).coerceAtLeast(0L))
                    log.write(segmentHash.digest())
                    log.fd.sync()
                } finally {
                    Files.deleteIfExists(part.toPath())
                    progress.changed(part, file, journal)
                }
                bytes += file.length()
                completed++
                progress.report(bytes, completed)
            }
        }
        progress.save(index, playlist.localIndex.toByteArray())
        return index
    }

    private suspend fun playlistLines(url: HttpUrl): List<String> {
        val lines = http.small(url, 4 * 1024 * 1024, TRANSCODED, "playlist").decodeToString().removePrefix("\uFEFF").lineSequence()
            .map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.firstOrNull() != "#EXTM3U") throw IOException("Invalid HLS playlist")
        return lines
    }

    private fun attr(line: String, name: String): String? =
        attributes.findAll(line.substringAfter(':')).firstOrNull { it.groupValues[1] == name }?.groupValues?.get(2)?.trim('"')


    private companion object {
        val attributes = Regex("""(?:^|,)([A-Z0-9-]+)=("[^"]*"|[^,]+)""")
    }
}

// Inspect sample descriptions, not arbitrary strings in metadata or the input video's codec.
private data class VideoDescription(val codec: String, val width: Int?, val height: Int?)

private fun sampleDescription(init: ByteArray): VideoDescription? {
    fun boxInt(offset: Int): Long = (0 until 4).fold(0L) { n, i -> (n shl 8) or (init[offset + i].toLong() and 255) }
    fun uint16(offset: Int): Int = ((init[offset].toInt() and 255) shl 8) or (init[offset + 1].toInt() and 255)
    fun boxes(start: Int, end: Int, depth: Int): VideoDescription? {
        if (depth > 7) return null
        var cursor = start
        while (end - cursor >= 8) {
            val size = boxInt(cursor).let { if (it == 0L) (end - cursor).toLong() else it }
            if (size !in 8L..(end - cursor).toLong()) return null
            val next = cursor + size.toInt()
            val type = String(init, cursor + 4, 4, Charsets.US_ASCII)
            when (type) {
                "moov", "trak", "mdia", "minf", "stbl" -> boxes(cursor + 8, next, depth + 1)?.let { return it }
                "stsd" -> if (size >= 24 && boxInt(cursor + 12) > 0) {
                    videoCodec(String(init, cursor + 20, 4, Charsets.US_ASCII))?.let { codec ->
                        // A VisualSampleEntry carries its width and height at offsets 32 and 34.
                        val hasDimensions = size >= 52 && boxInt(cursor + 16) >= 36
                        return VideoDescription(codec, if (hasDimensions) uint16(cursor + 48).takeIf { it > 0 } else null,
                            if (hasDimensions) uint16(cursor + 50).takeIf { it > 0 } else null)
                    }
                }
            }
            cursor = next
        }
        return null
    }
    return boxes(0, init.size, 0)
}
