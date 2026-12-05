package dev.boy.finboy.core.ui.jelly

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyIconKind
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
class JellyControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun buttonsExposeTheirActionAndKeepFortyEightDpTargets() {
        var clicked = 0
        compose.setContent {
            FinboyTheme(motionLevel = JellyMotionLevel.Still) {
                Column {
                    JellyButton("Save", { clicked++ })
                    JellyButton("Disabled", { clicked++ }, enabled = false)
                    JellyButton("Saving", { clicked++ }, loading = true)
                    JellyIconButton(FinboyIconKind.PLAY, "Play", { clicked++ }, visualSize = 36.dp)
                    Fin(interactive = true, size = 24.dp)
                }
            }
        }
        compose.onNodeWithText("Save")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHasClickAction()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithContentDescription("Play")
            .assertIsEnabled()
            .assertHasClickAction()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithContentDescription("Play with Fin").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithText("Disabled").assertIsNotEnabled()
        compose.onNodeWithText("Saving")
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Loading"))
        compose.runOnIdle { assertEquals(2, clicked) }
    }

    @Test
    fun chipExposesSelectionRoleAndAFullTouchTarget() {
        compose.setContent {
            FinboyTheme(motionLevel = JellyMotionLevel.Still) {
                var selected by remember { mutableStateOf(false) }
                JellyChip(selected, { selected = true }, "All", role = Role.Tab)
            }
        }
        val chip = compose.onNodeWithText("All")
        chip.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assertIsNotSelected()
            .performClick()
        chip.assertIsSelected()
    }

    @Test
    fun switchTogglesByClickAndByDrag() {
        var changes = 0
        compose.setContent {
            FinboyTheme(motionLevel = JellyMotionLevel.Still) {
                var checked by remember { mutableStateOf(false) }
                JellySwitch(checked, {
                    checked = it
                    changes++
                })
            }
        }
        val switch = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        switch.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).assertIsOff()
        switch.performClick().assertIsOn()
        switch.performTouchInput {
            swipe(Offset(width - 2f, centerY), Offset(2f, centerY), durationMillis = 260)
        }
        switch.assertIsOff()
        compose.runOnIdle { assertEquals(2, changes) }
    }

    @Test
    fun cancelledSwitchDragNeverCommitsAndTheNextDragCanFinish() {
        val changes = mutableListOf<Boolean>()
        compose.setContent {
            FinboyTheme(motionLevel = JellyMotionLevel.Calm) {
                var checked by remember { mutableStateOf(false) }
                JellySwitch(checked, {
                    checked = it
                    changes += it
                })
            }
        }
        val switch = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        switch.performTouchInput {
            down(Offset(2f, centerY))
            moveTo(Offset(width - 2f, centerY))
            cancel()
        }
        switch.assertIsOff()
        compose.runOnIdle { assertEquals(emptyList<Boolean>(), changes) }
        switch.performTouchInput {
            swipe(Offset(2f, centerY), Offset(width - 2f, centerY), durationMillis = 260)
        }
        switch.assertIsOn()
        compose.runOnIdle { assertEquals(listOf(true), changes) }
    }
}
