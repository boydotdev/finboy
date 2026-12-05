package dev.boy.finboy.core.api

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import okhttp3.OkHttpClient

internal enum class MediaHttpRequest { BASE, STATIC, TRANSCODED }

internal data class MediaHttpTimeouts(
    val playbackInfoMillis: Long = 30_000,
    val staticMillis: Long = 60_000,
    val remoteTranscodeMillis: Long = 90_000,
    val directTranscodeMillis: Long = 180_000,
)

internal class MediaHttpClients(private val base: OkHttpClient, timeouts: MediaHttpTimeouts) {
    val playbackInfo = withReadTimeout(timeouts.playbackInfoMillis)
    private val static = withReadTimeout(timeouts.staticMillis)
    private val remoteTranscode = withReadTimeout(timeouts.remoteTranscodeMillis)
    private val directTranscode = withReadTimeout(timeouts.directTranscodeMillis)

    fun forRequest(request: MediaHttpRequest, route: Route): OkHttpClient = when (request) {
        MediaHttpRequest.BASE -> base
        MediaHttpRequest.STATIC -> static
        MediaHttpRequest.TRANSCODED -> if (route == Route.DIRECT) directTranscode else remoteTranscode
    }

    private fun withReadTimeout(millis: Long) = base.newBuilder()
        .connectTimeout(10, SECONDS)
        .writeTimeout(10, SECONDS)
        .readTimeout(millis, MILLISECONDS)
        .callTimeout(0, MILLISECONDS)
        .build()
}
