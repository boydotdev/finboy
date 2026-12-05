package dev.boy.finboy.requests

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import dev.boy.finboy.core.ui.FinboyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp", application = Application::class)
class RequestsSignInTest {
    @get:Rule val compose = createComposeRule()
    private val signedOut = RequestsUiState(
        ownerKey = "owner-a", baseUrl = "https://requests.example.com", suggestedUsername = "Taylor", authState = RequestsAuthState.SignedOut(),
    )
    private val methods = JellyseerrPublicSettingsDto(localLogin = false, mediaServerLogin = true)
    private val password = SemanticsMatcher.expectValue(SemanticsProperties.ContentType, ContentType.Password)

    @Test fun passwordAndVisibilityDoNotSurviveRestoreServerOrOwnerChanges() {
        val restoration = StateRestorationTester(compose)
        val state = mutableStateOf(signedOut)
        restoration.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                FinboyTheme(reduceMotion = true) { RequestsContent(state.value, publicSettings = methods) }
            }
        }
        fun typeAndReveal() {
            compose.onNode(password).performScrollTo().performTextInput("draft-password")
            compose.onNodeWithContentDescription("Show password").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Hide password").assertExists()
        }
        fun assertCleared() {
            compose.onNodeWithText("Sign in to Requests").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithContentDescription("Show password").assertExists()
        }
        typeAndReveal()
        restoration.emulateSavedInstanceStateRestore()
        assertCleared()
        typeAndReveal()
        compose.runOnIdle { state.value = state.value.copy(baseUrl = "https://other.invalid") }
        assertCleared()
        typeAndReveal()
        compose.runOnIdle { state.value = state.value.copy(ownerKey = "owner-b") }
        assertCleared()
    }

    @Test fun autofillAndKeyboardDoneSubmitWithoutSavingThePassword() {
        val registry = SaveableStateRegistry(null) { true }
        val submissions = mutableListOf<Pair<String, String>>()
        compose.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                FinboyTheme(reduceMotion = true) {
                    RequestsContent(signedOut, publicSettings = methods, callbacks = RequestsCallbacks(
                        onSignInJellyfin = { name, value -> submissions += name to value },
                    ))
                }
            }
        }
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentType, ContentType.Username))
            .assertTextContains("Taylor")
        compose.onNode(password).performTextInput("only-in-memory")
        compose.onNodeWithContentDescription("Show password").performClick()
        compose.onNode(password).performImeAction()
        compose.runOnIdle {
            assertEquals(listOf("Taylor" to "only-in-memory"), submissions)
            assertFalse(registry.performSave().toString().contains("only-in-memory"))
        }
    }

    @Test fun administratorCanDisableBothSignInMethods() {
        compose.setContent {
            FinboyTheme { RequestsContent(signedOut, publicSettings = methods.copy(mediaServerLogin = false)) }
        }
        compose.onNodeWithText("Sign-in is disabled", substring = true).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
    }
}
