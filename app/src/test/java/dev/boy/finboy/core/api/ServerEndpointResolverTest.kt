package dev.boy.finboy.core.api

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class ServerEndpointResolverTest {
    /** HTTPS primary is intercepted into a second loopback FixtureServer; no external DNS/network. */
    private fun routedApi(remote: FixtureServer): JellyfinApi = JellyfinApi(OkHttpClient.Builder().addInterceptor { chain ->
        val original = chain.request()
        val request = if (original.url.host == "fixture.invalid") original.newBuilder().url(remote.server.url(original.url.encodedPath)).build() else original
        chain.proceed(request)
    }.build())
    private fun profile(direct: FixtureServer?) = ServerProfile("fixture-server", "https://fixture.invalid", direct?.url, "fixture-server")

    @Test fun verifiedDirectWinsWithoutProbingRemote() = runBlocking<Unit> {
        FixtureServer().use { direct -> FixtureServer().use { remote ->
            direct.enqueueFixture("public-info.json")
            val resolver = ServerEndpointResolver(routedApi(remote))
            val result = resolver.resolve(profile(direct))
            assertEquals(Route.DIRECT, result.route)
            assertEquals(direct.url, result.url)
            assertEquals(0, remote.server.requestCount)
            assertFalse(direct.request().getHeader("Authorization")!!.contains("Token="))
        } }
    }

    @Test fun mismatchedDirectFallsBackToVerifiedHttpsPrimary() = runBlocking<Unit> {
        FixtureServer().use { direct -> FixtureServer().use { remote ->
            direct.enqueue("{\"Id\":\"different-server\"}")
            remote.enqueueFixture("public-info.json")
            val result = ServerEndpointResolver(routedApi(remote)).resolve(profile(direct))
            assertEquals(Route.REMOTE, result.route)
            assertEquals("https://fixture.invalid", result.url)
        } }
    }

    @Test fun primaryThatAnswersAfterTwoSecondsStillResolvesRemote() = runBlocking<Unit> {
        FixtureServer().use { direct -> FixtureServer().use { remote ->
            direct.enqueue("{\"Id\":\"different-server\"}")
            remote.server.enqueue(MockResponse().setBody(FixtureServer.fixture("public-info.json"))
                .setHeadersDelay(2, TimeUnit.SECONDS))
            val result = ServerEndpointResolver(routedApi(remote)).resolve(profile(direct))
            assertEquals(Route.REMOTE, result.route)
            assertEquals(1, remote.server.requestCount)
        } }
    }

    @Test fun timeoutIsBoundedTo1200msThenFallsBack() = runBlocking<Unit> {
        FixtureServer().use { direct -> FixtureServer().use { remote ->
            direct.server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            remote.enqueueFixture("public-info.json")
            val start = System.nanoTime()
            assertEquals(Route.REMOTE, ServerEndpointResolver(routedApi(remote)).resolve(profile(direct)).route)
            val elapsedMs = (System.nanoTime() - start) / 1_000_000
            assertTrue("Probe did not time out at 1200ms: $elapsedMs", elapsedMs in 1000..4500)
        } }
    }

    @Test fun failureOrWrongIdentityOnBothRoutesIsOffline() = runBlocking<Unit> {
        FixtureServer().use { direct -> FixtureServer().use { remote ->
            direct.enqueue("", 503); remote.enqueue("{\"Id\":\"different-server\"}")
            val result = ServerEndpointResolver(routedApi(remote)).resolve(profile(direct))
            assertEquals(Route.OFFLINE, result.route)
            assertNull(result.url)
        } }
    }

    @Test fun publicCleartextPrimaryIsRejectedBeforeAnyProbe() = runBlocking<Unit> {
        FixtureServer().use { direct ->
            try { ServerEndpointResolver(JellyfinApi()).resolve(ServerProfile("fixture", "http://primary.example.invalid", direct.url, "fixture-server")); fail("Cleartext primary accepted") }
            catch (_: IllegalArgumentException) { assertEquals(0, direct.server.requestCount) }
        }
    }
    @Test fun cleartextPrimaryIsLimitedToPrivateNetworkHosts() {
        assertTrue(EndpointSecurity.allowsPrimary("https://fixture.invalid".toHttpUrl()))
        assertTrue(EndpointSecurity.allowsPrimary("https://8.8.8.8".toHttpUrl()))
        for (host in listOf(
            "localhost", "127.0.0.1", "10.0.2.2:8787", "10.1.2.3", "172.16.0.5", "172.31.255.254", "192.168.1.10",
            "100.64.0.1", "100.101.102.103", "100.127.255.254", "jellyfin.local", "media-box.home.local",
            "[::1]", "[fd7a:115c:a1e0::1]",
        )) {
            assertTrue("Rejected HTTP primary $host", EndpointSecurity.allowsPrimary("http://$host".toHttpUrl()))
        }
        for (host in listOf(
            "example.com", "fixture.invalid", "8.8.8.8", "11.0.0.1", "172.15.255.255", "172.32.0.1", "192.169.0.1",
            "100.63.255.255", "100.128.0.1", "10.0.2.2.example", "192.168.1.10.nip.io", "local", "jellyfin.local.example",
            "[2001:db8::1]", "[fe80::1]",
        )) {
            assertFalse("Accepted HTTP primary $host", EndpointSecurity.allowsPrimary("http://$host".toHttpUrl()))
        }
    }
    @Test fun http201CannotVerifyAnEndpoint() = runBlocking<Unit> {
        FixtureServer().use { direct -> FixtureServer().use { remote ->
            direct.enqueueFixture("public-info.json", 201)
            remote.enqueueFixture("public-info.json")
            assertEquals(Route.REMOTE, ServerEndpointResolver(routedApi(remote)).resolve(profile(direct)).route)
        } }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun dispatcherQueueTimeCountsTowardProbeDeadline() = runTest {
        FixtureServer().use { direct -> FixtureServer().use { remote ->
            val dispatcher = okhttp3.Dispatcher().apply { maxRequests = 1; maxRequestsPerHost = 1 }
            val client = OkHttpClient.Builder().dispatcher(dispatcher).readTimeout(0, TimeUnit.SECONDS).build()
            direct.server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val occupying = client.newCall(okhttp3.Request.Builder().url(direct.url + "/occupied").build())
            occupying.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) = Unit
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) { response.close() }
            })
            direct.request()
            try {
                withTimeout(2_000) {
                    ServerEndpointResolver(JellyfinApi(client)).probeDirectUrl(direct.url, "fixture-server")
                }
                fail("Queued probe should time out")
            } catch (_: java.io.IOException) {
                assertEquals(1_200L, currentTime)
                assertEquals(1, direct.server.requestCount)
            } finally { occupying.cancel() }
        } }
    }

}
