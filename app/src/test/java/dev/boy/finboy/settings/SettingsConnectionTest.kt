package dev.boy.finboy.settings

import dev.boy.finboy.BuildConfig
import dev.boy.finboy.core.api.AuthorizationHeader
import dev.boy.finboy.core.api.ClientIdentity
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.api.ServerEndpointResolver
import dev.boy.finboy.core.api.ServerProfile
import dev.boy.finboy.core.data.AuthRepository
import dev.boy.finboy.core.data.AuthSession
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.ClassRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsConnectionTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun directProbeWinsAndOnlySendsPublicInfoRequest() = runBlocking<Unit> {
        FixtureServer().use { primary ->
            FixtureServer().use { direct ->
                val auth = repository(primary, direct)
                val initialRoute = auth.routeState.value
                direct.enqueueFixture("public-info.json")
                val result = SettingsConnection(auth).test(serverId, SettingsEndpoints(primaryUrl, direct.url))
                assertTrue("Expected a successful direct probe, got $result", result is ConnectionProbeState.Success)
                val probe = result as ConnectionProbeState.Success
                assertEquals(ConnectionRoute.DIRECT, probe.route)
                assertTrue(probe.latencyMs >= 0)
                assertPublicProbe(direct)
                assertEquals(0, primary.server.requestCount)
                assertEquals(initialRoute, auth.routeState.value)
            }
        }
    }

    @Test fun unmatchedDirectFallsBackToVerifiedPrimary() = runBlocking<Unit> {
        FixtureServer().use { primary ->
            FixtureServer().use { direct ->
                direct.enqueue(differentServer)
                primary.enqueueSlowPublicInfo()
                val result = SettingsConnection(repository(primary, direct))
                    .test(serverId, SettingsEndpoints(primaryUrl, direct.url))
                assertTrue("Expected a successful primary probe, got $result", result is ConnectionProbeState.Success)
                val probe = result as ConnectionProbeState.Success
                assertEquals(ConnectionRoute.REMOTE, probe.route)
                assertTrue(probe.latencyMs >= 1_900)
                assertPublicProbe(direct)
                assertPublicProbe(primary)
            }
        }
    }

    @Test fun unreachableEndpointReturnsError() = runBlocking<Unit> {
        FixtureServer().use { primary ->
            primary.disconnect()
            val probe = SettingsConnection(repository(primary)).test(serverId, SettingsEndpoints(primaryUrl, null))
            assertTrue(probe is ConnectionProbeState.Error)
            assertFalse((probe as ConnectionProbeState.Error).message.contains(primary.url))
        }
    }

    @Test fun mismatchedPrimaryCannotBeTestedOrSaved() = runBlocking<Unit> {
        FixtureServer().use { primary ->
            val auth = repository(primary)
            val active = requireNotNull(auth.session.value)
            val candidate = SettingsEndpoints("https://new.fixture.invalid", null)
            primary.enqueue(differentServer)
            primary.enqueue(differentServer)
            val connection = SettingsConnection(auth)
            val result = connection.test(serverId, candidate)
            assertTrue(result is ConnectionProbeState.Error)
            assertTrue((result as ConnectionProbeState.Error).message.contains("different Jellyfin server"))
            assertTrue(connection.save(active.accountKey, active.server, candidate)!!.contains("primary endpoint"))
            assertEquals(active.server, auth.session.value?.server)
            assertEquals(active.server, repository(primary).session.value?.server)
            assertPublicProbe(primary)
            assertPublicProbe(primary)
        }
    }

    @Test fun unsavedDirectEndpointWithWrongIdentityCannotBeSaved() = runBlocking<Unit> {
        FixtureServer().use { primary ->
            FixtureServer().use { direct ->
                val auth = repository(primary, direct)
                val active = requireNotNull(auth.session.value)
                primary.enqueueFixture("public-info.json")
                direct.enqueue(differentServer)
                val result = SettingsConnection(auth).save(active.accountKey, active.server, SettingsEndpoints(primaryUrl, direct.url))
                assertEquals("The direct endpoint belongs to a different Jellyfin server.", result)
                assertNull(auth.session.value?.server?.directUrl)
                assertNull(repository(primary, direct).session.value?.server?.directUrl)
                assertPublicProbe(primary)
                assertPublicProbe(direct)
            }
        }
    }

    @Test fun validatedPrimaryAndUnreachableDirectCanBeSaved() = runBlocking<Unit> {
        FixtureServer().use { primary ->
            FixtureServer().use { direct ->
                val auth = repository(primary, direct)
                val active = requireNotNull(auth.session.value)
                val candidate = SettingsEndpoints("https://new.fixture.invalid", direct.url)
                primary.enqueueSlowPublicInfo()
                primary.enqueueFixture("public-info.json")
                repeat(2) {
                    direct.disconnect()
                }
                assertNull(SettingsConnection(auth).save(active.accountKey, active.server, candidate))
                assertEquals(Route.REMOTE, auth.routeState.value.route)
                val saved = requireNotNull(repository(primary, direct).session.value)
                assertEquals(candidate.primaryUrl, saved.server.primaryUrl)
                assertEquals(candidate.directUrl, saved.server.directUrl)
                assertEquals(active.accountKey, saved.accountKey)
                repeat(2) { assertPublicProbe(primary) }
            }
        }
    }

    private fun repository(primary: FixtureServer, direct: FixtureServer? = null): AuthRepository {
        val client = OkHttpClient.Builder().retryOnConnectionFailure(false).addInterceptor { chain ->
            val original = chain.request()
            val url = original.url
            val request = when {
                url.host == "fixture.invalid" || url.host == "new.fixture.invalid" ->
                    original.newBuilder().url(primary.server.url(url.encodedPath)).build()
                direct != null && url.host in setOf("localhost", "127.0.0.1") && url.port == direct.server.port -> original
                else -> error("Connection test must use the in-process fixtures")
            }
            chain.proceed(request)
        }.build()
        val api = JellyfinApi(client, clientIdentity)
        val store = folder.root.resolve("auth.json")
        if (!store.exists()) {
            val server = ServerProfile(serverId, primaryUrl, serverId = serverId)
            val session = AuthSession(server, "fixture-user", "Fixture User", "fixture-settings-token")
            store.writeText(buildJsonObject {
                put("activeAccountKey", session.accountKey)
                putJsonArray("sessions") { add(JellyfinJson.encodeToJsonElement(AuthSession.serializer(), session)) }
                putJsonArray("servers") { add(JellyfinJson.encodeToJsonElement(ServerProfile.serializer(), server)) }
            }.toString())
        }
        return AuthRepository(store, api, ServerEndpointResolver(api))
    }

    private fun assertPublicProbe(fixture: FixtureServer) {
        val request = fixture.request()
        assertEquals("GET", request.method)
        assertEquals("/System/Info/Public", request.path)
        // The shared API includes a client-identification header even on public requests.
        val authorization = request.getHeader("Authorization")
        assertTrue(authorization == null || authorization == AuthorizationHeader.build(clientIdentity))
        assertNull(request.getHeader("X-Emby-Token"))
        assertNull(request.getHeader("X-MediaBrowser-Token"))
        assertNull(request.getHeader("Cookie"))
        assertEquals(0L, request.bodySize)
    }

    private fun FixtureServer.disconnect() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
    }

    private fun FixtureServer.enqueueSlowPublicInfo() {
        server.enqueue(MockResponse().setBody(FixtureServer.fixture("public-info.json"))
            .setHeadersDelay(2, TimeUnit.SECONDS))
    }

    private companion object {
        @ClassRule @JvmField val warmupFolder = TemporaryFolder()
        val clientIdentity = ClientIdentity("Fixture Phone", "fixture-device", BuildConfig.VERSION_NAME)
        const val serverId = "fixture-server"
        const val primaryUrl = "https://fixture.invalid"
        const val differentServer = """{"Id":"different-server","ServerName":"Other Jellyfin"}"""

        @BeforeClass @JvmStatic fun warmUpPublicProbe() = runBlocking<Unit> {
            FixtureServer().use { fixture ->
                val api = JellyfinApi(identity = clientIdentity)
                val auth = AuthRepository(warmupFolder.root.resolve("auth.json"), api, ServerEndpointResolver(api))
                for (attempt in 1..3) {
                    fixture.enqueueFixture("public-info.json")
                    try {
                        auth.probeDirectUrl(fixture.url, expectedServerId = serverId)
                        return@runBlocking
                    } catch (error: IOException) {
                        if (attempt == 3) throw AssertionError("Loopback public-info warmup failed after 3 probes", error)
                    }
                }
            }
        }
    }
}
