package dev.boy.finboy.settings

import dev.boy.finboy.update.updateOriginOverride
import dev.boy.finboy.update.UpdateUiState
import android.app.Application
import android.content.Context
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.AutoDeleteWatched
import dev.boy.finboy.core.data.NoOpDownloadManager
import dev.boy.finboy.core.data.NoOpPlaybackController
import dev.boy.finboy.core.data.QualityProfile
import dev.boy.finboy.core.data.StreamingQuality
import dev.boy.finboy.core.data.ThemeMode
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.requests.RequestsVerification
import dev.boy.finboy.update.UpdateStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
class SettingsScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun serverShowsTheCurrentConnection() {
        val route = mutableStateOf(Route.REMOTE)
        compose.setContent {
            val state = sampleSettings.copy(server = sampleSettings.server!!.copy(route = route.value))
            FinboyTheme { SettingsContent(state, SampleSettingsActions()) }
        }
        compose.onNodeWithText("Connected remotely").assertIsDisplayed()
        compose.runOnIdle { route.value = Route.DIRECT }
        compose.onNodeWithText("Connected locally").assertIsDisplayed()
        compose.runOnIdle { route.value = Route.OFFLINE }
        compose.onNodeWithText("Offline").assertIsDisplayed()
    }

    @Test fun endpointEditorAndAccountActionsAtLargeFont() {
        val state = mutableStateOf(sampleSettings)
        val actions = object : SampleSettingsActions() {
            override fun onPrimaryUrlChange(value: String) {
                super.onPrimaryUrlChange(value)
                state.value = state.value.copy(server = state.value.server?.copy(primaryUrl = value))
            }

            override fun onDirectUrlChange(value: String) {
                super.onDirectUrlChange(value)
                state.value = state.value.copy(server = state.value.server?.copy(directUrl = value))
            }

            override fun onEndpointEditorExpanded(expanded: Boolean) {
                super.onEndpointEditorExpanded(expanded)
                state.value = state.value.copy(server = state.value.server?.copy(editorExpanded = expanded))
            }

            override fun onSignOut() {
                super.onSignOut()
                state.value = state.value.copy(confirmingSignOut = true)
            }

            override fun onConfirmSignOut(confirmed: Boolean) {
                super.onConfirmSignOut(confirmed)
                state.value = state.value.copy(confirmingSignOut = false)
            }
        }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                FinboyTheme { Surface(Modifier.fillMaxSize()) { SettingsContent(state.value, actions) } }
            }
        }

        compose.onNodeWithContentDescription("Primary HTTPS URL").assertDoesNotExist()
        clickControl("Edit server endpoints")
        control("Primary HTTPS URL").performTextReplacement("https://new.example")
        control("Direct / local server URL (optional)").performTextReplacement("http://localhost:8097")
        clickControl("Test connection")
        clickControl("Save endpoints")
        compose.onNode(hasText("Alex") and hasClickAction())
            .performScrollTo().assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Sam").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        clickControl("Add account or server")
        clickControl("Sign out")
        compose.onNodeWithText("Sign out?").assertIsDisplayed()
        compose.onNodeWithContentDescription("Cancel sign out").assertHeightIsAtLeast(48.dp).performClick()
        clickControl("Sign out")
        compose.onNodeWithContentDescription("Confirm sign out").assertHeightIsAtLeast(48.dp).performClick()

        compose.runOnIdle {
            assertEquals(listOf(
                "editor" to true,
                "primary" to "https://new.example",
                "direct" to "http://localhost:8097",
                "test" to null,
                "save" to null,
                "account" to "studio:sam",
                "add account" to null,
                "sign out" to null,
                "confirm" to false,
                "sign out" to null,
                "confirm" to true,
            ), actions.calls)
        }
    }

    @Test fun preferencesAndMaintenanceDispatchAtLargeFont() {
        val actions = SampleSettingsActions()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                FinboyTheme(false) { Surface(Modifier.fillMaxSize()) { SettingsContent(sampleSettings, actions) } }
            }
        }

        compose.onNodeWithText("This server sent H.264. If you manage it, open Dashboard → Playback → Transcoding and turn on “Allow encoding in HEVC format”. New downloads will then be about 35–45% smaller. Finboy never changes server settings.")
            .performScrollTo().assertIsDisplayed()
        clickControl("Dismiss HEVC tip")
        select("Default video quality", "High · 1080p")
        select("Default audio quality", "Original Audio · Source")
        clickControl("Always use default")
        control("Wi-Fi only").assertIsOn().performClick()
        select("Storage cap", "Unlimited")
        select("Auto-delete watched", "24 hours")
        select("Seek step", "30 seconds")
        clickControl("Auto-play next episode")
        select("Subtitle text size", "Large")
        select("Default stream quality", "720p")
        select("Theme", "Light")
        clickControl("Clear image & API cache")

        compose.runOnIdle {
            assertEquals(listOf(
                "hevc" to null,
                "video" to QualityProfile.HIGH,
                "audio" to QualityProfile.ORIGINAL_AUDIO,
                "default" to true,
                "wifi" to false,
                "cap" to null,
                "auto-delete" to AutoDeleteWatched.AFTER_24_HOURS,
                "seek" to 30,
                "auto-play" to false,
                "subtitles" to 1.5f,
                "stream" to StreamingQuality.HD_720,
                "theme" to ThemeMode.LIGHT,
                "cache" to null,
            ), actions.calls)
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h400dp-420dpi")
    fun shortDialogKeepsCancelAndLastOptionReachable() {
        val actions = SampleSettingsActions()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                FinboyTheme { SettingsContent(sampleSettings, actions) }
            }
        }
        clickControl("Default video quality")
        compose.onNodeWithText("Cancel").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Original · Source").performScrollTo().assertIsDisplayed().performClick()
        clickControl("Default video quality")
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("video" to QualityProfile.ORIGINAL), actions.calls)
    }

    @Test fun updateCheckTimeRemainsRelativeAsItAges() {
        val minute = 60_000L
        val now = 40 * 24 * 60 * minute
        assertEquals("Never", updateCheckLabel(0, now))
        assertEquals("Just now", updateCheckLabel(now - 1, now))
        assertEquals("1 minute ago", updateCheckLabel(now - minute, now))
        assertEquals("2 hours ago", updateCheckLabel(now - 120 * minute, now))
        assertEquals("30 days ago", updateCheckLabel(now - 30 * 24 * 60 * minute, now))
    }

    @Test fun updateCardShowsStatusAndDispatchesAppropriateActions() {
        val state = mutableStateOf(sampleSettings.copy(update = sampleUpdate, updateLastCheckedLabel = "2 hours ago"))
        val actions = SampleSettingsActions()
        compose.setContent { FinboyTheme { SettingsContent(state.value, actions) } }

        compose.onNodeWithText("${sampleUpdateFeed.versionName} available").performScrollTo().assertIsDisplayed()
        val offer = sampleUpdate.status as UpdateStatus.Available
        val sizeLabel = Formatter.formatShortFileSize(
            ApplicationProvider.getApplicationContext<Application>(),
            requireNotNull(offer.sizeBytes),
        )
        compose.onNodeWithText("$sizeLabel download").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(update = sampleUpdate.copy(status = offer.copy(sizeBytes = null))) }
        compose.onNodeWithText("$sizeLabel download").assertDoesNotExist()
        compose.onNodeWithText("Up to ", substring = true).assertDoesNotExist()
        compose.onNodeWithText("2 hours ago").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Downloads on Wi-Fi and installs when Finboy isn't in use").performScrollTo().assertIsDisplayed()
        control("Automatic updates").assertIsOn().performClick()
        clickControl("Download")
        compose.runOnIdle {
            state.value = state.value.copy(update = sampleUpdate.copy(status = UpdateStatus.Downloading(sampleUpdateFeed)))
        }
        compose.onNodeWithText("Downloading…").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            state.value = state.value.copy(update = sampleUpdate.copy(status = UpdateStatus.ReadyToInstall(sampleUpdateFeed)))
        }
        clickControl("Install update")
        compose.runOnIdle {
            state.value = state.value.copy(update = sampleUpdate.copy(status = UpdateStatus.Idle, message = "Couldn’t check for updates."))
        }
        compose.onNodeWithText("Check failed").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Not checked").assertDoesNotExist()
        compose.runOnIdle {
            state.value = state.value.copy(update = sampleUpdate.copy(status = UpdateStatus.UpToDate, message = null))
        }
        clickControl("Check for updates")
        assertEquals(listOf("auto-check updates" to false, "download update" to null, "install update" to null, "check for updates" to null), actions.calls)
    }

    @Test fun jellyseerrEditorDispatchesUrlActionsAndSeparateSignOut() {
        val state = mutableStateOf(sampleSettings.copy(jellyseerr = JellyseerrSettingsState(
            serverUrl = "https://requests.example",
            signedIn = true,
            verification = RequestsVerification.CONNECTED,
            userName = "Taylor",
        )))
        val actions = object : SampleSettingsActions() {
            override fun onJellyseerrEditorExpanded(expanded: Boolean) {
                super.onJellyseerrEditorExpanded(expanded)
                state.value = state.value.copy(jellyseerr = state.value.jellyseerr.copy(editorExpanded = expanded))
            }
        }
        compose.setContent { FinboyTheme { SettingsContent(state.value, actions) } }

        compose.onNodeWithText("Connected").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Taylor").performScrollTo().assertIsDisplayed()
        clickControl("Edit Jellyseerr URL")
        compose.onNodeWithContentDescription("Use default").assertDoesNotExist()
        control("Jellyseerr URL").performTextReplacement("https://requests.example.com")
        clickControl("Test Jellyseerr connection")
        clickControl("Save URL")
        clickControl("Sign out of Jellyseerr")
        assertEquals(listOf(
            "Jellyseerr editor" to true,
            "Jellyseerr URL" to "https://requests.example.com",
            "test Jellyseerr" to null,
            "save Jellyseerr" to null,
            "sign out Jellyseerr" to null,
        ), actions.calls)
    }

    @Test fun jellyseerrConnectionLabelsFollowVerificationEvenWhenACookieIsSaved() {
        val state = mutableStateOf(JellyseerrSettingsState(serverUrl = "https://requests.example.com", signedIn = true, userName = "Taylor"))
        compose.setContent { FinboyTheme { SettingsContent(sampleSettings.copy(jellyseerr = state.value), SampleSettingsActions()) } }
        for ((verification, label) in listOf(
            RequestsVerification.UNVERIFIED to "Checking connection…",
            RequestsVerification.UNREACHABLE to "Unreachable",
            RequestsVerification.FAILED to "Verification failed",
            RequestsVerification.CONNECTED to "Connected",
        )) {
            compose.runOnIdle { state.value = state.value.copy(verification = verification) }
            compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        }
        compose.runOnIdle { state.value = JellyseerrSettingsState(serverUrl = "https://requests.example.com") }
        compose.onNodeWithText("Signed out").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { state.value = JellyseerrSettingsState() }
        compose.onNodeWithText("Not set up").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Add your Jellyseerr URL", substring = true).performScrollTo().assertIsDisplayed()
        control("Add Jellyseerr URL")
        compose.onNodeWithContentDescription("Sign out of Jellyseerr").assertDoesNotExist()
    }

    @Test fun platformReduceMotionShowsTheReasonAndDisablesThePicker() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        val setting = Settings.Global.ANIMATOR_DURATION_SCALE
        val previous = Settings.Global.getFloat(resolver, setting, 1f)
        Settings.Global.putFloat(resolver, setting, 0f)
        try {
            compose.setContent { FinboyTheme { SettingsContent(sampleSettings, SampleSettingsActions()) } }
            compose.onNodeWithContentDescription("Motion").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("Off — Remove animations is on in system settings").assertIsDisplayed()
        } finally {
            Settings.Global.putFloat(resolver, setting, previous)
        }
    }

    @Test fun unconfiguredUpdaterPointsToGitHubReleases() {
        val update = UpdateUiState("0.6.0", 8, configured = false)
        compose.setContent { FinboyTheme { SettingsContent(sampleSettings.copy(update = update), SampleSettingsActions()) } }
        compose.onNodeWithText("Manual updates").performScrollTo().assertIsDisplayed()
        control("Open GitHub Releases")
        compose.onNodeWithContentDescription("Automatic updates").assertDoesNotExist()
        compose.onNodeWithContentDescription("Check for updates").assertDoesNotExist()
    }

    @Test fun adapterPersistsDefaultStreamQuality() {
        updateOriginOverride = "https://updates.example.invalid"
        val container = AppContainer(
            ApplicationProvider.getApplicationContext(),
            downloadFactory = { NoOpDownloadManager() },
            playbackFactory = { NoOpPlaybackController() },
        )
        try {
            compose.setContent {
                val preferences = container.settings.settings.collectAsState().value
                FinboyTheme(motionLevel = preferences.motionLevel) { SettingsScreen(container) }
            }
            select("Default stream quality", "480p")
            compose.waitUntil(5_000) { container.settings.settings.value.defaultStreamQuality == StreamingQuality.SD_480 }
            assertEquals(StreamingQuality.SD_480, container.settings.settings.value.defaultStreamQuality)
            select("Auto-delete watched", "24 hours")
            compose.waitUntil(5_000) { container.settings.settings.value.autoDeleteWatched == AutoDeleteWatched.AFTER_24_HOURS }
            compose.onNodeWithText("Checked while Finboy is running.").performScrollTo().assertIsDisplayed()
            control("Automatic updates").assertIsOn().performClick()
            compose.waitUntil(5_000) { !container.settings.settings.value.autoCheckUpdates }
            select("Motion", "Still")
            compose.waitUntil(5_000) { container.settings.settings.value.motionLevel == JellyMotionLevel.Still }
            compose.onNodeWithText("No animation").assertIsDisplayed()
            select("Motion", "Calm")
            compose.waitUntil(5_000) { container.settings.settings.value.motionLevel == JellyMotionLevel.Calm }
            control("Tilt effects").assertIsOn().performClick()
            compose.waitUntil(5_000) { !container.settings.settings.value.tiltEffects }
        } finally {
            container.library.close()
            container.imageLoader.shutdown()
            updateOriginOverride = null
        }
    }

    private fun control(label: String) = compose.onNodeWithContentDescription(label)
        .performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)

    private fun clickControl(label: String) { control(label).performClick() }

    private fun select(group: String, option: String) {
        clickControl(group)
        compose.onNode(hasText(option) and hasClickAction())
            .performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
    }
}
