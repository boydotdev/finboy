package dev.boy.finboy.downloads.engine

import dev.boy.finboy.core.api.ApiCredentials
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.JellyfinApiException
import dev.boy.finboy.core.api.MediaHttpRequest
import dev.boy.finboy.core.data.DownloadEntry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.logging.Logger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response

internal const val WRITE_INTERVAL = 256 * 1024

internal class TransferHttp(
    val api: JellyfinApi, val credentials: ApiCredentials, val phase: DownloadTransferPhase, val checkOwner: () -> Unit,
) {
    fun url(path: String, parent: HttpUrl? = null): HttpUrl {
        val ref = if (parent == null || path.startsWith('/')) path
            else parent.resolve(path)?.toString() ?: throw IOException("Invalid media reference")
        return api.resolveMediaUrl(credentials, ref)
    }

    fun request(url: HttpUrl, offset: Long? = null): Request =
        api.mediaRequest(credentials, url.toString(), offset).newBuilder().header("Accept-Encoding", "identity").build()

    // Cancellation must close the socket even while the IO thread is blocked reading the body.
    suspend fun <T> read(
        request: Request, mediaRequest: MediaHttpRequest = MediaHttpRequest.BASE, phaseName: String = "metadata",
        consume: suspend (Response) -> T,
    ): T = coroutineScope {
        phase.begin(phaseName)
        checkOwner()
        currentCoroutineContext().ensureActive()
        val call = api.mediaClients.forRequest(mediaRequest, credentials.route).newCall(request)
        val closer = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            call.execute().use { consume(it) }
        } catch (failure: IOException) {
            // A canceled socket reports IOException. Preserve coroutine cancellation so the
            // worker can requeue or pause the entry without treating it as a transfer failure.
            currentCoroutineContext().ensureActive()
            throw failure
        } finally {
            closer.cancel()
        }
    }

    suspend fun small(
        url: HttpUrl, limit: Int, mediaRequest: MediaHttpRequest = MediaHttpRequest.BASE, phaseName: String = "artwork",
    ): ByteArray = read(request(url), mediaRequest, phaseName) { response ->
        if (response.code != 200) throw JellyfinApiException(response.code)
        val body = response.body ?: throw IOException("Missing response body")
        if (body.contentLength() > limit) throw TransferSizeExceeded()
        val output = ByteArrayOutputStream()
        body.byteStream().chunks { bytes, count ->
            if (count > limit - output.size()) throw TransferSizeExceeded()
            output.write(bytes, 0, count)
        }
        output.toByteArray()
    }
}

internal class TransferSizeExceeded : IOException("Media resource exceeds its size limit")

internal const val SERVER_UNREACHABLE_RETRY_REASON = "Server unreachable — retrying automatically"

internal fun Exception.downloadRetryReason(): String? = when {
    this is SocketTimeoutException || this is JellyfinApiException && (statusCode == 504 || statusCode == 524) ->
        "Server took too long to prepare — retrying automatically"
    this is SocketException -> "Connection interrupted — retrying automatically"
    this is DownloadRouteUnavailable || this is UnknownHostException -> SERVER_UNREACHABLE_RETRY_REASON
    else -> null
}

internal class DownloadTransferPhase {
    private var name = "route"
    private var started = System.nanoTime()

    fun begin(name: String) {
        this.name = name
        started = System.nanoTime()
    }

    fun logTransient(failure: IOException) {
        if (failure.downloadRetryReason() == null) return
        val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        val detail = if (failure is JellyfinApiException) "HTTP ${failure.statusCode}" else failure.javaClass.simpleName
        logger.warning("Download $name interrupted after $elapsed ms ($detail)")
    }

    private companion object {
        val logger: Logger = Logger.getLogger("FinboyDownloads")
    }
}

internal class DownloadFirstMediaByte(val received: suspend () -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<DownloadFirstMediaByte>
}

