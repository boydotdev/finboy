package dev.boy.finboy.downloads.ui

import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.MediaSourceInfo
import dev.boy.finboy.core.api.MediaStream
import dev.boy.finboy.core.data.*
import dev.boy.finboy.core.ui.FinboyTheme
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
class DownloadAdapterTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var container: AppContainer

    private fun useManager(manager: DownloadManager) {
        container = AppContainer(ApplicationProvider.getApplicationContext(), downloadFactory = { manager })
    }

    @After fun closeContainer() {
        container.library.close()
        container.imageLoader.shutdown()
    }

    @Test
    fun playOpensTheSelectedLocalCopyWhenProfilesShareAnItem() {
        val balanced = testSnapshot().completed.first { it.id == "harbor-copy" }
        val original = balanced.copy(id = "harbor-original", request = balanced.request.copy(profile = QualityProfile.ORIGINAL))
        useManager(object : DownloadManager by NoOpDownloadManager() {
            override val snapshot = MutableStateFlow(DownloadSnapshot(entries = listOf(balanced, original)))
        })
        val played = mutableListOf<Triple<String, Long?, VideoTrackSelection?>>()
        compose.setContent {
            FinboyTheme {
                DownloadsScreen(container, AppRouteActions(onPlayVideoWithTracks = { id, start, tracks ->
                    played += Triple(id, start, tracks)
                }))
            }
        }
        for (entry in listOf(balanced, original)) {
            val label = "Play Harbor Lights (${profileLabel(entry.profile)})"
            compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription(label))
            compose.onNodeWithContentDescription(label).performClick()
        }
        assertEquals(listOf(balanced, original).map { entry ->
            Triple(entry.item.id, null, VideoTrackSelection(downloadId = entry.id, localOnly = true))
        }, played)
    }

    @Test
    fun batchShowsEstimateErrorsAndRefreshesCapacityForTheCurrentProfile() {
        val oldEstimate = CompletableDeferred<Unit>()
        val snapshots = MutableStateFlow(DownloadSnapshot(deviceFreeBytes = 50))
        useManager(object : DownloadManager by NoOpDownloadManager() {
            override val snapshot = snapshots
            override suspend fun estimate(item: MediaItem, profile: QualityProfile): DownloadEstimate {
                if (profile == QualityProfile.COMPACT) {
                    withContext(NonCancellable) { oldEstimate.await() }
                    return DownloadEstimate(90, fitsStorage = false)
                }
                if (snapshot.value.deviceFreeBytes == 50L) throw IOException()
                return DownloadEstimate(40, freeBytesAfter = snapshot.value.deviceFreeBytes - 40)
            }
        })
        val callbacks = mutableListOf<List<String>>()
        compose.setContent {
            FinboyTheme { BatchDownloadSheet(container, "Season", listOf(testEpisode(1, 1)), {}, callbacks::add) }
        }
        compose.onNodeWithText("Quality · Compact · 480p").performClick()
        compose.onNodeWithText("High · 1080p").performClick()
        compose.onNodeWithText("Storage check failed").assertExists()
        compose.onNodeWithText("Download 1 episode").assertIsNotEnabled()
        compose.runOnIdle { snapshots.value = DownloadSnapshot(deviceFreeBytes = 100) }
        compose.onNodeWithText("Uses ~40 B · leaves 60 B free").assertExists()
        compose.runOnIdle { oldEstimate.complete(Unit) }
        compose.onNodeWithText("Uses ~40 B · leaves 60 B free").assertExists()
        compose.onNodeWithText("Download 1 episode").assertIsEnabled().performClick()
        compose.onNodeWithText("Couldn’t queue these episodes. Try again.").assertExists()
        assertTrue(callbacks.isEmpty())
    }

    @Test
    fun qualityDistinguishesFailedChecksFromUnknownSizesAndRejectsAnEmptyId() {
        useManager(object : DownloadManager by NoOpDownloadManager() {
            override suspend fun estimate(item: MediaItem, profile: QualityProfile): DownloadEstimate {
                if (profile == QualityProfile.COMPACT_AUDIO) throw IOException()
                return DownloadEstimate(available = false)
            }
        })
        val callbacks = mutableListOf<String>()
        val audio = MediaItem(id = "set", type = "Audio", name = "Morning Set")
        compose.setContent { FinboyTheme { DownloadQualitySheet(container, audio, {}, callbacks::add) } }
        compose.onNodeWithText("Couldn’t check storage. Reopen to retry.").assertExists()
        compose.onNodeWithText("Download").assertIsNotEnabled()
        compose.onNodeWithText("Balanced Audio · 160 kbps").performScrollTo().performClick()
        compose.onNodeWithText("Remember as default").performScrollTo().performClick()
        compose.onNodeWithText("Download").assertIsEnabled().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Couldn’t queue this download. Try again.").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(callbacks.isEmpty())
        assertEquals(QualityProfile.BALANCED_AUDIO, container.settings.settings.value.defaultAudioProfile)
        assertEquals(QualityProfile.COMPACT, container.settings.settings.value.defaultVideoProfile)
    }

    @Test
    fun trackChoicesSurviveAMetadataRefreshAndContainerRecreationWhileEstimatesArePending() {
        val pending = CompletableDeferred<Unit>()
        val requests = mutableListOf<DownloadRequest>()
        useManager(object : DownloadManager by NoOpDownloadManager() {
            override suspend fun estimate(item: MediaItem, profile: QualityProfile): DownloadEstimate {
                pending.await()
                return DownloadEstimate(14_000_000, freeBytesAfter = 10_000_000_000, transferMode = TransferMode.DIRECT_NO_BLOAT)
            }
            override suspend fun enqueue(request: DownloadRequest): String {
                requests += request
                return "copy"
            }
        })
        var item by mutableStateOf(MediaItem(id = "movie", name = "Movie", type = "Movie", runTimeTicks = 72_000_000_000,
            mediaSources = listOf(MediaSourceInfo(id = "source", mediaStreams = listOf(
                MediaStream(type = "Audio", index = 2, displayTitle = "Spanish"),
                MediaStream(type = "Subtitle", codec = "pgs", index = 7, displayTitle = "English"),
            )))))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FinboyTheme { DownloadQualitySheet(container, item, {}, {}) } }
        compose.onNodeWithText("Audio track").performScrollTo().performClick()
        compose.onNodeWithText("Spanish").performClick()
        compose.onNodeWithText("Subtitles").performScrollTo().performClick()
        compose.onNodeWithText("English · PGS").performClick()
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("Burn in subtitles").performScrollTo().performClick()
        compose.runOnIdle { item = item.copy(name = "Updated title") }
        compose.onNodeWithText("Burn in subtitles").assertIsOn()
        val original = container
        useManager(original.downloads)
        try {
            restoration.emulateSavedInstanceStateRestore()
        } finally {
            original.library.close()
            original.imageLoader.shutdown()
        }
        compose.onNodeWithText("Burn in subtitles").performScrollTo().assertIsOn()
        compose.runOnIdle {
            assertTrue(requests.isEmpty())
            pending.complete(Unit)
        }
        compose.onNodeWithText("Download · ~1.2 GB").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(DownloadRequest(item, QualityProfile.COMPACT, mediaSourceId = "source",
                selectedAudioStreamIndex = 2, selectedSubtitleStreamIndices = listOf(7), burnInBitmapSubtitles = true),
                requests.single())
        }
    }

    @Test
    fun replacingADirectSheetDropsThePreviousSubmissionCallback() {
        val pending = CompletableDeferred<Unit>()
        val requests = mutableListOf<DownloadRequest>()
        val callbacks = mutableListOf<String>()
        useManager(object : DownloadManager by NoOpDownloadManager() {
            override suspend fun enqueue(request: DownloadRequest): String {
                requests += request
                withContext(NonCancellable) { pending.await() }
                return "video-copy"
            }
        })
        var item by mutableStateOf(MediaItem(id = "item", type = "Movie", name = "Video"))
        compose.setContent { FinboyTheme { DownloadQualitySheet(container, item, {}, callbacks::add) } }
        compose.onNodeWithText("Download").performClick()
        compose.runOnIdle {
            assertEquals(1, requests.size)
            item = item.copy(type = "Audio", name = "Audio")
        }
        compose.onNodeWithText("Compact Audio · 96 kbps").assertIsSelected()
        compose.runOnIdle { pending.complete(Unit) }
        compose.onNodeWithText("Download").assertIsEnabled()
        assertTrue(callbacks.isEmpty())
    }

    @Test
    fun batchRestoresTheChosenProfileWithoutSubmitting() {
        val submitted = mutableListOf<List<DownloadRequest>>()
        useManager(object : DownloadManager by NoOpDownloadManager() {
            override suspend fun enqueueBatch(requests: List<DownloadRequest>): List<String> {
                submitted += requests
                return listOf("copy")
            }
        })
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            FinboyTheme { BatchDownloadSheet(container, "Season 1", listOf(testEpisode(1, 1)), {}, {}) }
        }
        compose.onNodeWithText("Quality · Compact · 480p").performClick()
        compose.onNodeWithText("High · 1080p").performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Quality · High · 1080p").assertExists()
        compose.runOnIdle { assertTrue(submitted.isEmpty()) }
        compose.onNodeWithText("Download 1 episode").performClick()
        compose.runOnIdle { assertEquals(QualityProfile.HIGH, submitted.single().single().profile) }
    }

    @Test
    fun launcherAcceptsDistinctTapsWhileAnEnqueueIsSuspended() = runTest {
        val pending = CompletableDeferred<Unit>()
        val requests = mutableListOf<DownloadRequest>()
        useManager(object : DownloadManager by NoOpDownloadManager() {
            override suspend fun enqueue(request: DownloadRequest): String {
                requests += request
                pending.await()
                return ""
            }
        })
        container.settings.update { it.copy(alwaysUseDefaultProfile = true) }
        val launcher = DownloadLauncherHandle(container, this)
        val first = testEpisode(1, 1)
        val second = testEpisode(1, 2)
        launcher.tap(first)
        launcher.tap(first)
        launcher.tap(second)
        launcher.longPress(second)
        testScheduler.runCurrent()
        assertEquals(listOf(first, second), requests.map { it.item })
        assertEquals(DownloadSheet.Quality(second), launcher.sheet)
        pending.complete(Unit)
        testScheduler.runCurrent()
        assertEquals("Couldn’t queue this download. Try again.", launcher.error)
    }
}
