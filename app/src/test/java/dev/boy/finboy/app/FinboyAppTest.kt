package dev.boy.finboy.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.data.NoOpDownloadManager
import dev.boy.finboy.core.data.NoOpPlaybackController
import dev.boy.finboy.core.data.PlaybackController
import dev.boy.finboy.core.data.VideoTrackSelection
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FinboyAppTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var container: AppContainer
    private val errors = MutableSharedFlow<String>(extraBufferCapacity = 1)
    private var played: Triple<String, Long?, VideoTrackSelection?>? = null

    @Before fun openSavedAccount() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.filesDir.resolve("auth.json").writeText(FixtureServer.fixture("player-auth.json"))
        val playback = object : PlaybackController by NoOpPlaybackController() {
            override val playbackErrors = errors
            override fun openVideo(itemId: String, startPositionMs: Long?, selection: VideoTrackSelection?) {
                played = Triple(itemId, startPositionMs, selection)
            }
        }
        container = AppContainer(app, downloadFactory = { NoOpDownloadManager() }, playbackFactory = { playback })
        runBlocking { container.settings.setAutoCheckUpdates(false) }
    }

    @After fun close() {
        container.library.close()
        container.imageLoader.shutdown()
    }

    @Test fun addAccountRestoresWithCancelAndReturnsToSettingsWithTheSameAccount() {
        val owner = requireNotNull(container.auth.session.value).accountKey
        val accounts = container.auth.accounts.value
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FinboyApp(container) }
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithContentDescription("Add account or server").performScrollTo().performClick()
        compose.onNodeWithText("Server URL").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Cancel").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
        compose.onNodeWithContentDescription("Add account or server").assertIsDisplayed()
        assertEquals(owner, container.auth.session.value?.accountKey)
        assertEquals(accounts, container.auth.accounts.value)
    }

    @Test fun playbackErrorBeforeFirstAudioItemCanBeReadAndDismissed() {
        val message = "Couldn’t start audio playback. Try again."
        compose.setContent { FinboyApp(container) }
        compose.runOnIdle {
            assertNull(container.playback.nowPlayingAudio.value)
            assertEquals(1, errors.subscriptionCount.value)
            assertTrue(errors.tryEmit(message))
        }
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
        compose.onNodeWithText(message).assertDoesNotExist()
    }

    @Test fun requestsDeepLinkOpensRequestsAndItsSettingsLinkReturnsToTheTab() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val connectivity = requireNotNull(app.getSystemService(ConnectivityManager::class.java))
        shadowOf(connectivity).setDefaultNetworkActive(false)
        val session = requireNotNull(container.auth.session.value)
        val uri = "finboy://requests"
        val link = PendingDeepLink(uri, requireNotNull(FinboyDeepLinks.parse(uri)), session.accountKey)
        compose.setContent {
            FinboyApp(container, deepLink = link, consumeDeepLink = { it === link })
        }
        val requestsTab = compose.onNode(hasText("Requests") and isSelectable())
        requestsTab.assertIsSelected()
        compose.onNodeWithText("Open Settings").performScrollTo().performClick()
        compose.onNode(hasText("Requests") and !isSelectable()).performScrollTo().assertIsDisplayed()
        assertEquals(session.userName, container.jellyseerrRepository.state.value.suggestedUsername)
        compose.onNodeWithContentDescription("Back").performClick()
        requestsTab.assertIsSelected()
    }

    @Test fun selectedVideoTracksReachThePlaybackController() {
        val selection = VideoTrackSelection("source", 2, -1)
        compose.setContent {
            FinboyApp(container, routeContent = { _, actions ->
                Button({ actions.onPlayVideoWithTracks("movie", 5_000L, selection) }) { Text("Play selected tracks") }
            })
        }
        compose.onNodeWithText("Play selected tracks").performClick()
        assertEquals(Triple("movie", 5_000L, selection), played)
    }

    @Test fun notificationPromptReadsPreferencesOffTheCallingThreadAndLaunchesOnce() = runBlocking {
        val caller = Thread.currentThread()
        var launches = 0
        coroutineScope {
            repeat(2) {
                launch {
                    requestDownloadPermissionOnce({
                        assertNotSame(caller, Thread.currentThread())
                        container.appContext.getSharedPreferences("permission-test", Context.MODE_PRIVATE)
                    }) {
                        assertSame(caller, Thread.currentThread())
                        launches++
                    }
                }
            }
        }
        assertEquals(1, launches)
    }
}
