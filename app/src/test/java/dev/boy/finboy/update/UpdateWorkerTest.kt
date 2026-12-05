package dev.boy.finboy.update

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.boy.finboy.core.data.NoOpDownloadManager
import dev.boy.finboy.core.data.NoOpPlaybackController
import dev.boy.finboy.core.data.SettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UpdateWorkerTest {
    @get:Rule val folder = TemporaryFolder()

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun headlessIdleObserverRetriesOnlyAfterMediaAndWorkerStateAreKnown() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val runtime = UpdateRuntime(context, UpdateActivities())
        val workerRunning = MutableStateFlow<Boolean?>(null)
        var retries = 0
        backgroundScope.launch { runtime.retryWhenIdle(workerRunning) { retries++ } }
        runCurrent()
        workerRunning.value = false
        runCurrent()
        assertEquals(0, retries)

        workerRunning.value = null
        runtime.attachMedia(NoOpPlaybackController(), NoOpDownloadManager())
        runCurrent()
        assertEquals(0, retries)

        workerRunning.value = true
        runCurrent()
        assertEquals(0, retries)

        workerRunning.value = false
        runCurrent()
        assertEquals(1, retries)
    }

    @Test fun switchingAutomaticUpdatesOffCancelsUniquePeriodicWork() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = try {
            WorkManager.getInstance(context)
        } catch (_: IllegalStateException) {
            WorkManager.initialize(context, Configuration.Builder().build())
            WorkManager.getInstance(context)
        }
        val settings = SettingsRepository(folder.root.resolve("settings.json"))
        val events = mutableListOf<String>()
        var workId: java.util.UUID? = null
        val preferences = flow {
            emit(settings.settings.value.autoCheckUpdates)
            val work = manager.getWorkInfosForUniqueWork(UPDATE_WORK_NAME).get().single()
            workId = work.id
            assertEquals(NetworkType.CONNECTED, work.constraints.requiredNetworkType)
            assertEquals(12 * 60 * 60 * 1000L, work.periodicityInfo?.repeatIntervalMillis)

            settings.setAutoCheckUpdates(false)
            emit(settings.settings.value.autoCheckUpdates)
            assertEquals(WorkInfo.State.CANCELLED, manager.getWorkInfosForUniqueWork(UPDATE_WORK_NAME).get().single().state)
        }

        observeUpdatePreference(
            preferences,
            schedule = { setPeriodicUpdateWork(context, it) },
            enabled = { events += "enabled" },
            disabled = { events += "disabled" },
        )

        assertEquals(listOf("enabled", "disabled"), events)
        assertEquals(workId, manager.getWorkInfosForUniqueWork(UPDATE_WORK_NAME).get().single().id)
    }
}
