package dev.boy.finboy.browse

import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.core.data.VideoTrackSelection
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.AudioPosition
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.api.UserData
import dev.boy.finboy.core.data.DownloadSnapshot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ItemDetailStateTest {
    @Test fun localAudioLabelsIgnoreServerPlayedAndUseThePlaybackClockFormat() {
        val item = MediaItem("audio", type = "Audio", userData = UserData(played = true), runTimeTicks = 75_486_240_000)
        val listening = AudioPosition(2_832_000, item.durationMs, 1L, item)
        assertEquals(DetailPlay("Resume 47:12", null), item.detailPlay(false, listening))
        assertEquals(DetailPlay("Resume offline 47:12", null), item.detailPlay(true, listening))
        assertEquals(DetailPlay("Resume 1:01:07", null), item.detailPlay(false, listening.copy(positionMs = 3_667_000)))
        assertEquals("1h 18m left", listening.timeLeft())
        assertEquals(DetailPlay("Play offline", null), item.detailPlay(true))
    }

    private val movie = DetailSearchFixtures.movie
    private val episode = DetailSearchFixtures.episodeWithProgress

    @Test fun detailLaunchForwardsOnlyExplicitChoicesForTheDisplayedItem() {
        val ordinary = mutableListOf<Pair<String, Long?>>()
        val selected = mutableListOf<Triple<String, Long?, VideoTrackSelection?>>()
        val actions = AppRouteActions(onPlayVideo = { id, start -> ordinary += id to start },
            onPlayVideoWithTracks = { id, start, choice -> selected += Triple(id, start, choice) })
        fun launch(id: String, audio: Int?, subs: Int?) =
            actions.playDetailVideo(id, 10L, movie.id, "source", audio, subs)
        launch(movie.id, null, null)
        launch(movie.id, 2, null)
        launch(movie.id, null, -1)
        launch(movie.id, 2, 7)
        launch(episode.id, 2, 7)
        assertEquals(listOf(movie.id to 10L, episode.id to 10L), ordinary)
        assertEquals(listOf(
            Triple(movie.id, 10L, VideoTrackSelection("source", 2, null)),
            Triple(movie.id, 10L, VideoTrackSelection("source", null, -1)),
            Triple(movie.id, 10L, VideoTrackSelection("source", 2, 7)),
        ), selected)
    }

    @Test fun mapsDetailVariants() {
        assertEquals(DetailVariant.MOVIE, movie.detailVariant())
        assertEquals(DetailVariant.SERIES, BrowseFixtures.series.detailVariant())
        assertEquals(DetailVariant.EPISODE, episode.detailVariant())
        assertEquals(DetailVariant.YT, BrowseFixtures.ytVideos.first().detailVariant())
        assertEquals(DetailVariant.YT, MediaItem(collectionType = "homevideos").detailVariant())
        assertEquals(DetailVariant.AUDIO, BrowseFixtures.sets.first().detailVariant())
        val album = MediaItem(type = "MusicAlbum", isFolder = true)
        assertEquals(DetailVariant.AUDIO, album.detailVariant())
        assertFalse(album.canPlayInDetail())
        for (type in listOf("MusicAlbum", "Series", "Season", "BoxSet")) {
            assertFalse(MediaItem(type = type, mediaType = "Video").canPlayInDetail())
        }
        assertFalse(movie.copy(isFolder = true).canPlayInDetail())
        assertFalse(BrowseFixtures.sets.first().copy(isFolder = true).canPlayInDetail())
        assertTrue(BrowseFixtures.sets.first().canPlayInDetail())
        assertEquals(DetailVariant.GENERIC, MediaItem(type = "Unknown").detailVariant())
        assertEquals("Coast Signal · S1E3", episode.episodeContext())
    }

    @Test fun describesDefaultSourceAndTracks() {
        assertEquals(listOf("4K", "HEVC", "5.1", "HDR", "13.9 GB"), movie.technicalChips())
        assertEquals(listOf("1080p", "H.264", "Stereo", "1.8 GB"), episode.technicalChips())
        assertEquals(listOf("Stereo", "256 kbps", "115 MB"), BrowseFixtures.sets.first().technicalChips())

        val vc1 = MediaItem(
            type = "Movie",
            mediaSources = listOf(MediaSourceInfo(defaultAudioStreamIndex = 3)),
            mediaStreams = listOf(
                MediaStream(0, "Video", "vc1", width = 1920, height = 800),
                MediaStream(2, "Audio", "aac", channels = 2, isDefault = true),
                MediaStream(3, "Audio", "ac3", channels = 6),
            ),
        )
        assertEquals(listOf("1080p", "VC-1", "5.1"), vc1.technicalChips())
    }

    @Test fun convertsResumeTicksAndPreservesLocalPlaybackPreference() {
        assertEquals(DetailPlay("Resume · 42m left", 4_680_000L), movie.detailPlay(false))
        val copy = DetailSearchFixtures.movieWithDownloads(BrowseFixtures.completed(movie))
        assertTrue(copy.hasLocalCopy(movie.id))
        assertEquals(DetailPlay("Resume offline · 42m left", 4_680_000L), movie.detailPlay(copy.hasLocalCopy(movie.id)))
        assertEquals(DetailPlay("Play offline", 0L),
            movie.copy(userData = movie.userData.copy(played = true)).detailPlay(true))

        val lookupOnly = ItemDetailUiState(localPlayableIds = setOf(movie.id))
        assertTrue(lookupOnly.hasLocalCopy(movie.id))
        assertFalse(lookupOnly.hasLocalCopy(episode.id))
        assertEquals(DetailPlay("Resume · 28m left", 1_020_000L), episode.detailPlay(false))
        fun at(ticks: Long) = movie.copy(runTimeTicks = 1_000_000_000L,
            userData = movie.userData.copy(playbackPositionTicks = ticks)).detailPlay(false)
        assertEquals(DetailPlay("Play", null), at(0))
        assertEquals(DetailPlay("Play", 0), at(49_999_999))
        assertEquals(DetailPlay("Resume · 1m left", 5_000), at(50_000_000))
        assertEquals(DetailPlay("Resume · 1m left", 95_000), at(950_000_000))
        assertEquals(DetailPlay("Play", 0), at(950_000_001))
        assertEquals(DetailPlay("Play", 0), at(1_000_000_000))
    }

    @Test fun downloadPresentationKeepsReplacementTransferAndCopy() {
        assertEquals(DetailDownloadPresentation("Download"), ItemDownloadState().presentation())
        assertEquals(DetailDownloadPresentation("0%", DownloadAction.PAUSE, 0f),
            BrowseFixtures.queued(movie).stateFor(movie.id).presentation())
        assertEquals(DetailDownloadPresentation("42%", DownloadAction.PAUSE, .42f),
            BrowseFixtures.downloading(movie).stateFor(movie.id).presentation())
        assertEquals(DetailDownloadPresentation("Paused · 25%", DownloadAction.RESUME, .25f),
            BrowseFixtures.paused(movie).stateFor(movie.id).presentation())
        assertEquals(DetailDownloadPresentation("Retry", DownloadAction.RESUME),
            BrowseFixtures.failed(movie).stateFor(movie.id).presentation())
        val complete = BrowseFixtures.completed(movie)
        assertEquals(DetailDownloadPresentation("Downloaded · 712 MB"), complete.stateFor(movie.id).presentation())
        val replacement = BrowseFixtures.downloading(movie).entries.single().copy(id = "replacement")
        val both = DownloadSnapshot(entries = complete.entries + replacement).stateFor(movie.id)
        assertEquals("42%", both.presentation().label)
        assertEquals("replacement", both.activeTransfer?.downloadId)
        assertEquals(712_000_000L, both.completedCopy?.onDiskBytes)
        assertTrue(ItemDetailUiState(downloads = mapOf(movie.id to both)).hasLocalCopy(movie.id))
    }

    @Test fun findsTheFirstUnwatchedAndDefaultsToItsSeason() {
        val seasons = BrowseFixtures.seasons
        val raw = BrowseFixtures.episodesBySeason
        assertEquals(seasons, orderedSeasons(seasons.reversed()))
        assertEquals(episode, nextUnwatchedEpisode(orderedEpisodes(BrowseFixtures.episodes.reversed())))
        assertEquals(seasons.first().id, defaultDetailSeason(seasons, raw))

        val firstSeasonWatched = raw + (seasons.first().id to BrowseFixtures.episodes.map {
            it.copy(userData = it.userData.copy(played = true))
        })
        assertEquals(seasons[1].id, defaultDetailSeason(seasons, firstSeasonWatched))
        assertEquals(seasons.first().id, defaultDetailSeason(seasons, firstSeasonWatched - seasons[1].id))
        assertNull(nextUnwatchedEpisode(firstSeasonWatched.getValue(seasons.first().id)))
        assertNull(defaultDetailSeason(emptyList(), emptyMap()))
    }

    @Test fun batchReadsSeasonsInOrderUntilThreeEligibleEpisodesOrTheEnd() = runTest {
        val first = BrowseFixtures.seasons[0]
        val second = BrowseFixtures.seasons[1]
        val third = second.copy(id = "third", indexNumber = 3)
        val firstEpisodes = BrowseFixtures.episodes.take(5) // Two watched, two queued/completed, one eligible.
        val snapshot = DownloadSnapshot(entries = BrowseFixtures.queued(firstEpisodes[2]).entries +
            BrowseFixtures.completed(firstEpisodes[3]).entries)
        val secondEpisodes = BrowseFixtures.episodesBySeason.getValue(second.id)
        val reads = mutableListOf<String>()
        val candidates = resolveNextBatch(listOf(third, second, first), { snapshot }) { season ->
            reads += season.id
            if (season == first) firstEpisodes.reversed() else secondEpisodes.reversed()
        }
        assertEquals(listOf(first.id, second.id), reads)
        assertEquals(listOf(firstEpisodes[4], secondEpisodes[0], secondEpisodes[1]), candidates)
        assertEquals(listOf(firstEpisodes[4]), resolveNextBatch(listOf(first), { snapshot }) { firstEpisodes })
    }

    @Test fun batchFailureDoesNotOfferAnIncompleteSelection() = runTest {
        val seasons = BrowseFixtures.seasons
        val rows = BrowseFixtures.episodesBySeason
        var fail = true
        suspend fun resolve() = resolveNextBatch(seasons, { DownloadSnapshot() }) { season ->
            if (season == seasons[1] && fail) error("unavailable")
            rows.getValue(season.id).takeLast(2)
        }
        assertTrue(runCatching { resolve() }.isFailure)
        fail = false
        assertEquals(3, resolve().size)
    }

    @Test fun successfulEditStaysVisibleAcrossStaleEmissionsUntilAcknowledged() {
        val watched = UserDataMutation(favorite = false, value = true)
        val unfavorite = UserDataMutation(favorite = true, value = false)
        val writing = DetailUserEdits().begin(watched)
        assertSame(writing, writing.begin(unfavorite))
        assertTrue(writing.applyTo(movie).userData.played)

        val saved = writing.succeeded().observe(movie)
        assertNull(saved.inFlight)
        assertTrue(saved.applyTo(movie).userData.played)
        val both = saved.begin(unfavorite).succeeded()
        assertTrue(both.applyTo(movie).userData.played)
        assertFalse(both.applyTo(movie).userData.isFavorite)

        val acknowledged = movie.copy(userData = movie.userData.copy(played = true, isFavorite = false))
        assertEquals(DetailUserEdits(), both.observe(acknowledged))
        assertEquals(DetailUserEdits(), writing.observe(acknowledged).succeeded())
    }

    @Test fun failedEditRollsBackAndLaterActionsCanSupersedeAPendingEcho() {
        val watched = UserDataMutation(favorite = false, value = true)
        val missedEcho = DetailUserEdits().begin(watched).succeeded()
        val undo = missedEcho.begin(watched.copy(value = false))
        assertFalse(undo.applyTo(movie).userData.played)
        assertTrue(undo.failed().applyTo(movie).userData.played)
        val stalePlayed = movie.copy(userData = movie.userData.copy(played = true))
        assertFalse(undo.succeeded().observe(stalePlayed).applyTo(stalePlayed).userData.played)
        assertEquals(movie, DetailUserEdits().begin(watched).failed().applyTo(movie))
    }
}
