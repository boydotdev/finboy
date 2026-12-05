package dev.boy.finboy.core.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.jelly.JellyCheckbox
import dev.boy.finboy.core.ui.jelly.JellyTextField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FinboyControlsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun searchBarTypesAndClears() {
        var query by mutableStateOf("")
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                FinboySearchBar(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Search titles",
                )
            }
        }
        compose.onNodeWithText("Search titles").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear search").assertDoesNotExist()

        compose.onNodeWithText("Search titles").performTextInput("Arrival")
        compose.waitForIdle()
        assertEquals("Arrival", query)

        compose.onNodeWithContentDescription("Clear search").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals("", query)
    }

    @Test
    fun refreshBoxRespectsOfflineAndReduceMotion() {
        var offline by mutableStateOf(true)
        var refreshing by mutableStateOf(true)
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                FinboyRefreshBox(
                    refreshing = refreshing,
                    onRefresh = {},
                    offline = offline,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(Modifier.fillMaxSize()) { Text("Body") }
                }
            }
        }
        // Offline disables pull-to-refresh indicator entirely
        compose.onNodeWithText("Refreshing").assertDoesNotExist()

        // Online + reduceMotion renders calm status pill
        compose.runOnIdle { offline = false }
        compose.onNodeWithText("Refreshing").assertIsDisplayed()

        compose.runOnIdle { refreshing = false }
        compose.onNodeWithText("Refreshing").assertDoesNotExist()
    }

    @Test
    fun optionRowReportsSelectionAndInvokesCallback() {
        var selected by mutableStateOf(false)
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                FinboyOptionRow(
                    title = "Balanced · 720p",
                    detail = "~1.1 GB",
                    selected = selected,
                    onClick = { selected = true },
                )
            }
        }
        compose.onNodeWithText("Balanced · 720p").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Balanced · 720p").assertIsSelected()
    }

    @Test
    fun storageBarRetainsItsByteDescriptionAndHandlesOversizedCounts() {
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                StorageBar(Long.MAX_VALUE, Long.MAX_VALUE, 0, showLegend = true)
            }
        }
        val maximum = Long.MAX_VALUE
        compose.onNodeWithContentDescription("Finboy $maximum bytes, other apps $maximum bytes, total 0 bytes")
            .assertIsDisplayed()
        compose.onNodeWithText("Free 0 B").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun stripActionsReflowOnNarrowScreensAtLargeFontScales() {
        var fontScale by mutableStateOf(1.5f)
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                FinboyTheme(reduceMotion = true) {
                    FinboyStripBanner(
                        title = "Offline mode",
                        supporting = "Saved library stays available",
                        accentColor = FinboyTheme.colors.routeOffline,
                        icon = FinboyIconKind.OFFLINE,
                        actionLabel = "Downloads",
                        actionContentDescription = "Open Downloads",
                        onAction = {},
                        secondaryActionLabel = "Retry",
                        onSecondaryAction = {},
                        onDismiss = {},
                        modifier = Modifier.width(360.dp).testTag("Strip"),
                    )
                }
            }
        }
        for (scale in listOf(1.5f, 2f)) {
            compose.runOnIdle { fontScale = scale }
            compose.onNodeWithTag("Strip").assertWidthIsEqualTo(360.dp)
            val message = compose.onNodeWithText("Saved library stays available").assertIsDisplayed()
            val action = compose.onNodeWithContentDescription("Open Downloads").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            compose.onNode(
                hasText("Downloads") and hasParent(hasContentDescription("Open Downloads")),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            compose.onNodeWithText("Retry").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            compose.onNodeWithContentDescription("Dismiss").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            assertTrue(action.fetchSemanticsNode().boundsInRoot.top >= message.fetchSemanticsNode().boundsInRoot.bottom)
        }
    }

    @Test
    fun jellyInputAndCheckboxExposeNativeEditingAndToggleSemantics() {
        var value by mutableStateOf("")
        var checked by mutableStateOf(false)
        compose.setContent {
            FinboyTheme(reduceMotion = true) {
                Column {
                    JellyTextField(value, { value = it }, Modifier.testTag("Input"), label = { Text("Server") })
                    JellyCheckbox(checked, { checked = it }, Modifier.testTag("Remember"))
                }
            }
        }

        compose.onNodeWithTag("Input").performTextInput("https://fin.example")
        val checkbox = compose.onNodeWithTag("Remember")
        checkbox.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assertHeightIsAtLeast(48.dp)
            .assertIsOff()
            .performClick()
        checkbox.assertIsOn()
        compose.runOnIdle { assertEquals("https://fin.example", value) }
    }
}
