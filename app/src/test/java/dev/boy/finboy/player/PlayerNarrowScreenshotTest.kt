package dev.boy.finboy.player

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w260dp-h580dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerNarrowScreenshotTest(dark: Boolean, scale: Float) : PlayerScreenshotHarness(dark, scale, "player") {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
        fun parameters() = playerAppearanceParameters()
    }

    @Test fun narrowActions() = hud("hud-narrow-actions")
}
