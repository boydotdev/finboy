package dev.boy.finboy.player

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.AudioNowPlaying
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.app.JellyDock
import dev.boy.finboy.app.ShellBottomDock
import dev.boy.finboy.core.data.ArtworkRef
import dev.boy.finboy.core.ui.FinboyShapes
import dev.boy.finboy.core.ui.jelly.JellyBackdrop
import dev.boy.finboy.core.ui.jelly.JellyBodyStyle
import dev.boy.finboy.core.ui.jelly.JellyGlassTone
import dev.boy.finboy.core.ui.jelly.JellyMotionLevel
import dev.boy.finboy.core.ui.jelly.jellyBody
import dev.boy.finboy.core.ui.jelly.jellyGlass
import dev.boy.finboy.core.ui.FinboyTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerScreenshotTest(dark: Boolean, scale: Float) : PlayerScreenshotHarness(dark, scale, "player") {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
        fun parameters() = playerAppearanceParameters()
    }

    @Test fun playing() = hud("hud-playing")
    @Test fun offlinePaused() = hud("hud-offline-paused", sampleHud.copy(
        isPlaying = false, playWhenReady = false, isOffline = true, qualityDetail = "Downloaded · 480p",
    ))
    @Test fun buffering() = hud("hud-buffering", sampleHud.copy(isPlaying = false, isBuffering = true))
    @Test fun hiddenSkipIntro() = hud("hud-controls-hidden-skip-intro", sampleHud.copy(
        controlsVisible = false, skipPrompt = SkipPrompt(SkipKind.INTRO, 98_000),
    ))
    @Test fun skipCredits() = hud("hud-skip-credits", sampleHud.copy(
        positionMs = 2_443_000, skipPrompt = SkipPrompt(SkipKind.CREDITS, 2_520_000),
    ))
    @Test fun nextEpisode() = hud("hud-next-episode", sampleHud.copy(nextUp = sampleNext))
    @Test fun nextEpisodeOfflineManual() = hud("hud-next-episode-offline-manual", sampleHud.copy(
        nextUp = sampleNext.copy(offline = true, secondsRemaining = null),
    ))
    @Test fun trickplay() = hud("hud-scrub-trickplay", sampleHud.copy(scrub = sampleTrickplay()))
    @Test fun scrubFallback() {
        hud("hud-scrub-fallback", sampleHud.copy(durationMs = 43_200_000, scrub = ScrubPreview(42_447_000)))
        val label = "11:47:27"
        val stamps = compose.onAllNodesWithText(label, useUnmergedTree = true)
        stamps.assertCountEquals(2)
        for (index in 0..1) {
            stamps[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get ->
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(get(layouts))
                val layout = layouts.single()
                // String text semantics rebuilds the paragraph at the parent constraint width.
                assertEquals("Timestamp $index must fit on one line", label.length, layout.getLineEnd(0, visibleEnd = true))
                assertTrue(
                    "Timestamp $index must fit its measured text bounds",
                    layout.getLineLeft(0) >= 0f && layout.getLineRight(0) <= layout.size.width &&
                        layout.getLineTop(0) >= 0f && layout.getLineBottom(0) <= layout.size.height,
                )
            }
        }
    }
    @Test fun brightness() = hud("hud-gesture-brightness", sampleHud.copy(
        controlsVisible = false, gesture = GestureFeedback.Brightness(0.64f),
    ))
    @Test fun volume() = hud("hud-gesture-volume", sampleHud.copy(
        controlsVisible = false, gesture = GestureFeedback.Volume(0.35f),
    ))
    @Test fun seekGesture() = hud("hud-gesture-seek", sampleHud.copy(
        controlsVisible = false, gesture = GestureFeedback.Seek(30),
    ))
    @Test fun holdSpeed() = hud("hud-gesture-hold-speed", sampleHud.copy(gesture = GestureFeedback.HoldSpeed()))
    @Test fun zoom() = hud("hud-zoom-toast", sampleHud.copy(
        controlsVisible = false, gesture = GestureFeedback.Zoom(ZoomMode.ZOOM),
    ))
    @Test fun error() = hud("hud-error", sampleHud.copy(error = sampleError))
    @Test fun shortErrorKeepsRetryReachable() {
        var retried = false
        render("hud-error-short") {
            Box(Modifier.fillMaxWidth().height(260.dp)) {
                VideoHudContent(sampleHud.copy(error = PlayerError("The server interrupted the stream. Check your connection and try again.")),
                    VideoHudActions(onRetry = { retried = true }))
            }
        }
        compose.onNodeWithText("Try again").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            .performScrollTo().performClick()
        assertTrue(retried)
    }
    @Test fun loading() = hud("hud-loading", VideoHudState(isLoading = true))
    @Test fun audioTracks() = sheet("sheet-audio") { AudioTrackSheetContent(sampleHud, VideoHudActions()) }
    @Test fun subtitles() = sheet("sheet-subtitles") { SubtitleSheetContent(sampleHud, VideoHudActions()) }
    @Test fun speed() = sheet("sheet-speed") { SpeedSheetContent(sampleHud, VideoHudActions()) }
    @Test fun quality() = sheet("sheet-quality") { QualitySheetContent(sampleHud, VideoHudActions()) }
    @Test fun qualityOffline() = sheet("sheet-quality-offline") {
        QualitySheetContent(sampleHud.copy(isOffline = true, qualityDetail = "Downloaded · 480p"), VideoHudActions())
    }
    @Test fun miniPlaying() = render("mini-player-playing") {
        MiniScene { MiniPlayerBarContent(sampleAudio, false, sampleNow, AudioBarActions(), { TestAlbumArt() }) }
    }
    @Test fun miniOfflineSleep() = render("mini-player-paused-offline-sleep") {
        MiniScene {
            MiniPlayerBarContent(sampleSleepingAudio, false, sampleNow, AudioBarActions())
        }
    }
    @Test fun miniInShell() = render("mini-player-in-shell") {
        MiniScene {
            ShellBottomDock(
                miniPlayer = {
                    MiniPlayerBarContent(sampleAudio, false, sampleNow, AudioBarActions(), { TestAlbumArt() })
                },
                dock = { JellyDock(AppRoute.LIBRARY, downloadCount = 0, onSelect = {}) },
            )
        }
    }
    @Test fun expandedAudio() = sheet("audio-sheet") {
        AudioPlayerSheetContent(sampleSleepingAudio, false, sampleNow, AudioBarActions(), { TestAlbumArt() })
    }

    @Test fun expandedAudioScrubShowsTheTimePillOnlyWhileDragging() {
        val timeline = compose.onNodeWithContentDescription("Playback position")
        lateinit var stamp: String
        sheet("audio-sheet-scrub", beforeCapture = {
            timeline.performScrollTo().performTouchInput {
                down(center)
                moveTo(Offset(width * 0.76f, center.y), delayMillis = 48L)
            }
            stamp = timeline.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
            compose.onAllNodesWithText(stamp, useUnmergedTree = true).assertCountEquals(2)
        }) {
            AudioPlayerSheetContent(sampleSleepingAudio, false, sampleNow, AudioBarActions(), { TestAlbumArt() })
        }
        timeline.performTouchInput { cancel() }
        compose.onAllNodesWithText(stamp, useUnmergedTree = true).assertCountEquals(0)
    }

}

