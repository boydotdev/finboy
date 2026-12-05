package dev.boy.finboy.player

import dev.boy.finboy.core.api.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit.MILLISECONDS
import org.junit.Assert.*
import org.junit.Test

class AuthorizedMediaCallFactoryTest {
    @Test fun selectsSharedClientsForMediaAndArtworkFromTheVerifiedRoute() {
        val timeouts = mutableListOf<Int>()
        val api = JellyfinApi(client = OkHttpClient.Builder().addInterceptor { chain ->
            timeouts += chain.readTimeoutMillis()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("fixture".toResponseBody()).build()
        }.build())
        var credentials = ApiCredentials("https://example.invalid/jellyfin", "test-only", "owner")
        val request = Request.Builder().url("${credentials.baseUrl}/resource").build()
        val transcode = AuthorizedMediaCallFactory(api, MediaHttpRequest.TRANSCODED) { credentials }
        transcode.newCall(request).execute().close()
        credentials = credentials.copy(route = Route.DIRECT)
        transcode.newCall(request).execute().close()
        AuthorizedMediaCallFactory(api, MediaHttpRequest.STATIC) { credentials }.newCall(request).execute().close()
        AuthorizedMediaCallFactory(api, MediaHttpRequest.BASE) { credentials }.newCall(request).execute().close()
        assertEquals(listOf(90_000, 180_000, 60_000, 10_000), timeouts)

        assertSame(api.httpClient, api.mediaClients.forRequest(MediaHttpRequest.BASE, Route.DIRECT))
        assertEquals(30_000, api.mediaClients.playbackInfo.readTimeoutMillis)
        val clients = listOf(api.mediaClients.playbackInfo,
            api.mediaClients.forRequest(MediaHttpRequest.STATIC, Route.DIRECT),
            api.mediaClients.forRequest(MediaHttpRequest.TRANSCODED, Route.REMOTE),
            api.mediaClients.forRequest(MediaHttpRequest.TRANSCODED, Route.DIRECT))
        for (client in clients) {
            assertSame(api.httpClient.connectionPool, client.connectionPool)
            assertSame(api.httpClient.dispatcher, client.dispatcher)
            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)
            assertEquals(10_000, client.connectTimeoutMillis)
            assertEquals(10_000, client.writeTimeoutMillis)
            assertEquals(0, client.callTimeoutMillis)
        }
    }

    @Test fun directTranscodeAndStaticPlaybackCanReadDelayedBodiesThatArtworkCannot() {
        FixtureServer().use { server ->
            val api = JellyfinApi(MediaHttpTimeouts(staticMillis = 1_200, remoteTranscodeMillis = 150, directTranscodeMillis = 1_200),
                client = OkHttpClient.Builder().readTimeout(150, MILLISECONDS).build())
            val request = Request.Builder().url("${server.url}/resource").build()
            fun read(kind: MediaHttpRequest, route: Route): String {
                server.server.enqueue(MockResponse().setBody("fixture").setBodyDelay(350, MILLISECONDS))
                val factory = AuthorizedMediaCallFactory(api, kind) { ApiCredentials(server.url, "fixture", "owner", route) }
                return factory.newCall(request).execute().use { requireNotNull(it.body).string() }
            }
            assertThrows(SocketTimeoutException::class.java) { read(MediaHttpRequest.BASE, Route.DIRECT) }
            assertThrows(SocketTimeoutException::class.java) { read(MediaHttpRequest.TRANSCODED, Route.REMOTE) }
            assertEquals("fixture", read(MediaHttpRequest.TRANSCODED, Route.DIRECT))
            assertEquals("fixture", read(MediaHttpRequest.STATIC, Route.REMOTE))
        }
    }

    @Test fun checksEachRequestAndPreservesByteRange() {
        FixtureServer().use { origin -> FixtureServer().use { foreign ->
            val api = JellyfinApi()
            var c: ApiCredentials? = ApiCredentials(origin.url, "test-only", "owner")
            val factory = AuthorizedMediaCallFactory(api) { c }
            val req = Request.Builder().url(origin.url + "/piece?ApiKey=test-only").header("Range", "bytes=12-23").build()
            origin.enqueue()
            factory.newCall(req).execute().close()
            val sent = origin.request()
            assertEquals("/piece", sent.path)
            assertEquals("bytes=12-23", sent.getHeader("Range"))
            assertTrue(sent.getHeader("Authorization") == api.authorization("test-only"))
            assertThrows(IOException::class.java) { factory.newCall(req.newBuilder().url(foreign.url).build()).execute() }
            c = null
            assertThrows(IOException::class.java) { factory.newCall(req).execute() }
            assertEquals(0, foreign.server.requestCount)
            assertEquals(1, origin.server.requestCount)
        } }
    }
}
