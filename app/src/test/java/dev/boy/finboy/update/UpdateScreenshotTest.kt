package dev.boy.finboy.update

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.app.AppShellContent
import dev.boy.finboy.app.SignedOutShellContent
import dev.boy.finboy.auth.AuthUiState
import dev.boy.finboy.auth.ServerSetupContent
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.JellyBackdrop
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
class UpdateScreenshotTest(private val dark: Boolean, private val scale: Float) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
        fun parameters() = listOf(
            arrayOf<Any>(true, 1f),
            arrayOf<Any>(false, 1f),
            arrayOf<Any>(true, 2f),
            arrayOf<Any>(false, 2f),
        )
    }

    @get:Rule val compose = createComposeRule()
    private var originalScale = 1f

    private val sampleFeed = UpdateFeed(
        versionCode = 4,
        versionName = "0.4.0",
        sha256 = "a".repeat(64),
        url = "/downloads/Finboy.apk",
        notes = "Adds Jellyseerr movie and series requests, automatic background updates, and a visual polish pass across every screen.",
    )

    @Before fun setup() {
        originalScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(scale)
    }

    @After fun teardown() {
        RuntimeEnvironment.setFontScale(originalScale)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun render(name: String, dialog: Boolean = false, content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                FinboyTheme(darkTheme = dark, reduceMotion = true) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(400)
        val theme = if (dark) "dark" else "light"
        val font = if (scale == 2f) "2x" else "1x"
        val path = "build/outputs/roborazzi/update-$name-$theme-$font.png"
        if (dialog) {
            compose.waitForIdle()
            captureScreenRoboImage(path)
        } else {
            compose.onRoot().captureRoboImage(path)
        }
    }

    private fun renderShellBanner(name: String, status: UpdateStatus) {
        val state = UpdateUiState(
            installedVersionName = "0.3.0",
            installedVersionCode = 3,
            status = status,
        )
        render("banner-$name") {
            AppShellContent(
                selected = AppRoute.HOME,
                serverName = "Fin",
                routeLabel = "Direct",
                offline = false,
                updateAvailable = status is UpdateStatus.Available ||
                    status is UpdateStatus.ReadyToInstall ||
                    status is UpdateStatus.AwaitingConfirmation,
                updateBanner = { modifier ->
                    UpdateBanner(
                        state = state,
                        onDownload = {},
                        onInstall = {},
                        onDismiss = {},
                        modifier = modifier,
                    )
                },
            ) {
                Column(Modifier.padding(FinboySpacing.medium)) {
                    Text("Continue watching", style = MaterialTheme.typography.titleLarge)
                }
            }
        }
    }

    @Test fun bannerAvailableWithUnknownSize() = renderShellBanner(
        name = "available",
        status = UpdateStatus.Available(sampleFeed, sizeBytes = null),
    )

    @Test fun bannerDownloading() = renderShellBanner(
        name = "downloading",
        status = UpdateStatus.Downloading(sampleFeed),
    )

    @Test fun bannerReady() = renderShellBanner(
        name = "ready",
        status = UpdateStatus.ReadyToInstall(sampleFeed),
    )

    @Test fun bannerConfirmation() = renderShellBanner(
        name = "confirmation",
        status = UpdateStatus.AwaitingConfirmation(sampleFeed),
    )

    @Test fun whatsNewMoment() = render("whats-new", dialog = true) {
        Box(Modifier.fillMaxSize()) {
            JellyBackdrop(Modifier.matchParentSize())
            WhatsNewDialog(feed = sampleFeed, onDismiss = {})
        }
    }

    @Test fun signedOutAffordance() = render("signed-out") {
        val state = UpdateUiState(
            installedVersionName = "0.3.0",
            installedVersionCode = 3,
            status = UpdateStatus.ReadyToInstall(sampleFeed),
        )
        SignedOutShellContent(
            updateBanner = { modifier ->
                UpdateBanner(
                    state = state,
                    onDownload = {},
                    onInstall = {},
                    onDismiss = null,
                    modifier = modifier,
                )
            },
        ) {
            ServerSetupContent(AuthUiState(serverUrl = "https://jellyfin.example.com"))
        }
    }
}
