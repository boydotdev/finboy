package dev.boy.finboy.requests

import dev.boy.finboy.core.api.JellyfinJson
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JellyseerrRepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private lateinit var repo: JellyseerrRepository
    private val requests = ConcurrentLinkedQueue<RecordedRequest>()
    private val base get() = server.url("/").toString().trimEnd('/')
    private val disk get() = File(folder.root, "jellyseerr.json")
    @Volatile private var custom: (RecordedRequest) -> MockResponse? = { null }

    private fun response(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setBody(body)
    private val RecordedRequest.endpoint get() = requestUrl!!.encodedPath.removePrefix("/api/v1/")
    private var nowMillis = 100_000L
    private fun repository() = JellyseerrRepository(folder.root, JellyseerrApi(allowDebugHttp = true)) { nowMillis }
    private fun stored() = JellyfinJson.decodeFromString<JellyseerrStoreData>(disk.readText())

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                custom(request)?.let { return it }
                val userId = if (request.getHeader("Cookie") == "connect.sid=user2") 2 else 1
                return when (request.endpoint) {
                    "auth/jellyfin", "auth/local" -> {
                        val id = if (request.body.clone().readUtf8().contains("user2")) 2 else 1
                        response("""{"id":$id,"username":"User $id","permissions":40}""")
                            .addHeader("Set-Cookie", "connect.sid=user$id; Path=/; HttpOnly")
                    }
                    "auth/me" -> response("""{"id":$userId,"username":"User $userId","permissions":40}""")
                    "auth/logout" -> response("{}")
                    "status" -> response("""{"version":"2.7.3"}""")
                    "settings/public" -> response("""{"initialized":true,"partialRequestsEnabled":true}""")
                    "user/1/quota", "user/2/quota" -> response("""{"movie":{"limit":0,"restricted":false},"tv":{"limit":0,"restricted":false}}""")
                    "request" -> response("""{"results":[]}""")
                    "discover/movies", "discover/tv", "discover/movies/upcoming", "discover/tv/upcoming", "discover/trending", "search" ->
                        response("""{"results":[{"id":11,"mediaType":"movie","title":"Movie"}]}""")
                    "movie/11" -> response(movie())
                    "tv/22" -> response(tv())
                    else -> response("Unknown fixture path", 404)
                }
            }
        }
        server.start()
        repo = repository()
    }

    @After fun stop() = server.shutdown()

    private suspend fun login(owner: String = "server:one", local: Boolean = false) {
        repo.setActiveOwner(owner, if (local) "user2" else "user1")
        repo.saveServerUrl(base).getOrThrow()
        if (local) repo.signInLocal("user2@mail", "test-password").getOrThrow()
        else repo.signInWithJellyfin("user1", "test-password").getOrThrow()
    }

    private fun movie(status: Int = 1, existing: String = "") = """{"id":11,"title":"Real movie title",
        "posterPath":"/movie.jpg","releaseDate":"2024-12-01",
        "mediaInfo":{"status":$status,"jellyfinMediaId":"library-movie","requests":[$existing]}}"""
    private fun tv() = """{"id":22,"name":"Real show title","firstAirDate":"2019-07-03","posterPath":"/show.jpg",
        "numberOfSeasons":4,"seasons":[{"seasonNumber":0},{"seasonNumber":1,"episodeCount":10,"airDate":"2019-07-03"},
        {"seasonNumber":2},{"seasonNumber":3},{"seasonNumber":4}],
        "mediaInfo":{"status":4,"seasons":[{"seasonNumber":1,"status":5},{"seasonNumber":2,"status":3}],
        "requests":[{"id":70,"status":1,"requestedBy":{"id":2},"seasons":[{"seasonNumber":2}]},
        {"id":71,"status":1,"requestedBy":{"id":1},"seasons":[{"seasonNumber":3}]},
        {"id":72,"status":3,"requestedBy":{"id":1},"seasons":[{"seasonNumber":4}]}]}}"""

    private fun row(id: Int, type: String, mediaId: Int, userId: Int = 1, status: Int = 1, mediaStatus: Int = 2) =
        """{"id":$id,"type":"$type","status":$status,"requestedBy":{"id":$userId,"username":"User $userId"},
            "createdAt":"2025-01-07","media":{"tmdbId":$mediaId,"status":$mediaStatus},"seasons":[{"seasonNumber":2}]}"""

    @Test fun probeBothEndpointsAndPersistSessionsPerOwner() = runBlocking<Unit> {
        assertTrue(repo.probeServer(base).getOrThrow().initialized)
        assertEquals(setOf("settings/public", "status"), requests.map { it.endpoint }.toSet())
        login()
        login("server:two", local = true)
        repo.setActiveOwner("server:one", "alice")
        assertEquals(RequestsAuthState.SignedIn(1, "User 1"), repo.state.value.authState)
        assertEquals("alice", repo.state.value.suggestedUsername)
        assertEquals("user1", repo.state.value.loginName)
        repo.verifySession().getOrThrow()
        assertEquals("connect.sid=user1", requests.last().getHeader("Cookie"))
        repo.setActiveOwner("server:two", "bob")
        repo.verifySession().getOrThrow()
        assertEquals("connect.sid=user2", requests.last().getHeader("Cookie"))
        assertEquals(40, stored().accounts.getValue("server:two").userPermissions)
        assertFalse(disk.readText().contains("test-password"))
        assertTrue(repo.saveServerUrl("http://external.example").isFailure)
        repo.saveServerUrl(base + "/").getOrThrow()
        assertEquals("connect.sid=user2", stored().accounts.getValue("server:two").sessionCookie)
        repo.saveServerUrl("https://example.com").getOrThrow()
        assertNull(stored().accounts.getValue("server:two").sessionCookie)
        assertTrue(repo.state.value.authState is RequestsAuthState.SignedOut)
        repo.setActiveOwner("server:one", null)
        repo.signOut().getOrThrow()
        assertEquals("auth/logout", requests.last().endpoint)
        assertEquals("connect.sid=user1", requests.last().getHeader("Cookie"))
        assertNull(stored().accounts.getValue("server:one").sessionCookie)
        repo.setActiveOwner(null, null)
        assertEquals(RequestsAuthState.Unconfigured, repo.state.value.authState)
    }

    @Test fun oldOwnersLate401CannotExpireNewOwner() = runBlocking<Unit> {
        login()
        val sent = CountDownLatch(1)
        val release = CountDownLatch(1)
        custom = {
            if (it.endpoint == "movie/11") {
                sent.countDown()
                release.await()
                response("""{"message":"Unauthorized"}""", 401)
            } else null
        }
        val old = async(Dispatchers.IO) { repo.loadMediaDetail(11, RequestMediaType.MOVIE) }
        try {
            withContext(Dispatchers.IO) { sent.await() }
            login("server:two", local = true)
        } finally { release.countDown() }
        assertEquals(401, (old.await().exceptionOrNull() as JellyseerrApiException).statusCode)
        assertNull(stored().accounts.getValue("server:one").sessionCookie)
        assertEquals(RequestsAuthState.SignedIn(2, "User 2"), repo.state.value.authState)
        assertEquals("connect.sid=user2", stored().accounts.getValue("server:two").sessionCookie)
        assertEquals(RequestSheetState.Hidden, repo.state.value.sheet)
    }

    @Test fun late401FromPreviousLoginCannotInvalidateReplacementCookieForSameOwner() = runBlocking<Unit> {
        login()
        val sent = CountDownLatch(1)
        val release = CountDownLatch(1)
        custom = { if (it.endpoint == "movie/11") {
            sent.countDown()
            release.await()
            response("""{"message":"Unauthorized"}""", 401)
        } else null }
        val old = async(Dispatchers.IO) { repo.loadMediaDetail(11, RequestMediaType.MOVIE) }
        try {
            withContext(Dispatchers.IO) { sent.await() }
            repo.signInLocal("user2@mail", "test-password").getOrThrow()
        } finally { release.countDown() }
        assertTrue(old.await().isFailure)
        assertEquals("connect.sid=user2", stored().accounts.getValue("server:one").sessionCookie)
        assertEquals(RequestsAuthState.SignedIn(2, "User 2"), repo.state.value.authState)
        assertTrue(repo.state.value.myRequests.isEmpty())
    }

    @Test fun expiryDuringHydrationClearsDiskAndShowsSignInMessage() = runBlocking<Unit> {
        login()
        custom = { when (it.endpoint) {
            "request" -> response("""{"results":[${row(8, "movie", 11)}]}""")
            "movie/11" -> response("""{"message":"Unauthorized"}""", 401)
            else -> null
        } }
        assertTrue(repo.loadMyRequests().isFailure)
        assertEquals(RequestsAuthState.SignedOut("Session expired — sign in again"), repo.state.value.authState)
        assertNull(stored().accounts.getValue("server:one").sessionCookie)
        val restored = repository()
        restored.setActiveOwner("server:one", null)
        assertTrue(restored.state.value.authState is RequestsAuthState.SignedOut)
    }

    @Test fun discoveryRetainsGoodShelvesAndRevalidatesFailedShelf() = runBlocking<Unit> {
        login()
        custom = { if (it.endpoint == "discover/tv/upcoming") response("Unavailable", 503) else null }
        repo.loadDiscover().getOrThrow()
        assertEquals(setOf(RequestShelf.UPCOMING_SHOWS), repo.state.value.shelfErrors.keys)
        assertEquals(4, repo.state.value.shelves.size)
        custom = { null }
        repo.loadDiscover().getOrThrow()
        assertEquals(RequestShelf.entries.toSet(), repo.state.value.shelves.keys)
        assertTrue(repo.state.value.shelves.values.all { it.single().tmdbId == 11 })
        val count = requests.size
        repo.loadDiscover().getOrThrow()
        assertEquals(count, requests.size)
        val restored = repository()
        restored.setActiveOwner("server:one", null)
        assertEquals(repo.state.value.shelves, restored.state.value.shelves)
        custom = { if (it.endpoint == "discover/trending") response("unavailable", 503) else null }
        restored.loadDiscover(force = true).getOrThrow()
        assertEquals(setOf(RequestShelf.TRENDING), restored.state.value.shelfErrors.keys)
        assertEquals(11, restored.state.value.shelves.getValue(RequestShelf.TRENDING).single().tmdbId)
    }

    @Test fun hydratesDistinctTitlesConcurrentlyAndRestoresCardsOffline() = runBlocking<Unit> {
        login()
        custom = { when (it.endpoint) {
            "request" -> response("""{"results":[${row(8, "movie", 11)},${row(9, "tv", 22, status = 2)},
                ${row(10, "movie", 11)},${row(99, "movie", 999, userId = 2)}]}""")
            else -> null
        } }
        repo.loadMyRequests().getOrThrow()
        val cards = repo.state.value.myRequests
        assertEquals(listOf("Real movie title", "Real show title", "Real movie title"), cards.map { it.title })
        assertEquals(listOf("2024", "2019", "2024"), cards.map { it.year })
        assertEquals("https://image.tmdb.org/t/p/w342/show.jpg", cards[1].posterUrl)
        assertEquals("library-movie", cards.first().jellyfinMediaId)
        assertEquals(listOf(2), cards[1].seasons)
        assertTrue(cards.first().canCancel)
        assertFalse(cards[1].canCancel)
        repo.loadMyRequests().getOrThrow()
        assertEquals(1, requests.count { it.endpoint == "movie/11" })
        assertEquals(2, requests.count { it.endpoint == "tv/22" })
        assertEquals(cards, stored().accounts.getValue("server:one").cachedRequests)
        custom = { response("unavailable", 503) }
        val restored = repository()
        restored.setActiveOwner("server:one", null)
        assertEquals(cards, restored.state.value.myRequests)
        assertTrue(restored.loadMyRequests().isFailure)
        assertEquals(cards, restored.state.value.myRequests)
        restored.setActiveOwner("server:other", null)
        assertTrue(restored.state.value.myRequests.isEmpty())
    }

    @Test fun mapsSeasonsSpecialsAndCancellationOwnership() = runBlocking<Unit> {
        login()
        val show = repo.loadMediaDetail(22, RequestMediaType.TV).getOrThrow()
        assertEquals(listOf(0, 1, 2, 3, 4), show.seasons.map { it.seasonNumber })
        assertEquals(listOf(true, false, false, false, true), show.seasons.map { it.selectable })
        assertEquals(10, show.seasons[1].episodeCount)
        assertEquals("2019", show.seasons[1].year)
        assertTrue(show.seasons[3].alreadyRequested)
        assertEquals(71, show.existingRequestId)
        assertEquals(71, show.cancellationTarget(null)?.id)
        assertEquals(setOf(4), (repo.state.value.sheet as RequestSheetState.Loaded).selectedSeasons)
        repo.toggleSeason(0)
        assertEquals(setOf(0, 4), (repo.state.value.sheet as RequestSheetState.Loaded).selectedSeasons)
        repo.toggleSeason(0)
        repo.toggleSeason(2)
        assertEquals(setOf(4), (repo.state.value.sheet as RequestSheetState.Loaded).selectedSeasons)
        for (info in listOf("""{"seasons":[{"seasonNumber":0,"status":5}]}""",
                """{"requests":[{"id":3,"status":1,"requestedBy":{"id":2},"seasons":[{"seasonNumber":0}]}]}""")) {
            custom = { response("""{"id":22,"numberOfSeasons":2,"mediaInfo":$info}""") }
            val special = repo.loadMediaDetail(22, RequestMediaType.TV).getOrThrow()
            assertEquals(listOf(0, 1, 2), special.seasons.map { it.seasonNumber })
            assertFalse(special.seasons.first().selectable)
            assertNull(special.cancellationTarget(null))
        }
    }

    @Test fun createAndCancelRefreshCurrentDetailRequestsAndCatalog() = runBlocking<Unit> {
        login()
        var requested = false
        custom = { req -> when {
            req.method == "POST" && req.endpoint == "request" -> {
                requested = true
                response("""{"id":37,"status":1}""", 201)
            }
            req.method == "DELETE" && req.endpoint == "request/37" -> {
                requested = false
                response("", 204)
            }
            req.endpoint == "movie/11" && requested -> response(movie(2, """{"id":37,"status":1,"requestedBy":{"id":1}}"""))
            req.endpoint == "request" && requested -> response("""{"results":[${row(37, "movie", 11)}]}""")
            req.endpoint.startsWith("discover/") && requested -> response("""{"results":[{"id":11,"mediaType":"movie","mediaInfo":{"status":2}}]}""")
            else -> null
        } }
        repo.loadDiscover().getOrThrow()
        repo.loadMediaDetail(11, RequestMediaType.MOVIE).getOrThrow()
        repo.requestMovie(11).getOrThrow()
        val sheet = repo.state.value.sheet as RequestSheetState.Loaded
        assertEquals(37, sheet.cancelTarget?.id)
        assertFalse(sheet.submitting)
        assertEquals(37, sheet.detail.existingRequestId)
        assertEquals(37, repo.state.value.myRequests.single().requestId)
        assertEquals(MediaAvailability.PENDING, repo.state.value.shelves.getValue(RequestShelf.TRENDING).single().availability)
        repo.cancelRequest(37).getOrThrow()
        assertNull((repo.state.value.sheet as RequestSheetState.Loaded).detail.existingRequestId)
        assertTrue(repo.state.value.myRequests.isEmpty())
        assertTrue(stored().accounts.getValue("server:one").cachedRequests.isEmpty())
        repo.loadMediaDetail(22, RequestMediaType.TV).getOrThrow()
        repo.requestTv(22, listOf(4)).getOrThrow()
        assertEquals("Seasons requested", (repo.state.value.sheet as RequestSheetState.Loaded).feedbackMessage)
        assertEquals(2, requests.count { it.method == "POST" && it.endpoint == "request" })
        assertEquals(2, requests.count { it.endpoint == "tv/22" })
    }

    @Test fun cancellationRequiresAnEmptySuccessBodyAndRollsBackUnconfirmedDeletes() = runBlocking<Unit> {
        login()
        var body = "{}"
        custom = { req -> when {
            req.method == "DELETE" -> response(body)
            req.endpoint == "request" -> response("""{"results":[${row(8, "movie", 11)}]}""")
            else -> null
        } }
        repo.loadMyRequests().getOrThrow()
        val rows = repo.state.value.myRequests
        for (unexpected in listOf("""{"message":"Upstream unavailable"}""", " ", "unexpected", "\uFEFF")) {
            body = unexpected
            assertTrue(repo.cancelRequest(8).isFailure)
            assertEquals(rows, repo.state.value.myRequests)
            assertEquals(rows, stored().accounts.getValue("server:one").cachedRequests)
            assertEquals(1, repo.state.value.myRequestsTotal)
            assertFalse(repo.state.value.errorMessage.isNullOrBlank())
        }
        body = ""
        repo.cancelRequest(8).getOrThrow()
        assertTrue(stored().accounts.getValue("server:one").cachedRequests.isEmpty())
    }

    @Test fun committedMutationSurvivesRefreshFailureAndRejectedMutationLeavesSheetRetryable() = runBlocking<Unit> {
        login()
        repo.loadMediaDetail(11, RequestMediaType.MOVIE).getOrThrow()
        custom = { if (it.method == "POST") response("""{"message":"Request limit reached"}""", 403) else null }
        assertTrue(repo.requestMovie(11).isFailure)
        val rejected = repo.state.value.sheet as RequestSheetState.Loaded
        assertFalse(rejected.submitting)
        assertEquals("Request limit reached", rejected.errorMessage)
        custom = { when {
            it.method == "POST" -> response("""{"id":55}""", 201)
            it.endpoint == "movie/11" -> response("Unavailable", 503)
            else -> null
        } }
        repo.requestMovie(11).getOrThrow()
        val sent = repo.state.value.sheet as RequestSheetState.Loaded
        assertEquals("Movie requested", sent.feedbackMessage)
        assertTrue(sent.errorMessage.orEmpty().contains("Refresh failed"))
        assertFalse(sent.submitting)
    }

    @Test fun unauthorizedCredentialsNeverCreateSessionAndExpiredLogoutClearsLocalState() = runBlocking<Unit> {
        repo.setActiveOwner("server:one", "user1")
        repo.saveServerUrl(base).getOrThrow()
        custom = { response("""{"message":"Invalid credentials"}""", 401) }
        val failed = repo.signInWithJellyfin("user1", "test-password").exceptionOrNull() as JellyseerrApiException
        assertEquals(401, failed.statusCode)
        assertNull(stored().accounts.getValue("server:one").sessionCookie)
        assertTrue(repo.state.value.authState is RequestsAuthState.SignedOut)
        custom = { null }
        repo.signInWithJellyfin("user1", "test-password").getOrThrow()
        custom = { response("""{"message":"Unauthorized"}""", 401) }
        repo.signOut().getOrThrow()
        assertNull(stored().accounts.getValue("server:one").sessionCookie)
        assertEquals(RequestsAuthState.SignedOut("Session expired — sign in again"), repo.state.value.authState)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun searchDebouncesAndSelectingModeDiscardsOldResult() = runTest {
        login()
        val sent = CountDownLatch(1)
        val release = CountDownLatch(1)
        custom = { req ->
            if (req.endpoint == "search" && req.requestUrl!!.queryParameter("query") == "old") {
                sent.countDown()
                release.await()
            }
            null
        }
        val superseded = launch(start = CoroutineStart.UNDISPATCHED) { repo.search("unused").getOrThrow() }
        val old = launch(start = CoroutineStart.UNDISPATCHED) { repo.search("old").getOrThrow() }
        testScheduler.advanceTimeBy(250)
        testScheduler.runCurrent()
        try {
            withContext(Dispatchers.IO) { sent.await() }
            repo.selectTab(RequestsTabMode.MY_REQUESTS)
        } finally { release.countDown() }
        old.join()
        superseded.join()
        assertEquals(listOf("old"), requests.filter { it.endpoint == "search" }.map { it.requestUrl!!.queryParameter("query") })
        assertTrue(repo.state.value.searchResults.isEmpty())
        assertTrue(repo.state.value.searchQuery.isEmpty())
        assertFalse(repo.state.value.searchPage.loading)
        repo.refreshVisible().getOrThrow()
        assertEquals("request", requests.last().endpoint)
    }

    @Test fun explicitFinboySignOutForgetsOnlyThatOwnerAndLogsOutItsOldSession() = runBlocking<Unit> {
        login()
        login("server:two", local = true)
        val remote = CountDownLatch(1)
        custom = { req ->
            if (req.endpoint == "auth/logout" && req.getHeader("Cookie") == "connect.sid=user1") remote.countDown()
            null
        }
        repo.forgetOwner("server:one")
        withContext(Dispatchers.IO) { remote.await() }
        assertFalse("server:one" in stored().accounts)
        assertEquals(RequestsAuthState.SignedIn(2, "User 2"), repo.state.value.authState)
        repo.setActiveOwner("server:one", "alice")
        assertEquals(RequestsAuthState.SignedOut(), repo.state.value.authState)
        assertEquals(DEFAULT_JELLYSEERR_URL, repo.state.value.baseUrl)
        assertEquals("alice", repo.state.value.suggestedUsername)
    }

    @Test fun explicitSignOutPurgesStoreCopiesAndKeepsOtherUsers() = runBlocking<Unit> {
        login("server:two", local = true)
        login()
        val copy = File(folder.root, ".jellyseerr.json.recovery-fixture.json")
        disk.copyTo(copy)
        val backup = File(folder.root, "jellyseerr.json.bak")
        disk.copyTo(backup)
        val unrelated = File(folder.root, "auth.json.bak").apply { writeText("keep") }

        repo.signOut().getOrThrow()
        assertFalse(copy.exists())
        assertFalse(backup.exists())
        assertFalse(disk.readText().contains("connect.sid=user1"))
        assertEquals("connect.sid=user2", stored().accounts.getValue("server:two").sessionCookie)
        assertEquals("keep", unrelated.readText())
    }

    @Test fun forgetOwnerPurgesOriginalAndRecoveryCopiesAfterDecodeFailure() = runBlocking<Unit> {
        disk.writeText("""{"accounts":{"server:one":{"sessionCookie":"connect.sid=forgotten"""")
        File(folder.root, ".jellyseerr.json.crashed.tmp").writeText(disk.readText())
        File(folder.root, ".jellyseerr.json.recovery-previous.json").writeText(disk.readText())
        repo = repository()
        repo.setActiveOwner("server:one", null)
        repo.forgetOwner("server:one")
        assertTrue(stored().accounts.isEmpty())
        assertEquals(listOf(disk), folder.root.listFiles()!!.toList())
        assertFalse(disk.readText().contains("connect.sid=forgotten"))
    }

    @Test fun verificationShowsErrorsAndOnlyJson401ExpiresTheCookie() = runBlocking<Unit> {
        login()
        repo.loadDiscover().getOrThrow()
        val account = stored().accounts.getValue("server:one")
        for ((failure, expected) in listOf(response("{}", 403) to RequestsVerification.FAILED,
                response("{}", 503) to RequestsVerification.UNREACHABLE,
                response("<html>Sign in to Cloudflare</html>", 401) to RequestsVerification.FAILED,
                response("", 401) to RequestsVerification.FAILED,
                response("Unauthorized", 401) to RequestsVerification.FAILED,
                response("{}", 401) to RequestsVerification.FAILED,
                response("""{"message":"Gateway login required"}""", 401) to RequestsVerification.FAILED,
                response("""{"message":"Unauthorized","statusCode":401,"gateway":"proxy"}""", 401)
                    .setHeader("Content-Type", "application/json") to RequestsVerification.FAILED,
                response("""{"message":"Unauthorized"}""", 401).setHeader("Content-Type", "text/plain") to RequestsVerification.FAILED)) {
            custom = { failure }
            assertTrue(repo.verifySession().isFailure)
            assertEquals(expected, repo.state.value.verification)
            assertTrue(repo.state.value.authState is RequestsAuthState.SignedIn)
            assertEquals(account, stored().accounts.getValue("server:one"))
            assertEquals(account.cachedShelves, repo.state.value.shelves)
        }
        custom = { response("""{"message":"cookie 'connect.sid' required","errors":[{"path":"/api/v1/auth/me","message":"cookie 'connect.sid' required"}]}""", 401).setHeader("Content-Type", "application/json") }
        assertTrue(repo.verifySession().isFailure)
        assertEquals("user1", repo.state.value.suggestedUsername)
        assertNull(stored().accounts.getValue("server:one").sessionCookie)
    }

    @Test fun stalledVerificationLeavesCachedShelvesAndHistoryAccessible() = runBlocking<Unit> {
        login()
        custom = { if (it.endpoint == "request") response("""{"results":[${row(8, "movie", 11)}]}""") else null }
        repo.loadDiscover().getOrThrow()
        repo.loadMyRequests().getOrThrow()
        val restored = repository()
        restored.setActiveOwner("server:one", null)
        val sent = CountDownLatch(1)
        val release = CountDownLatch(1)
        custom = { if (it.endpoint == "auth/me") {
            sent.countDown()
            release.await()
        }; null }
        val check = async { restored.verifySession() }
        try {
            withContext(Dispatchers.IO) { sent.await() }
            assertEquals(8, restored.state.value.myRequests.single().requestId)
            assertEquals(5, restored.state.value.shelves.size)
            assertEquals(RequestsVerification.UNVERIFIED, restored.state.value.verification)
        } finally { release.countDown() }
        check.await().getOrThrow()
        assertEquals(RequestsVerification.CONNECTED, restored.state.value.verification)
    }

    @Test fun shelfAndSearchRetryFailedPageAndStopAtEndWithUniqueMediaKeys() = runTest {
        login()
        var failPageTwo = true
        custom = { req -> when (req.requestUrl!!.queryParameter("page")) {
            "1" -> response("""{"page":1,"totalPages":2,"results":[{"id":1,"mediaType":"movie","title":"Film"}]}""")
            "2" -> if (failPageTwo) response("failed", 503) else response("""{"page":2,"totalPages":2,"results":[
                {"id":1,"mediaType":"movie","title":"Film"},{"id":1,"mediaType":"tv","name":"Show"}]}""")
            else -> null
        } }
        for (search in listOf(false, true)) {
            if (search) repo.search("film").getOrThrow() else {
                repo.openShelf(RequestShelf.TRENDING)
                repo.refreshVisible().getOrThrow()
            }
            fun page() = if (search) repo.state.value.searchPage else repo.state.value.gridPage
            fun items() = if (search) repo.state.value.searchResults else repo.state.value.gridItems
            failPageTwo = true
            assertTrue(repo.loadNextPage().isFailure)
            assertNotNull(page().error)
            assertEquals("Film", items().single().title)
            failPageTwo = false
            repo.loadNextPage().getOrThrow()
            assertNull(page().error)
            assertFalse(page().hasMore)
            assertEquals(listOf("Film", "Show"), items().map { it.title })
            val count = requests.size
            repo.loadNextPage().getOrThrow()
            assertEquals(count, requests.size)
            repo.refreshVisible().getOrThrow()
            assertTrue(page().hasMore)
            assertEquals("1", requests.last().requestUrl!!.queryParameter("page"))
        }
    }

    @Test fun paginationStopsOnRepeatedItemsOrUnexpectedPage() = runTest {
        login()
        for (wrongNumber in listOf(false, true)) {
            for (search in listOf(false, true)) {
                custom = { req ->
                    val page = req.requestUrl!!.queryParameter("page")!!.toInt()
                    val number = if (wrongNumber) 1 else page
                    val id = if (wrongNumber) page else 1
                    response("""{"page":$number,"totalPages":1001,"results":[{"id":$id,"mediaType":"movie"}]}""")
                }
                if (search) repo.search("film").getOrThrow() else {
                    repo.openShelf(RequestShelf.TRENDING)
                    repo.refreshVisible().getOrThrow()
                }
                repo.loadNextPage().getOrThrow()
                val ui = repo.state.value
                assertFalse((if (search) ui.searchPage else ui.gridPage).hasMore)
                assertEquals(listOf(1), (if (search) ui.searchResults else ui.gridItems).map { it.tmdbId })
                val calls = requests.size
                repo.loadNextPage().getOrThrow()
                assertEquals(calls, requests.size)
            }
            custom = { req -> if (req.endpoint == "request") {
                val skip = req.requestUrl!!.queryParameter("skip")!!.toInt()
                val page = if (wrongNumber) 1 else 1 + skip / 25
                val rows = (1..25).joinToString { row(if (wrongNumber) it + skip else it, "movie", 11) }
                response("""{"pageInfo":{"page":$page,"results":500},"results":[$rows]}""")
            } else null }
            repo.selectTab(RequestsTabMode.MY_REQUESTS)
            repo.refreshVisible().getOrThrow()
            repo.loadNextPage().getOrThrow()
            assertFalse(repo.state.value.myRequestsPage.hasMore)
            assertEquals((1..25).toSet(), repo.state.value.myRequests.map { it.requestId }.toSet())
            val calls = requests.size
            repo.loadNextPage().getOrThrow()
            assertEquals(calls, requests.size)
        }
    }

    @Test fun historyPagesUseRawOffsetTotalAndSurviveBadTitles() = runBlocking<Unit> {
        login()
        var failSecond = true
        custom = { req -> when {
            req.endpoint == "request" && req.requestUrl!!.queryParameter("skip") == "0" ->
                response("""{"pageInfo":{"results":3},"results":[${row(6, "movie", 11)},${row(5, "movie", 404)}]}""")
            req.endpoint == "request" && failSecond -> response("retry", 500)
            req.endpoint == "request" -> response("""{"pageInfo":{"results":3},"results":[${row(4, "tv", 22)}]}""")
            else -> null
        } }
        repo.selectTab(RequestsTabMode.MY_REQUESTS)
        repo.refreshVisible().getOrThrow()
        assertEquals(3, repo.state.value.myRequestsTotal)
        assertEquals(listOf("Real movie title", "Movie #404"), repo.state.value.myRequests.map { it.title })
        assertTrue(repo.loadNextPage().isFailure)
        assertEquals(2, repo.state.value.myRequests.size)
        failSecond = false
        repo.loadNextPage().getOrThrow()
        assertEquals(listOf(6, 5, 4), repo.state.value.myRequests.map { it.requestId })
        assertFalse(repo.state.value.myRequestsPage.hasMore)
        assertEquals(listOf("0","2","2"), requests.filter { it.endpoint == "request" }.map { it.requestUrl!!.queryParameter("skip") })
    }

    @Test fun restoredLargeHistoryHydratesOnlyTheRequestedPageAndKeysTitlesByType() = runBlocking<Unit> {
        login()
        val stored = stored()
        val owner = "server:one"
        val account = stored.accounts.getValue(owner)
        val cached = (367 downTo 1).map { id ->
            UserRequestEntry(id, id, RequestMediaType.MOVIE, "Cached $id", null, null, RequestApprovalStatus.COMPLETED,
                MediaAvailability.AVAILABLE, emptyList(), null, null, null, false)
        }
        disk.writeText(JellyfinJson.encodeToString(stored.copy(accounts = mapOf(owner to
            account.copy(cachedTotal = 367, cachedRequests = cached)))))
        repo = repository()
        repo.setActiveOwner(owner, null)
        assertEquals(cached, repo.state.value.myRequests)
        custom = { req -> when {
            req.endpoint == "request" -> {
                val url = req.requestUrl!!
                val skip = url.queryParameter("skip")!!.toInt()
                val take = url.queryParameter("take")!!.toInt()
                val rows = (skip until minOf(367, skip + take)).joinToString { index ->
                    val type = if (index % 2 == 0) "movie" else "tv"
                    row(367 - index, type, 90 + index / 25, status = 5)
                }
                response("""{"pageInfo":{"results":367},"results":[$rows]}""")
            }
            req.endpoint.startsWith("movie/") -> response("""{"id":${req.endpoint.substringAfter('/')},"title":"A film"}""")
            req.endpoint.startsWith("tv/") -> response("""{"id":${req.endpoint.substringAfter('/')},"name":"A show"}""")
            else -> null
        } }
        fun detailReads() = requests.filter { it.endpoint.startsWith("tv/") || it.endpoint.startsWith("movie/") }
            .map { it.endpoint }.sorted()
        repo.refreshRequestCount().getOrThrow()
        assertTrue(detailReads().isEmpty())
        repo.selectTab(RequestsTabMode.MY_REQUESTS)
        repo.refreshVisible().getOrThrow()
        assertEquals(367, repo.state.value.myRequestsTotal)
        assertEquals(25, repo.state.value.myRequests.size)
        assertEquals(listOf("A film", "A show"), repo.state.value.myRequests.take(2).map { it.title })
        assertEquals(listOf("movie/90", "tv/90"), detailReads())
        repo.loadNextPage().getOrThrow()
        repo.refreshVisible(firstVisibleRequestId = 342).getOrThrow()
        assertEquals(50, repo.state.value.myRequests.size)
        assertEquals(listOf("movie/90", "movie/91", "tv/90", "tv/91"), detailReads())
        assertEquals(listOf("1" to "0", "25" to "0", "25" to "25", "50" to "0"),
            requests.filter { it.endpoint == "request" }.map { it.requestUrl!!.run { queryParameter("take") to queryParameter("skip") } })
    }

    @Test fun pollMergesOnlyTheFirstPageAndSkipsUnchangedTitleReads() = runBlocking<Unit> {
        login()
        var history = (60 downTo 1).toList()
        var seasonStatus = 3
        custom = { req -> when (req.endpoint) {
            "request" -> {
                val url = req.requestUrl!!
                val rows = history.drop(url.queryParameter("skip")!!.toInt()).take(url.queryParameter("take")!!.toInt())
                    .joinToString { id -> if (id == 58) row(id, "tv", 22, status = 2, mediaStatus = seasonStatus)
                        else row(id, "movie", 11, status = 5) }
                response("""{"pageInfo":{"results":${history.size}},"results":[$rows]}""")
            }
            "tv/22" -> response("""{"id":22,"name":"Series","mediaInfo":{"status":4,
                "seasons":[{"seasonNumber":2,"status":$seasonStatus}]}}""")
            else -> null
        } }
        fun titleReads() = requests.count { it.endpoint == "tv/22" || it.endpoint == "movie/11" }
        repo.selectTab(RequestsTabMode.MY_REQUESTS)
        repo.refreshVisible().getOrThrow()
        repo.loadNextPage().getOrThrow()
        val reads = titleReads()
        repo.pollMyRequests().getOrThrow()
        assertEquals(reads, titleReads())
        history = listOf(62, 61) + history.filter { it != 59 }
        seasonStatus = 5
        repo.pollMyRequests().getOrThrow()
        val ui = repo.state.value
        assertEquals(history.take(51), ui.myRequests.map { it.requestId })
        assertEquals(51, ui.myRequestsPage.next)
        assertEquals(MediaAvailability.AVAILABLE, ui.myRequests.single { it.requestId == 58 }.mediaAvailability)
        assertEquals(reads + 1, titleReads())
        repo.pollMyRequests().getOrThrow()
        assertEquals(reads + 1, titleReads())
        repo.loadNextPage().getOrThrow()
        assertEquals(history, repo.state.value.myRequests.map { it.requestId })
        assertFalse(repo.state.value.myRequestsPage.hasMore)
        assertEquals(listOf(0, 25, 0, 0, 0, 51), requests.filter { it.endpoint == "request" }.map { req ->
            assertEquals("25", req.requestUrl!!.queryParameter("take"))
            req.requestUrl!!.queryParameter("skip")!!.toInt()
        })
    }

    @Test fun capturedUntrackedSeriesDefaultsToRegularSeasonsAndSubmitsSpecialsOnlyOnOptIn() = runBlocking<Unit> {
        custom = { req -> when (req.endpoint) {
            "auth/jellyfin" -> response(seerrFixture("login")).addHeader("Set-Cookie", "connect.sid=fixture; Path=/")
            "user/7/quota" -> response(seerrFixture("quota"))
            "tv/1399" -> response(seerrFixture("tvshow"))
            "request" -> response("""{"id":19,"status":1,"is4k":false,"seasons":[{"seasonNumber":0,"status":1}]}""", 201)
            else -> null
        } }
        login()
        fun sheet() = repo.state.value.sheet as RequestSheetState.Loaded
        repo.loadMediaDetail(1399, RequestMediaType.TV).getOrThrow()
        assertEquals((1..8).toSet(), sheet().selectedSeasons)
        repo.selectSeasons(emptySet())
        repo.toggleSeason(0)
        assertEquals(setOf(0), sheet().selectedSeasons)
        repo.requestTv(1399, sheet().selectedSeasons.toList()).getOrThrow()
        assertEquals(JellyfinJson.parseToJsonElement("""{"mediaType":"tv","mediaId":1399,"seasons":[0]}"""),
            JellyfinJson.parseToJsonElement(requests.single { it.endpoint == "request" }.body.readUtf8()))
        assertTrue(repo.requestTv(1399, listOf(0)).isFailure)
        assertEquals((1..8).toSet(), (requestAction(sheet()) as RequestAction.Seasons).eligible)
    }

    @Test fun completedRequestRechecksSeasonAvailabilityWhenTheMediaRecordChanges() = runBlocking<Unit> {
        var seasonStatus = 5
        val page = JellyfinJson.decodeFromString<JellyseerrRequestPageDto>(seerrFixture("requests"))
        custom = { req ->
            val revised = "2025-04-0${seasonStatus}T12:00:00.000Z"
            when (req.endpoint) {
                "auth/jellyfin" -> response(seerrFixture("login")).addHeader("Set-Cookie", "connect.sid=fixture; Path=/")
                "request" -> response(JellyfinJson.encodeToString(page.copy(results = page.results.map { row ->
                    row.copy(media = row.media?.copy(updatedAt = revised))
                })))
                "tv/803" -> response("""{"id":803,"name":"Harbor","mediaInfo":{"status":4,"updatedAt":"$revised",
                    "seasons":[{"seasonNumber":1,"status":5},{"seasonNumber":2,"status":$seasonStatus}]}}""")
                else -> null
            }
        }
        login()
        repo.loadMyRequests().getOrThrow()
        fun show() = repo.state.value.myRequests.single { it.mediaType == RequestMediaType.TV }
        assertEquals(MediaAvailability.AVAILABLE, show().mediaAvailability)
        repo.loadMyRequests().getOrThrow()
        assertEquals(1, requests.count { it.endpoint == "tv/803" })
        seasonStatus = 7
        repo.loadMyRequests().getOrThrow()
        assertEquals(2, requests.count { it.endpoint == "tv/803" })
        assertEquals(RequestApprovalStatus.COMPLETED, show().requestStatus)
        assertEquals(MediaAvailability.PARTIALLY_AVAILABLE, show().mediaAvailability)
    }

    @Test fun historyKeepsApprovalSeparateFromSeasonAndQualityAvailability() {
        val media = JellyseerrMediaInfoDto(status = 4, status4k = 1, jellyfinMediaId = "standard",
            seasons = listOf(JellyseerrSeasonAvailabilityDto(seasonNumber = 1, status = 5),
                JellyseerrSeasonAvailabilityDto(seasonNumber = 3, status = 2)))
        val row = JellyseerrMediaRequestDto(5, status = 1, media = media,
            seasons = listOf(JellyseerrRequestSeasonDto(seasonNumber = 3)))
        val key = MediaKey(11, RequestMediaType.TV)
        assertEquals(MediaAvailability.PENDING, row.historyEntry(key, 1, null, null).mediaAvailability)
        assertEquals(RequestApprovalStatus.PENDING, row.historyEntry(key, 1, null, null).requestStatus)
        val highResolution = row.copy(is4k = true, status = 2).historyEntry(key, 1, null, null)
        assertTrue(highResolution.is4k)
        assertEquals(RequestApprovalStatus.APPROVED, highResolution.requestStatus)
        assertEquals(MediaAvailability.UNKNOWN, highResolution.mediaAvailability)
        assertNull(highResolution.jellyfinMediaId)
    }

    @Test fun localLoginExpiryKeepsEmailAndModeUntilServerChanges() = runBlocking<Unit> {
        login(local = true)
        custom = { response("""{"message":"Unauthorized"}""", 401) }
        assertTrue(repo.verifySession().isFailure)
        val restored = repository()
        restored.setActiveOwner("server:one", "finboy-name")
        assertEquals("finboy-name", restored.state.value.suggestedUsername)
        assertEquals("user2@mail", restored.state.value.loginName)
        assertTrue(restored.state.value.preferLocalLogin)
        restored.saveServerUrl("https://new.example").getOrThrow()
        assertEquals("finboy-name", restored.state.value.suggestedUsername)
        assertNull(restored.state.value.loginName)
        assertFalse(restored.state.value.preferLocalLogin)
    }

    @Test fun countOnlyReadCannotReplaceNewerMutationOrHydrateTitles() = runBlocking<Unit> {
        login()
        val countSent = CountDownLatch(1)
        val release = CountDownLatch(1)
        custom = { req -> when {
            req.endpoint == "request" && req.requestUrl!!.queryParameter("take") == "1" -> {
                countSent.countDown()
                release.await()
                response("""{"pageInfo":{"results":77},"results":[${row(8, "movie", 404)}]}""")
            }
            req.endpoint == "request" && req.method == "POST" -> response("""{"id":99,"status":1}""", 201)
            else -> null
        } }
        val staleCount = async { repo.refreshRequestCount() }
        try {
            withContext(Dispatchers.IO) { countSent.await() }
            repo.loadMediaDetail(11, RequestMediaType.MOVIE).getOrThrow()
            repo.requestMovie(11).getOrThrow()
        } finally { release.countDown() }
        staleCount.await().getOrThrow()
        assertEquals(1, repo.state.value.myRequestsTotal)
        repo.refreshRequestCount().getOrThrow()
        assertEquals(77, repo.state.value.myRequestsTotal)
        assertEquals(0, requests.count { it.endpoint == "movie/404" })
    }

    @Test fun completedSeasonRequestsAndUnrecognizedStatusesStayInHistory() = runBlocking<Unit> {
        login()
        custom = { req -> if (req.endpoint == "request") response("""{"pageInfo":{"results":4},"results":[
            {"id":4,"status":5,"type":"tv","requestedBy":{"id":1},"media":{"tmdbId":22,"status":4,
              "seasons":[{"seasonNumber":1,"status":5},{"seasonNumber":2,"status":5},{"seasonNumber":3,"status":1}]},
              "seasons":[{"seasonNumber":1,"status":5},{"seasonNumber":2,"status":5}]},
            ${row(3, "movie", 11, status = 97)},${row(2, "movie", 11, status = 4)},
            {"id":1,"status":1,"canRemove":false,"requestedBy":{"id":1},"type":"movie","media":{"tmdbId":11}}
        ]}""") else null }
        repo.loadMyRequests().getOrThrow()
        val rows = repo.state.value.myRequests.associateBy { it.requestId }
        assertEquals(4, rows.size)
        val completed = rows.getValue(4)
        assertEquals(RequestApprovalStatus.COMPLETED, completed.requestStatus)
        assertEquals(listOf(1, 2), completed.seasons)
        assertEquals(MediaAvailability.AVAILABLE, completed.mediaAvailability)
        assertEquals(RequestApprovalStatus.UNKNOWN, rows.getValue(3).requestStatus)
        assertEquals(RequestApprovalStatus.FAILED, rows.getValue(2).requestStatus)
        assertTrue(rows.values.none { it.canCancel })
        assertTrue(repo.cancelRequest(1).isFailure)
        assertEquals(0, requests.count { it.method == "DELETE" })
    }

    @Test fun returningFromSearchShowsCompletedShelfAndLoadsUntouchedShelf() = runTest {
        login()
        repo.openShelf(RequestShelf.MOVIES)
        val sent = CountDownLatch(1)
        val release = CountDownLatch(1)
        custom = { req -> if (req.endpoint == "discover/movies") {
            sent.countDown()
            release.await()
        }; null }
        val grid = async { repo.refreshVisible() }
        try {
            withContext(Dispatchers.IO) { sent.await() }
            repo.search("hello").getOrThrow()
            assertEquals("hello", repo.state.value.searchQuery)
        } finally { release.countDown() }
        grid.await().getOrThrow()
        repo.search("").getOrThrow()
        assertTrue(repo.state.value.gridPage.loaded)
        assertFalse(repo.state.value.gridPage.loading)
        assertEquals("Movie", repo.state.value.gridItems.single().title)
        assertEquals(1, requests.count { it.endpoint == "discover/movies" })
        repo.openShelf(RequestShelf.SHOWS)
        repo.search("another").getOrThrow()
        repo.search("", online = false).getOrThrow()
        assertFalse(repo.state.value.gridPage.loaded)
        repo.search("").getOrThrow()
        assertTrue(repo.state.value.gridPage.loaded)
        assertEquals(1, requests.count { it.endpoint == "discover/tv" })
    }

    @Test fun pollRetiresDeletedHeadAcknowledgementAndKeepsConfirmedOlderRow() = runBlocking<Unit> {
        login()
        var history = (60 downTo 1).toList()
        custom = { req -> when {
            req.endpoint != "request" -> null
            req.method == "POST" -> {
                val id = if (req.body.readUtf8().contains("movie")) 50 else 15
                response("""{"id":$id,"status":1}""", 201)
            }
            else -> {
                val url = req.requestUrl!!
                val rows = history.drop(url.queryParameter("skip")!!.toInt()).take(url.queryParameter("take")!!.toInt())
                    .joinToString { id -> if (id == 15) row(id, "tv", 22) else row(id, "movie", 11) }
                response("""{"pageInfo":{"results":${history.size}},"results":[$rows]}""")
            }
        } }
        repo.loadMediaDetail(11, RequestMediaType.MOVIE).getOrThrow()
        repo.requestMovie(11).getOrThrow()
        repo.loadMediaDetail(22, RequestMediaType.TV).getOrThrow()
        repo.requestTv(22, listOf(4)).getOrThrow()
        repo.selectTab(RequestsTabMode.MY_REQUESTS)
        repo.refreshVisible().getOrThrow()
        repo.loadNextPage().getOrThrow()
        nowMillis += 60_000
        history = history - 50
        repo.pollMyRequests().getOrThrow()
        val saved = stored().accounts.getValue("server:one")
        assertEquals(listOf(15), saved.acknowledgements.map { it.requestId })
        assertEquals(history.take(49), repo.state.value.myRequests.map { it.requestId })
        assertEquals(49, repo.state.value.myRequestsPage.next)
    }

    @Test fun missingAcknowledgementRetiresAfterGraceOnTitleOrCompleteHistoryRead() = runBlocking<Unit> {
        login()
        var posted = 0
        var failTitle = false
        custom = { req -> when {
            req.endpoint == "request" && req.method == "POST" -> {
                failTitle = true
                response("""{"id":${++posted},"status":1}""", 201)
            }
            req.endpoint == "movie/11" && failTitle -> response("unavailable", 503)
            else -> null
        } }
        for (useHistory in listOf(false, true)) {
            repo.loadMediaDetail(11, RequestMediaType.MOVIE).getOrThrow()
            repo.requestMovie(11).getOrThrow()
            assertTrue((repo.state.value.sheet as RequestSheetState.Loaded).refreshFailed)
            failTitle = false
            repo = repository()
            repo.setActiveOwner("server:one", null)
            repo.loadMyRequests().getOrThrow()
            assertEquals(posted, repo.state.value.myRequests.single().requestId)
            repo.loadMediaDetail(11, RequestMediaType.MOVIE).getOrThrow()
            assertTrue(repo.requestMovie(11).isFailure)

            nowMillis += 60_000
            if (useHistory) {
                val original = custom
                custom = { req -> if (req.endpoint == "request") response("""{"pageInfo":{"pages":3},"results":[]}""") else original(req) }
                repo.loadMyRequests().getOrThrow()
                assertEquals(posted, stored().accounts.getValue("server:one").acknowledgements.single().requestId)
                custom = original
                repo.loadMyRequests().getOrThrow()
            } else repo.loadMediaDetail(11, RequestMediaType.MOVIE).getOrThrow()
            assertTrue(repo.state.value.myRequests.isEmpty())
            val saved = stored().accounts.getValue("server:one")
            assertTrue(saved.acknowledgements.isEmpty())
            assertTrue(saved.cachedRequests.isEmpty())
            repo.loadMyRequests().getOrThrow()
            repo.loadMediaDetail(11, RequestMediaType.MOVIE).getOrThrow()
            assertEquals(RequestAction.Movie, requestAction(repo.state.value.sheet as RequestSheetState.Loaded))
        }
        assertEquals(2, posted)
    }

    @Test fun returningToOwnerDuringDeleteDiscardsAcknowledgementAndStaleHistory() = runBlocking<Unit> {
        login()
        val deleting = CountDownLatch(1)
        val finishDelete = CountDownLatch(1)
        val reading = CountDownLatch(1)
        val finishRead = CountDownLatch(1)
        custom = { req -> when {
            req.endpoint == "request" && req.method == "POST" -> response("""{"id":73,"status":1}""", 201)
            req.endpoint == "request/73" -> {
                deleting.countDown()
                finishDelete.await()
                response("", 204)
            }
            req.endpoint == "request" -> {
                reading.countDown()
                finishRead.await()
                response("""{"pageInfo":{"results":1},"results":[${row(73, "movie", 11)}]}""")
            }
            else -> null
        } }
        repo.loadMediaDetail(11, RequestMediaType.MOVIE).getOrThrow()
        repo.requestMovie(11).getOrThrow()
        assertEquals(73, stored().accounts.getValue("server:one").acknowledgements.single().requestId)
        val delete = async { repo.cancelRequest(73) }
        try {
            withContext(Dispatchers.IO) { deleting.await() }
            repo.setActiveOwner("server:two", null)
            repo.setActiveOwner("server:one", null)
            repo.loadMediaDetail(11, RequestMediaType.MOVIE).getOrThrow()
            assertEquals(73, (repo.state.value.sheet as RequestSheetState.Loaded).detail.existingRequestId)
            val history = async { repo.loadMyRequests() }
            withContext(Dispatchers.IO) { reading.await() }
            finishDelete.countDown()
            delete.await().getOrThrow()
            assertNull((repo.state.value.sheet as RequestSheetState.Loaded).detail.existingRequestId)
            finishRead.countDown()
            history.await().getOrThrow()
        } finally {
            finishDelete.countDown()
            finishRead.countDown()
        }
        custom = { null }
        repo.loadMyRequests().getOrThrow()
        assertTrue(repo.state.value.myRequests.isEmpty())
        assertEquals(0, repo.state.value.myRequestsTotal)
        val saved = stored().accounts.getValue("server:one")
        assertTrue(saved.cachedRequests.isEmpty())
        assertTrue(saved.acknowledgements.isEmpty())
    }

    @Test fun historySnapshotStartedBeforeSubmissionCannotEraseReconciledRequest() = runBlocking<Unit> {
        login()
        repo.loadMediaDetail(11, RequestMediaType.MOVIE).getOrThrow()
        val snapshot = CountDownLatch(1)
        val release = CountDownLatch(1)
        val created = AtomicBoolean()
        custom = { req -> when {
            req.endpoint == "request" && req.method == "GET" -> {
                snapshot.countDown()
                release.await()
                response("""{"pageInfo":{"results":0},"results":[]}""")
            }
            req.endpoint == "request" && req.method == "POST" -> {
                created.set(true)
                response("""{"id":68,"status":1}""", 201)
            }
            req.endpoint == "movie/11" && created.get() ->
                response(movie(2, """{"id":68,"status":1,"requestedBy":{"id":1}}"""))
            else -> null
        } }
        val oldHistory = async { repo.loadMyRequests() }
        try {
            withContext(Dispatchers.IO) { snapshot.await() }
            repo.requestMovie(11).getOrThrow()
        } finally { release.countDown() }
        oldHistory.await().getOrThrow()
        assertEquals(68, repo.state.value.myRequests.single().requestId)
        assertEquals(1, repo.state.value.myRequestsTotal)
        assertFalse(repo.state.value.myRequestsPage.loading)
        assertEquals(68, stored().accounts.getValue("server:one").cachedRequests.single().requestId)
    }
}
