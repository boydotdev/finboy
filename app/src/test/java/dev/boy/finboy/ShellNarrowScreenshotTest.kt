package dev.boy.finboy

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.app.AppShellContent
import dev.boy.finboy.app.ShellTank
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.AudioNowPlaying
import dev.boy.finboy.core.ui.FinboySpacing
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.JellyField
import dev.boy.finboy.player.AudioBarActions
import dev.boy.finboy.player.MiniPlayerBarContent
import dev.boy.finboy.update.UpdateBanner
import dev.boy.finboy.update.UpdateFeed
import dev.boy.finboy.update.UpdateStatus
import dev.boy.finboy.update.UpdateUiState
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShellNarrowScreenshotTest(private val dark: Boolean, private val scale: Float) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
        fun parameters() = listOf(
            arrayOf<Any>(true, 1f),
            arrayOf<Any>(false, 1f),
            arrayOf<Any>(true, 1.3f),
            arrayOf<Any>(false, 1.3f),
            arrayOf<Any>(true, 1.5f),
            arrayOf<Any>(false, 1.5f),
            arrayOf<Any>(true, 2f),
            arrayOf<Any>(false, 2f),
        )
    }

    @get:Rule
    val compose = createComposeRule()

    private var originalScale = 1f

    @Before
    fun setup() {
        originalScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(scale)
    }

    @After
    fun teardown() {
        RuntimeEnvironment.setFontScale(originalScale)
    }

    private val nowPlaying = AudioNowPlaying(
        item = MediaItem(
            id = "night-set",
            name = "Late Night Ambient Mix Vol. 4",
            type = "Audio",
            artists = listOf("Finboy Sessions"),
        ),
        isPlaying = true,
        positionMs = 240_000,
        durationMs = 720_000,
    )

    private val updateAvailable = UpdateUiState(
        installedVersionName = "0.3.0",
        installedVersionCode = 3,
        status = UpdateStatus.Available(
            UpdateFeed(4, "0.4.0", "a".repeat(64), "/downloads/Finboy.apk"),
            sizeBytes = null,
        ),
        lastCheckedAtMs = 0,
        dismissedVersionCode = 0,
    )

    private fun render(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, scale),
            ) {
                FinboyTheme(darkTheme = dark, reduceMotion = true) {
                    ShellTank(JellyField.fixed(), content = content)
                }
            }
        }
        compose.mainClock.advanceTimeBy(400)
        val scaleLabel = when (scale) {
            1f -> "1x"
            1.3f -> "1.3x"
            1.5f -> "1.5x"
            else -> "2x"
        }
        compose.onRoot().captureRoboImage(
            "build/outputs/roborazzi/$name-360dp-${if (dark) "dark" else "light"}-$scaleLabel.png",
        )
    }

    @Test
    fun fiveTabsNeverTruncateUpTo13x() {
        render("shell-narrow-tabs") {
            AppShellContent(
                selected = AppRoute.DOWNLOADS,
                serverName = "Fin",
                routeLabel = "Direct",
                offline = false,
                downloadCount = 3,
            ) {
                Column(Modifier.padding(FinboySpacing.medium)) {
                    Text("Active queue", style = MaterialTheme.typography.titleLarge)
                }
            }
        }
        val tabs = listOf("Home", "Library", "Requests", "Downloads", "Search")
        for (tab in tabs) {
            if (scale >= 1.5f) {
                compose.onNodeWithContentDescription(tab).assertIsDisplayed().assertHasClickAction()
            } else {
                val node = compose.onNode(hasText(tab) and isSelectable()).assertIsDisplayed().assertHasClickAction()
                val layouts = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                assertFalse("Tab '$tab' ellipsized at 360dp ${scale}x", layout.isLineEllipsized(0))
            }
        }
    }

    @Test
    fun fiveTabsWithMiniPlayerAndUpdateBanner() {
        render("shell-narrow-miniplayer-banner") {
            AppShellContent(
                selected = AppRoute.HOME,
                serverName = "Fin",
                routeLabel = "Remote",
                offline = false,
                downloadCount = 2,
                updateAvailable = true,
                updateBanner = { modifier ->
                    UpdateBanner(updateAvailable, onDownload = {}, onInstall = {}, onDismiss = {}, modifier = modifier)
                },
                miniPlayer = {
                    MiniPlayerBarContent(
                        nowPlaying = nowPlaying,
                        buffering = false,
                        nowMillis = 0L,
                        actions = AudioBarActions(),
                    )
                },
            ) {
                Column(Modifier.padding(FinboySpacing.medium)) {
                    Text("Continue watching", style = MaterialTheme.typography.titleLarge)
                }
            }
        }
        compose.onNodeWithText("Late Night Ambient Mix Vol. 4").assertIsDisplayed()
        compose.onNodeWithText("Finboy 0.4.0 available").assertIsDisplayed()
    }

    @Test
    fun prioritizedBannerCollapsesStackOffline() {
        render("shell-narrow-offline-priority") {
            AppShellContent(
                selected = AppRoute.LIBRARY,
                serverName = "Fin",
                routeLabel = "Offline",
                offline = true,
                storageError = "Library cache couldn’t be updated.",
                updateBanner = { modifier ->
                    UpdateBanner(updateAvailable, onDownload = {}, onInstall = {}, onDismiss = {}, modifier = modifier)
                },
                miniPlayer = {
                    MiniPlayerBarContent(
                        nowPlaying = nowPlaying.copy(isOffline = true),
                        buffering = false,
                        nowMillis = 0L,
                        actions = AudioBarActions(),
                    )
                },
            ) {
                Column(Modifier.padding(FinboySpacing.medium)) {
                    Text("Saved items", style = MaterialTheme.typography.titleLarge)
                }
            }
        }
        // Only the highest-priority banner (storageError) is shown, never stacked with offline banner
        compose.onNodeWithText("Library cache couldn’t be updated.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Open Downloads").assertDoesNotExist()
        compose.onNodeWithText("Offline mode").assertDoesNotExist()
        compose.onNodeWithText("Finboy 0.4.0 available").assertDoesNotExist()
    }
}
