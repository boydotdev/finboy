package dev.boy.finboy.requests

import dev.boy.finboy.core.api.JellyfinJson
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.EventListener
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class JellyseerrApiTest {
    private val server = MockWebServer()
    private val api = JellyseerrApi(allowDebugHttp = true)
    private val base get() = server.url("/mount/").toString()
    private val cookie = "connect.sid=s%3Aone.signed"

    @Before fun start() = server.start()
    @After fun stop() = server.shutdown()

    @Test fun validatesAndNormalizesServerUrls() {
        assertEquals("https://example.com/mount", normalizeJellyseerrUrl(" HTTPS://EXAMPLE.com:443/mount// "))
        assertEquals("", DEFAULT_JELLYSEERR_URL)
        assertThrows(IllegalArgumentException::class.java) { normalizeJellyseerrUrl(DEFAULT_JELLYSEERR_URL) }
        assertEquals("http://100.101.102.103:5055", normalizeJellyseerrUrl("http://100.101.102.103:5055"))
        for (host in listOf("localhost", "127.0.0.1", "10.0.2.2", "192.168.1.20", "10.0.0.8", "172.16.0.9", "requests.local")) {
            assertEquals("http://$host", normalizeJellyseerrUrl("http://$host", true))
            assertEquals("http://$host", normalizeJellyseerrUrl("http://$host"))
        }
        for (bad in listOf("", "/mount", "https:///missing", "ftp://localhost", "http://localhost.example",
                "http://203.0.113.62", "http://100.128.0.1", "https://u:p@host", "https://@host", "https://host?",
                "https://host/#", "https://host:99999", "https://host\\else")) {
            assertThrows(bad, IllegalArgumentException::class.java) { normalizeJellyseerrUrl(bad, true) }
        }
    }

    private fun next(path: String, method: String = "GET", expectedCookie: String? = cookie): RecordedRequest {
        val req = server.takeRequest()
        assertEquals("/mount/api/v1/$path", req.requestUrl!!.encodedPath)
        assertEquals(method, req.method)
        assertEquals(expectedCookie, req.getHeader("Cookie"))
        assertNull(req.getHeader("Authorization"))
        return req
    }

    private fun enqueue(json: String = "{}") = server.enqueue(MockResponse().setBody(json))

    @Test fun releaseCleartextRequiresALiteralPrivateNetworkHost() = runBlocking<Unit> {
        val offlineClient = OkHttpClient.Builder().addInterceptor { throw IOException("Transport reached") }.build()
        val release = JellyseerrApi(offlineClient, allowDebugHttp = false)
        for (host in listOf("100.101.102.103", "192.168.1.20", "10.0.2.2", "localhost", "127.0.0.1", "requests.local")) {
            assertEquals("http://$host:5055/mount", release.normalizeUrl("http://$host:5055/mount"))
        }
        for (host in listOf("%31%30%30.101.102.103", "100。101。102。103", "100.101.102.103.",
                "100.101.102.103.example", "example@100.101.102.103", "example.com", "203.0.113.61",
                "[::ffff:6465:6667]", "100.128.0.1", "172.32.0.1", "requests.local.example")) {
            val url = "http://$host:5055/mount"
            assertThrows(host, IllegalArgumentException::class.java) { release.normalizeUrl(url) }
            assertTrue(host, runCatching { release.getMe(url, cookie) }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun authEndpointsCaptureOnlySessionCookieAndSendOnlyLoginFields() = runBlocking<Unit> {
        enqueue("""{"version":"2.7.3","updateAvailable":true,"newField":7}""")
        assertEquals("2.7.3", api.getStatus(base).version)
        next("status", expectedCookie = null)
        enqueue("""{"initialized":true,"applicationTitle":"Requests","localLogin":null}""")
        val settings = api.getPublicSettings(base)
        assertTrue(settings.initialized && settings.localLogin)
        next("settings/public", expectedCookie = null)

        fun loginResponse() = MockResponse().addHeader("Set-Cookie", "language=en; Path=/")
            .addHeader("Set-Cookie", "$cookie; Path=/mount; HttpOnly; SameSite=Lax")
            .setBody("""{"id":7,"username":"","jellyfinUsername":"Jelly","permissions":8}""")
        server.enqueue(loginResponse())
        val login = api.signInJellyfin(base, "jelly", "demo")
        assertEquals(cookie, login.sessionCookie)
        assertEquals("Jelly", login.user.displayName)
        fun assertBody(expected: String, request: RecordedRequest) =
            assertEquals(JellyfinJson.parseToJsonElement(expected), JellyfinJson.parseToJsonElement(request.body.readUtf8()))
        assertBody("""{"username":"jelly","password":"demo"}""", next("auth/jellyfin", "POST", null))
        server.enqueue(loginResponse())
        api.signInLocal(base, "mail", "demo")
        assertBody("""{"email":"mail","password":"demo"}""", next("auth/local", "POST", null))
        enqueue("""{"id":7,"email":"mail"}""")
        assertEquals("mail", api.getMe(base, login.sessionCookie).displayName)
        next("auth/me")
        enqueue()
        api.logout(base, cookie)
        next("auth/logout", "POST")
    }

    @Test fun cookieJarCannotInjectAnotherAccountsCookie() = runBlocking<Unit> {
        val jar = object : CookieJar {
            override fun loadForRequest(url: HttpUrl): List<Cookie> = error("Unexpected shared cookie lookup")
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = error("Unexpected shared cookie write")
        }
        val isolated = JellyseerrApi(OkHttpClient.Builder().cookieJar(jar).build(), allowDebugHttp = true)
        for (session in listOf(cookie, "connect.sid=two", null)) {
            enqueue("""{"id":1}""")
            isolated.getMe(base, session)
            next("auth/me", expectedCookie = session)
        }
    }

    @Test fun discoverySearchAndDetailsFollowV273PathsAndMapping() = runBlocking<Unit> {
        val results = """{"results":[{"id":1,"mediaType":"person","name":"Actor"},
            {"id":2,"mediaType":"tv","name":"Show","firstAirDate":"2021-02-01","posterPath":"/p.jpg"},
            {"id":3,"mediaType":"movie","title":"Film","releaseDate":"2025-03-01","mediaInfo":{"status":5}}]}"""
        val endpoints: List<Pair<String, suspend () -> JellyseerrDiscoverPageDto>> = listOf(
            "discover/trending" to { api.discoverTrending(base, cookie, 2) },
            "discover/movies" to { api.discoverMovies(base, cookie, 2) },
            "discover/tv" to { api.discoverTv(base, cookie, 2) },
            "discover/movies/upcoming" to { api.discoverUpcoming(base, cookie, 2) },
            "discover/tv/upcoming" to { api.discoverUpcomingTv(base, cookie, 2) },
            "search" to { api.search(base, cookie, "cats & dogs/猫", 2) },
        )
        for ((path, call) in endpoints) {
            enqueue(results)
            val items = call().catalogItems()
            assertEquals(listOf("Show", "Film"), items.map { it.title })
            assertEquals(MediaAvailability.AVAILABLE, items.last().availability)
            assertEquals("2021", items.first().year)
            assertEquals("https://image.tmdb.org/t/p/w342/p.jpg", items.first().posterUrl)
            val url = next(path).requestUrl!!
            assertEquals("2", url.queryParameter("page"))
            if (path == "search") assertEquals("cats & dogs/猫", url.queryParameter("query"))
        }
        enqueue("""{"id":3,"title":"Film","runtime":98,"backdropPath":"/frame.jpg"}""")
        val movie = api.getMovieDetails(base, cookie, 3).toDetail(7)
        assertEquals(98, movie.runtimeMinutes)
        assertEquals("https://image.tmdb.org/t/p/w780/frame.jpg", movie.backdropUrl)
        next("movie/3")
        enqueue("""{"id":2,"numberOfSeasons":3,"numberOfSeason":1}""")
        val tv = api.getTvDetails(base, cookie, 2)
        assertEquals(3, tv.numberOfSeasons)
        assertEquals(listOf(1, 2, 3), tv.toDetail(7).seasons.map { it.seasonNumber })
        next("tv/2")
    }

    @Test fun requestEndpointsSendOwnerFilterMediaTypeAndSeasons() = runBlocking<Unit> {
        enqueue("""{"pageInfo":{"results":1},"results":[{"id":41,"status":2}]}""")
        assertEquals(41, api.listRequests(base, cookie, 7).results.single().id)
        assertEquals("take=25&skip=0&requestedBy=7&sort=added&sortDirection=desc&filter=all", next("request").requestUrl!!.query)
        enqueue("""{"id":42}""")
        assertEquals(42, api.createMovieRequest(base, cookie, 3).id)
        assertEquals(JellyfinJson.parseToJsonElement("""{"mediaType":"movie","mediaId":3}"""),
            JellyfinJson.parseToJsonElement(next("request", "POST").body.readUtf8()))
        enqueue("""{"id":43}""")
        api.createTvRequest(base, cookie, 2, listOf(3, 1, 1))
        assertEquals(JellyfinJson.parseToJsonElement("""{"mediaType":"tv","mediaId":2,"seasons":[1,3]}"""),
            JellyfinJson.parseToJsonElement(next("request", "POST").body.readUtf8()))
        server.enqueue(MockResponse().setResponseCode(204))
        api.deleteRequest(base, cookie, 43)
        next("request/43", "DELETE")
    }

    @Test fun createPostIsNeverAutomaticallyReplayedByOkHttp() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        enqueue("""{"id":41}""")
        assertTrue(runCatching { api.createMovieRequest(base, cookie, 3) }.isFailure)
        assertEquals(1, server.requestCount)
        next("request", "POST")
    }

    @Test fun cancellingCallerCancelsTheOkHttpCall() = runBlocking<Unit> {
        val cancelled = CountDownLatch(1)
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun canceled(call: Call) { cancelled.countDown() }
        }).build()
        val cancellable = JellyseerrApi(client, allowDebugHttp = true)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val job = launch(Dispatchers.IO) { cancellable.search(base, cookie, "slow") }
        try {
            next("search")
        } finally {
            job.cancelAndJoin()
        }
        cancelled.await()
    }

    @Test fun loginRequiresCookieErrorsHandleNonJsonAndRedirectsAreRefused() = runBlocking<Unit> {
        enqueue("""{"id":7}""")
        assertTrue(runCatching { api.signInLocal(base, "a", "b") }.exceptionOrNull() is IOException)
        next("auth/local", "POST", null)
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"message":"Permission denied"}"""))
        val denied = runCatching { api.getMe(base, cookie) }.exceptionOrNull() as JellyseerrApiException
        assertEquals(403, denied.statusCode)
        assertEquals("Permission denied", denied.serverMessage)
        next("auth/me")
        MockWebServer().use { other ->
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", other.url("/elsewhere")).setBody("<html>"))
            val redirect = runCatching { api.signInJellyfin(base, "a", "b") }.exceptionOrNull() as JellyseerrApiException
            assertEquals(307, redirect.statusCode)
            assertNull(redirect.serverMessage)
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/other")))
            assertTrue(runCatching { api.getMe(base, cookie) }.isFailure)
            assertEquals(0, other.requestCount)
        }
    }

    @Test fun htmlResponsesCannotAcknowledgeReadsWritesOrDeletes() = runBlocking<Unit> {
        for (action in listOf<suspend () -> Unit>(
            { api.getMe(base, cookie) }, { api.createMovieRequest(base, cookie, 7) }, { api.deleteRequest(base, cookie, 7) },
        )) {
            for (code in listOf(200, 401, 403, 503)) {
                server.enqueue(MockResponse().setResponseCode(code).setBody("  <!DOCTYPE html><html>Checking access</html>"))
                assertTrue(runCatching { action() }.exceptionOrNull() is JellyseerrEdgeException)
            }
            server.enqueue(MockResponse().addHeader("Content-Type", "text/html; charset=utf-8").setBody("Checking access"))
            assertTrue(runCatching { action() }.exceptionOrNull() is JellyseerrEdgeException)
        }
        enqueue("unexpected plain text")
        assertTrue(runCatching { api.deleteRequest(base, cookie, 8) }.isFailure)
    }

    @Test fun wholeSeriesQuotaAndEncodedSearchFollowApiContract() = runBlocking<Unit> {
        enqueue("""{"id":7,"status":2}""")
        api.createTvRequest(base, cookie, 12, null)
        assertEquals(JellyfinJson.parseToJsonElement("""{"mediaType":"tv","mediaId":12,"seasons":"all"}"""),
            JellyfinJson.parseToJsonElement(next("request", "POST").body.readUtf8()))
        enqueue("""{"movie":{"limit":1,"remaining":0,"restricted":true,"next":"tomorrow"},"tv":{"limit":0,"used":0}}""")
        assertEquals("tomorrow", api.getQuota(base, cookie, 5).movie?.next)
        next("user/5/quota")
        enqueue("""{"results":[]}""")
        api.search(base, cookie, "a b +")
        assertTrue(next("search").path!!.contains("query=a%20b%20%2B"))
    }

    @Test fun malformedSuccessfulPayloadIsNotAnEmptySearchOrValidRequestFeed() = runBlocking<Unit> {
        enqueue("""{"message":"Unknown endpoint"}""")
        assertTrue(runCatching { api.search(base, cookie, "titled") }.isFailure)
        enqueue("""{"pageInfo":{"results":0}}""")
        assertTrue(runCatching { api.listRequests(base, cookie, 1) }.isFailure)
        enqueue("""{"results":[]}""")
        assertTrue(api.search(base, cookie, "titled").results.isEmpty())
    }
}
