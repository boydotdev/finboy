package dev.boy.finboy.app

import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.api.RouteState
import dev.boy.finboy.core.data.PendingPlaybackEvent
import dev.boy.finboy.core.data.PlaybackEventKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionSyncTest {
    @Test fun reconnectDebouncesAndDrainsPendingPlaybackWithoutUi() = runTest {
        val connectivity = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val account = MutableStateFlow<String?>("owner-A")
        val route = MutableStateFlow(RouteState())
        val awaitingReplay = pending("owner-A")
        val terminal = awaitingReplay.copy(id = "unplayable", terminalStatusCode = 404)
        val pending = MutableStateFlow(listOf(awaitingReplay, terminal))
        val flushed = mutableListOf<PendingPlaybackEvent>()
        var networkAvailable = false
        var refreshes = 0
        var homeRefreshes = 0
        SessionSync(backgroundScope, connectivity, account, { account.value }, route, pending,
            refreshSession = {
                refreshes++
                route.value = RouteState(if (networkAvailable) Route.REMOTE else Route.OFFLINE)
            },
            flushPending = {
                val event = pending.value.first { it.accountKey == account.value && it.terminalStatusCode == null }
                flushed += event
                pending.value = pending.value - event
            },
            refreshHome = { homeRefreshes++ },
        )

        advanceTimeBy(1_100)
        assertEquals(2, refreshes)
        assertTrue(flushed.isEmpty())
        assertEquals(listOf(awaitingReplay, terminal), pending.value)

        networkAvailable = true
        connectivity.emit(Unit)
        advanceTimeBy(100)
        connectivity.emit(Unit)
        advanceTimeBy(299)
        runCurrent()
        assertEquals(2, refreshes)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(3, refreshes)

        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(listOf(awaitingReplay), flushed)
        assertEquals(listOf(terminal), pending.value)
        assertEquals(1, homeRefreshes)
    }

    @Test fun offlineEndpointIsProbedAgainAndPlaybackDrainsWithoutAnotherNetworkEvent() = runTest {
        val owner = "owner-A"
        val route = MutableStateFlow(RouteState())
        val event = pending(owner)
        val pending = MutableStateFlow(listOf(event))
        val flushed = mutableListOf<PendingPlaybackEvent>()
        var probes = 0
        SessionSync(
            backgroundScope, MutableSharedFlow<Unit>(), MutableStateFlow(owner), { owner }, route, pending,
            refreshSession = { refreshedOwner ->
                assertEquals(owner, refreshedOwner)
                probes++
                if (probes == 3) {
                    route.value = RouteState(Route.REMOTE)
                    flushed += pending.value
                    pending.value = emptyList()
                }
            },
            flushPending = { fail("The session refresh should drain the offline queue") },
            refreshHome = { fail("The session refresh already updates Home") },
        )

        advanceTimeBy(300)
        runCurrent()
        assertEquals(1, probes)
        assertEquals(Route.OFFLINE, route.value.route)
        advanceTimeBy(700)
        runCurrent()
        assertEquals(2, probes)
        assertEquals(listOf(event), pending.value)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(3, probes)
        assertEquals(Route.REMOTE, route.value.route)
        assertEquals(listOf(event), flushed)
        assertTrue(pending.value.isEmpty())
    }

    @Test fun switchingAccountsCancelsBothPriorOwnerJobs() = runTest {
        val connectivity = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val account = MutableStateFlow<String?>("owner-A")
        val pending = MutableStateFlow(listOf(pending("owner-A")))
        val refreshes = mutableListOf<String>()
        val replayed = mutableListOf<String?>()
        var canceledRefreshes = 0
        var canceledReplays = 0
        var homeRefreshes = 0
        SessionSync(backgroundScope, connectivity, account, { account.value }, MutableStateFlow(RouteState(Route.REMOTE)), pending,
            refreshSession = { owner ->
                refreshes += owner
                if (owner == "owner-A" && refreshes.size > 1) {
                    try { awaitCancellation() } finally { canceledRefreshes++ }
                }
            },
            flushPending = {
                replayed += account.value
                try { awaitCancellation() } finally { canceledReplays++ }
            },
            refreshHome = { homeRefreshes++ },
        )

        advanceTimeBy(1_001)
        connectivity.emit(Unit)
        advanceTimeBy(301)
        assertEquals(listOf("owner-A", "owner-A"), refreshes)
        assertEquals(listOf<String?>("owner-A"), replayed)
        account.value = "owner-B"
        runCurrent()
        assertEquals(1, canceledReplays)
        assertEquals(1, canceledRefreshes)

        advanceTimeBy(30_000)
        assertEquals(listOf("owner-A", "owner-A", "owner-B"), refreshes)
        assertEquals(listOf<String?>("owner-A"), replayed)
        assertEquals(0, homeRefreshes)
        assertEquals(listOf(pending("owner-A")), pending.value)
    }

    private fun pending(owner: String) = PendingPlaybackEvent(
        "progress", owner, "film", 150_000_000, false, kind = PlaybackEventKind.PROGRESS, recordedAtMillis = 1,
    )
}
