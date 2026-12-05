package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.JellyfinApiException
import dev.boy.finboy.core.api.MediaHttpRequest
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl
import okhttp3.Response

/** A receipt covers bytes actually written, including the final short block before a dropped socket.
 * A torn receipt or changed prefix can therefore only shorten the next Range request's offset. */
internal class DirectFileDownloader(private val http: TransferHttp, private val progress: TransferProgress) {
    suspend fun download(
        url: HttpUrl, target: File, identity: String, expectedSize: Long?, mediaRequest: MediaHttpRequest,
    ): File {
        val part = File(target.parentFile, "${target.name}.part")
        val journal = File(target.parentFile, ".direct-resume")
        RandomAccessFile(journal, "rw").use { log ->
            val saved = readHeader(log, identity)
            val existing = if (target.isFile) target else part
            var offset = if (saved != null) verifyPrefix(log, existing) else 0L
            if (target.isFile && offset > 0 && offset == target.length() && offset == saved?.total &&
                offset == (expectedSize ?: offset)) {
                progress.changed(journal)
                progress.report(offset)
                return target
            }
            if (target.isFile) {
                Files.delete(target.toPath())
                offset = 0
            }
            // A receipt authenticates the local prefix. If-Range binds it to the remote representation.
            val validator = saved?.validator
            val rangeValidator = when {
                validator == null -> null
                strongTag.matches(validator) -> validator
                validator.startsWith(DATE_PREFIX) -> validator.removePrefix(DATE_PREFIX)
                else -> null // Older receipts can contain an unqualified Last-Modified date.
            }
            if (rangeValidator == null || expectedSize != null && offset > expectedSize) offset = 0
            RandomAccessFile(part, "rw").use { it.setLength(offset) }
            progress.changed(target, part, journal)
            progress.report(offset)
            while (true) {
                val requested = offset
                val request = http.request(url, requested.takeIf { it > 0 }).newBuilder().apply {
                    if (requested > 0 && rangeValidator != null) header("If-Range", rangeValidator)
                }.build()
                val phase = if (mediaRequest == MediaHttpRequest.TRANSCODED) "progressive-transcode" else "direct"
                val complete = http.read(request, mediaRequest, phase) { response ->
                    val echoed = if (validator?.startsWith(DATE_PREFIX) == true) response.header("Last-Modified") else response.header("ETag")
                    val consistent = echoed == null || echoed == rangeValidator
                    if (response.code == 416 && requested > 0) {
                        val total = response.header("Content-Range")?.let { unsatisfied.matchEntire(it)?.groupValues?.get(1)?.toLongOrNull() }
                        return@read total == requested && (expectedSize == null || total == expectedSize) &&
                            (saved?.total == null || saved.total == total) &&
                            consistent
                    }
                    if (response.code != 200 && response.code != 206) throw JellyfinApiException(response.code)
                    val body = response.body ?: throw IOException("Missing download body")
                    val length = body.contentLength().takeIf { it >= 0 }
                    val append = response.code == 206
                    val total = if (append) {
                        val range = response.header("Content-Range")?.let { satisfied.matchEntire(it) }
                        val (start, end, size) = range?.groupValues?.drop(1)?.map { it.toLongOrNull() }
                            ?: listOf(null, null, null)
                        val valid = start == requested && end != null && size != null && end == size - 1 && end >= requested &&
                            (length == null || length == size - requested) && (expectedSize == null || expectedSize == size) &&
                            (requested == 0L || saved?.total == null || saved.total == size) &&
                            (requested == 0L || consistent)
                        if (!valid) {
                            if (requested == 0L) throw IOException("Invalid download byte range")
                            return@read false
                        }
                        size
                    } else {
                        if (expectedSize != null && length != null && expectedSize != length) throw IOException("Source size changed")
                        length ?: expectedSize
                    }
                    val start = if (append) requested else 0L
                    if (start == 0L) {
                        // Truncate media before replacing the journal, including when Range was ignored.
                        RandomAccessFile(part, "rw").use { it.setLength(0L) }
                        val header = headerBytes(identity, total, response.resumeValidator())
                        log.setLength(0)
                        checkDownloadGrowth(target.parentFile!!, header.size.toLong())
                        log.write(header)
                    }
                    var written = start
                    FileOutputStream(part, true).use { out ->
                        val digest = sha256()
                        try {
                            progress.readMedia(body.byteStream()) { bytes, count ->
                                if (total != null && count > total - written) throw IOException("Download exceeds declared size")
                                checkDownloadGrowth(target.parentFile!!, count.toLong() + 36)
                                out.write(bytes, 0, count)
                                digest.update(bytes, 0, count)
                                log.writeInt(count)
                                log.write(digest.digest())
                                written += count
                                progress.changed(part, journal)
                                progress.report(written)
                            }
                        } finally {
                            out.fd.sync()
                            log.fd.sync()
                        }
                    }
                    progress.changed(part, journal)
                    progress.report(written)
                    if (written == 0L || total != null && written != total) throw IOException("Incomplete download")
                    true
                }
                if (complete) break
                // Unsatisfiable or inconsistent Range. Retry once from zero with no Range header.
                offset = 0L
                RandomAccessFile(part, "rw").use { it.setLength(0) }
                log.setLength(0)
                progress.changed(part, journal)
                progress.report(0)
            }
            currentCoroutineContext().ensureActive()
            log.seek(0)
            log.readUTF()
            log.writeLong(part.length())
            log.fd.sync()
            part.publishTo(target)
            progress.changed(part, target)
            progress.report(target.length())
        }
        return target
    }

