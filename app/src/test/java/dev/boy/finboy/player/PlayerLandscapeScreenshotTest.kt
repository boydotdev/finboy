package dev.boy.finboy.player

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w892dp-h412dp-land-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerLandscapeScreenshotTest(dark: Boolean, scale: Float) :
    PlayerScreenshotHarness(dark, scale, "player-land") {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
        fun parameters() = playerAppearanceParameters()
    }

    @Test fun playing() = hud("hud-playing")
    @Test fun nextEpisode() {
        hud("hud-next-episode", sampleHud.copy(nextUp = sampleNext))
        compose.onNodeWithContentDescription("Playback position").assertIsDisplayed()
    }
    @Test fun trickplay() = hud("hud-scrub-trickplay", sampleHud.copy(scrub = sampleTrickplay()))
    @Test fun skipIntro() = hud("hud-skip-intro", sampleHud.copy(skipPrompt = SkipPrompt(SkipKind.INTRO, 98_000)))
    @Test fun error() = hud("hud-error", sampleHud.copy(error = sampleError))
}
