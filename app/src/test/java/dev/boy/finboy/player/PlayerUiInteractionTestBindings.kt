package dev.boy.finboy.player

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import dev.boy.finboy.core.api.ChapterInfo
import dev.boy.finboy.core.data.AudioNowPlaying
import dev.boy.finboy.core.data.PlaybackController
import dev.boy.finboy.core.ui.FinboyTheme
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerUiInteractionTestBindings {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun realScreenSeparatesHudClicksFromTapDoubleTapAndHold() {
        val actions = mutableListOf<String>()
        lateinit var session: RecordingVideoUiSession
        session = RecordingVideoUiSession(
            initial = sampleHud.copy(isPlaying = false, isBuffering = true),
            actions = VideoHudActions(
                onTogglePlay = { actions += "pause" },
                onOpenSheet = { session.state.value = session.state.value.copy(sheet = it) },
                onDismissSheet = { session.state.value = session.state.value.copy(sheet = PlayerSheet.NONE) },
                onRotate = { actions += "rotate" },
            ),
        )
        val accessibility = object : AccessibilityManager {
            override fun calculateRecommendedTimeoutMillis(
                originalTimeoutMillis: Long, containsIcons: Boolean, containsText: Boolean, containsControls: Boolean,
            ): Long {
                assertEquals(3_500L, originalTimeoutMillis)
                assertTrue(containsIcons && containsText && containsControls)
                return 30_000
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalAccessibilityManager provides accessibility) {
                FinboyTheme { VideoPlayerScreen(session, onExit = {}) }
            }
        }

        compose.onNodeWithContentDescription("Pause").performTouchInput { click() }
        compose.onNodeWithContentDescription("Playback settings").performTouchInput { click() }
        compose.onNodeWithContentDescription("Rotate screen").performScrollTo().performTouchInput { click() }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle {
            assertEquals(listOf("pause", "rotate"), actions)
            assertTrue(session.gestures.isEmpty())
            assertEquals(30_000L, session.controlsTimeout)
        }

        val viewport = compose.onNodeWithContentDescription("Playback controls")
        viewport.performTouchInput { click(Offset(width * 0.25f, height * 0.35f)) }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle {
            assertEquals(listOf(PlayerGesture.Tap), session.gestures)
            session.gestures.clear()
        }
        viewport.performTouchInput { doubleClick(Offset(width * 0.75f, height * 0.35f)) }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle {
            val gesture = session.gestures.single() as PlayerGesture.DoubleTap
            assertEquals(0.75f, gesture.xFraction, 0.01f)
            session.gestures.clear()
        }
        viewport.performTouchInput { longClick(Offset(width * 0.25f, height * 0.35f)) }
        compose.runOnIdle {
            assertEquals(listOf(PlayerGesture.LongPressStart, PlayerGesture.LongPressEnd), session.gestures)
            assertEquals(listOf("pause", "rotate"), actions)
        }
    }

    @Test fun enteringPipMidScrubCancelsThePreviewWithoutCommitting() {
        val calls = mutableListOf<String>()
        val session = RecordingVideoUiSession(actions = VideoHudActions(
            onScrubStart = { calls += "start" }, onScrub = { calls += "move" },
            onScrubEnd = { calls += "commit" }, onScrubCancel = { calls += "cancel" },
        ))
        val transitioning = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            FinboyTheme { VideoPlayerScreen(session, hideChromeForPip = transitioning.value, onExit = {}) }
        }
        compose.onNodeWithContentDescription("Playback position").performTouchInput {
            down(centerLeft)
            moveTo(center)
        }
        compose.runOnIdle { transitioning.value = true }
        compose.onNodeWithContentDescription("Playback position").assertDoesNotExist()
        compose.onNodeWithContentDescription("Playback controls").assertDoesNotExist()
        compose.onRoot().performTouchInput { cancel() }
        compose.runOnIdle { assertEquals(listOf("start", "move", "cancel"), calls) }
    }

    @OptIn(UnstableApi::class)
    @Test fun bottomCuesStayInTheViewportWithZoomAndAreClearedWhenPlayerChanges() {
        val player = TestCuePlayer()
        val cue = Cue.Builder().setText("Viewport caption")
            .setLine(0.95f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_END).build()
        val session = RecordingVideoUiSession(initial = sampleHud.copy(zoomMode = ZoomMode.ZOOM))
        session.player.value = player
        session.zoomScale.value = 2f
        compose.setContent { FinboyTheme { VideoPlayerScreen(session, onExit = {}) } }
        compose.runOnIdle {
            val root = compose.activity.findViewById<View>(android.R.id.content)
            val video = root.descendants().filterIsInstance<PlayerView>().single()
            val subtitles = root.descendants().filterIsInstance<SubtitleView>().single { it.visibility == View.VISIBLE }
            assertEquals(View.GONE, video.subtitleView?.visibility)
            assertEquals(AspectRatioFrameLayout.RESIZE_MODE_ZOOM, video.resizeMode)
            assertEquals(subtitles.width, video.width)
            assertTrue(subtitles.height in 1 until video.height)
            player.updateCues(listOf(cue))
        }
        compose.runOnIdle {
            val root = compose.activity.findViewById<View>(android.R.id.content)
            val subtitles = root.descendants().filterIsInstance<SubtitleView>().single { it.visibility == View.VISIBLE }
            assertEquals(listOf(cue), ReflectionHelpers.getField<List<Cue>>(subtitles, "cues"))
            session.player.value = null
        }
        compose.runOnIdle {
            val root = compose.activity.findViewById<View>(android.R.id.content)
            assertFalse(root.descendants().filterIsInstance<SubtitleView>().any { it.visibility == View.VISIBLE })
        }
    }

    @Test fun narrowHudSettingsScrollToAnIndependentRotateTarget() {
        var rotations = 0
        compose.setContent {
            val sheet = remember { mutableStateOf(PlayerSheet.NONE) }
            val actions = VideoHudActions(
                onRotate = { rotations++ },
                onOpenSheet = { sheet.value = it },
                onDismissSheet = { sheet.value = PlayerSheet.NONE },
            )
            FinboyTheme {
                Box(Modifier.width(260.dp).height(580.dp)) {
                    val state = sampleHud.copy(sheet = sheet.value)
                    VideoHudContent(state, actions)
                    PlayerSheetHost(state, actions)
                }
            }
        }
        compose.onNodeWithContentDescription("Audio · Subtitles").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("Playback settings").performTouchInput { click() }
        compose.onNodeWithContentDescription("Rotate screen").performScrollTo().assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, rotations) }
    }

    @Test fun slowScrubCapturesChapterAndFastMovementEscapesIt() {
        val seeks = mutableListOf<Long>()
        val cancels = mutableListOf<Unit>()
        compose.setContent {
            val position = remember { mutableStateOf(0L) }
            FinboyTheme {
                Box(Modifier.width(360.dp)) {
                    PlayerTimeline(
                        positionMs = position.value,
                        durationMs = 100_000,
                        chapters = listOf(ChapterMarker(50_000, "The crossing")),
                        showScrubTime = true,
                        onStart = { position.value = it },
                        onMove = { position.value = it },
                        onFinish = { seeks += it },
                        onCancel = { position.value = 0; cancels += Unit },
                    )
                }
            }
        }
        val timeline = compose.onNodeWithContentDescription("Playback position")
        timeline.performTouchInput {
            down(centerLeft)
            moveTo(center - Offset(4.dp.toPx(), 0f), delayMillis = 2_000)
        }
        timeline.assert(hasStateDescription("0:50"))
        compose.onNodeWithText("The crossing").assertExists()
        timeline.performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf(50_000L), seeks) }

        timeline.performTouchInput {
            down(centerLeft)
            moveTo(center, delayMillis = 2_000)
            moveBy(Offset(18.dp.toPx(), 0f))
        }
        timeline.assert(!hasStateDescription("0:50"))
        timeline.performTouchInput { cancel() }
        timeline.assert(hasStateDescription("0:00"))
        compose.runOnIdle {
            assertEquals(1, cancels.size)
            assertEquals(listOf(50_000L), seeks)
        }
    }

    @Test fun audioChaptersListAndTransportSeekToTheSameChapterPoints() {
        val seeks = mutableListOf<Long>()
        val audio = sampleAudio.copy(
            item = sampleAudio.item.copy(chapters = listOf(
                ChapterInfo("Opening", 0),
                ChapterInfo("Second half", 20_000_000_000),
            )),
        )
        compose.setContent {
            FinboyTheme {
                AudioPlayerSheetContent(audio, false, sampleNow, AudioBarActions(onSeekTo = { seeks += it }))
            }
        }
        compose.onNodeWithContentDescription("Next").performScrollTo().performClick()
        compose.onNodeWithText("Chapters").performScrollTo().performClick()
        compose.onNodeWithText("Opening").assertIsSelected()
        compose.onNodeWithText("Second half").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(2_000_000L, 2_000_000L), seeks) }
    }

    @Test fun expandedAudioSheetRestoresOnlyForTheSameItem() {
        val playback = TestPlaybackController()
        playback.nowPlayingAudio.value = sampleAudio
        var current = playback
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FinboyTheme { MiniPlayerBar(current) } }
        compose.onNodeWithContentDescription("Open audio player")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Now playing").assertIsDisplayed()

        current = TestPlaybackController().apply {
            nowPlayingAudio.value = sampleAudio.copy(item = sampleAudio.item.copy(id = "other-track"))
        }
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Now playing").assertDoesNotExist()
        compose.onNodeWithContentDescription("Open audio player").assertIsDisplayed()
    }

    @Test fun miniPlayerAdapterOccupiesZeroHeightWhenIdleAndHidesUnsupportedControls() {
        val playback = TestPlaybackController()
        var barHeight = -1
        compose.setContent {
            FinboyTheme {
                Column {
                    Box(Modifier.fillMaxWidth().onSizeChanged { barHeight = it.height }) {
                        MiniPlayerBar(playback)
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("Open audio player").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(0, barHeight)
            playback.nowPlayingAudio.value = sampleAudio
        }
        compose.onNodeWithContentDescription("Open audio player").assertIsDisplayed().performClick()
        compose.onNodeWithText("Now playing").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back 10 seconds").assertDoesNotExist()
        compose.onNodeWithContentDescription("Playback position").assertDoesNotExist()
        compose.onNodeWithText("Sleep timer").assertDoesNotExist()
        compose.onNodeWithContentDescription("Close").performScrollTo().performClick()
        compose.onNodeWithText("Now playing").assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(barHeight > 0)
            playback.nowPlayingAudio.value = null
        }
        compose.onNodeWithContentDescription("Open audio player").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, barHeight) }
    }

    @Test fun miniPlayerUpdatesSleepLabelWithoutAPlaybackTickAndOffersPauseWhileBuffering() {
        val playback = TestAudioTransport()
        playback.nowPlayingAudio.value = sampleSleepingAudio
        playback.audioBuffering.value = true
        var clock = sampleNow
        val pulses = Channel<Unit>(Channel.UNLIMITED)
        val waits = mutableListOf<Long>()
        compose.setContent {
            FinboyTheme {
                MiniPlayerBar(playback, clockMillis = { clock }, waitForTick = { delay ->
                    waits += delay
                    pulses.receive()
                })
            }
        }
        compose.onNodeWithContentDescription("Pause").assertIsDisplayed().performClick()
        compose.onNodeWithText("Sleep in 24 min", substring = true).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, playback.toggles)
            assertEquals(listOf(60_000L), waits)
            clock += 60_000L
            pulses.trySend(Unit)
        }
        compose.onNodeWithText("Sleep in 23 min", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Open audio player").performClick()
        compose.onNodeWithText("Sleep in 23 min").performScrollTo().assertIsDisplayed()
        compose.onNode(hasContentDescription("Back 10 seconds") and hasAnyAncestor(hasScrollAction()))
            .performScrollTo().assertIsDisplayed()
    }

    @Test fun verticalGestureOnAudioScrubberScrollsTheSheetWithoutSeeking() {
        val seeks = mutableListOf<Long>()
        compose.setContent {
            FinboyTheme {
                Box(Modifier.height(400.dp)) {
                    AudioPlayerSheetContent(sampleAudio, false, sampleNow, AudioBarActions(onSeekTo = { seeks += it }))
                }
            }
        }
        val rail = compose.onNodeWithContentDescription("Playback position").performScrollTo()
        val before = rail.fetchSemanticsNode().positionInRoot.y
        rail.performTouchInput { swipeUp(startY = center.y, endY = center.y - 120f, durationMillis = 240) }
        val after = rail.fetchSemanticsNode().positionInRoot.y
        compose.runOnIdle {
            assertTrue("The sheet should scroll when the swipe starts over the scrubber", after < before)
            assertTrue(seeks.isEmpty())
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }

    @OptIn(UnstableApi::class)
    private class TestCuePlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        private var cues = CueGroup.EMPTY_TIME_ZERO
        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().add(Player.COMMAND_GET_TEXT).build())
            .setVideoSize(VideoSize(640, 480))
            .setCurrentCues(cues)
            .build()

        fun updateCues(value: List<Cue>) {
            cues = CueGroup(value, 0)
            invalidateState()
        }
    }

    private open class TestPlaybackController : PlaybackController {
        override val nowPlayingAudio = MutableStateFlow<AudioNowPlaying?>(null)
        var toggles = 0
        override fun openVideo(itemId: String, startPositionMs: Long?) = Unit
        override fun playAudio(itemId: String) = Unit
        override fun toggleAudioPlayPause() { toggles++ }
        override fun stopAudio() { nowPlayingAudio.value = null }
    }

    private class TestAudioTransport : TestPlaybackController(), AudioTransport {
        override val audioBuffering = MutableStateFlow(false)
        override fun seekAudioBy(deltaMs: Long) = Unit
        override fun seekAudioTo(positionMs: Long) = Unit
        override fun setSleepTimer(minutes: Int?) = Unit
    }
}
