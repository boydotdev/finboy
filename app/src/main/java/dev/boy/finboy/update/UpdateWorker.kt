package dev.boy.finboy.update

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import dev.boy.finboy.downloads.engine.DownloadWorker
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

class UpdateWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        processUpdates(applicationContext).repository.runAutomatic()
        return Result.success()
    }
}

internal const val UPDATE_WORK_NAME = "finboy-app-updates"

internal suspend fun setPeriodicUpdateWork(context: Context, enabled: Boolean) {
    val manager = WorkManager.getInstance(context)
    if (enabled) {
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(12, TimeUnit.HOURS)
            .build()
        manager.enqueueUniquePeriodicWork(UPDATE_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request).await()
    } else {
        manager.cancelUniqueWork(UPDATE_WORK_NAME).await()
    }
}

internal fun downloadWorkerRunning(context: Context): Flow<Boolean> = flow {
    WorkManager.getInstance(context).getWorkInfosByTagFlow(DownloadWorker::class.java.name).collect { work ->
        emit(work.any { it.state == WorkInfo.State.RUNNING })
    }
}

internal suspend fun observeUpdatePreference(
    preferences: Flow<Boolean>,
    schedule: suspend (Boolean) -> Unit,
    enabled: () -> Unit,
    disabled: () -> Unit,
) {
    preferences.collect { automatic ->
        if (automatic) enabled() else disabled()
        try {
            schedule(automatic)
        } catch (canceled: CancellationException) {
            throw canceled
        } catch (failure: Exception) {
            Log.w("FinboyUpdates", "Couldn’t schedule update work (${failure.javaClass.simpleName})")
        }
    }
}
