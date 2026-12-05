package dev.boy.finboy.requests

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RequestMutationTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val posts = ConcurrentLinkedQueue<String>()
    private val failDetail = AtomicBoolean(false)
    private var onPost: () -> Unit = {}
    private var postResponse = { response("""{"id":91,"status":2,"is4k":false}""", 201) }
    private var readRequests = { response("""{"results":[]}""") }
    private var movieDetail = """{"id":17,"title":"L'Avventura"}"""
    private var onDelete: (String) -> Unit = {}
    private var partialRequests = false
    private lateinit var repo: JellyseerrRepository

    private fun response(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setBody(body)
    private fun repository() = JellyseerrRepository(folder.root, JellyseerrApi(allowDebugHttp = true))

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/api/v1/auth/jellyfin" -> response("""{"id":1,"username":"Alice","permissions":32}""")
                    .addHeader("Set-Cookie", "connect.sid=fixture; Path=/; HttpOnly")
                "/api/v1/user/1/quota" -> response("""{"movie":{"limit":0,"restricted":false},"tv":{"limit":0,"restricted":false}}""")
                "/api/v1/settings/public" -> response("""{"partialRequestsEnabled":$partialRequests}""")
                "/api/v1/movie/17" -> if (failDetail.get()) response("{}", 503) else response(movieDetail)
                "/api/v1/tv/92" -> response("""{"id":92,"name":"Series","numberOfSeasons":3}""")
                "/api/v1/request/72" -> {
                    onDelete(request.method.orEmpty())
                    response("", 204)
                }
                "/api/v1/request" -> if (request.method == "GET") readRequests() else {
                    posts += request.body.readUtf8()
                    onPost()
                    postResponse()
                }
                else -> response("{}", 404)
            }
        }
        server.start()
        repo = repository()
        runBlocking {
            repo.setActiveOwner("fin:alice", "Alice")
            repo.saveServerUrl(server.url("/").toString()).getOrThrow()
            repo.signInWithJellyfin("Alice", "fixture").getOrThrow()
        }
    }

    @After fun stop() = server.shutdown()

    @Test fun acknowledgementSurvivesFailedRefreshReadRetryAndProcessRecreation() = runBlocking<Unit> {
        repo.loadMediaDetail(17, RequestMediaType.MOVIE).getOrThrow()
        onPost = { failDetail.set(true) }
        repo.requestMovie(17).getOrThrow()
        val acknowledged = repo.state.value.sheet as RequestSheetState.Loaded
        assertEquals(91, acknowledged.detail.existingRequestId)
        assertEquals(RequestAction.Processing, requestAction(acknowledged))
        assertFalse(acknowledged.submitting)
        assertTrue(acknowledged.refreshFailed)
        assertTrue(repo.requestMovie(17).isFailure)
        repo.retrySheet()
        assertTrue((repo.state.value.sheet as RequestSheetState.Loaded).refreshFailed)
        failDetail.set(false)
        val restored = repository()
        restored.setActiveOwner("fin:alice", "Alice")
        restored.loadMediaDetail(17, RequestMediaType.MOVIE).getOrThrow()
        assertEquals(RequestAction.Processing, requestAction(restored.state.value.sheet as RequestSheetState.Loaded))
        assertTrue(restored.requestMovie(17).isFailure)
        assertEquals(1, posts.size)
    }

    @Test fun inFlightPostRejectsDuplicateAndAcknowledgesAfterDismissal() = runBlocking<Unit> {
        val sent = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        onPost = { sent.complete(Unit); runBlocking { release.await() } }
        repo.loadMediaDetail(92, RequestMediaType.TV).getOrThrow()
        val posting = async { repo.requestTv(92, listOf(1, 2, 3)) }
        try {
            sent.await()
            assertTrue((repo.state.value.sheet as RequestSheetState.Loaded).submitting)
            assertTrue(repo.requestTv(92, listOf(1, 2, 3)).isFailure)
            repo.dismissSheet()
        } finally {
            release.complete(Unit)
        }
        posting.await().getOrThrow()
        assertEquals(RequestSheetState.Hidden, repo.state.value.sheet)
        val row = repo.state.value.myRequests.single()
        assertEquals(91, row.requestId)
        assertEquals(RequestApprovalStatus.APPROVED, row.requestStatus)
        assertEquals(listOf(1, 2, 3), row.seasons)
        assertTrue(posts.single().contains(""""seasons":"all""""))
        repo.loadMediaDetail(92, RequestMediaType.TV).getOrThrow()
        assertEquals(RequestAction.Processing, requestAction(repo.state.value.sheet as RequestSheetState.Loaded))
    }

    @Test fun switchingAwayAndBackCannotDuplicateAnInFlightRequestForTheSameAccount() = runBlocking<Unit> {
        val sent = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        onPost = { sent.complete(Unit); runBlocking { release.await() } }
        repo.loadMediaDetail(17, RequestMediaType.MOVIE).getOrThrow()
        val posting = async { repo.requestMovie(17) }
        try {
            sent.await()
            repo.setActiveOwner("fin:bob", "Bob")
            repo.setActiveOwner("fin:alice", "Alice")
            repo.loadMediaDetail(17, RequestMediaType.MOVIE).getOrThrow()
            assertTrue(repo.requestMovie(17).isFailure)
        } finally {
            release.complete(Unit)
        }
        posting.await().getOrThrow()
        val current = repo.state.value.sheet as RequestSheetState.Loaded
        assertEquals(91, current.detail.existingRequestId)
        assertEquals(RequestAction.Processing, requestAction(current))
        assertEquals(1, posts.size)
    }

    @Test fun historySheetKeepsSelected4kRequestAcrossRetryAndCancellation() = runBlocking<Unit> {
        movieDetail = """{"id":17,"mediaInfo":{"requests":[{"id":71,"status":1,"requestedBy":{"id":1}},
            {"id":72,"status":1,"is4k":true,"requestedBy":{"id":1}}]}}"""
        failDetail.set(true)
        assertTrue(repo.loadMediaDetail(17, RequestMediaType.MOVIE, historyRequestId = 72).isFailure)
        failDetail.set(false)
        repo.retrySheet()
        val target = (repo.state.value.sheet as RequestSheetState.Loaded).cancelTarget!!
        assertEquals(72, target.id)
        assertTrue(target.is4k)
        val deletes = mutableListOf<String>()
        onDelete = { deletes.add(it) }
        repo.cancelRequest(target.id).getOrThrow()
        assertEquals(listOf("DELETE"), deletes)
    }

    @Test fun lostPostChecksUserHistoryBeforeEnablingAnotherSubmit() = runBlocking<Unit> {
        postResponse = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        val checking = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        readRequests = {
            checking.complete(Unit)
            runBlocking { release.await() }
            response("""{"results":[{"id":83,"status":1,"type":"movie","media":{"tmdbId":17},"requestedBy":{"id":1}}]}""")
        }
        repo.loadMediaDetail(17, RequestMediaType.MOVIE).getOrThrow()
        val submit = async { repo.requestMovie(17) }
        try {
            checking.await()
            assertEquals(RequestAction.Checking, requestAction(repo.state.value.sheet as RequestSheetState.Loaded))
            assertTrue(repo.requestMovie(17).isFailure)
        } finally {
            release.complete(Unit)
        }
        submit.await().getOrThrow()
        assertEquals(RequestAction.Requested, requestAction(repo.state.value.sheet as RequestSheetState.Loaded))
        assertEquals(83, repo.state.value.myRequests.single().requestId)
        assertTrue(repo.requestMovie(17).isFailure)
        assertEquals(1, posts.size)
    }

    @Test fun unknownTvPostReconcilesEverySubmittedSeasonAcrossHistoryPages() = runBlocking<Unit> {
        partialRequests = true
        postResponse = { response("invalid", 201) }
        var reads = 0
        readRequests = {
            reads++
            response("""{"pageInfo":{"page":$reads,"pages":2,"pageSize":1},"results":[{"id":$reads,"status":1,"type":"tv",
                "media":{"tmdbId":92},"seasons":[{"seasonNumber":$reads}],"requestedBy":{"id":1}}]}""")
        }
        repo.loadMediaDetail(92, RequestMediaType.TV).getOrThrow()
        repo.requestTv(92, listOf(1, 2)).getOrThrow()
        assertEquals(2, reads)
        assertEquals(RequestAction.Seasons(setOf(3), null), requestAction(repo.state.value.sheet as RequestSheetState.Loaded))
        assertTrue(repo.requestTv(92, listOf(1, 2)).isFailure)
        assertEquals(1, posts.size)
    }

    @Test fun undecodablePostRemainsCheckingAcrossFailedReadsUntilAbsenceIsVerified() = runBlocking<Unit> {
        postResponse = { response("invalid", 201) }
        readRequests = { response("{}", 503) }
        repo.loadMediaDetail(92, RequestMediaType.TV).getOrThrow()
        repo.requestTv(92, listOf(1, 2, 3)).getOrThrow()
        fun assertChecking(repo: JellyseerrRepository) {
            val sheet = repo.state.value.sheet as RequestSheetState.Loaded
            assertEquals(RequestAction.Checking, requestAction(sheet))
            assertTrue(sheet.refreshFailed)
        }
        assertChecking(repo)
        repo.dismissSheet()
        repo.setActiveOwner("fin:bob", "Bob")
        repo.setActiveOwner("fin:alice", "Alice")
        repo.loadMediaDetail(92, RequestMediaType.TV).getOrThrow()
        assertChecking(repo)
        val restored = repository()
        restored.setActiveOwner("fin:alice", "Alice")
        restored.loadMediaDetail(92, RequestMediaType.TV).getOrThrow()
        assertChecking(restored)
        assertTrue(restored.requestTv(92, listOf(1, 2, 3)).isFailure)
        readRequests = { response("""{"results":[{"id":84,"status":1,"type":"tv"}]}""") }
        restored.retrySheet()
        assertChecking(restored)
        readRequests = { response("""{"results":[{"id":84,"status":1,"type":"tv","is4k":true,"media":{"tmdbId":92},"requestedBy":{"id":1}}]}""") }
        restored.retrySheet()
        assertEquals(RequestAction.WholeSeries(setOf(1, 2, 3)), requestAction(restored.state.value.sheet as RequestSheetState.Loaded))
        postResponse = { response("""{"id":91,"status":2}""", 201) }
        restored.requestTv(92, listOf(1, 2, 3)).getOrThrow()
        assertEquals(2, posts.size)
    }

    @Test fun detailErrorCarriesItsOwnRetryTarget() = runBlocking<Unit> {
        failDetail.set(true)
        assertTrue(repo.loadMediaDetail(17, RequestMediaType.MOVIE).isFailure)
        val failed = repo.state.value.sheet as RequestSheetState.Error
        assertEquals(17, failed.tmdbId)
        assertEquals(RequestMediaType.MOVIE, failed.mediaType)
        failDetail.set(false)
        repo.retrySheet()
        assertEquals(17, (repo.state.value.sheet as RequestSheetState.Loaded).detail.tmdbId)
        assertTrue(posts.isEmpty())
    }
}