abstract class PlayerScreenshotHarness(
    private val dark: Boolean,
    private val scale: Float,
    private val prefix: String,
) {
    @get:Rule val compose = createComposeRule()
    private var originalScale = 1f

    @Before fun setFontScale() {
        originalScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(scale)
    }

    @After fun resetFontScale() {
        RuntimeEnvironment.setFontScale(originalScale)
    }

    protected fun hud(name: String, state: VideoHudState = sampleHud) = render(name) {
        Box(Modifier.fillMaxSize()) {
            if (state.isLoading) Box(Modifier.fillMaxSize().background(Color.Black)) else TestVideoFrame()
            VideoHudContent(state, VideoHudActions())
        }
    }

    protected fun sheet(
        name: String,
        beforeCapture: () -> Unit = {},
        content: @Composable () -> Unit,
    ) = render(name, beforeCapture) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            TestVideoFrame()
            Box(Modifier.fillMaxSize().background(FinboyTheme.colors.hudDark.copy(alpha = 0.68f)))
            // Capture the sheet as part of the scene. Robolectric's root capture omits modal windows.
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight * 0.93f)
                    .jellyGlass(FinboyShapes.sheetTop, JellyGlassTone.Dense),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(38.dp, 7.dp).jellyBody(style = JellyBodyStyle.Primary, glow = false))
                }
                content()
            }
        }
    }

    protected fun render(
        scene: String,
        beforeCapture: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
                FinboyTheme(dark, motionLevel = JellyMotionLevel.Still) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(450)
        beforeCapture()
        compose.onRoot().captureRoboImage(
            "build/outputs/roborazzi/$prefix-$scene-${if (dark) "dark" else "light"}-${if (scale == 2f) "2x" else "1x"}.png",
        )
    }
}

@Composable
private fun MiniScene(bottom: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        JellyBackdrop(Modifier.matchParentSize())
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Library", style = MaterialTheme.typography.headlineMedium)
                Text("Recently played", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(FinboyShapes.poster)) { TestAlbumArt() }
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(FinboyShapes.poster)) { TestAlbumArt(alternate = true) }
                }
            }
            bottom()
        }
    }
}

