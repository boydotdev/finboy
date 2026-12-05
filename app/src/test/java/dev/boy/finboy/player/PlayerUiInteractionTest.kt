package dev.boy.finboy.player

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.boy.finboy.core.ui.FinboyTheme
import org.junit.After
import org.junit.Assert.*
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
class PlayerUiInteractionTest(private val dark: Boolean, private val scale: Float) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0},font={1}")
        fun parameters() = playerAppearanceParameters()
    }

    @get:Rule val compose = createComposeRule()
    private var previousScale = 1f

    @Before fun setFontScale() {
        previousScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(scale)
    }

    @After fun resetFontScale() {
        RuntimeEnvironment.setFontScale(previousScale)
    }

    @Test fun hudTransportSettingsAndPipHaveAccessibleTargets() {
        val calls = mutableListOf<String>()
        val hud = mutableStateOf(sampleHud)
        val actions = VideoHudActions(
            onBack = { calls += "back" },
            onTogglePlay = { calls += "play" },
            onSeekBack = { calls += "seek back" },
            onSeekForward = { calls += "seek forward" },
            onOpenSheet = { calls += it.name; hud.value = hud.value.copy(sheet = it) },
            onDismissSheet = { hud.value = hud.value.copy(sheet = PlayerSheet.NONE) },
            onCycleZoom = { calls += "zoom" },
            onRotate = { calls += "rotate" },
            onEnterPictureInPicture = { calls += "pip" },
            onSelectAudio = { calls += it },
            onSelectSubtitle = { calls += it ?: "off" },
            onToggleLock = { calls += "lock" },
            onCast = { calls += "cast" },
        )
        themed {
            VideoHudContent(hud.value, actions)
            PlayerSheetHost(hud.value, actions)
        }
        listOf("Back", "Pause", "Back 10 seconds", "Forward 10 seconds", "Picture-in-picture", "Lock controls", "Cast")
            .forEach { tapDescription(it) }
        val closeSheetButton = compose.onNode(hasContentDescription("Close sheet") and hasAnyAncestor(hasScrollAction()))
        tapDescription("Audio · Subtitles")
        tapText("Japanese", scroll = true)
        tapText("Off", scroll = true)
        closeSheetButton.tap(scroll = true)

        tapDescription("Playback settings")
        tapDescription("Zoom mode, Fit", scroll = true)
        tapDescription("Rotate screen", scroll = true)
        tapDescription("Playback settings")
        tapDescription("Speed, 1×", scroll = true)
        closeSheetButton.tap(scroll = true)
        tapDescription("Playback settings")
        tapDescription("Quality, Auto", scroll = true)
        closeSheetButton.tap(scroll = true)
        compose.runOnIdle {
            assertEquals(listOf("back", "play", "seek back", "seek forward", "pip", "lock", "cast", "TRACKS", "ja", "off",
                "SETTINGS", "zoom", "rotate", "SETTINGS", "SPEED", "SETTINGS", "QUALITY"), calls)
            hud.value = sampleHud.copy(isOffline = true, isPlaying = false, playWhenReady = false)
        }
        tapDescription("Playback settings")
        compose.onNodeWithContentDescription("Quality, offline").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        closeSheetButton.tap(scroll = true)
        tapDescription("Play")
        compose.runOnIdle { assertEquals("play", calls.last()) }
    }

    @Test fun timelineReportsAccessibleAndTouchScrubs() {
        val calls = mutableListOf<Pair<String, Long>>()
        themed {
            VideoHudContent(sampleHud, VideoHudActions(
                onScrubStart = { calls += "start" to it },
                onScrub = { calls += "move" to it },
                onScrubEnd = { calls += "end" to it },
            ))
        }
        val timeline = compose.onNodeWithContentDescription("Playback position")
            .assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        timeline.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(0.5f)) }
        compose.runOnIdle {
            assertEquals(listOf("start", "move", "end").map { it to sampleHud.durationMs / 2 }, calls)
            calls.clear()
        }
        timeline.performTouchInput {
            down(centerLeft)
            moveTo(center)
            up()
        }
        compose.runOnIdle {
            assertEquals("start" to 0L, calls.first())
            assertEquals("move", calls[1].first)
            assertEquals("end" to calls[1].second, calls.last())
        }
    }

    @Test fun persistentSkipNextAndErrorActionsRemainReachable() {
        val calls = mutableListOf<String>()
        val hud = mutableStateOf(sampleHud.copy(controlsVisible = false, skipPrompt = SkipPrompt(SkipKind.INTRO, 12_000)))
        val actions = VideoHudActions(
            onSkipSegment = { calls += "skip" }, onPlayNext = { calls += "next" },
            onDismissNext = { calls += "cancel" }, onRetry = { calls += "retry" }, onBack = { calls += "back" },
        )
        themed { VideoHudContent(hud.value, actions) }
        tapText("Skip Intro")
        compose.runOnIdle { hud.value = sampleHud.copy(nextUp = sampleNext) }
        tapText("Play now")
        tapText("Cancel")
        compose.runOnIdle { hud.value = sampleHud.copy(error = sampleError) }
        tapText("Try again")
        tapDescription("Back")
        compose.runOnIdle {
            assertEquals(listOf("skip", "next", "cancel", "retry", "back"), calls)
            hud.value = sampleHud.copy(isInPictureInPicture = true, nextUp = sampleNext)
        }
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test fun trackSpeedAndQualitySheetsSelectAndExposeState() {
        val current = mutableStateOf(PlayerSheet.AUDIO)
        val state = mutableStateOf(sampleHud)
        val calls = mutableListOf<Any?>()
        val actions = VideoHudActions(
            onDismissSheet = { calls += "dismiss" },
            onSelectAudio = { calls += it },
            onSelectSubtitle = { calls += it },
            onSubtitleScale = { calls += it },
            onSelectSpeed = { calls += it },
            onSelectQuality = { calls += it },
        )
        themed {
            when (current.value) {
                PlayerSheet.AUDIO -> AudioTrackSheetContent(state.value, actions)
                PlayerSheet.SUBTITLES -> SubtitleSheetContent(state.value, actions)
                PlayerSheet.SPEED -> SpeedSheetContent(state.value, actions)
                PlayerSheet.QUALITY -> QualitySheetContent(state.value, actions)
                PlayerSheet.NONE, PlayerSheet.TRACKS, PlayerSheet.SETTINGS -> Unit
            }
        }
        compose.onNodeWithText("English").assertIsSelected()
        tapText("Japanese", scroll = true)
        compose.runOnIdle { current.value = PlayerSheet.SUBTITLES }
        tapText("Off", scroll = true)
        tapText("Spanish", scroll = true)
        tapText("1.5×", scroll = true)
        compose.runOnIdle { current.value = PlayerSheet.SPEED }
        compose.onNodeWithText("Normal").assertIsSelected()
        tapText("1.75×", scroll = true)
        compose.runOnIdle { current.value = PlayerSheet.QUALITY }
        tapText("720p", scroll = true)
        tapDescription("Close sheet", scroll = true)
        compose.runOnIdle {
            assertEquals(listOf("ja", null, "es", 1.5f, 1.75f, StreamQuality.P720, "dismiss"), calls)
            state.value = sampleHud.copy(isOffline = true)
        }
        StreamQuality.entries.forEach {
            compose.onNodeWithText(it.label).performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        }
    }

    @Test fun miniBarAndExpandedSheetProvideTransportAndTimerActions() {
        val expanded = mutableStateOf(false)
        val calls = mutableListOf<Any?>()
        val actions = AudioBarActions(
            onTogglePlay = { calls += "pause" },
            onSeekBy = { calls += it },
            onSeekTo = { calls += it },
            onExpand = { expanded.value = true; calls += "expand" },
            onCollapse = { expanded.value = false; calls += "collapse" },
            onStop = { calls += "stop" },
            onSetSleepTimer = { calls += it },
        )
        themed {
            if (expanded.value) AudioPlayerSheetContent(sampleAudio, false, sampleNow, actions)
            else MiniPlayerBarContent(sampleAudio, false, sampleNow, actions)
        }
        tapDescription("Pause")
        compose.onNodeWithContentDescription("Back 10 seconds").assertDoesNotExist()
        compose.onNodeWithContentDescription("Forward 30 seconds").assertDoesNotExist()
        tapDescription("Open audio player")
        tapDescription("Back 10 seconds", scroll = true)
        tapDescription("Forward 30 seconds", scroll = true)
        tapDescription("Pause", scroll = true)
        compose.onNodeWithContentDescription("Playback position").performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        tapText("Sleep", scroll = true)
        tapText("30 min", scroll = true)
        tapText("Off", scroll = true)
        tapDescription("Close sheet", scroll = true)
        tapDescription("Stop", scroll = true)
        tapDescription("Close", scroll = true)
        compose.runOnIdle {
            assertEquals(listOf("pause", "expand", -10_000L, 30_000L, "pause", 1_980_000L, 30, null, "stop", "collapse"), calls)
        }
    }

    @Test fun hiddenPlayerExposesControlVisibilityAction() {
        var called = false
        themed {
            Box(Modifier.fillMaxSize()) {
                PlayerGestureLayer(true, false, {}, Modifier.fillMaxSize(), onToggleControls = { called = true })
            }
        }
        compose.onNodeWithContentDescription("Playback controls").assertMinTarget()
            .performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
        compose.runOnIdle { assertTrue(called) }
    }

    @Test fun viewportConsumesOnlyVerticalAndPinchGesturesDuringMotion() {
        val gestures = mutableListOf<PlayerGesture>()
        themed {
            PlayerGestureLayer(true, true, { gestures += it }, Modifier.fillMaxSize())
        }
        val viewport = compose.onNodeWithContentDescription("Playback controls")
        viewport.performTouchInput {
            down(Offset(width * 0.25f, height * 0.5f))
            moveBy(Offset(0f, -height * 0.2f))
            up()
        }
        viewport.performTouchInput {
            down(center)
            moveBy(Offset(width * 0.2f, 0f))
            up()
        }
        compose.runOnIdle {
            assertEquals(2, gestures.size)
            val drag = gestures[0] as PlayerGesture.VerticalDrag
            assertEquals(0.25f, drag.startXFraction, 0.01f)
            assertEquals(0.2f, drag.deltaFraction, 0.01f)
            assertEquals(PlayerGesture.DragEnd, gestures[1])
            gestures.clear()
        }
        viewport.performTouchInput {
            val gap = Offset(width * 0.1f, 0f)
            down(0, center - gap)
            down(1, center + gap)
            updatePointerTo(0, center - gap * 2f)
            updatePointerTo(1, center + gap * 2f)
            move()
            up(0)
            up(1)
        }
        compose.runOnIdle {
            assertEquals(2, gestures.size)
            assertEquals(2f, (gestures[0] as PlayerGesture.Pinch).scaleFactor, 0.01f)
            assertEquals(PlayerGesture.PinchEnd, gestures[1])
        }
    }

    private fun themed(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                FinboyTheme(dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { content() }
                }
            }
        }
    }

    private fun tapDescription(name: String, scroll: Boolean = false) =
        compose.onNodeWithContentDescription(name).tap(scroll)

    private fun tapText(text: String, scroll: Boolean = false) =
        compose.onNodeWithText(text).tap(scroll)

    private fun SemanticsNodeInteraction.tap(scroll: Boolean) {
        if (scroll) performScrollTo()
        assertMinTarget().performClick()
    }

    private fun SemanticsNodeInteraction.assertMinTarget() =
        assertIsDisplayed().assertHasClickAction().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
}
