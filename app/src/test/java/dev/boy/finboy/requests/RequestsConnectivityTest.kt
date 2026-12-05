package dev.boy.finboy.requests

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkInfo
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.NoOpDownloadManager
import dev.boy.finboy.core.ui.FinboyTheme
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RequestsConnectivityTest {
    @get:Rule val compose = createComposeRule()

    @Suppress("DEPRECATION")
    @Test fun aDeviceWithWifiCanBrowseRequestsWhileJellyfinIsOffline() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val network = requireNotNull(app.getSystemService(ConnectivityManager::class.java))
        shadowOf(network).setActiveNetworkInfo(ShadowNetworkInfo.newInstance(
            NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_WIFI, 0, true, true,
        ))
        val container = AppContainer(app, downloadFactory = { NoOpDownloadManager() })
        val show = mutableStateOf(true)
        try {
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.encodedPath) {
                        "/api/v1/auth/jellyfin" -> MockResponse().addHeader("Set-Cookie", "connect.sid=fixture; Path=/")
                            .setBody("""{"id":1,"username":"Lee","permissions":32}""")
                        "/api/v1/discover/trending" -> MockResponse()
                            .setBody("""{"results":[{"mediaType":"movie","id":12,"title":"The Quiet Girl"}]}""")
                        else -> MockResponse().setBody("""{"results":[]}""")
                    }
                }
                val requests = container.jellyseerrRepository
                runBlocking {
                    requests.setActiveOwner("fixture:lee", "Lee")
                    requests.saveServerUrl(server.url("/").toString()).getOrThrow()
                    requests.signInWithJellyfin("Lee", "fixture").getOrThrow()
                    requests.loadDiscover().getOrThrow()
                }
                assertEquals(Route.OFFLINE, container.auth.routeState.value.route)
                compose.setContent {
                    if (show.value) FinboyTheme(reduceMotion = true) {
                        RequestsScreen(container, "fixture:lee", AppRouteActions())
                    }
                }
                compose.onNodeWithContentDescription("See all trending").assertIsDisplayed()
                compose.runOnIdle { show.value = false }
                compose.waitForIdle()
            }
        } finally {
            container.library.close()
            container.imageLoader.shutdown()
        }
    }
}
