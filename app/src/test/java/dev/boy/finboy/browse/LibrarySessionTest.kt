package dev.boy.finboy.browse

import android.app.Application
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LibrarySessionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun librarySelectionRestoresOnlyForItsOwner() {
        var owner = "first-owner"
        lateinit var session: BrowseSession
        val restoration = StateRestorationTester(compose)
        restoration.setContent { session = rememberBrowseSession(owner) }
        compose.runOnIdle { session.selectedLibraryId = "sets" }
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle { assertEquals("sets", session.selectedLibraryId) }
        owner = "second-owner"
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle { assertNull(session.selectedLibraryId) }
    }
}