internal suspend fun InputStream.chunks(
    onFirstByte: (suspend () -> Unit)? = null, consume: suspend (ByteArray, Int) -> Unit,
) {
    val buffer = ByteArray(WRITE_INTERVAL)
    var firstByte = onFirstByte
    var filled = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = try { read(buffer, filled, buffer.size - filled) } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            if (filled > 0) consume(buffer, filled)
            throw e
        }
        if (count < 0) {
            if (filled > 0) consume(buffer, filled)
            break
        }
        if (count > 0) {
            firstByte?.invoke()
            firstByte = null
        }
        filled += count
        if (filled == buffer.size) {
            consume(buffer, filled)
            filled = 0
        }
    }
}

internal fun File.makeDirectory() {
    if (!isDirectory && !mkdirs()) throw IOException("Cannot create download directory")
}

internal fun File.publishTo(final: File) {
    Files.move(toPath(), final.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

internal fun sha256(): MessageDigest = MessageDigest.getInstance("SHA-256")

/** Track changed paths, avoiding a directory walk for each progress notification in a long movie. */
internal class TransferProgress(
    var entry: DownloadEntry,
    private val folder: File,
    private val checkOwner: () -> Unit,
    private val callback: suspend (DownloadEntry) -> Unit,
) {
    private val sizes = mutableMapOf<File, Long>().apply {
        Files.walk(folder.toPath()).use { paths ->
            paths.forEach { path ->
                if (Files.isSymbolicLink(path)) throw IOException("Unexpected link in download directory")
                if (Files.isRegularFile(path)) put(path.toFile(), Files.size(path))
            }
        }
    }
    var diskBytes = sizes.values.sum()
        private set
    private var previousTime = System.nanoTime()
    private var previousBytes = entry.bytesDownloaded
    private var receivedMedia = false

    suspend fun readMedia(input: InputStream, consume: suspend (ByteArray, Int) -> Unit) {
        input.chunks(onFirstByte = ::mediaAvailable, consume = consume)
    }

    suspend fun mediaAvailable() {
        if (receivedMedia) return
        checkOwner()
        receivedMedia = true
        entry = entry.copy(lastRetryReason = null)
        currentCoroutineContext()[DownloadFirstMediaByte]?.received?.invoke()
    }

    fun changed(vararg files: File) {
        for (file in files) {
            val old = sizes.remove(file) ?: 0L
            val size = if (file.isFile) file.length() else 0L
            if (size > 0L) sizes[file] = size
            diskBytes += size - old
        }
    }

    suspend fun report(bytes: Long = entry.bytesDownloaded, segments: Int = entry.completedSegments) {
        currentCoroutineContext().ensureActive()
        checkOwner()
        val now = System.nanoTime()
        val elapsed = now - previousTime
        var speed = entry.bytesPerSecond
        if (elapsed >= 500_000_000 || bytes < previousBytes) {
            speed = ((bytes - previousBytes).coerceAtLeast(0L) * 1e9 / elapsed.coerceAtLeast(1)).toLong()
            previousTime = now
            previousBytes = bytes
        }
        entry = entry.copy(bytesDownloaded = bytes, onDiskBytes = diskBytes, completedSegments = segments, bytesPerSecond = speed)
        callback(entry)
    }

    suspend fun save(file: File, bytes: ByteArray) = save(file, bytes.inputStream())

    suspend fun save(file: File, input: InputStream, validateFirst: (ByteArray, Int) -> Unit = { _, _ -> }) {
        val part = File(file.parentFile, "${file.name}.part")
        try {
            FileOutputStream(part).use { out ->
                var first = true
                input.chunks { bytes, count ->
                    if (first) validateFirst(bytes, count)
                    first = false
                    checkDownloadGrowth(folder, count.toLong())
                    out.write(bytes, 0, count)
                    changed(part)
                    report()
                }
                if (first) throw IOException("Empty download resource")
                out.fd.sync()
            }
            part.publishTo(file)
        } finally {
            Files.deleteIfExists(part.toPath())
            changed(part, file)
        }
    }
}
