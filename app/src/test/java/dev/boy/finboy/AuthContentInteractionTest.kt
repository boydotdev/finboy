package dev.boy.finboy

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.boy.finboy.auth.*
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.ServerEndpointResolver
import dev.boy.finboy.core.api.ServerProfile
import dev.boy.finboy.core.data.AuthRepository
import dev.boy.finboy.core.ui.FinboyTheme
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AuthContentInteractionTest {
 @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
 @get:Rule val folder = TemporaryFolder()
 @Test fun enteredAddressEnablesQuickConnectAndEmitsIntent() {
  var clicked = false
  compose.setContent {
   var url by remember { mutableStateOf("") }
   FinboyTheme { AuthContent(AuthUiState(serverUrl = url), AuthActions(onServerUrlChange = { url = it }, onQuickConnect = { clicked = true })) }
  }
  compose.onNodeWithText("Cancel").assertDoesNotExist()
  compose.onNodeWithText("Quick Connect").assertIsNotEnabled()
  compose.onNodeWithText("Server URL").performTextInput("https://jellyfin.example.com")
  compose.onNodeWithText("Quick Connect").performScrollTo().assertIsEnabled().performClick()
  assertTrue(clicked)
 }
 @Test fun blankSuggestionsHideQuickFillChipsAndLeaveDirectEmpty() {
  assertEquals("", SUGGESTED_SERVER)
  assertEquals("", SUGGESTED_DIRECT)
  val api = JellyfinApi()
  val auth = AuthRepository(folder.root.resolve("auth.json"), api, ServerEndpointResolver(api))
  compose.setContent { FinboyTheme { AuthScreen(auth) } }
  compose.onNodeWithText("Use suggested", substring = true).assertDoesNotExist()
  compose.onNodeWithText("Server URL").performTextInput("https://jellyfin.example.com")
  compose.onNodeWithText("Direct / local URL (optional)").performScrollTo().performClick()
  val direct = compose.onNode(hasSetTextAction() and hasText("Direct / local URL"))
  direct.performScrollTo().performTextInput("http://192.168.1.20:8096")
  direct.assertTextContains("http://192.168.1.20:8096")
  compose.onNodeWithText("Use suggested", substring = true).assertDoesNotExist()
 }
 @Test fun connectOffersPasswordWhenTheServerDisablesQuickConnect() {
  FixtureServer().use { fixture ->
   startAddAccount(fixture, quickConnectEnabled = false)
   compose.onNodeWithText("Connect").performScrollTo().performClick()
   awaitText("Username")
   compose.onNodeWithText("Sign in").performScrollTo().assertIsNotEnabled()
  }
 }

 @Test fun expiredCodeOffersNewCodeIntent() {
  var retried = false
  compose.setContent { FinboyTheme { QuickConnectContent(AuthUiState(step = AuthStep.QUICK_CONNECT, quickConnectCode = "842613", expired = true), AuthActions(onQuickConnect = { retried = true })) } }
  compose.onNodeWithText("Get a new code").performScrollTo().performClick()
  assertTrue(retried)
 }
 @Test fun passwordVisibilityIsExplicit() {
  compose.setContent {
   var shown by remember { mutableStateOf(false) }
   FinboyTheme { PasswordSignInContent(AuthUiState(step = AuthStep.PASSWORD, password = "fixture-password", passwordVisible = shown), AuthActions(onTogglePasswordVisibility = { shown = !shown })) }
  }
  compose.onNodeWithText("Show").performScrollTo().performClick()
  compose.onNodeWithText("Hide").assertIsDisplayed()
  compose.onNodeWithText("fixture-password").assertIsDisplayed()
 }

 @Test fun addingAnAccountActivatesItAndKeepsSavedAccounts() {
  FixtureServer().use { fixture ->
   val auth = startAddAccount(fixture)
   val savedKeys = auth.accounts.value.map { it.accountKey }
   compose.onNodeWithText("Use username & password").performScrollTo().performClick()
   awaitText("Username")
   compose.onNodeWithText("Username").performScrollTo().performTextInput("new-user")
   compose.onNodeWithText("Password").performScrollTo().performTextInput("fixture-password")
   compose.onNodeWithText("Sign in").performScrollTo().performClick()
   awaitText("Signed in")
   val newKey = "fixture-server:new-user"
   assertEquals(newKey, auth.session.value?.accountKey)
   assertEquals(savedKeys + newKey, auth.accounts.value.map { it.accountKey })
  }
 }

 @Test fun systemBackDuringQuickConnectDiscardsTheChallengeAndKeepsTheSession() {
  FixtureServer().use { fixture ->
   val auth = startAddAccount(fixture)
   val owner = auth.session.value?.accountKey
   compose.onNodeWithText("Quick Connect").performScrollTo().performClick()
   awaitText("Waiting for approval")
   val server = ServerProfile("fixture-server", "https://fixture.invalid", serverId = "fixture-server", name = "Fixture Fin")
   val secret = "fixture-secret-not-a-credential"
   assertFalse(runBlocking { auth.pollQuickConnect(server, secret) }.authenticated)
   compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
   compose.onNodeWithText("Cancelled").assertIsDisplayed()
   assertEquals(owner, auth.session.value?.accountKey)
   assertThrows(IllegalArgumentException::class.java) {
    runBlocking { auth.pollQuickConnect(server, secret) }
   }
  }
 }

 private fun awaitText(label: String) {
  compose.waitUntil(10_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
 }

 private fun startAddAccount(fixture: FixtureServer, quickConnectEnabled: Boolean = true): AuthRepository {
  fixture.server.dispatcher = object : Dispatcher() {
   override fun dispatch(request: RecordedRequest): MockResponse {
    val body = when (request.requestUrl?.encodedPath) {
     "/System/Info/Public" -> FixtureServer.fixture("public-info.json")
     "/Users/AuthenticateByName" -> FixtureServer.fixture("authentication.json").replace("fixture-user", "new-user")
     "/QuickConnect/Enabled" -> quickConnectEnabled.toString()
     "/QuickConnect/Initiate", "/QuickConnect/Connect" -> FixtureServer.fixture("quick-connect.json")
     else -> return MockResponse().setResponseCode(404)
    }
    return MockResponse().setBody(body)
   }
  }
  val client = OkHttpClient.Builder().addInterceptor { chain ->
   val original = chain.request()
   check(original.url.host == "fixture.invalid")
   chain.proceed(original.newBuilder().url(fixture.server.url(original.url.encodedPath)).build())
  }.build()
  val api = JellyfinApi(client)
  val store = folder.root.resolve("auth.json").apply { writeText(FixtureServer.fixture("player-auth.json")) }
  val auth = AuthRepository(store, api, ServerEndpointResolver(api))
  compose.setContent {
   var outcome by remember { mutableStateOf<String?>(null) }
   FinboyTheme {
    val result = outcome
    if (result == null) AuthScreen(auth, onCancel = { outcome = "Cancelled" }, onAuthenticated = { outcome = "Signed in" })
    else Text(result)
   }
  }
  compose.onNodeWithText("Server URL").performTextInput("https://fixture.invalid")
  return auth
 }
}
