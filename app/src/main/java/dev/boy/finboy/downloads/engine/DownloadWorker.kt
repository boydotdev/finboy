package dev.boy.finboy.downloads.engine

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.ProcessAppContainer
import dev.boy.finboy.core.data.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class DownloadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = drainLock.withLock {
        try {
            runQueue(ProcessAppContainer.get(applicationContext))
        } catch (canceled: CancellationException) {
            throw canceled
        } catch (failure: Exception) {
            Log.w(TAG, "Download worker will retry (${failure.javaClass.simpleName})")
            Result.retry()
        }
    }

    internal suspend fun runQueue(container: AppContainer): Result {
        val manager = container.downloads as EngineDownloadManager
        val owner = container.auth.session.value ?: return Result.success()
        if (manager.snapshot.value.queued.isEmpty()) return Result.success()
        val wifiOnly = container.settings.settings.value.wifiOnly
        if (inputData.getBoolean(WIFI_ONLY, true) != wifiOnly) {
            schedule(applicationContext, wifiOnly)
            return Result.success()
        }

        container.auth.resolveEndpoint()
        if (container.auth.session.value?.accountKey != owner.accountKey) return Result.success()
        val currentWifiOnly = container.settings.settings.value.wifiOnly
        if (currentWifiOnly != wifiOnly) {
            schedule(applicationContext, currentWifiOnly)
            return Result.success()
        }
        if (container.auth.credentialsFor(owner.accountKey) == null) {
            return if (manager.recordUnreachableQueueHead(owner.accountKey)) Result.retry() else Result.success()
        }
        val next = manager.snapshot.value.queued.firstOrNull {
            it.request.serverId == owner.server.serverId && it.request.userId == owner.userId
        } ?: return Result.success()

        val notifications = DownloadNotifications(applicationContext)
        // A replaced worker can still be removing its foreground notification.
        val notificationId = 2500 + (id.hashCode() and 0x3fff_ffff)
        setForeground(notifications.foreground(next, notificationId))
        var notificationEntryId = next.id
        var notificationPreparing = false
        var lastUpdate = SystemClock.elapsedRealtime()
        manager.drain { entry ->
            val now = SystemClock.elapsedRealtime()
            val preparing = manager.snapshot.value.preparingDownloadId == entry.id
            if (preparing != notificationPreparing || entry.status == DownloadStatus.DOWNLOADING &&
                (entry.id != notificationEntryId || now - lastUpdate >= PROGRESS_INTERVAL_MILLIS)
            ) {
                try {
                    setForeground(notifications.foreground(entry, notificationId, preparing))
                } catch (canceled: CancellationException) {
                    throw canceled
                } catch (failure: IllegalStateException) {
                    Log.w(TAG, "Foreground progress unavailable (${failure.javaClass.simpleName})")
                }
                notificationEntryId = entry.id
                notificationPreparing = preparing
                lastUpdate = now
            }
        }
        if (container.auth.session.value?.accountKey != owner.accountKey || manager.snapshot.value.queued.isEmpty()) {
            return Result.success()
        }
        return scheduleLock.withLock {
            val work = WorkManager.getInstance(applicationContext).getWorkInfosForUniqueWorkFlow(QUEUE).first()
            // A blocked successor can only start once this worker succeeds.
            if (work.any { it.state == WorkInfo.State.BLOCKED }) Result.success() else Result.retry()
        }
    }

    companion object {
        private const val TAG = "FinboyDownloads"
        private const val QUEUE = "finboy-download-queue"
        private const val WIFI_ONLY = "wifiOnly"
        private const val PROGRESS_INTERVAL_MILLIS = 750L
        private val drainLock = Mutex()
        private val scheduleLock = Mutex()
        private val scheduler = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun schedule(context: Context, wifiOnly: Boolean, forceRetry: Boolean = false) {
            val appContext = context.applicationContext
            // Register the wakeup with scheduleLock before the draining worker checks for successors.
            scheduler.launch(start = CoroutineStart.UNDISPATCHED) {
                repeat(3) { attempt ->
                    try {
                        scheduleLock.withLock {
                            val workManager = WorkManager.getInstance(appContext)
                            val current = workManager.getWorkInfosForUniqueWorkFlow(QUEUE).first()
                            val latestWifiOnly = ProcessAppContainer.wifiOnly ?: wifiOnly
                            val network = if (latestWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
                            val policy = downloadQueuePolicy(current, network, forceRetry) ?: return@launch
                            val work = OneTimeWorkRequestBuilder<DownloadWorker>()
                                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                                .setInputData(workDataOf(WIFI_ONLY to latestWifiOnly))
                                .build()
                            workManager.enqueueUniqueWork(QUEUE, policy, work).await()
                        }
                        return@launch
                    } catch (canceled: CancellationException) {
                        throw canceled
                    } catch (failure: Exception) {
                        Log.w(TAG, "Could not schedule downloads (${failure.javaClass.simpleName})")
                        if (attempt < 2) delay(1_000L shl attempt)
                    }
                }
            }
        }
    }
}

internal fun downloadQueuePolicy(
    work: List<WorkInfo>, network: NetworkType, forceRetry: Boolean = false, nowMs: Long = System.currentTimeMillis(),
): ExistingWorkPolicy? {
    val unfinished = work.filterNot { it.state.isFinished }
    if (unfinished.any { it.constraints.requiredNetworkType != network }) return ExistingWorkPolicy.REPLACE
    if (forceRetry && unfinished.none { it.state == WorkInfo.State.RUNNING } && unfinished.any { job ->
            job.state == WorkInfo.State.ENQUEUED && job.nextScheduleTimeMillis != Long.MAX_VALUE &&
                job.nextScheduleTimeMillis > nowMs
        }) return ExistingWorkPolicy.REPLACE

    // A pending worker will see the durable queue after it starts. A running worker may already
    // have checked for its last entry, so put a successor behind it to cover that wakeup.
    if (unfinished.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }) return null
    return ExistingWorkPolicy.APPEND_OR_REPLACE
}
