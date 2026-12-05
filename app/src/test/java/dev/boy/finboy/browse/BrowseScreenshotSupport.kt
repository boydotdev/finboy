package dev.boy.finboy.browse

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.AudioPosition
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.JellyBackdrop
import dev.boy.finboy.core.ui.jelly.LocalJellyShellBackdrop
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

val browseShotParameters = listOf(
    arrayOf<Any>(true, 1f), arrayOf<Any>(false, 1f), arrayOf<Any>(true, 2f), arrayOf<Any>(false, 2f),
)

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class BrowseScreenshotTestBase(protected val dark: Boolean, protected val scale: Float) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
        fun parameters() = browseShotParameters
    }

    @get:Rule val compose = createComposeRule()

    private var originalScale = 1f

    @Before fun setFontScale() {
        originalScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(scale)
    }

    @After fun restoreFontScale() {
        RuntimeEnvironment.setFontScale(originalScale)
    }

    protected fun render(name: String, scrollTo: SemanticsMatcher? = null, content: @Composable () -> Unit) =
        compose.captureBrowse(name, dark, scale, scrollTo, content)
}

fun ComposeContentTestRule.captureBrowse(
    name: String,
    dark: Boolean,
    scale: Float,
    scrollTo: SemanticsMatcher? = null,
    content: @Composable () -> Unit,
) {
    setBrowseContent(dark, scale, content)
    if (scrollTo != null) onNode(scrollTo).performScrollTo().assertIsDisplayed()
    captureBrowseCurrent(name, dark, scale)
}

internal fun ComposeContentTestRule.setBrowseContent(dark: Boolean, scale: Float, content: @Composable () -> Unit) {
    setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
            FinboyTheme(dark) {
                CompositionLocalProvider(LocalJellyShellBackdrop provides true) {
                    Box(Modifier.fillMaxSize()) {
                        JellyBackdrop(Modifier.matchParentSize())
                        content()
                    }
                }
            }
        }
    }
}

fun ComposeContentTestRule.captureBrowseCurrent(name: String, dark: Boolean, scale: Float) {
    mainClock.advanceTimeBy(750)
    val theme = if (dark) "dark" else "light"
    val font = if (scale == 1.5f) "1.5x" else "${scale.toInt()}x"
    onRoot().captureRoboImage("build/outputs/roborazzi/browse-$name-$theme-$font.png")
}


internal val resumeSetFixture by lazy {
    val item = JellyfinJson.decodeFromString<MediaItem>(FixtureServer.fixture("audio-set.json"))
    AudioPosition(2_832_000L, item.durationMs, 1L, item)
}

// Synthetic Robolectric keys leave Compose in touch mode unless the test supplies keyboard mode.
internal val BrowseKeyboardMode = object : InputModeManager {
    override val inputMode = InputMode.Keyboard
    override fun requestInputMode(inputMode: InputMode) = inputMode == this.inputMode
}

@OptIn(ExperimentalTestApi::class)
internal fun SemanticsNodeInteraction.pressDpadCenterOnButton() {
    assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertHasClickAction()
    performSemanticsAction(SemanticsActions.RequestFocus)
    assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
}
