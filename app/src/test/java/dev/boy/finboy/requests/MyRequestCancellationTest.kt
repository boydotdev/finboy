package dev.boy.finboy.requests

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.boy.finboy.core.ui.FinboyTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-420dpi", application = Application::class)
class MyRequestCancellationTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    @Test fun rejectedCancellationRestoresPendingSeason() = checkCancellation(1f)
    @Test fun largeTextKeepsConfirmationAndRollbackAccessible() = checkCancellation(2f)

    private fun checkCancellation(fontScale: Float) = runBlocking<Unit> {
        val deleteStarted = CompletableDeferred<Unit>()
        val allowResponse = CompletableDeferred<Unit>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            if (chain.request().method == "DELETE") {
                deleteStarted.complete(Unit)
                runBlocking { allowResponse.await() }
            }
            chain.proceed(chain.request())
        }.build()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.encodedPath) {
                    "/api/v1/auth/jellyfin" -> MockResponse().addHeader("Set-Cookie", "connect.sid=fixture; Path=/")
                        .setBody("""{"id":1,"username":"Fin viewer","permissions":32}""")
                    "/api/v1/request" -> MockResponse().setBody("""{
                        "pageInfo":{"page":1,"pages":1,"results":1,"pageSize":25},
                        "results":[{"id":22,"type":"tv","is4k":true,"status":1,"requestedBy":{"id":1},
                            "seasons":[{"seasonNumber":3}],"media":{"tmdbId":202,"status":4,"status4k":1,
                            "seasons":[{"seasonNumber":1,"status":5},{"seasonNumber":3,"status4k":1}]}}]
                    }""")
                    "/api/v1/tv/202" -> MockResponse().setBody("""{"id":202,"name":"Severance"}""")
                    "/api/v1/request/22" -> MockResponse().setResponseCode(503).setBody("""{"message":"Service unavailable"}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val repository = JellyseerrRepository(folder.root, JellyseerrApi(client, allowDebugHttp = true))
            repository.setActiveOwner("owner", "Fin viewer")
            repository.saveServerUrl(server.url("/").toString()).getOrThrow()
            repository.signInWithJellyfin("Fin viewer", "fixture").getOrThrow()
            repository.selectTab(RequestsTabMode.MY_REQUESTS)
            repository.loadMyRequests().getOrThrow()
            val deletion = async(Dispatchers.Default, start = CoroutineStart.LAZY) { repository.cancelRequest(22) }
            try {
                compose.setContent {
                    val density = LocalDensity.current.density
                    CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                        FinboyTheme(reduceMotion = true) {
                            MyRequestsContent(
                                state = repository.state.collectAsState().value,
                                offline = false,
                                callbacks = RequestsCallbacks(onCancelRequest = { id ->
                                    check(id == 22)
                                    deletion.start()
                                }),
                            )
                        }
                    }
                }
                compose.onNodeWithText("Series").assertIsDisplayed()
                compose.onNodeWithText("4K").assertIsDisplayed()
                compose.onNodeWithText("Season 3").assertIsDisplayed()
                compose.onNodeWithText("Pending approval").assertIsDisplayed()
                compose.onNodeWithText("Not available yet").assertDoesNotExist()
                compose.onNodeWithText("Available").assertDoesNotExist()
                val cancel = compose.onNodeWithContentDescription("Cancel request for Severance")
                cancel.performScrollTo().performClick()
                compose.onNodeWithText("Keep request").performClick()
                check(!deletion.isActive)
                cancel.performScrollTo().performClick()
                compose.onNode(hasText("Cancel request") and hasAnyAncestor(isDialog())).performClick()
                assertTrue(deletion.isActive)
                select {
                    deleteStarted.onAwait { }
                    deletion.onAwait { error("Deletion finished before reaching DELETE") }
                }
                compose.onNodeWithText("Severance").assertDoesNotExist()
                allowResponse.complete(Unit)
                assertTrue(deletion.await().isFailure)
                compose.onNodeWithText("Service unavailable").assertIsDisplayed()
                compose.onNodeWithText("Severance").performScrollTo().assertIsDisplayed()
                cancel.performScrollTo().assertIsDisplayed()
            } finally {
                allowResponse.complete(Unit)
                deletion.cancel()
            }
        }
    }
}
