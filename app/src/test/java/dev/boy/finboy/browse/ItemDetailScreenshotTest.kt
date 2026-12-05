package dev.boy.finboy.browse

import android.graphics.Insets
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.app.AppShellContent
import dev.boy.finboy.app.ShellTank
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaStream
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

class ItemDetailScreenshotTest(dark: Boolean, scale: Float) : BrowseScreenshotTestBase(dark, scale) {
    @Test fun glassBackOverArtworkInShell() {
        val loaded = AtomicBoolean(false)
        compose.setBrowseContent(dark, scale) {
            ShellTank {
                AppShellContent(AppRoute.HOME, "Fin", "Direct", offline = false, showingDetail = true) {
                    val state = DetailSearchFixtures.longSeriesState
                    ItemDetailContent(
                        state.copy(item = state.item?.copy(backdropImageTags = listOf("busy"))),
                        ItemDetailCallbacks(),
                        artwork = rememberBusyBrowseArtwork { loaded.set(true) },
                    )
                }
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) { loaded.get() }
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        captureCurrent("detail-glass-over-artwork")
    }

    @Test fun clearLogoKeepsTheAccessibleTitleOverRealArtwork() {
        val item = DetailSearchFixtures.movie.copy(
            imageTags = mapOf("Logo" to "clear"),
            backdropImageTags = listOf("busy"),
        )
        compose.setBrowseContent(dark, scale) {
            ItemDetailContent(
                DetailSearchFixtures.movieState.copy(item = item),
                ItemDetailCallbacks(),
                artwork = rememberBusyBrowseArtwork(),
            )
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(hasContentDescription(item.name)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(item.name).assertIsDisplayed()
        compose.onNodeWithText(item.name).assertDoesNotExist()
        captureCurrent("detail-clearlogo")
    }

    @Test fun uncachedLogoFallsBackToText() {
        val item = DetailSearchFixtures.movie.copy(imageTags = mapOf("Logo" to "uncached"))
        val failed = AtomicBoolean(false)
        compose.setBrowseContent(dark, scale) {
            ItemDetailContent(
                DetailSearchFixtures.movieState.copy(item = item, isOffline = true),
                ItemDetailCallbacks(),
                artwork = rememberBusyBrowseArtwork(onMissingLogo = { failed.set(true) }),
            )
        }
        compose.waitUntil(timeoutMillis = 10_000) { failed.get() }
        compose.onNodeWithText(item.name).assertIsDisplayed()
    }

    @Test fun consolidatedTrackMenuSelectsAudioAndSubtitles() {
        val calls = mutableListOf<Pair<String, Int?>>()
        val item = DetailSearchFixtures.movie.copy(
            mediaSources = emptyList(),
            mediaStreams = listOf(
                MediaStream(index = 1, type = "Audio", displayTitle = "English Stereo"),
                MediaStream(index = 2, type = "Audio", displayTitle = "French Stereo"),
                MediaStream(index = 3, type = "Subtitle", displayTitle = "English captions"),
            ),
        )
        compose.setBrowseContent(dark, scale) {
            ItemDetailContent(
                ItemDetailUiState(item = item, audioIndex = 1),
                ItemDetailCallbacks(
                    onSelectAudio = { calls += "audio" to it },
                    onSelectSubtitle = { calls += "subtitle" to it },
                ),
            )
        }
        compose.onNodeWithTag("item-detail").performScrollToKey("tracks")
        compose.onNodeWithContentDescription("Audio · Subtitles").performClick()
        compose.onNodeWithText("French Stereo").performClick()
        compose.onNodeWithContentDescription("Audio · Subtitles").performClick()
        compose.onNodeWithText("English captions").performClick()
        assertEquals(listOf("audio" to 2, "subtitle" to 3), calls)
    }

    @Test fun movie() {
        render("detail-movie") {
            ItemDetailContent(DetailSearchFixtures.movieState, ItemDetailCallbacks())
        }
        compose.onNodeWithTag("item-detail").performScrollToKey("cast")
        compose.onNodeWithText("Cast").assertIsDisplayed()
        captureCurrent("detail-movie-shelves")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun movieDownloading() {
        val movie = DetailSearchFixtures.movie
        val snapshot = BrowseFixtures.downloading(movie)
        val actions = mutableListOf<Pair<String, DownloadAction>>()
        val downloads = object : BrowseDownloadActions by NoOpBrowseDownloadActions {
            override fun onTransferAction(downloadId: String, action: DownloadAction) {
                actions += downloadId to action
            }
        }
        render("detail-movie-downloading") {
            ItemDetailContent(DetailSearchFixtures.movieWithDownloads(snapshot), ItemDetailCallbacks(downloads = downloads))
        }
        compose.onNodeWithText("42%").performClick()
        compose.onNodeWithTag("item-detail").performScrollToKey("actions")
        compose.onNodeWithContentDescription("Download actions").performClick()
        compose.onNodeWithText("Cancel transfer").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
        val theme = if (dark) "dark" else "light"
        val font = if (scale == 2f) "2x" else "1x"
        captureScreenRoboImage("build/outputs/roborazzi/browse-detail-actions-menu-$theme-$font.png")
        compose.onNodeWithText("Cancel transfer").performClick()
        val id = snapshot.entries.single().id
        assertEquals(listOf(id to DownloadAction.PAUSE, id to DownloadAction.CANCEL), actions)
    }

    @Test fun movieDownloaded() {
        val movie = DetailSearchFixtures.movie
        val choices = mutableListOf<String>()
        val downloads = object : BrowseDownloadActions by NoOpBrowseDownloadActions {
            override fun onDownloadOptions(item: MediaItem) { choices += item.id }
        }
        render("detail-movie-downloaded") {
            ItemDetailContent(DetailSearchFixtures.movieWithDownloads(BrowseFixtures.completed(movie)),
                ItemDetailCallbacks(downloads = downloads))
        }
        compose.onNodeWithTag("item-detail").performScrollToKey("actions")
        compose.onNodeWithText("Downloaded ·", substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithContentDescription("Download actions").performClick()
        compose.onNodeWithText("Change quality").performClick()
        assertEquals(listOf(movie.id, movie.id), choices)
    }

    @Test fun series() {
        render("detail-series") {
            ItemDetailContent(DetailSearchFixtures.seriesState, ItemDetailCallbacks())
        }
        compose.onNodeWithTag("item-detail").performScrollToKey("season-tabs")
        compose.onNodeWithText("Season 1").assertIsDisplayed()
        compose.onNodeWithText("42%").assertIsDisplayed()
        captureCurrent("detail-series-episodes")
    }

    @Test fun longSeries() {
        compose.captureBrowse("detail-series-long-hero", dark, scale) {
            ItemDetailContent(DetailSearchFixtures.longSeriesState, ItemDetailCallbacks())
        }
        compose.onNodeWithTag("item-detail").performScrollToKey("episode:long-episode-21")
        compose.onNodeWithText("21. ${DetailSearchFixtures.longEpisodes[20].name}").assertIsDisplayed()
        captureCurrent("detail-series-long")
    }

    @Test fun detailStatusBarOnArtworkAndAfterScrolling() {
        lateinit var host: View
        var actualInset = 0
        var statusHeight = 0
        compose.setBrowseContent(dark, scale) {
            val view = LocalView.current
            val density = LocalDensity.current
            val observed = WindowInsets.statusBars.getTop(density)
            SideEffect {
                host = view
                actualInset = observed
                statusHeight = with(density) { 24.dp.roundToPx() }
            }
            Box {
                val state = DetailSearchFixtures.longSeriesState
                ItemDetailContent(
                    state.copy(item = state.item?.copy(backdropImageTags = listOf("busy"))),
                    ItemDetailCallbacks(),
                    artwork = rememberBusyBrowseArtwork(),
                )
                // Roborazzi captures the app's root, so show the system clock's footprint in it.
                Row(
                    Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val deviceText = MaterialTheme.typography.bodySmall
                    val fontScale = LocalDensity.current.fontScale
                    Text("9:41", style = deviceText, fontSize = deviceText.fontSize / fontScale)
                    Text("5G  ▰", style = deviceText, fontSize = deviceText.fontSize / fontScale)
                }
            }
        }
        fun showStatusBar() {
            compose.runOnIdle {
                host.dispatchApplyWindowInsets(android.view.WindowInsets.Builder()
                    .setInsets(android.view.WindowInsets.Type.statusBars(), Insets.of(0, statusHeight, 0, 0))
                    .setVisible(android.view.WindowInsets.Type.statusBars(), true)
                    .build())
            }
            compose.waitUntil(timeoutMillis = 5_000) { actualInset >= statusHeight }
        }
        showStatusBar()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        captureCurrent("detail-status-bar-hero")
        compose.onNodeWithTag("item-detail").performScrollToKey("episode:long-episode-21")
        showStatusBar()
        captureCurrent("detail-status-bar-scrolled")
    }

    @Test fun youtube() {
        val video = BrowseFixtures.ytVideos.first().copy(people = DetailSearchFixtures.movie.people)
        render("detail-yt") { ItemDetailContent(ItemDetailUiState(item = video), ItemDetailCallbacks()) }
        compose.onNodeWithTag("item-detail").performScrollToKey("cast")
        compose.onNodeWithText("Cast").assertIsDisplayed()
        captureCurrent("detail-yt-cast")
    }

    @Config(qualifiers = "w360dp-h800dp-420dpi")
    @Test fun audioSetWithStatusBarInsetAndDpadStartOver() {
        val listening = resumeSetFixture
        val item = listening.item
        var played: String? = null
        var restarted: String? = null
        val loaded = AtomicBoolean(false)
        lateinit var host: View
        var actualInset = 0
        var statusHeight = 0
        compose.setBrowseContent(dark, scale) {
            val view = LocalView.current
            val density = LocalDensity.current
            val observed = WindowInsets.statusBars.getTop(density)
            SideEffect {
                host = view
                actualInset = observed
                statusHeight = with(density) { 24.dp.roundToPx() }
            }
            CompositionLocalProvider(LocalInputModeManager provides BrowseKeyboardMode) {
                ItemDetailContent(
                    ItemDetailUiState(item = item, audioPosition = listening),
                    ItemDetailCallbacks(onPlayAudio = { played = it }, onStartAudioOver = { restarted = it }),
                    artwork = rememberBusyBrowseArtwork { loaded.set(true) },
                )
            }
        }
        compose.runOnIdle {
            host.dispatchApplyWindowInsets(android.view.WindowInsets.Builder()
                .setInsets(android.view.WindowInsets.Type.statusBars(), Insets.of(0, statusHeight, 0, 0))
                .setVisible(android.view.WindowInsets.Type.statusBars(), true)
                .build())
        }
        compose.waitUntil(timeoutMillis = 10_000) { actualInset >= statusHeight && loaded.get() }
        val cover = compose.onNodeWithTag("audio-detail-cover").fetchSemanticsNode().boundsInRoot
        for (description in listOf("Back", "More")) {
            val control = compose.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot
            assertTrue("$description must clear the status bar", control.top >= statusHeight)
            assertTrue("$description must clear the audio cover", control.bottom <= cover.top)
        }
        assertEquals(16f / 9f, cover.width / cover.height, 0.01f)
        captureCurrent("detail-audio-set-inset")
        compose.onNodeWithTag("item-detail").performScrollToKey("actions")
        compose.onNodeWithText("Resume 47:12").performClick()
        compose.onNodeWithText("Start over").pressDpadCenterOnButton()
        compose.onNodeWithText("1h 18m left").assertIsDisplayed()
        assertEquals(item.id, played)
        assertEquals(item.id, restarted)
        compose.onNodeWithText("Audio · ", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Subtitles · ", substring = true).assertDoesNotExist()
    }

    @Test fun loading() = render("detail-loading") {
        ItemDetailContent(ItemDetailUiState(isLoading = true), ItemDetailCallbacks())
    }

    @Test fun offline() {
        render("detail-offline") {
            ItemDetailContent(DetailSearchFixtures.movieState.copy(isOffline = true), ItemDetailCallbacks())
        }
        compose.onNodeWithContentDescription("Download unavailable offline").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Mark watched").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Remove from favorites").assertIsNotEnabled()
    }

    private fun captureCurrent(name: String) {
        compose.mainClock.advanceTimeBy(400)
        val theme = if (dark) "dark" else "light"
        val font = if (scale == 2f) "2x" else "1x"
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/browse-$name-$theme-$font.png")
    }
}
