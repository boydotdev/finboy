package dev.boy.finboy.update

import android.app.Activity
import android.app.Application
import android.content.Intent
import dev.boy.finboy.core.data.DiskStore
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UpdateInstallResultTest {
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val server = MockWebServer()

    private val bytes = byteArrayOf(3, 1, 4)
    private val feed = release(3, bytes)
    private val installer = FakeInstaller()
    private val activities = UpdateActivities()
    private val store get() = DiskStore(
        File(folder.root, "files/updates.json"), UpdateStoreData.serializer(), UpdateStoreData(),
    )
    private var now = 100L

    @Test fun backgroundConfirmationSurfacesAndWaitsForExplicitContinueInForeground() = runBlocking<Unit> {
        val repo = readyRepository()
        val application = ApplicationProvider.getApplicationContext<Application>()
        val activityController = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = activityController.get()
        activityController.pause().stop()
        val confirmation = Intent("test.install.confirm")

        repo.installManually()
        repo.onInstallResult(installer.commits.single(), PackageInstaller.STATUS_PENDING_USER_ACTION, confirmation)
        assertEquals(UpdateStatus.AwaitingConfirmation(feed), repo.state.value.status)
        assertNull(shadowOf(application).nextStartedActivity)

        activities.onActivityPostResumed(activity)
        assertNull(shadowOf(application).nextStartedActivity)
        repo.installManually()
        assertEquals(confirmation.action, shadowOf(application).nextStartedActivity.action)
        assertEquals(listOf(1), installer.commits)
        activityController.destroy()
    }

    @Test fun pendingConfirmationSurvivesProcessDeathAndRestagesIfAndroidIntentWasLost() = runBlocking {
        val repo = readyRepository()
        repo.installManually()
        repo.onInstallResult(installer.commits.single(), PackageInstaller.STATUS_PENDING_USER_ACTION, Intent("test.confirm"))
        val restarted = repository()
        restarted.runAutomatic()

        assertEquals(UpdateStatus.AwaitingConfirmation(feed), restarted.state.value.status)
        restarted.installManually()

        assertEquals(listOf(1), installer.abandoned)
        assertEquals(listOf(1, 2), installer.commits)
        assertEquals(UpdateStatus.Installing(feed), restarted.state.value.status)
    }

    @Test fun permissionDenialKeepsVerifiedApkReadyAndSuccessFromCurrentSessionKeepsReleaseNotes() = runBlocking {
        val repo = readyRepository()
        installer.permitted = false
        repo.installManually()
        assertEquals(UpdateStatus.ReadyToInstall(feed), repo.state.value.status)
        assertTrue(installer.commits.isEmpty())

        installer.permitted = true
        repo.installManually()
        repo.onInstallResult(100, PackageInstaller.STATUS_FAILURE_INVALID, null)
        assertEquals(UpdateStatus.Installing(feed), repo.state.value.status)

        val id = installer.commits.single()
        installer.open.remove(id)
        repo.installManually()
        assertEquals(listOf(id), installer.commits)
        assertEquals(UpdateStatus.Installing(feed), repo.state.value.status)
        repo.onInstallResult(id, PackageInstaller.STATUS_SUCCESS, null)
        val updated = repository(version = feed.versionCode)
        updated.runAutomatic(check = false)

        assertNotNull(updated.state.value.whatsNew)
        assertEquals(feed.notes, updated.state.value.whatsNew?.notes)
        assertFalse(File(folder.root, "cache/updates/Finboy.apk").exists())
    }

    @Test fun sealedSessionIsKeptUntilTheStaleSessionTimeout() = runBlocking {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val platform = application.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setAppPackageName(application.packageName) }
        val id = platform.createSession(params)
        val session = requireNotNull(platform.getSessionInfo(id))
        ReflectionHelpers.setField(session, "sealed", true)
        assertTrue(session.isSealed)
        assertFalse(session.isCommitted)

        val repo = readyRepository(AndroidUpdateInstaller(application))
        store.write(store.read().copy(install = InstallAttempt(id, feed, now)))
        repo.runAutomatic(check = false)
        assertEquals(UpdateStatus.Installing(feed), repo.state.value.status)
        assertNotNull(platform.getSessionInfo(id))

        now += 24 * 60 * 60 * 1000L
        repo.runAutomatic(check = false)
        assertNull(platform.getSessionInfo(id))
        assertEquals(UpdateStatus.ReadyToInstall(feed), repo.state.value.status)
    }

    private suspend fun readyRepository(updateInstaller: UpdateInstaller = installer): UpdateRepository {
        val path = File(folder.root, "cache/updates").apply { mkdirs() }
        File(path, "Finboy.apk").writeBytes(bytes)
        store.write(UpdateStoreData(offer = feed, verifiedFeed = feed))
        return repository(updateInstaller = updateInstaller)
    }

    private fun repository(version: Long = 2, updateInstaller: UpdateInstaller = installer) = UpdateRepository(
        filesDir = File(folder.root, "files"),
        cache = UpdateCache(File(folder.root, "cache"), checksumVerifier, "dev.boy.finboy", version),
        installedVersionName = "0.$version.0",
        installedVersionCode = version,
        network = UpdateNetwork(server.url("/")),
        installer = updateInstaller,
        automaticEnabled = { false },
        unmetered = { true },
        idle = { true },
        launchConfirmation = activities::confirm,
        clock = { now },
        io = Dispatchers.Unconfined,
        main = Dispatchers.Unconfined,
    )
}
