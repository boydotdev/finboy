package dev.boy.finboy.app

import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadRequest
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.HomeSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineStartupTest {
    private val owner = "server:account"
    private val item = MediaItem(id = "film")
    private val home = HomeSnapshot(accountKey = owner)
    private val completed = DownloadEntry("copy", DownloadRequest(item), DownloadStatus.COMPLETED)
    private val downloads = DownloadSnapshot(listOf(completed))

    @Test fun offlineWithoutHomeContentOpensCompletedDownloads() {
        assertEquals(AppRoute.DOWNLOADS, offlineStartupRoute(Route.OFFLINE, owner, home, downloads))
        assertEquals(AppRoute.DOWNLOADS, offlineStartupRoute(Route.OFFLINE, owner,
            home.copy(recentlyAdded = mapOf("library" to emptyList())), downloads))
        assertEquals(AppRoute.DOWNLOADS, offlineStartupRoute(Route.OFFLINE, owner,
            home.copy(accountKey = "server:other", nextUp = listOf(item)), downloads))
    }

    @Test fun eachCachedHomeSectionKeepsHomeSelected() {
        val cached = listOf(
            home.copy(continueWatching = listOf(item)),
            home.copy(nextUp = listOf(item)),
            home.copy(libraries = listOf(item)),
            home.copy(recentlyAdded = mapOf("library" to listOf(item))),
        )
        cached.forEach { assertEquals(AppRoute.HOME, offlineStartupRoute(Route.OFFLINE, owner, it, downloads)) }
    }

    @Test fun onlineOrWithoutCompletedCopiesStaysOnHome() {
        for (online in listOf(Route.DIRECT, Route.REMOTE)) {
            assertEquals(AppRoute.HOME, offlineStartupRoute(online, owner, home, downloads))
        }
        assertEquals(AppRoute.HOME, offlineStartupRoute(Route.OFFLINE, owner, home,
            DownloadSnapshot(listOf(completed.copy(status = DownloadStatus.PAUSED)))))
    }
}
