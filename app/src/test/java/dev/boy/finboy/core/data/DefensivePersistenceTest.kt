package dev.boy.finboy.core.data

import dev.boy.finboy.core.api.AuthenticationResult
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.PlaybackReport
import dev.boy.finboy.core.api.QuickConnectResult
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.api.ServerEndpointResolver
import dev.boy.finboy.core.api.ServerProfile
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DefensivePersistenceTest {
    @get:Rule val folder = TemporaryFolder()

    private val url = "https://primary.example.invalid"
    private val direct = "https://direct.example.invalid"
    private val token = "synthetic-token-for-unit-tests"
    private val publicInfo = """{"Id":"test-server"}"""
    private val authResult = """{"ServerId":"test-server","AccessToken":"$token","User":{"Id":"test-user"}}"""
    private val challengeResult = """{"Secret":"synthetic-secret","Code":"123456","Authenticated":true}"""

    private fun api(handle: (Request) -> Pair<Int, String> = { error("Unexpected request") }): JellyfinApi =
        JellyfinApi(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = throw UnknownHostException("DNS is disabled in this test")
        }).addInterceptor { chain ->
            val request = chain.request()
            val (status, body) = handle(request)
            Response.Builder().request(request).code(status).message("Test response").protocol(Protocol.HTTP_1_1)
                .body(body.toResponseBody()).build()
        }.build())

    private fun authFile() = File(folder.root, "auth.json")

    private fun seedAuth() = authFile().apply {
        writeText("""{"activeAccountKey":"test-server:test-user","sessions":[{"server":{"id":"test-server","primaryUrl":"$url","serverId":"test-server"},"userId":"test-user","userName":"Test User","accessToken":"$token"}]}""")
    }

    private fun repository(api: JellyfinApi) = AuthRepository(authFile(), api, ServerEndpointResolver(api))

    @Test fun authDiagnosticsOmitResponseSecrets() = runBlocking<Unit> {
        val api = api { 200 to """{"AccessToken":"$token","User":[]}""" }
        val failure = runCatching { api.authenticateByName(url, "test-user", "test-password") }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals("Invalid Jellyfin response", failure?.message)
        // Coroutine stack recovery may attach the same sanitized IOException as the cause.
        generateSequence(failure) { it.cause }.forEach { cause ->
            assertTrue(cause is IOException)
            assertEquals("Invalid Jellyfin response", cause.message)
        }
        assertFalse(AuthenticationResult(accessToken = token).toString().contains(token))
        assertFalse(QuickConnectResult(secret = token, code = "123456").toString().contains(token))
    }

    @Test fun quickConnectKeepsTheOriginThatIssuedItsChallenge() = runBlocking<Unit> {
        val seen = mutableListOf<Pair<String, String>>()
        val api = api { request ->
            val path = request.url.encodedPath
            seen += request.url.host to path
            200 to when (path) {
                "/System/Info/Public" -> publicInfo
                "/QuickConnect/Initiate", "/QuickConnect/Connect" -> challengeResult
                "/Users/AuthenticateWithQuickConnect" -> authResult
                else -> error("Unexpected request path")
            }
        }
        val auth = repository(api)
        val server = ServerProfile("test-server", url, direct, "test-server")
        val challenge: QuickConnectResult = auth.startQuickConnect(server)
        assertTrue(runCatching { auth.pollQuickConnect(server, "unknown-secret") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching {
            auth.authenticateWithQuickConnect(server.copy(directUrl = null), challenge.secret)
        }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(auth.pollQuickConnect(server, challenge.secret).authenticated)
        auth.authenticateWithQuickConnect(server, challenge.secret)
        assertTrue(runCatching { auth.pollQuickConnect(server, challenge.secret) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(listOf("/System/Info/Public", "/QuickConnect/Initiate", "/QuickConnect/Connect", "/Users/AuthenticateWithQuickConnect"), seen.map { it.second })
        assertEquals(setOf("direct.example.invalid"), seen.map { it.first }.toSet())
        assertEquals(direct, auth.credentials().baseUrl)
    }

    @Test fun savedTailnetAddressIsPreferredAndFallsBackToHttps() = runBlocking<Unit> {
        val tailnet = "http://100.101.102.103:8096"
        val file = seedAuth()
        file.writeText(file.readText().replace("\"primaryUrl\":\"$url\"",
            "\"primaryUrl\":\"$url\",\"directUrl\":\"$tailnet\""))
        val hosts = mutableListOf<String>()
        var directReachable = true
        val api = api { request ->
            hosts += request.url.host
            if (request.url.host == "100.101.102.103" && !directReachable) 503 to "" else 200 to publicInfo
        }
        val auth = repository(api)
        assertEquals(Route.DIRECT, auth.resolveEndpoint().route)
        assertEquals(tailnet, auth.credentials().baseUrl)
        directReachable = false
        assertEquals(Route.REMOTE, auth.resolveEndpoint().route)
        assertEquals(url, auth.credentials().baseUrl)
        assertEquals(listOf("100.101.102.103", "100.101.102.103", "primary.example.invalid"), hosts)
    }

    @Test fun libraryCacheOmitsTransientDeliveryCredentials() = runBlocking<Unit> {
        seedAuth()
        val api = api { request -> 200 to when (request.url.encodedPath) {
            "/System/Info/Public" -> publicInfo
            "/Items/movie" -> """{"Id":"movie","MediaSources":[{"Id":"source","TranscodingUrl":"/video?api_key=$token","OpenToken":"$token","RequiredHttpHeaders":{"Authorization":"$token"},"MediaStreams":[{"Index":2,"Type":"Subtitle","DeliveryUrl":"/subtitle?api_key=$token"}]}]}"""
            else -> error("Unexpected request path")
        } }
        val auth = repository(api)
        auth.resolveEndpoint()
        val file = File(folder.root, "library.json")
        LibraryRepository(file, api, auth).use { library ->
            assertEquals(2, library.itemDetail("movie").mediaSources.single().mediaStreams.single().index)
            assertFalse(file.readText().contains(token))
        }
    }

    @Test fun completedStopResumesAtMarkPlayedAfterReopen() = runBlocking<Unit> {
        seedAuth()
        val reports = mutableListOf<PlaybackReport>()
        val marks = AtomicInteger()
        val api = api { request -> when (request.url.encodedPath) {
            "/System/Info/Public" -> 200 to publicInfo
            "/Sessions/Playing", "/Sessions/Playing/Stopped" -> {
                val body = Buffer()
                requireNotNull(request.body).writeTo(body)
                reports += JellyfinJson.decodeFromString<PlaybackReport>(body.readUtf8())
                204 to ""
            }
            "/UserPlayedItems/movie" -> if (marks.incrementAndGet() == 1) 503 to "" else 200 to "{}"
            else -> error("Unexpected request path")
        } }
        val auth = repository(api)
        auth.resolveEndpoint()
        val file = File(folder.root, "outbox.json")
        val start = PlaybackReport("movie", playSessionId = "fixture-session", mediaSourceId = "fixture-source",
            playMethod = "Transcode", audioStreamIndex = 1, subtitleStreamIndex = -1)
        api.reportPlaying(auth.credentials(), start)
        PlaybackSyncOutbox(file, api, auth).bindToCurrentAccount().recordStopped("movie", 15, true,
            context = PlaybackReportContext(start.playSessionId, start.mediaSourceId, start.playMethod, 1, -1))

        PlaybackSyncOutbox(file, api, auth).flushPending()
        val restored = PlaybackSyncOutbox(file, api, auth)
        assertTrue(restored.pending.value.single().stopReported)
        restored.flushPending()
        assertTrue(restored.pending.value.isEmpty())
        assertEquals(listOf(start, start.copy(positionTicks = 15, isPaused = true)), reports)
        assertEquals(2, marks.get())
    }

    @Test fun legacyOutboxRowDecodesWithoutPlaybackContext() {
        val api = api()
        val file = File(folder.root, "outbox.json").apply {
            writeText("""
                [{"id":"legacy","accountKey":"test-server:test-user","itemId":"movie","positionTicks":15,
                  "isPaused":true,"completed":true,"kind":"STOPPED","recordedAtMillis":42}]
            """.trimIndent())
        }
        val restored = PlaybackSyncOutbox(file, api, repository(api)).pending.value.single()
        assertEquals(PendingPlaybackEvent("legacy", "test-server:test-user", "movie", 15, true, true,
            PlaybackEventKind.STOPPED, 42), restored)
    }

    @Test fun outboxPersistsOnlyValidPlaySessionIds() = runBlocking<Unit> {
        seedAuth()
        val api = api()
        val auth = repository(api)
        val file = File(folder.root, "outbox.json")
        val outbox = PlaybackSyncOutbox(file, api, auth)
        val recorder = outbox.bindToCurrentAccount()
        val valid = "a".repeat(127) + "~"
        val invalid = listOf(token, "", " ", "leading space", "line\nbreak", "del\u007f", "café", "a".repeat(129))
        invalid.forEachIndexed { index, id ->
            recorder.recordProgress("movie-$index", 15, false, PlaybackReportContext(playSessionId = id))
        }
        recorder.recordStopped("movie", 20, false, PlaybackReportContext(playSessionId = valid))

        val raw = file.readText()
        assertFalse(raw.contains(token))
        val persisted = JellyfinJson.decodeFromString<List<PendingPlaybackEvent>>(raw)
        assertEquals(List(invalid.size) { null } + valid, persisted.map { it.playSessionId })
    }

    @Test fun newProgressPreservesInFlightEntryAndTerminalDiagnostic() = runBlocking<Unit> {
        seedAuth()
        val sending = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val progressCalls = AtomicInteger()
        val api = api { request -> when (request.url.encodedPath) {
            "/System/Info/Public" -> 200 to publicInfo
            "/Sessions/Playing/Progress" -> if (progressCalls.incrementAndGet() == 1) {
                sending.complete(Unit)
                if (!release.await(5, TimeUnit.SECONDS)) throw IOException("Test synchronization timed out")
                404 to ""
            } else 204 to ""
            else -> error("Unexpected request path")
        } }
        val auth = repository(api)
        auth.resolveEndpoint()
        val file = File(folder.root, "outbox.json")
        val outbox = PlaybackSyncOutbox(file, api, auth)
        outbox.recordProgress("movie", 10, false)
        val sentId = outbox.pending.value.single().id
        val flush = launch { outbox.flushPending() }
        try {
            withTimeout(5_000) { sending.await() }
            outbox.recordProgress("movie", 20, true)
            assertEquals(listOf(10L, 20L), outbox.pending.value.map { it.positionTicks })
        } finally {
            release.countDown()
        }
        flush.join()
        outbox.recordProgress("movie", 30, false)
        val restored = PlaybackSyncOutbox(file, api, auth).pending.value
        assertEquals(listOf(10L, 30L), restored.map { it.positionTicks })
        assertEquals(sentId, restored.first().id)
        assertEquals(404, restored.first().terminalStatusCode)
    }
}