@Composable
private fun TestVideoFrame() {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFFFFE7CD), Color(0xFFADC8CC), Color(0xFFF1C092))))
        drawCircle(Color(0xFFFFF2D9), size.minDimension * 0.17f, Offset(size.width * 0.72f, size.height * 0.35f))
        fun ridge(color: Color, vararg points: Pair<Float, Float>) {
            val path = Path().apply {
                moveTo(0f, points.first().second * size.height)
                points.forEach { (x, y) -> lineTo(x * size.width, y * size.height) }
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(path, color)
        }
        ridge(Color(0xFF738A8F), 0f to 0.58f, 0.22f to 0.33f, 0.49f to 0.60f, 0.69f to 0.52f, 1f to 0.37f)
        ridge(Color(0xFF436573), 0f to 0.62f, 0.18f to 0.48f, 0.46f to 0.69f, 0.79f to 0.62f, 1f to 0.72f)
        ridge(Color(0xFF273F51), 0f to 0.74f, 0.23f to 0.67f, 0.57f to 0.83f, 0.82f to 0.72f, 1f to 0.78f)
        ridge(Color(0xFFDEAB87), 0f to 0.92f, 0.31f to 0.86f, 0.55f to 0.90f, 1f to 0.84f)
    }
}

@Composable
private fun TestAlbumArt(alternate: Boolean = false) {
    val colors = if (alternate) listOf(Color(0xFF25454F), Color(0xFF8BD4BF)) else
        listOf(Color(0xFF19162C), Color(0xFF632C68), Color(0xFFF4976C))
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.linearGradient(colors))
        repeat(6) { index ->
            val radius = size.minDimension * (0.08f + index * 0.055f)
            drawCircle(Color(0xFFFFE2AD).copy(alpha = 0.44f), radius,
                Offset(size.width * 0.66f, size.height * 0.43f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(size.minDimension * 0.009f))
        }
        drawRect(Color(0xFFFFDEC2).copy(alpha = 0.6f), Offset(size.width * 0.12f, size.height * 0.78f),
            Size(size.width * 0.20f, size.height * 0.025f))
    }
}

internal fun playerAppearanceParameters() = listOf(
    arrayOf<Any>(true, 1f), arrayOf<Any>(false, 1f), arrayOf<Any>(true, 2f), arrayOf<Any>(false, 2f),
)

internal val sampleHud = VideoHudState(
    title = "North of the Divide", subtitle = "S1 · E3 Where the Mountains End", isPlaying = true, playWhenReady = true,
    positionMs = 863_000, durationMs = 2_520_000, bufferedMs = 1_260_000,
    qualityDetail = "Direct play",
    chapters = listOf(ChapterMarker(132_000, "The ridge"), ChapterMarker(840_000, "The crossing"), ChapterMarker(2_250_000, "The return")),
    segments = listOf(SegmentMarker(SkipKind.INTRO, 0.02f, 0.06f), SegmentMarker(SkipKind.CREDITS, 0.94f, 1f)),
    audioTracks = listOf(
        TrackOption("en", "English", "Original · 5.1 surround", selected = true),
        TrackOption("ja", "Japanese", "Stereo"),
        TrackOption("ad", "English audio description", "Stereo"),
    ),
    subtitleTracks = listOf(
        TrackOption("en-cc", "English CC", "Closed captions", selected = true),
        TrackOption("es", "Spanish", "WebVTT"),
        TrackOption("fr", "French", "WebVTT"),
    ),
)

internal val sampleNext = NextUpState(
    "The Long Way Home", "S1 E4 · North of the Divide", 7,
    artwork = ArtworkRef("sample-next", "Thumb", "sample-thumb", "LEHV6nWB2yk8pyo0adR*.7kCMdnj"),
)
internal val sampleError = PlayerError("The server couldn’t start this video. Check your connection and try again.")

internal const val sampleNow = 1_000_000L
internal val sampleAudio = AudioNowPlaying(
    MediaItem(id = "sample-audio", name = "Signal After Dark", type = "Audio", artists = listOf("Paloma Vega")),
    isPlaying = true, positionMs = 1_350_000, durationMs = 3_960_000,
)
internal val sampleSleepingAudio = sampleAudio.copy(
    item = sampleAudio.item.copy(
        imageTags = mapOf("Primary" to "sample-cover"),
        imageBlurHashes = mapOf("Primary" to mapOf("sample-cover" to "LEHV6nWB2yk8pyo0adR*.7kCMdnj")),
    ),
    isPlaying = false, isOffline = true, sleepTimerEndsAtMillis = sampleNow + 24 * 60_000,
)

internal fun sampleTrickplay(): ScrubPreview {
    val tileWidth = 160
    val tileHeight = 90
    val pixels = IntArray(tileWidth * 2 * tileHeight * 2) { index ->
        val x = index % (tileWidth * 2)
        val y = index / (tileWidth * 2)
        when {
            x < tileWidth && y < tileHeight -> 0xFFC09054.toInt()
            x < tileWidth -> 0xFF734354.toInt()
            y >= tileHeight -> 0xFF304456.toInt()
            y > 65 - (x - tileWidth) / 3 -> 0xFF3A5360.toInt()
            y > 35 + (x - tileWidth) / 5 -> 0xFFC58E74.toInt()
            else -> 0xFFD6D9C4.toInt()
        }
    }
    val bitmap = Bitmap.createBitmap(pixels, tileWidth * 2, tileHeight * 2, Bitmap.Config.ARGB_8888)
    return ScrubPreview(1_950_000, TrickplayFrame(bitmap.asImageBitmap(), IntRect(160, 0, 320, 90)))
}
