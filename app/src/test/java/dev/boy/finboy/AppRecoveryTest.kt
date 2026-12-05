package dev.boy.finboy

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import dev.boy.finboy.app.*
import dev.boy.finboy.core.api.RouteState
import dev.boy.finboy.core.ui.FinboyTheme
import java.io.IOException
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppRecoveryTest {
 @get:Rule val compose = createComposeRule()
 @Test fun restoredAccountCannotReopenPreviousOwnersItem() {
  // Regular variable intentionally changes only when restoration recreates the composition.
  var persistedOwner = "Aa" // "Aa" and "BB" have the same String.hashCode().
  val restoration = StateRestorationTester(compose)
  restoration.setContent {
   FinboyTheme {
    AccountUiState(persistedOwner) {
     AccountNavigation(persistedOwner, "Fin", RouteState(), routeContent = { route, actions ->
      Column {
       Text("$persistedOwner:${route.title}")
       Button({ actions.onOpenItem("$persistedOwner-item") }) { Text("Open title") }
      }
     }, itemContent = { id, _, _ -> Text("Detail:$id") })
    }
   }
  }
  compose.onNodeWithText("Open title").performClick()
  compose.onNodeWithText("Detail:Aa-item").assertIsDisplayed()
  persistedOwner = "BB"
  restoration.emulateSavedInstanceStateRestore()
  compose.onNodeWithText("Detail:Aa-item").assertDoesNotExist()
  compose.onNodeWithText("BB:Home").assertIsDisplayed()
  compose.onNodeWithText("Open title").performClick()
  compose.onNodeWithText("Detail:BB-item").assertIsDisplayed()
 }
 @Test fun containerReadFailureOffersRetryWithoutClearingStores() {
  val container = AppContainer(ApplicationProvider.getApplicationContext())
  var attempts = 0
  try {
   compose.setContent {
    ContainerHost(load = { attempts++; if (attempts == 1) throw IOException("Fixture read error"); container }) { Text("Library opened") }
   }
   compose.onNodeWithText("We couldn’t open your saved library. Check available storage, then try again.").assertIsDisplayed()
   compose.onNodeWithText("Try again").performClick()
   compose.onNodeWithText("Library opened").assertIsDisplayed()
   assertEquals(2, attempts)
  } finally { container.library.close(); container.imageLoader.shutdown() }
 }
}
