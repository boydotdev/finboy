package dev.boy.finboy.browse

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.ServerProfile
import dev.boy.finboy.core.data.LibraryRepository
import dev.boy.finboy.core.data.NoOpDownloadManager
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.journey.JourneyFixtureServer
import dev.boy.finboy.journey.SERIES_ID
import dev.boy.finboy.journey.SERVER_ID
import java.io.File
import java.io.StringWriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
class ItemDetailResumeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val files = TemporaryFolder()

    @Test fun returningToSeriesUpdatesPlayNextWatchedRowAndBatchFromRevalidatedPage() {
        JourneyFixtureServer(0, StringWriter()).use { server ->
            val container = AppContainer(ApplicationProvider.getApplicationContext(), downloadFactory = { NoOpDownloadManager() })
            try {
                val profile = ServerProfile(SERVER_ID, "https://127.0.0.1:${server.port}",
                    directUrl = "http://127.0.0.1:${server.port}", serverId = SERVER_ID)
                runBlocking { container.auth.authenticateWithPassword(profile, "journey", "journey") }
                var played: String? = null
                compose.setContent {
                    FinboyTheme {
                        ItemDetailScreen(container, SERIES_ID, AppRouteActions(onPlayVideo = { id, _ -> played = id }), {})
                    }
                }
                fun waitForText(label: String) = compose.waitUntil(5_000) {
                    compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
                }
                waitForText("Tidepool")
                val list = compose.onNodeWithTag("item-detail")
                list.performScrollToKey("series-actions")
                waitForText("Low Water")
                compose.onNodeWithText("Play next unwatched").performClick()
                assertEquals("journey-episode-1", played)

                compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
                // Simulate another device updating the server, leaving this screen's cached page stale.
                LibraryRepository(File(files.root, "other-library.json"), JellyfinApi(), container.auth).use { other ->
                    runBlocking { other.togglePlayed("journey-episode-1", true) }
                }
                compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
                waitForText("The Returning Tide")
                compose.onNodeWithText("Play next unwatched").performClick()
                assertEquals("journey-episode-2", played)

                list.performScrollToKey("episode:journey-episode-1")
                compose.onNodeWithText("1. Low Water").assert(hasContentDescription("Watched"))
                list.performScrollToKey("series-actions")
                compose.onNodeWithText("Next 3 unwatched").performClick()
                waitForText("Download 1 episode")
            } finally {
                container.library.close()
                container.imageLoader.shutdown()
            }
        }
    }
}
