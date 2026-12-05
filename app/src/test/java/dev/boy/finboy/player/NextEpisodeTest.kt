package dev.boy.finboy.player

import dev.boy.finboy.core.api.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NextEpisodeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val first = episode("one", 1, 1)
    private val plan = PlaybackPlan(first, PlaybackSourceKind.LOCAL_FILE, "file", "owner")
    @Test fun onlineSortsSameSeasonThenFallsThroughEmptyFollowingSeasons() = runBlocking {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            var sameSeason = true
            val repo = object : PlayerRepository by g.repo("owner") {
                override fun isOnline() = true
                override fun ownerActive() = true
                override suspend fun seasonEpisodes(seriesId: String, seasonId: String) = when (seasonId) {
                    "s1" -> if (sameSeason) listOf(episode("three", 1, 3), first, episode("two", 1, 2)) else listOf(first)
                    "s3" -> listOf(episode("next", 3, 2), episode("premiere", 3, 1))
                    else -> emptyList()
                }
                override suspend fun seriesSeasons(seriesId: String) = listOf(3, 1, 2).map { MediaItem("s$it", indexNumber = it) }
            }
            val resolver = NextEpisodeResolver(repo, g.downloads)
            assertEquals("two", resolver.next(first, plan)?.item?.id)
            sameSeason = false
            assertEquals("premiere", resolver.next(first, plan)?.item?.id)
        } }
    }
    @Test fun offlineOnlyReturnsExistingDownloadedEpisodeOfSameSeries() = runBlocking {
        FixtureServer().use { s -> PlayerGraph(tmp.root, s).use { g ->
            val repo = object : PlayerRepository by g.repo("owner") { override fun ownerActive() = true }
            val file = tmp.newFile("video").apply { writeText("media") }
            g.downloads.add(episode("stale", 1, 2), tmp.newFile("empty"))
            g.downloads.add(episode("other", 1, 3).copy(seriesId = "different"), file)
            g.downloads.add(episode("next", 2, 1), file)
            assertEquals("next", NextEpisodeResolver(repo, g.downloads).next(first, plan)?.item?.id)
            assertEquals(0, s.server.requestCount)
        } }
    }
}
