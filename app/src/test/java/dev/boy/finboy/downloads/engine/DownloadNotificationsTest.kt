package dev.boy.finboy.downloads.engine

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.test.core.app.ApplicationProvider
import dev.boy.finboy.app.MainActivity
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-rUS")
class DownloadNotificationsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val entry = DownloadEntry(
        "entry/one", DownloadRequest(MediaItem(name = "Fixture episode")),
        bytesDownloaded = 3_000_000, estimatedBytes = 4_000_000, bytesPerSecond = 200_000,
        status = DownloadStatus.DOWNLOADING, completedSegments = 3, totalSegments = 4,
    )

    @Test fun foregroundShowsSegmentProgressAndTargetsOnlyItsEntry() {
        val notifications = DownloadNotifications(app)
        val info = notifications.foreground(entry, notificationId = 2500)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, info.foregroundServiceType)
        assertEquals(75, info.notification.extras.getInt(Notification.EXTRA_PROGRESS))
        assertEquals("75% · 3.0 / 4.0 MB · 0.2 MB/s", info.notification.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(listOf("Pause", "Cancel"), info.notification.actions.map { it.title.toString() })

        val openDownloads = info.notification.contentIntent
        val destination = shadowOf(openDownloads).savedIntent
        assertEquals(ComponentName(app, MainActivity::class.java), destination.component)
        assertEquals(Intent.ACTION_VIEW, destination.action)
        assertEquals("finboy://downloads", destination.dataString)
        assertTrue(openDownloads.isImmutable)

        val pause = info.notification.actions.first().actionIntent
        val second = notifications.foreground(entry.copy(id = "entry-two"), notificationId = 2500)
        assertNotEquals(pause, second.notification.actions.first().actionIntent)
        val sent = shadowOf(pause).savedIntent
        val receiver = ComponentName(app, DownloadActionReceiver::class.java)
        assertEquals(receiver, sent.component)
        assertEquals(entry.id, sent.data?.lastPathSegment)
        assertTrue(pause.isImmutable)
        assertFalse(app.packageManager.getReceiverInfo(receiver, 0).exported)
    }

    @Test fun pausedControlsCanOutliveTheForegroundWorkerAndAreClearedOnResume() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(true)
        val notifications = DownloadNotifications(app)

        notifications.updatePaused(entry.copy(status = DownloadStatus.PAUSED))
        val paused = manager.activeNotifications.single().notification
        assertEquals(listOf("Resume", "Cancel"), paused.actions.map { it.title.toString() })
        assertEquals(entry.id, shadowOf(paused.actions.first().actionIntent).savedIntent.data?.lastPathSegment)

        notifications.updatePaused(null)
        assertTrue(manager.activeNotifications.isEmpty())
        assertFalse(DownloadNotificationAction.RESUME.accepts(DownloadStatus.COMPLETED))
        assertFalse(DownloadNotificationAction.CANCEL.accepts(DownloadStatus.COMPLETED))
    }

    @Test fun preparingShowsServerStatusAndIndeterminateProgress() {
        val extras = DownloadNotifications(app).foreground(entry, notificationId = 2500, preparing = true).notification.extras
        assertEquals("Preparing on server…", extras.getCharSequence(Notification.EXTRA_TEXT))
        assertTrue(extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
    }
}
