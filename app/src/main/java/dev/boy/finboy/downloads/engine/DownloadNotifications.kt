package dev.boy.finboy.downloads.engine

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.work.ForegroundInfo
import dev.boy.finboy.app.FinboyDeepLinks
import dev.boy.finboy.app.MainActivity
import dev.boy.finboy.app.ProcessAppContainer
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

internal class DownloadNotifications(private val context: Context) {
    private val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))

    fun foreground(entry: DownloadEntry, notificationId: Int, preparing: Boolean = false): ForegroundInfo = ForegroundInfo(
        notificationId,
        notification(entry, paused = false, preparing = preparing),
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
    )

    fun updatePaused(entry: DownloadEntry?) {
        if (entry == null) manager.cancel(PAUSED_NOTIFICATION)
        else if (manager.areNotificationsEnabled()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            manager.notify(PAUSED_NOTIFICATION, notification(entry, paused = true))
        }
    }

    private fun notification(entry: DownloadEntry, paused: Boolean, preparing: Boolean = false): Notification {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        val destination = Intent(Intent.ACTION_VIEW, Uri.parse(FinboyDeepLinks.DOWNLOADS_URI), context, MainActivity::class.java)
        val openApp = PendingIntent.getActivity(
            context, 0, destination, PendingIntent.FLAG_IMMUTABLE,
        )
        val knownSize = entry.totalSegments > 0 || entry.estimatedBytes > 0
        val percent = (entry.progress * 100).roundToInt()
        fun megabytes(bytes: Long) = String.format(Locale.getDefault(), "%.1f", bytes / 1_000_000.0)
        val details = if (preparing) "Preparing on server…" else buildList {
            if (paused) add("Paused")
            if (knownSize) add("$percent%")
            val target = if (entry.estimatedBytes > 0) " / ${megabytes(entry.estimatedBytes)}" else ""
            add("${megabytes(entry.bytesDownloaded)}$target MB")
            if (!paused) add("${megabytes(entry.bytesPerSecond)} MB/s")
        }.joinToString(" · ")
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(entry.item.name.ifBlank { "Finboy download" })
            .setContentText(details)
            .setContentIntent(openApp)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .setOngoing(!paused)
        val action = if (paused) DownloadNotificationAction.RESUME else DownloadNotificationAction.PAUSE
        notification.addAction(action.build(context, entry.id))
        notification.addAction(DownloadNotificationAction.CANCEL.build(context, entry.id))
        if (!paused) {
            notification.setProgress(100, percent, preparing || !knownSize)
        }
        return notification.build()
    }

    private companion object {
        const val CHANNEL = "finboy-downloads"
        const val PAUSED_NOTIFICATION = 2402
    }
}

internal enum class DownloadNotificationAction(val label: String, private val icon: Int) {
    PAUSE("Pause", android.R.drawable.ic_media_pause),
    RESUME("Resume", android.R.drawable.ic_media_play),
    CANCEL("Cancel", android.R.drawable.ic_menu_close_clear_cancel);

    val intentAction: String get() = "dev.boy.finboy.downloads.$name"

    fun build(context: Context, id: String): Notification.Action {
        val intent = Intent(context, DownloadActionReceiver::class.java).apply {
            action = intentAction
            data = Uri.Builder().scheme("finboy").authority("download").appendPath(id).build()
        }
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(context, icon), label, pending).build()
    }

    fun accepts(status: DownloadStatus): Boolean = when (this) {
        PAUSE -> status == DownloadStatus.DOWNLOADING || status == DownloadStatus.QUEUED
        RESUME -> status == DownloadStatus.PAUSED
        CANCEL -> status in setOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED)
    }
}

class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = DownloadNotificationAction.entries.firstOrNull { it.intentAction == intent.action } ?: return
        val id = intent.data?.lastPathSegment?.takeIf { it.isNotBlank() } ?: return
        val pending = goAsync()
        scope.launch {
            try {
                val container = ProcessAppContainer.get(context)
                val downloads = container.downloads
                val entry = downloads.snapshot.value.entries.firstOrNull { it.id == id } ?: return@launch
                if (!action.accepts(entry.status)) return@launch
                when (action) {
                    DownloadNotificationAction.PAUSE -> downloads.pause(id)
                    DownloadNotificationAction.RESUME -> downloads.resume(id)
                    DownloadNotificationAction.CANCEL -> downloads.cancel(id)
                }
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (failure: Exception) {
                Log.w("FinboyDownloads", "Download action failed (${failure.javaClass.simpleName})")
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
