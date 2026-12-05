package dev.boy.finboy.downloads.ui

import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.ui.FinboyTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadUiInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun controlsDispatchTheCorrectDownloadAndMediaIds() {
        val events = mutableListOf<String>()
        val actions = DownloadsActions(
            onPause = { events += "pause/$it" },
            onResume = { events += "resume/$it" },
            onCancel = { events += "cancel/$it" },
            onDelete = { events += "delete/$it" },
            onPlayVideo = { id, position -> events += "video/$id/$position" },
            onPlayAudio = { events += "audio/$it" },
            onCleanUpWatched = { events += "clean" },
        )
        compose.setContent {
            FinboyTheme { DownloadsContent(downloadsUiState(testSnapshot(), AppSettings(), offline = true), actions) }
        }
        compose.onNodeWithText("You’re offline. Downloaded titles still play.").assertIsDisplayed()
        compose.onNodeWithText("Waiting for unmetered Wi-Fi").assertDoesNotExist()
        compose.onNodeWithText("Clean up watched · frees 1.8 GB").assertHeightIsAtLeast(48.dp).performClick()
        clickRowAction("Pause Night Ferry · S2E3 · Last Crossing")
        clickRowAction("Resume Blue Hour")
        clickRowAction("Cancel Side Street")
        clickRowAction("Retry Waves at Dawn")
        clickRowAction("Play Harbor Lights (Balanced · 720p)")
        clickRowAction("Delete Harbor Lights")
        clickRowAction("Play Morning Set (Compact Audio · 96 kbps)")
        compose.runOnIdle {
            assertEquals(listOf("clean", "pause/active", "resume/paused", "cancel/queued", "resume/failed",
                "video/harbor/null", "delete/harbor-copy", "audio/morning"), events)
        }
    }

    @Test
    fun watchedBadgeUsesTheSavedPositionWhileCleanupStillProtectsActiveAudio() {
        val morning = testSnapshot().completed.single { it.item.id == "morning" }.copy(watchedAtMillis = 1)
        val snapshot = DownloadSnapshot(listOf(morning))
        var unfinished by mutableStateOf(setOf("morning"))
        compose.setContent {
            FinboyTheme {
                DownloadsContent(downloadsUiState(snapshot, AppSettings(), offline = true,
                    protectedAudio = setOf("morning"), unfinishedAudio = unfinished), DownloadsActions())
            }
        }
        compose.onNodeWithText("Watched").assertDoesNotExist()
        compose.runOnIdle { unfinished = emptySet() }
        compose.onNodeWithText("Watched").assertIsDisplayed()
        compose.onNodeWithText("Clean up watched", substring = true).assertDoesNotExist()
    }

    @Test
    fun emptyAndErrorActionsAreReachable() {
        val events = mutableListOf<String>()
        compose.setContent {
            FinboyTheme {
                DownloadsContent(downloadsUiState(DownloadSnapshot(), AppSettings(), false, "Couldn’t update downloads."),
                    DownloadsActions(onBrowseLibrary = { events += "browse" }, onDismissError = { events += "dismiss" }))
            }
        }
        compose.onNodeWithText("Checking storage…").assertIsDisplayed()
        compose.onNodeWithText("Dismiss").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Browse library").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(listOf("dismiss", "browse"), events) }
    }

    @Test
    fun queueDiagnosticsShowPreparingStatusWifiWaitStripAndRetryNowAction() {
        val events = mutableListOf<String>()
        val preparing = DownloadEntry(
            id = "prep",
            request = DownloadRequest(MediaItem(id = "harbor", name = "Harbor Lights", type = "Movie")),
            status = DownloadStatus.DOWNLOADING,
            bytesDownloaded = 0,
            estimatedBytes = 1_500_000_000,
        )
        val retrying = DownloadEntry(
            id = "retry",
            request = DownloadRequest(MediaItem(id = "street", name = "Side Street", type = "Movie")),
            status = DownloadStatus.QUEUED,
            bytesDownloaded = 0,
            estimatedBytes = 0,
            totalSegments = 0,
            lastRetryReason = "Server timed out preparing stream — retrying automatically",
        )
        val snapshot = DownloadSnapshot(
            entries = listOf(preparing, retrying),
            deviceFreeBytes = 50_000_000_000,
            deviceTotalBytes = 100_000_000_000,
            preparingDownloadId = preparing.id,
        )
        val state = downloadsUiState(snapshot, AppSettings(wifiOnly = true), offline = false, isNetworkMetered = true)
        compose.setContent {
            FinboyTheme {
                DownloadsContent(
                    state = state,
                    actions = DownloadsActions(
                        onResume = { events += "resume/$it" },
                        onPause = { events += "pause/$it" },
                        onCancel = { events += "cancel/$it" },
                    ),
                )
            }
        }
        compose.onNodeWithText("Waiting for unmetered Wi-Fi").assertIsDisplayed()
        compose.onNodeWithText("Starts automatically on Wi-Fi, or turn off Wi-Fi only in Settings.").assertIsDisplayed()
        compose.onNodeWithText("Preparing on server… · 0 B / 1.5 GB").assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Server timed out preparing stream — retrying automatically"))
        compose.onNodeWithText("Server timed out preparing stream — retrying automatically").assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("Retry now Side Street"))
        compose.onNodeWithText("Retry now").assertIsDisplayed()
        clickRowAction("Retry now Side Street")
        clickRowAction("Pause Side Street")
        clickRowAction("Cancel Side Street")
        compose.runOnIdle { assertEquals(listOf("resume/retry", "pause/retry", "cancel/retry"), events) }
    }

    @Test
    fun switchesAndTipDismissUpdateQualityState() {
        var state by mutableStateOf(testVideoQuality())
        var dismissed = 0
        compose.setContent {
            FinboyTheme {
                DownloadQualitySheetContent(state, QualitySheetActions(
                    onBurnInChange = { state = state.copy(burnIn = it) },
                    onRememberDefaultChange = { state = state.copy(rememberAsDefault = it) },
                    onAlwaysUseDefaultChange = { state = state.copy(alwaysUseDefault = it) },
                    onWifiOnlyChange = { state = state.copy(wifiOnly = it) },
                    onDismissHevcTip = { dismissed++; state = state.copy(showHevcTip = false) },
                ))
            }
        }
        clickSwitch("Burn in subtitles", initial = false)
        compose.onNodeWithText("Dismiss").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Dismiss").assertDoesNotExist()
        clickSwitch("Remember as default", initial = false)
        clickSwitch("Always use default", initial = false)
        clickSwitch("Wi-Fi only", initial = true)
        compose.onNodeWithText("Download · ~880 MB").assertIsEnabled().assertHeightIsAtLeast(48.dp)
        compose.runOnIdle { assertEquals(1, dismissed) }
    }

    @Test
    fun originalDisablesBurnInAndSubmitWhenOverCap() {
        val state = testVideoQuality()
        var profile by mutableStateOf(state.selectedProfile)
        compose.setContent {
            FinboyTheme {
                DownloadQualitySheetContent(state.copy(selectedProfile = profile), QualitySheetActions(onSelectProfile = { profile = it }))
            }
        }
        compose.onNodeWithText("Original · Source").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Exceeds your 10 GB storage cap").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Burn in subtitles").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Download · 13.9 GB").assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
    }

    private fun clickRowAction(description: String) {
        compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription(description))
        compose.onNodeWithContentDescription(description)
            .assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
    }

    private fun clickSwitch(label: String, initial: Boolean) {
        val node = compose.onNodeWithText(label).performScrollTo().assertHeightIsAtLeast(48.dp)
        if (initial) node.assertIsOn() else node.assertIsOff()
        node.performClick()
        if (initial) node.assertIsOff() else node.assertIsOn()
    }
}
