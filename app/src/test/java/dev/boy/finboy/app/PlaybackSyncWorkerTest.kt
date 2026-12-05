package dev.boy.finboy.app

import dev.boy.finboy.core.data.PendingPlaybackEvent
import dev.boy.finboy.core.data.PlaybackEventKind
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PlaybackSyncWorkerTest {
    private val event = PendingPlaybackEvent(
        "progress", "owner-A", "film", 150_000_000, false, kind = PlaybackEventKind.PROGRESS, recordedAtMillis = 1,
    )
    private val terminal = event.copy(id = "terminal", terminalStatusCode = 410)
    private val otherOwner = event.copy(id = "other", accountKey = "owner-B")

    @Test fun onlyActiveOwnersNonTerminalEventsNeedWork() {
        assertTrue(hasPendingPlaybackSync("owner-A", listOf(terminal, otherOwner, event)))
        assertFalse(hasPendingPlaybackSync("owner-A", listOf(terminal, otherOwner)))
        assertFalse(hasPendingPlaybackSync("owner-A", emptyList()))
        assertFalse(hasPendingPlaybackSync(null, listOf(event, otherOwner)))
    }

    @Test fun signedOutWorkerCompletesWithoutRefreshing() = runTest {
        val complete = runPlaybackSync({ null }, { listOf(event) }) {
            fail("A signed-out worker should never refresh")
        }
        assertTrue(complete)
    }

    @Test fun refreshUsesActiveOwnerAndTerminalOrForeignEventsDoNotKeepWorkerAlive() = runTest {
        var pending = listOf(event, terminal, otherOwner)
        val refreshed = mutableListOf<String>()
        val complete = runPlaybackSync({ "owner-A" }, { pending }) { owner ->
            refreshed += owner
            pending = listOf(terminal, otherOwner)
        }
        assertEquals(listOf("owner-A"), refreshed)
        assertTrue(complete)
    }

    @Test fun workerRetriesWhenOwnersEventSurvivesTheRefresh() = runTest {
        assertFalse(runPlaybackSync({ "owner-A" }, { listOf(event) }) {})
        assertFalse(runPlaybackSync({ "owner-A" }, { listOf(event) }) { throw IOException("Offline") })
    }

    @Test fun workerCompletesIfOwnerChangesDuringRefresh() = runTest {
        var owner = "owner-A"
        val complete = runPlaybackSync({ owner }, { listOf(event, otherOwner) }) { owner = "owner-B" }
        assertTrue(complete)
    }

    @Test fun workerPropagatesCancellation() = runTest {
        val cancellation = CancellationException("Work stopped")
        val result = runCatching {
            runPlaybackSync({ "owner-A" }, { listOf(event) }) { throw cancellation }
        }
        assertSame(cancellation, result.exceptionOrNull())
    }
}
