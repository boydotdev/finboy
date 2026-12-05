package dev.boy.finboy.core.ui

import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReduceMotionTest {
    @get:Rule
    val compose = createComposeRule()

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun finboyThemeReadsSystemAnimatorDurationScaleAndUpdatesOnResume() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val owner = FakeLifecycleOwner()
        var observed = false

        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        compose.runOnUiThread { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                FinboyTheme {
                    observed = LocalReduceMotion.current
                }
            }
        }
        compose.waitForIdle()
        assertTrue("Expected LocalReduceMotion to be true when ANIMATOR_DURATION_SCALE is 0", observed)

        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        compose.runOnUiThread {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        compose.waitForIdle()
        assertFalse("Expected LocalReduceMotion to update to false on ON_RESUME", observed)
    }
}
