package dev.boy.finboy.browse

import dev.boy.finboy.core.data.AudioPosition
import dev.boy.finboy.core.data.HomeSnapshot
import dev.boy.finboy.core.api.UserData
import org.junit.Assert.*
import org.junit.Test

class HomeScreenTest {
    private fun model(home: HomeSnapshot, owner: String?) =
        homeUiState(home, owner, "Fin", RoutePill.DIRECT, BrowseFixtures.downloads)

    @Test fun localListeningShelfHasTheNewestTwentyAndCanLoadWithoutAServerSnapshot() {
        val owner = BrowseFixtures.accountKey
        val item = resumeSetFixture.item
        val positions = (1..25).associate { i ->
            val snapshot = item.copy(id = "$i")
            snapshot.id to AudioPosition(21_000, snapshot.durationMs, i.toLong(), snapshot)
        }
        val state = homeUiState(HomeSnapshot(), owner, "Fin", RoutePill.OFFLINE, BrowseFixtures.downloads, audioPositions = positions)
        assertFalse(state.loading)
        assertEquals((25 downTo 6).map(Int::toString), continueListening(state.audioPositions).map { it.item.id })
        assertTrue(homeUiState(HomeSnapshot(), null, "Fin", RoutePill.OFFLINE, BrowseFixtures.downloads,
            audioPositions = positions).audioPositions.isEmpty())
    }

    @Test fun legacyAudioResumesStayInContinueWatchingUntilRepresentedLocally() {
        val saved = resumeSetFixture
        val legacy = saved.item.copy(userData = UserData(playbackPositionTicks = saved.positionMs * 10_000))
        val unfinished = saved.copy(item = legacy.copy(id = "unfinished"))
        val cleared = saved.copy(item = legacy.copy(id = "cleared"), positionMs = 0L, cleared = true)
        val movie = BrowseFixtures.home.continueWatching.first()
        val home = BrowseFixtures.home.copy(continueWatching = listOf(legacy, unfinished.item, cleared.item, movie))
        val state = homeUiState(home, home.accountKey, "Fin", RoutePill.OFFLINE, BrowseFixtures.downloads,
            audioPositions = mapOf(unfinished.item.id to unfinished, cleared.item.id to cleared))
        assertEquals(listOf(legacy, movie), state.continueWatching)
        assertEquals(listOf(unfinished), continueListening(state.audioPositions))
    }

    @Test fun onlyTheOfflineConnectivityErrorIsSuppressed() {
        val home = BrowseFixtures.home.copy(error = "Unable to refresh. Showing saved library.")
        fun state(route: RoutePill, error: String = requireNotNull(home.error)) =
            homeUiState(home.copy(error = error), home.accountKey, "Fin", route, BrowseFixtures.downloads, showStatusHeader = false)
        assertNull(state(RoutePill.OFFLINE).error)
        assertEquals(home.error, state(RoutePill.REMOTE).error)
        assertEquals("Unable to save the library cache.", state(RoutePill.OFFLINE, "Unable to save the library cache.").error)
    }

    @Test fun accountChangeAndSignOutHideEveryShelf() {
        for (owner in listOf(null, "other-user")) {
            val state = model(BrowseFixtures.home.copy(error = "Previous user's error"), owner)
            assertTrue(state.loading)
            assertTrue(state.libraries.isEmpty() && state.continueWatching.isEmpty() && state.nextUp.isEmpty())
            assertTrue(state.recentlyAdded.isEmpty() && state.downloads.isEmpty())
            assertNull(state.error)
        }
    }

    @Test fun distinguishesColdCacheFromSuccessfulEmptyRefresh() {
        val cold = HomeSnapshot(accountKey = BrowseFixtures.accountKey)
        assertTrue(model(cold, cold.accountKey).loading)
        assertFalse(model(cold.copy(updatedAtMillis = 1), cold.accountKey).loading)
    }

    @Test fun offlineAndRefreshFailurePreserveOwnedShelvesAndDownloadState() {
        val home = BrowseFixtures.home.copy(error = "Couldn’t refresh.")
        val state = homeUiState(home, home.accountKey, "Fin", RoutePill.OFFLINE, BrowseFixtures.downloads)
        assertEquals(home.continueWatching, state.continueWatching)
        assertEquals(home.nextUp, state.nextUp)
        assertEquals(home.libraries, state.libraries)
        assertEquals(home.recentlyAdded, state.recentlyAdded)
        assertNotNull(state.downloads.getValue(home.continueWatching.first().id).completedCopy)
        assertEquals(home.error, state.error)
        assertFalse(state.loading)
    }
}
