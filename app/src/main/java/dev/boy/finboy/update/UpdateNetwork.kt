package dev.boy.finboy.update

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal const val MAX_APK_BYTES = 64L * 1024 * 1024
private const val MAX_FEED_BYTES = 65_536L
private const val FEED_PATH = "/downloads/finboy.json"
private val apkPathPattern = Regex("""^/downloads/Finboy(-[0-9]+)?\.apk$""")
private val sha256Pattern = Regex("[0-9a-fA-F]{64}")

internal fun UpdateFeed.isValid(): Boolean =
    versionCode > 0 && versionName.isNotBlank() && sha256Pattern.matches(sha256) && apkPathPattern.matches(url)

internal class UpdateRejected(message: String) : IOException(message)
internal class UpdateDownloadMetered : IOException()

internal class UpdateNetwork(
    /** Null when the build has no update feed (public builds); every request then fails cleanly. */
    private val origin: HttpUrl?,
    private val maxApkBytes: Long = MAX_APK_BYTES,
    client: OkHttpClient = OkHttpClient(),
) {
    private val client = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .build()

    suspend fun feed(): UpdateFeed = request(FEED_PATH) { response ->
        val body = response.body ?: throw IOException("Missing update feed")
        val source = body.source()
        if (body.contentLength() > MAX_FEED_BYTES || source.request(MAX_FEED_BYTES + 1)) {
            throw UpdateRejected("The update information is too large.")
        }
        val feed = try {
            Json.decodeFromString<UpdateFeed>(source.readUtf8())
        } catch (_: IllegalArgumentException) {
            throw UpdateRejected("The update information is invalid.")
        }
        if (!feed.isValid()) throw UpdateRejected("The update information is invalid.")
        feed
    }

    suspend fun size(feed: UpdateFeed): Long? = request(feed.url, head = true) { response ->
        response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
    }

    suspend fun download(
        feed: UpdateFeed,
        destination: File,
        allowed: () -> Boolean,
        progress: (bytesRead: Long, totalBytes: Long?) -> Unit,
    ) {
        val transfer = currentCoroutineContext()
        if (!allowed()) throw UpdateDownloadMetered()
        request(feed.url) { response ->
            if (!allowed()) throw UpdateDownloadMetered()
            val body = response.body ?: throw IOException("Missing APK")
            val length = body.contentLength()
            if (length > maxApkBytes) throw UpdateRejected("The update file is too large.")
            var total = 0L
            val totalBytes = length.takeIf { it > 0 }
            progress(0, totalBytes)
            body.byteStream().use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        transfer.ensureActive()
                        if (!allowed()) throw UpdateDownloadMetered()
                        val count = input.read(buffer)
                        if (count == -1) break
                        total += count
                        if (total > maxApkBytes) throw UpdateRejected("The update file is too large.")
                        output.write(buffer, 0, count)
                        progress(total, totalBytes)
                    }
                    if (length >= 0 && total != length) throw IOException("Incomplete APK")
                    output.fd.sync()
                }
            }
        }
    }

    private suspend fun <T> request(
        path: String,
        head: Boolean = false,
        read: (Response) -> T,
    ): T = coroutineScope {
        val url = (origin ?: throw UpdateRejected(UPDATES_NOT_CONFIGURED)).newBuilder().encodedPath(path).query(null).fragment(null).build()
        val request = Request.Builder().url(url).apply { if (head) head() }.build()
        val call = client.newCall(request)
        val cancelCall = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            call.execute().use { response ->
                if (response.code in 300..399) throw UpdateRejected("The update server redirected the request.")
                if (!response.isSuccessful) throw IOException("Update HTTP ${response.code}")
                read(response)
            }
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            throw failure
        } finally {
            cancelCall.cancel()
        }
    }
}
