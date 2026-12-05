package dev.boy.finboy.requests

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.decode.DataSource
import coil.disk.DiskCache
import coil.fetch.SourceResult
import coil.request.Options
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.settings.clearSettingsCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.CipherSuite
import okhttp3.Handshake
import okhttp3.TlsVersion
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RequestArtworkTest {
    @OptIn(ExperimentalCoilApi::class)
    @Test fun postersUseTheSharedCacheAndSendNoSessionHeaders() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val url = requireNotNull(tmdbPosterUrl("/fixture.jpg"))
        val image = requireNotNull(javaClass.getResourceAsStream("/fixtures/downloads/poster.jpg")).use { it.readBytes() }
        val diskCache = DiskCache.Builder().directory(app.cacheDir.resolve("requests-artwork")).build()
        val sharedLoader = ImageLoader.Builder(app).diskCache(diskCache).build()
        try {
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) = MockResponse()
                        .addHeader("Content-Type", "image/jpeg")
                        .addHeader("Cache-Control", "public, max-age=31536000")
                        .setBody(Buffer().write(image))
                }
                val loopback = server.url("/")
                val client = JellyfinApi().httpClient.newBuilder().addInterceptor { chain ->
                    val request = chain.request()
                    check(request.url.toString() == url)
                    val redirected = loopback.newBuilder().encodedPath(request.url.encodedPath).build()
                    // Retain HTTPS response metadata for Coil's cache validation across the loopback transport.
                    val handshake = Handshake.get(TlsVersion.TLS_1_3, CipherSuite.TLS_AES_128_GCM_SHA256, emptyList(), emptyList())
                    chain.proceed(request.newBuilder().url(redirected).build()).newBuilder()
                        .request(request).handshake(handshake).build()
                }.build()
                val loader = sharedLoader.newBuilder()
                    .okHttpClient(client)
                    .networkObserverEnabled(false)
                    .build()
                try {
                    fun load(offline: Boolean): DataSource = runBlocking(Dispatchers.IO) {
                        val model = requestArtworkModel(app, url, offline, animate = false)
                        val options = Options(
                            app,
                            headers = model.headers,
                            diskCacheKey = model.diskCacheKey,
                            diskCachePolicy = model.diskCachePolicy,
                            networkCachePolicy = model.networkCachePolicy,
                        )
                        val data = loader.components.map(model.data, options)
                        val fetcher = requireNotNull(loader.components.newFetcher(data, options, loader)).first
                        val result = fetcher.fetch() as SourceResult
                        result.source.use { assertArrayEquals(image, it.source().readByteArray()) }
                        result.dataSource
                    }
                    assertEquals(DataSource.NETWORK, load(offline = false))
                    val request = server.takeRequest()
                    assertEquals("/t/p/w342/fixture.jpg", request.path)
                    for (header in listOf("Authorization", "X-Emby-Authorization", "X-Emby-Token", "Cookie")) {
                        assertNull(header, request.getHeader(header))
                    }
                    assertEquals(DataSource.DISK, load(offline = true))
                    assertEquals(1, server.requestCount)
                    clearSettingsCache(app.cacheDir, sharedLoader)
                    assertEquals(DataSource.NETWORK, load(offline = false))
                    assertEquals(2, server.requestCount)
                } finally {
                    loader.shutdown()
                }
            }
        } finally {
            sharedLoader.shutdown()
        }
    }
}
