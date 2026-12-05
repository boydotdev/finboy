package dev.boy.finboy.downloads.engine

import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy.APPEND_OR_REPLACE
import androidx.work.ExistingWorkPolicy.REPLACE
import androidx.work.NetworkType
import androidx.work.NetworkType.CONNECTED
import androidx.work.NetworkType.UNMETERED
import androidx.work.WorkInfo
import androidx.work.WorkInfo.State
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadQueuePolicyTest {
    @Test fun wakeupWhileAWorkerIsRunningAppendsOneSuccessor() {
        val running = work(State.RUNNING, UNMETERED)
        assertEquals(APPEND_OR_REPLACE, downloadQueuePolicy(listOf(running), UNMETERED))
        assertNull(downloadQueuePolicy(listOf(running, work(State.BLOCKED, UNMETERED)), UNMETERED))
    }

    @Test fun pendingWorkerCoversWakeupsAndTerminalChainsCanRestart() {
        assertNull(downloadQueuePolicy(listOf(work(State.ENQUEUED, CONNECTED)), CONNECTED))
        assertEquals(APPEND_OR_REPLACE, downloadQueuePolicy(emptyList(), CONNECTED))
        for (terminal in listOf(State.SUCCEEDED, State.FAILED, State.CANCELLED)) {
            assertEquals(APPEND_OR_REPLACE, downloadQueuePolicy(listOf(work(terminal, CONNECTED)), CONNECTED))
        }
    }

    @Test fun wifiPolicyChangesReplaceWaitingAndRunningWork() {
        assertEquals(REPLACE, downloadQueuePolicy(listOf(work(State.ENQUEUED, UNMETERED)), CONNECTED))
        assertEquals(REPLACE, downloadQueuePolicy(listOf(work(State.RUNNING, CONNECTED)), UNMETERED))
        assertNull(downloadQueuePolicy(listOf(work(State.ENQUEUED, UNMETERED), work(State.SUCCEEDED, CONNECTED)), UNMETERED))
    }

    @Test fun explicitRetryReplacesBackoffOrFutureWorkWithoutReplacingAnActiveWorker() {
        val now = 1_000L
        for (network in listOf(CONNECTED, UNMETERED)) {
            val backedOff = work(State.ENQUEUED, network, attempts = 1, scheduledAt = now + 1)
            val scheduledLater = work(State.ENQUEUED, network, scheduledAt = now + 1)
            for (waiting in listOf(backedOff, scheduledLater)) {
                assertNull(downloadQueuePolicy(listOf(waiting), network, nowMs = now))
                assertEquals(REPLACE, downloadQueuePolicy(listOf(waiting), network, forceRetry = true, nowMs = now))
                assertNull(downloadQueuePolicy(listOf(work(State.RUNNING, network), waiting), network, forceRetry = true, nowMs = now))
            }
            for (dueAt in listOf(now - 1, now)) {
                val due = work(State.ENQUEUED, network, attempts = 1, scheduledAt = dueAt)
                assertNull(downloadQueuePolicy(listOf(due), network, forceRetry = true, nowMs = now))
            }
            val running = work(State.RUNNING, network)
            assertEquals(APPEND_OR_REPLACE, downloadQueuePolicy(listOf(running), network, forceRetry = true, nowMs = now))
        }
    }

    private fun work(state: State, network: NetworkType, attempts: Int = 0, scheduledAt: Long = Long.MAX_VALUE) = WorkInfo(
        UUID(0, state.ordinal.toLong()), state, emptySet(),
        runAttemptCount = attempts, nextScheduleTimeMillis = scheduledAt,
        constraints = Constraints.Builder().setRequiredNetworkType(network).build(),
    )
}
