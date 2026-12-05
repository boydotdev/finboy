package dev.boy.finboy.core.ui.jelly

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.LocalReduceMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class JellyMotionLevelTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun accessibilityReductionOverridesEachSetting() {
        for (level in JellyMotionLevel.entries) {
            assertEquals(level, resolveJellyMotionLevel(level, reduceMotion = false))
            assertEquals(JellyMotionLevel.Still, resolveJellyMotionLevel(level, reduceMotion = true))
        }
    }

    @Test
    fun stillAlsoDisablesLegacyMotion() {
        var legacyReduced = false
        compose.setContent {
            FinboyTheme(motionLevel = JellyMotionLevel.Still, reduceMotion = false) {
                legacyReduced = LocalReduceMotion.current
            }
        }
        compose.runOnIdle { assertTrue(legacyReduced) }
    }

    @Test
    fun inheritedReductionWinsEvenWithAnExplicitThemeOverride() {
        var actual = JellyMotionLevel.Lively
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                FinboyTheme(motionLevel = JellyMotionLevel.Calm, reduceMotion = false) {
                    actual = LocalJellyMotionLevel.current
                }
            }
        }
        compose.runOnIdle { assertEquals(JellyMotionLevel.Still, actual) }
    }
}