    private fun Response.resumeValidator(): String? {
        header("ETag")?.let { return it.takeIf(strongTag::matches) }
        // A modification date at least a minute older than the response Date can be
        // used as a strong HTTP validator. Keep that evidence in new receipts.
        val modified = headers.getDate("Last-Modified") ?: return null
        val date = headers.getDate("Date") ?: return null
        return if (date.time - modified.time >= 60_000L) DATE_PREFIX + header("Last-Modified") else null
    }

    private data class Header(val total: Long?, val validator: String?)

    private fun readHeader(log: RandomAccessFile, identity: String): Header? = try {
        if (log.readUTF() == identity) Header(log.readLong().takeIf { it >= 0 }, log.readUTF().ifEmpty { null }) else null
    } catch (_: EOFException) { null } catch (_: java.io.UTFDataFormatException) { null }

    private fun headerBytes(identity: String, total: Long?, validator: String?): ByteArray {
        val buffer = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(buffer).use { out ->
            out.writeUTF(identity)
            out.writeLong(total ?: -1)
            out.writeUTF(validator.orEmpty())
        }
        return buffer.toByteArray()
    }

    private suspend fun verifyPrefix(log: RandomAccessFile, file: File): Long {
        if (!file.isFile) return 0
        var verified = 0L
        var validLogEnd = log.filePointer
        val buffer = ByteArray(WRITE_INTERVAL)
        val stored = ByteArray(32)
        val digest = sha256()
        RandomAccessFile(file, "r").use { input ->
            while (log.length() - log.filePointer >= 36) {
                currentCoroutineContext().ensureActive()
                val count = log.readInt()
                if (count !in 1..buffer.size || count > input.length() - verified) break
                log.readFully(stored)
                input.readFully(buffer, 0, count)
                digest.update(buffer, 0, count)
                if (!digest.digest().contentEquals(stored)) break
                verified += count
                validLogEnd = log.filePointer
            }
        }
        log.setLength(validLogEnd)
        log.seek(validLogEnd)
        return verified
    }

    private companion object {
        const val DATE_PREFIX = "date:"
        val strongTag = Regex("\"[^\"]*\"")
        val satisfied = Regex("bytes (\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)
        val unsatisfied = Regex("bytes \\*/(\\d+)", RegexOption.IGNORE_CASE)
    }
}
