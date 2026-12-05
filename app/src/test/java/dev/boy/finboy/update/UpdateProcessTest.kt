package dev.boy.finboy.update

import android.Manifest
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Configuration as ResourceConfiguration
import android.graphics.drawable.AdaptiveIconDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.view.ContextThemeWrapper
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.use
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor
import dev.boy.finboy.R
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.FinboyApplication
import dev.boy.finboy.core.data.NoOpDownloadManager
import dev.boy.finboy.core.ui.DarkColors
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowConnectivityManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = FinboyApplication::class, shadows = [UpdateProcessTest.Disconnected::class])
class UpdateProcessTest {
    @Test fun packagedAppDeclaresVibrationForTouchFeedback() {
        val app = ApplicationProvider.getApplicationContext<FinboyApplication>()
        val info = app.packageManager.getPackageInfo(
            app.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
        )
        assertTrue(Manifest.permission.VIBRATE in info.requestedPermissions.orEmpty())
    }

    @Test fun launchUsesDarkBackgroundsAndTheAdaptiveIconInBothSystemModes() {
        val app = ApplicationProvider.getApplicationContext<FinboyApplication>()
        val attributes = intArrayOf(android.R.attr.windowBackground, android.R.attr.windowSplashScreenBackground)
        for (mode in listOf(ResourceConfiguration.UI_MODE_NIGHT_NO, ResourceConfiguration.UI_MODE_NIGHT_YES)) {
            val configuration = ResourceConfiguration().apply { uiMode = mode }
            val context = ContextThemeWrapper(app.createConfigurationContext(configuration), R.style.Theme_Finboy)
            context.obtainStyledAttributes(attributes).use { theme ->
                assertEquals(DarkColors.background.toArgb(), theme.getColor(0, 0))
                assertEquals(DarkColors.background.toArgb(), theme.getColor(1, 0))
            }
            assertTrue(context.getDrawable(app.applicationInfo.icon) is AdaptiveIconDrawable)
        }
    }

    @Test fun workerUsesApplicationUpdaterEvenWhenTheDownloadsIndexBreaksTheMediaGraph() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<FinboyApplication>()
        val downloads = requireNotNull(app.getExternalFilesDir("finboy-downloads")).apply { mkdirs() }
        downloads.resolve("index.json").writeText("corrupt")
        assertThrows(IOException::class.java) { app.container }

        val context = ContextWrapper(app)
        val executor = Executor(Runnable::run)
        val parameters = WorkerParameters(
            UUID.randomUUID(), Data.EMPTY, emptyList(), WorkerParameters.RuntimeExtras(), 0, 0,
            executor, EmptyCoroutineContext, WorkManagerTaskExecutor(executor),
            Configuration.Builder().build().workerFactory,
            { _, _, _ -> error("Unexpected work progress") },
            { _, _, _ -> error("Unexpected foreground transition") },
        )
        assertEquals(ListenableWorker.Result.success(), UpdateWorker(context, parameters).doWork())
        val updater = processUpdates(context)
        assertSame(app.updates, updater)

        val replacement = AppContainer(app, downloadFactory = { NoOpDownloadManager() })
        try {
            assertSame(updater.repository, replacement.updateRepository)
            assertSame(updater.settings, replacement.settings)
        } finally {
            replacement.library.close()
            replacement.imageLoader.shutdown()
        }
    }

    @Implements(ConnectivityManager::class)
    class Disconnected : ShadowConnectivityManager() {
        @Implementation
        override fun getActiveNetwork(): Network? = null
    }
}
