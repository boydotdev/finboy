package dev.boy.finboy.downloads.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.*
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.JellyField
import dev.boy.finboy.core.ui.jelly.LocalJellyField
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadsUiScreenshotTest(private val dark: Boolean, private val scale: Float) {
    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
        fun parameters() = listOf(arrayOf<Any>(true, 1f), arrayOf<Any>(false, 1f), arrayOf<Any>(true, 2f), arrayOf<Any>(false, 2f))
    }

    @get:Rule val compose = createComposeRule()
    private var originalScale = 1f

    @Before fun setup() { originalScale = RuntimeEnvironment.getFontScale(); RuntimeEnvironment.setFontScale(scale) }

    @After fun teardown() { RuntimeEnvironment.setFontScale(originalScale) }

    private fun render(name: String, scrollTo: String? = null, content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                FinboyTheme(dark) {
                    if (name.startsWith("dl-quality") || name.startsWith("dl-batch")) {
                        Box(Modifier.background(FinboyTheme.colors.hudDark)) { content() }
                    } else {
                        content()
                    }
                }
            }
        }
        if (scrollTo != null) compose.onNodeWithText(scrollTo).performScrollTo().assertIsDisplayed()
        compose.mainClock.advanceTimeBy(400)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name-${if (dark) "dark" else "light"}-${if (scale == 2f) "2x" else "1x"}.png")
    }

    @Test fun videoQuality() {
        render("dl-quality-video", if (scale == 2f) "Dismiss" else null) {
            DownloadQualitySheetContent(testVideoQuality(), QualitySheetActions())
        }
        compose.onAllNodesWithText("free after", substring = true).assertCountEquals(5)
        compose.onNodeWithText("Smaller downloads with HEVC").assertExists()
    }

    @Test fun noBloatQuality() = render("dl-quality-nobloat") {
        val profiles = QualityProfile.entries.filterNot { it.isAudio }
        val options = profiles.map { profile ->
            QualityOption(profile, DownloadEstimate(14_000_000, freeBytesAfter = 41_186_000_000,
                transferMode = if (profile.isOriginal) TransferMode.DIRECT else TransferMode.DIRECT_NO_BLOAT),
                exactOriginal = true, modeledEncodeBytes = if (profile == QualityProfile.MICRO) 13_000_000 else 20_000_000)
        }
        DownloadQualitySheetContent(QualitySheetState("Kites at the Pier", options = options, selectedProfile = QualityProfile.COMPACT),
            QualitySheetActions())
    }

    @Test fun originalWarning() = render("dl-quality-original-warn", if (scale == 2f) "Large original file (13.9 GB)" else null) {
        val state = testVideoQuality().copy(
            selectedProfile = QualityProfile.ORIGINAL, showHevcTip = false, selectedSubtitleIndices = emptySet(),
        )
        DownloadQualitySheetContent(state, QualitySheetActions())
    }

    @Test fun audioQuality() = render("dl-quality-audio") {
        val options = listOf(
            QualityOption(QualityProfile.COMPACT_AUDIO,
                DownloadEstimate(43_200_000, freeBytesAfter = 41_156_800_000, transferMode = TransferMode.AUDIO)),
            QualityOption(QualityProfile.BALANCED_AUDIO, DownloadEstimate(72_000_000, freeBytesAfter = 41_128_000_000, transferMode = TransferMode.AUDIO)),
            QualityOption(QualityProfile.ORIGINAL_AUDIO, DownloadEstimate(113_000_000, freeBytesAfter = 41_087_000_000, transferMode = TransferMode.DIRECT)),
        )
        DownloadQualitySheetContent(QualitySheetState("Morning Set", "Late morning mix", isAudio = true,
            options = options, selectedProfile = QualityProfile.ORIGINAL_AUDIO), QualitySheetActions())
    }

    @Test fun nextThree() = render("dl-batch-next3") {
        val episodes = listOf(
            testEpisode(1, 2, "Low Tide"), testEpisode(1, 3, "Sea Glass"), testEpisode(1, 4, "Distant Signal"),
        )
        val size = DownloadEstimate(880_000_000, minEstimatedBytes = 620_000_000, freeBytesAfter = 40_320_000_000)
        val rows = episodes.map { BatchEpisode(it, size) }
        BatchDownloadSheetContent(
            BatchSheetState("Next 3 unwatched", rows, QualityProfile.COMPACT, batchStorageImpact(rows, testSnapshot())),
            BatchSheetActions(),
        )
    }

    @Test fun partiallyKnownBatch() {
        val rows = listOf(
            BatchEpisode(testEpisode(1, 1), DownloadEstimate(14_000_000, freeBytesAfter = 50_000_000)),
            BatchEpisode(testEpisode(1, 2), DownloadEstimate(available = false)),
        )
        render("dl-batch-partial") {
            BatchDownloadSheetContent(BatchSheetState("Season 1", rows, QualityProfile.COMPACT,
                batchStorageImpact(rows, testSnapshot())), BatchSheetActions())
        }
        compose.onNodeWithText("Uses ~14 MB for 1 of 2 episodes").assertExists()
        compose.onNodeWithText("leaves", substring = true).assertDoesNotExist()
    }

    @Test fun seasonCap() = render("dl-batch-season-cap") {
        val episodes = listOf(
            testEpisode(2, 1, "Second Shift"), testEpisode(2, 2, "Soundings"),
            testEpisode(2, 3, "Last Crossing"), testEpisode(2, 4, "After Sunrise"),
        )
        val size = DownloadEstimate(2_000_000_000, minEstimatedBytes = 1_400_000_000, freeBytesAfter = 39_200_000_000)
        val rows = episodes.map { BatchEpisode(it, size) }
        BatchDownloadSheetContent(
            BatchSheetState("Season 2", rows, QualityProfile.HIGH, batchStorageImpact(rows, testSnapshot())),
            BatchSheetActions(),
        )
    }

    @Test fun fullCenter() = render("dl-screen-full") {
        val snapshot = testSnapshot().let { it.copy(entries = it.entries.filter { row -> row.id != "queued" }) }
        DownloadsContent(downloadsUiState(snapshot, AppSettings(autoDeleteWatched = AutoDeleteWatched.AFTER_24_HOURS), false),
            DownloadsActions())
    }

    @Test fun groupedLibrary() = render("dl-screen-library") {
        val snapshot = testSnapshot().let { sample ->
            sample.copy(entries = sample.completed.filter { it.id in setOf("harbor-copy", "episode-copy-1-2", "kite-copy", "set-copy") })
        }
        val initialIndex = if (scale == 2f) 5 else 2
        DownloadsContent(downloadsUiState(snapshot, AppSettings(), false), DownloadsActions(),
            listState = rememberLazyListState(initialIndex))
    }

    @Test fun emptyCenter() = render("dl-screen-empty") {
        DownloadsContent(downloadsUiState(DownloadSnapshot(), AppSettings(), false), DownloadsActions())
    }

    @Test fun offlineCenter() = render("dl-screen-offline") {
        val snapshot = testSnapshot().let { sample ->
            sample.copy(entries = sample.completed.filter { it.id in setOf("harbor-copy", "set-copy") })
        }
        DownloadsContent(downloadsUiState(snapshot, AppSettings(), true), DownloadsActions())
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-420dpi")
    fun storageNearCap() = storageCap("dl-storage-near-360dp", 9_200_000_000)

    @Test
    @Config(qualifiers = "w360dp-h780dp-420dpi")
    fun storageOverCap() = storageCap("dl-storage-over-360dp", 10_800_000_000)

    private fun storageCap(name: String, used: Long) = render(name) {
        val base = testSnapshot()
        val snapshot = base.copy(
            totalFinboyBytes = used,
            storageCapBytes = 10_000_000_000,
            isOverStorageCap = used > 10_000_000_000,
        )
        CompositionLocalProvider(LocalJellyField provides JellyField.fixed(tilt = Offset(0.35f, 0f))) {
            DownloadsContent(downloadsUiState(snapshot, AppSettings(), false), DownloadsActions())
        }
    }

    @Test fun queueDiagnostics() = render("dl-screen-diagnostics") {
        val preparing = DownloadEntry(
            id = "preparing",
            request = DownloadRequest(testEpisode(2, 3, "Last Crossing")),
            status = DownloadStatus.DOWNLOADING,
            bytesDownloaded = 0,
            estimatedBytes = 1_500_000_000,
        )
        val retrying = DownloadEntry(
            id = "retrying",
            request = DownloadRequest(MediaItem(id = "street", name = "Side Street", type = "Movie")),
            status = DownloadStatus.QUEUED,
            bytesDownloaded = 0,
            estimatedBytes = 0,
            totalSegments = 0,
            lastRetryReason = "Server timed out preparing stream — retrying automatically",
        )
        val snapshot = DownloadSnapshot(
            entries = listOf(preparing, retrying),
            totalFinboyBytes = 3_400_000_000,
            deviceFreeBytes = 41_200_000_000,
            deviceTotalBytes = 124_700_000_000,
            storageCapBytes = 10_000_000_000,
            preparingDownloadId = preparing.id,
        )
        DownloadsContent(
            downloadsUiState(snapshot, AppSettings(wifiOnly = true), offline = false, isNetworkMetered = true),
            DownloadsActions(),
        )
    }
}
