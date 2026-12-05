package dev.boy.finboy.app

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import dev.boy.finboy.core.data.PendingPlaybackEvent
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class PlaybackSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val container = ProcessAppContainer.get(applicationContext)
        val complete = runPlaybackSync(
            activeAccountKey = { container.auth.session.value?.accountKey },
            pending = { container.playbackSyncOutbox.pending.value },
            refreshSession = container::refreshSession,
        )
        return if (complete) Result.success() else Result.retry()
    }
}

private const val WORK_NAME = "finboy-playback-sync"
private const val TAG = "FinboyPlaybackSync"

internal fun observePlaybackSync(container: AppContainer, scope: CoroutineScope) {
    scope.launch {
        val session = container.auth.session
        val pending = container.playbackSyncOutbox.pending
        var hadSession = false

        combine(session, pending) { active, events ->
            val owner = active?.accountKey
            owner to hasPendingPlaybackSync(owner, events)
        }.distinctUntilChanged()
            .collectLatest { (owner, needsWork) ->
                if (owner != null) hadSession = true
                try {
                    if (owner == null && hadSession) {
                        WorkManager.getInstance(container.appContext).cancelUniqueWork(WORK_NAME).await()
                    } else if (needsWork) {
                        val workManager = WorkManager.getInstance(container.appContext)
                        // Completion can reveal events that arrived after the worker's final queue check.
                        workManager.getWorkInfosForUniqueWorkFlow(WORK_NAME).collect { work ->
                            if (work.any { !it.state.isFinished }) return@collect
                            if (session.value?.accountKey != owner || !hasPendingPlaybackSync(owner, pending.value)) return@collect

                            val request = OneTimeWorkRequestBuilder<PlaybackSyncWorker>()
                                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                                .build()
                            workManager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request).await()
                        }
                    }
                } catch (canceled: CancellationException) {
                    throw canceled
                } catch (failure: Exception) {
                    Log.w(TAG, "Could not update playback sync work (${failure.javaClass.simpleName})")
                }
            }
    }
}

internal fun hasPendingPlaybackSync(owner: String?, pending: List<PendingPlaybackEvent>): Boolean =
    owner != null && pending.any { it.accountKey == owner && it.terminalStatusCode == null }

/** Returns true when this run is complete, or false when the active owner still needs a retry. */
internal suspend fun runPlaybackSync(
    activeAccountKey: () -> String?,
    pending: () -> List<PendingPlaybackEvent>,
    refreshSession: suspend (String) -> Unit,
): Boolean {
    val owner = activeAccountKey() ?: return true
    try {
        refreshSession(owner)
    } catch (canceled: CancellationException) {
        throw canceled
    } catch (_: Exception) {
        // A failed refresh needs a retry only while the same owner still has pending work.
    }
    return activeAccountKey() != owner || !hasPendingPlaybackSync(owner, pending())
}
