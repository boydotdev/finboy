package dev.boy.finboy

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.boy.finboy.auth.*
import dev.boy.finboy.core.ui.FinboyTheme
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AuthLargeFontTest(private val dark: Boolean) {
 companion object {
  @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
  fun parameters() = listOf(arrayOf<Any>(true), arrayOf<Any>(false))
 }
 @get:Rule val compose = createComposeRule()
 private var previousScale = 1f
 @Before fun setup() { previousScale = RuntimeEnvironment.getFontScale(); RuntimeEnvironment.setFontScale(2f) }
 @After fun teardown() { RuntimeEnvironment.setFontScale(previousScale) }
 private fun content(state: AuthUiState, actions: AuthActions) {
  compose.setContent {
   val density = LocalDensity.current
   CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) { FinboyTheme(dark) { AuthContent(state, actions) } }
  }
 }
 private fun click(label: String) {
  compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
 }
 @Test fun expandedServerBothMethodsRemainReachable() {
  var quick = false; var password = false
  content(AuthUiState(serverUrl = EXAMPLE_SERVER, directUrl = EXAMPLE_DIRECT, directExpanded = true), AuthActions(onQuickConnect = { quick = true }, onPasswordSignIn = { password = true }))
  click("Quick Connect"); click("Use username & password")
  assertTrue(quick); assertTrue(password)
 }
 @Test fun rejectedPasswordCanRetryOrSwitchMethods() {
  var submitted = false; var quick = false
  content(AuthUiState(step = AuthStep.PASSWORD, serverUrl = EXAMPLE_SERVER, username = "fixture-user", error = "Sign-in wasn’t accepted. Please try again."), AuthActions(onSubmitPassword = { submitted = true }, onQuickConnect = { quick = true }))
  click("Sign in"); click("Try Quick Connect instead")
  assertTrue(submitted); assertTrue(quick)
 }
 @Test fun waitingCodeCanFallBackToPassword() {
  var password = false
  content(AuthUiState(step = AuthStep.QUICK_CONNECT, quickConnectCode = "842613"), AuthActions(onPasswordSignIn = { password = true }))
  click("Use username & password instead")
  assertTrue(password)
 }
 @Test fun expiredCodeRetryAndFallbackRemainReachable() {
  var retried = false; var password = false
  content(AuthUiState(step = AuthStep.QUICK_CONNECT, quickConnectCode = "842613", expired = true), AuthActions(onQuickConnect = { retried = true }, onPasswordSignIn = { password = true }))
  click("Get a new code"); click("Use username & password instead")
  assertTrue(retried); assertTrue(password)
 }
}
