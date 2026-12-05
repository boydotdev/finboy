package dev.boy.finboy.settings

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.ThemeMode
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.update.UpdateStatus
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreenshotTest(private val dark: Boolean, private val scale: Float) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
        fun parameters() = listOf(arrayOf<Any>(true, 1f), arrayOf<Any>(false, 1f), arrayOf<Any>(true, 2f), arrayOf<Any>(false, 2f))
    }

    @get:Rule val compose = createComposeRule()
    private var originalScale = 1f

    @Before fun setup() {
        originalScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(scale)
    }

    @After fun teardown() { RuntimeEnvironment.setFontScale(originalScale) }

    @Test fun serverCollapsed() = render("server-collapsed")

    @Test fun addAccount() = render("add-account", scrollTo = "Add account or server")

    @Test fun serverExpanded() = render("server-expanded", expanded(), scrollTo = "Save endpoints")

    @Test fun directConnection() = render(
        "connection-direct", expanded(ConnectionProbeState.Success(ConnectionRoute.DIRECT, 42)), scrollTo = "42 ms",
    )

    @Test fun remoteConnection() = render(
        "connection-remote", expanded(ConnectionProbeState.Success(ConnectionRoute.REMOTE, 118)), scrollTo = "118 ms",
    )

    @Test fun connectionError() = render(
        "connection-error",
        expanded(ConnectionProbeState.Error("An endpoint answered for a different Jellyfin server.")),
        scrollTo = "An endpoint answered for a different Jellyfin server.",
    )

    @Test fun updateAvailable() = render(
        "update-available",
        sampleSettings.copy(
            update = sampleUpdate.copy(status = UpdateStatus.Available(sampleUpdateFeed, sizeBytes = null)),
            updateLastCheckedLabel = "2 hours ago",
        ),
        scrollTo = "Check for updates",
    )

    @Test fun updateUpToDate() = render(
        "update-up-to-date",
        sampleSettings.copy(
            update = sampleUpdate.copy(status = UpdateStatus.UpToDate),
            updateLastCheckedLabel = "Just now",
        ),
        scrollTo = "Check for updates",
    )

    @Test fun updateChecking() = render(
        "update-checking",
        sampleSettings.copy(
            update = sampleUpdate.copy(status = UpdateStatus.Checking),
            updateLastCheckedLabel = "2 hours ago",
        ),
        scrollTo = "Checking for updates…",
    )

    @Test fun updateDownloading() = render(
        "update-downloading",
        sampleSettings.copy(
            update = sampleUpdate.copy(status = UpdateStatus.Downloading(sampleUpdateFeed)),
            updateLastCheckedLabel = "Just now",
        ),
        scrollTo = "Downloading Finboy ${sampleUpdateFeed.versionName}…",
    )

    @Test fun updateReady() = render(
        "update-ready",
        sampleSettings.copy(
            update = sampleUpdate.copy(status = UpdateStatus.ReadyToInstall(sampleUpdateFeed)),
            updateLastCheckedLabel = "Just now",
        ),
        scrollTo = "Install update",
    )

    @Test fun updateConfirmation() = render(
        "update-confirmation",
        sampleSettings.copy(
            update = sampleUpdate.copy(status = UpdateStatus.AwaitingConfirmation(sampleUpdateFeed)),
            updateLastCheckedLabel = "Just now",
        ),
        scrollTo = "Android needs your confirmation to finish installing.",
    )

    @Test fun updateManualError() = render(
        "update-error",
        sampleSettings.copy(
            update = sampleUpdate.copy(
                status = UpdateStatus.Idle,
                message = "Couldn’t check for updates. Check your connection and try again.",
            ),
            updateLastCheckedLabel = "2 days ago",
        ),
        scrollTo = "Couldn’t check for updates. Check your connection and try again.",
    )

    @Test fun updateAutoOff() = render(
        "update-auto-off",
        sampleSettings.copy(
            preferences = sampleSettings.preferences.copy(autoCheckUpdates = false),
            update = sampleUpdate.copy(status = UpdateStatus.UpToDate),
            updateLastCheckedLabel = "3 days ago",
        ),
        scrollTo = "Off · check manually below",
    )

    @Test fun jellyseerrEditor() = render(
        "jellyseerr-editor",
        sampleSettings.copy(jellyseerr = JellyseerrSettingsState(signedIn = true, userName = "Taylor", editorExpanded = true)),
        scrollTo = "Save URL",
    )

    @Test fun downloadsHevcTip() = render("downloads-hevc", scrollTo = "Got it")

    @Test fun downloadChoices() = render("download-options", scrollTo = "Auto-delete watched")

    @Test fun playerDefaults() = render("player-defaults", scrollTo = "Appearance & cache")

    @Test fun streamQualityOptions() = render(
        "stream-quality-options", scrollTo = "Default stream quality", openChoice = "Default stream quality",
    )

    @Test fun appearance() = render(
        "appearance",
        sampleSettings.copy(
            preferences = sampleSettings.preferences.copy(theme = if (dark) ThemeMode.DARK else ThemeMode.LIGHT),
            cacheMessage = "Cache cleared",
        ),
        scrollTo = "Package",
    )

    @Test
    @Config(qualifiers = "w360dp-h780dp-420dpi")
    fun narrowAppearance() = render("appearance-360dp", scrollTo = "Clear image & API cache")

    @Test fun diagnostics() = render("diagnostics", scrollTo = "Copy diagnostics")

    @Test fun diagnosticsEffects() = render("diagnostics-effects", scrollTo = "Effects")

    private fun expanded(probe: ConnectionProbeState = ConnectionProbeState.Idle): SettingsUiState =
        sampleSettings.copy(server = requireNotNull(sampleSettings.server).copy(
            route = Route.OFFLINE, editorExpanded = true, probe = probe,
        ))

    @OptIn(ExperimentalRoborazziApi::class)
    private fun render(name: String, state: SettingsUiState = sampleSettings, scrollTo: String? = null, openChoice: String? = null) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                FinboyTheme(dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        SettingsContent(state, SampleSettingsActions())
                    }
                }
            }
        }
        if (scrollTo != null) {
            compose.onNodeWithText(scrollTo, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        }
        if (openChoice != null) compose.onNodeWithContentDescription(openChoice).performClick()
        compose.mainClock.advanceTimeBy(400)
        val theme = if (dark) "dark" else "light"
        val font = if (scale == 2f) "2x" else "1x"
        val path = "build/outputs/roborazzi/settings-$name-$theme-$font.png"
        if (openChoice == null) {
            compose.onRoot().captureRoboImage(path)
        } else {
            compose.onNode(isDialog()).assertIsDisplayed()
            compose.waitForIdle()
            captureScreenRoboImage(path)
        }
    }
}
