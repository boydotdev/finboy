package dev.boy.finboy.player

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.os.Looper
import android.util.Rational
import androidx.media3.common.Player
import dev.boy.finboy.core.data.VideoTrackSelection
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VideoPlayerActivityTest {
    private var originalRuntime: FinboyPlaybackController? = null
    private var originalOpener: ((VideoRequest) -> VideoSessionHandle?)? = null

    @Before fun installTestEnvironment() {
        originalRuntime = PlayerRuntime.current
        originalOpener = PlayerRuntime.videoSessionOpenerForTest
        PlayerRuntime.current = null
        PlayerRuntime.videoSessionOpenerForTest = null
    }

    @After fun restoreRuntime() {
        PlayerRuntime.videoSessionOpenerForTest = originalOpener
        PlayerRuntime.current = originalRuntime
    }

    @Test fun missingRuntimeFinishesGracefully() {
        Robolectric.buildActivity(VideoPlayerActivity::class.java, videoIntent()).use { controller ->
            controller.create()
            assertTrue(controller.get().isFinishing)
        }
    }

    @Test fun saveAndRecreatePreservesAdvancedItemOwnerPausedIntentAndPosition() {
        val requests = mutableListOf<VideoRequest>()
        val first = RecordingVideoUiSession(restorable = VideoRestoreState("episode-2", 48_321L, false, "owner-a"))
        val restored = RecordingVideoUiSession()
        PlayerRuntime.videoSessionOpenerForTest = { request ->
            requests += request
            if (requests.size == 1) first else restored
        }

        Robolectric.buildActivity(VideoPlayerActivity::class.java, videoIntent()).use { controller ->
            controller.create().start().resume()
            assertEquals(listOf("start"), first.hostEvents)
            val saved = Bundle()
            controller.saveInstanceState(saved)
            assertEquals(VideoRequest("episode-2", 48_321L, false, "owner-a"), readVideoRequest(videoIntent(), saved))

            controller.recreate()
            assertEquals(listOf(VideoRequest("episode-1", 12_345L, true, "owner-a"),
                VideoRequest("episode-2", 48_321L, false, "owner-a")), requests)
            assertEquals(listOf("start", "stop", "close"), first.hostEvents)
            assertEquals(listOf("start"), restored.hostEvents)
        }
        assertEquals(1, restored.hostEvents.count { it == "close" })
    }

    @Test fun pendingNegotiationPreservesNullAndAnOwnerlessSnapshotIsRejected() {
        val session = RecordingVideoUiSession(restorable = VideoRestoreState("episode-2", null, true, "owner-a"))
        PlayerRuntime.videoSessionOpenerForTest = { session }
        Robolectric.buildActivity(VideoPlayerActivity::class.java, videoIntent()).use { controller ->
            val saved = Bundle()
            controller.create().saveInstanceState(saved)
            assertEquals(VideoRequest("episode-2", null, true, "owner-a"), readVideoRequest(videoIntent(), saved))
            saved.remove(VideoPlayerActivity.EXTRA_OWNER)
            assertNull(readVideoRequest(videoIntent(), saved))
        }
    }

    @Test fun recreationReopensWithHudTrackChangesSubtitlesOffAndStreamQuality() {
        val initial = VideoTrackSelection(audioStreamIndex = 1, subtitleStreamIndex = 2)
        var restore = VideoRestoreState("episode-1", 12_345L, true, "owner-a", initial, StreamQuality.AUTO)
        val first = object : VideoSessionHandle by RecordingVideoUiSession() {
            override val actions = VideoHudActions(
                onSelectAudio = { restore = restore.copy(selection = restore.selection?.copy(audioStreamIndex = it.toInt())) },
                onSelectSubtitle = { restore = restore.copy(selection = restore.selection?.copy(subtitleStreamIndex = it?.toInt() ?: -1)) },
                onSelectQuality = { restore = restore.copy(streamQuality = it) },
            )
            override fun restoreState() = restore
        }
        val requests = mutableListOf<VideoRequest>()
        PlayerRuntime.videoSessionOpenerForTest = { request ->
            requests += request
            if (requests.size == 1) first else RecordingVideoUiSession()
        }
        val intent = videoIntent().putExtras(Bundle().apply { putVideoTrackSelection(initial) })
        Robolectric.buildActivity(VideoPlayerActivity::class.java, intent).use { controller ->
            controller.create().start().resume()
            first.actions.onSelectAudio("3")
            first.actions.onSelectSubtitle(null)
            first.actions.onSelectQuality(StreamQuality.P720)
            controller.recreate()
        }
        assertEquals(listOf(
            VideoRequest("episode-1", 12_345L, expectedAccountKey = "owner-a", selection = initial),
            VideoRequest("episode-1", 12_345L, expectedAccountKey = "owner-a",
                selection = VideoTrackSelection(audioStreamIndex = 3, subtitleStreamIndex = -1), streamQuality = StreamQuality.P720),
        ), requests)
    }

    @Test fun incompleteRestoreCannotFallBackToTheLaunchItem() {
        val saved = Bundle().apply { putString(VideoPlayerActivity.EXTRA_OWNER, "owner-a") }
        assertNull(readVideoRequest(videoIntent(), saved))
        saved.putString(VideoPlayerActivity.EXTRA_ITEM_ID, " ")
        assertNull(readVideoRequest(videoIntent(), saved))
    }

    @Test fun restoredSheetWaitsForTheReplacementSessionToLoad() {
        val first = RecordingVideoUiSession(initial = sampleHud.copy(sheet = PlayerSheet.SUBTITLES))
        val opened = mutableListOf<PlayerSheet>()
        val replacement = RecordingVideoUiSession(
            initial = sampleHud.copy(isLoading = true),
            actions = VideoHudActions(onOpenSheet = { opened += it }),
        )
        val saved = Bundle()
        PlayerRuntime.videoSessionOpenerForTest = { first }
        Robolectric.buildActivity(VideoPlayerActivity::class.java, videoIntent()).use { controller ->
            controller.create().saveInstanceState(saved)
        }
        PlayerRuntime.videoSessionOpenerForTest = { replacement }
        Robolectric.buildActivity(VideoPlayerActivity::class.java, videoIntent()).use { controller ->
            controller.create(saved).start()
            assertTrue(opened.isEmpty())
            replacement.state.value = sampleHud.copy(isLoading = false)
            idleMain()
            assertEquals(listOf(PlayerSheet.SUBTITLES), opened)
        }
    }

    @Test fun openerRejectingTheSavedOwnerFinishesBeforeStarting() {
        val request = VideoRequest("episode-2", 48_321L, false, "owner-a")
        PlayerRuntime.videoSessionOpenerForTest = { actual ->
            assertEquals(request, actual)
            assertNotEquals("owner-b", actual.expectedAccountKey)
            null
        }
        val saved = Bundle().apply {
            putString(VideoPlayerActivity.EXTRA_ITEM_ID, request.itemId)
            putLong(VideoPlayerActivity.EXTRA_START_MS, requireNotNull(request.positionMs))
            putBoolean(VideoPlayerActivity.SAVED_PLAY_WHEN_READY, request.startPlaying)
            putString(VideoPlayerActivity.EXTRA_OWNER, request.expectedAccountKey)
        }
        Robolectric.buildActivity(VideoPlayerActivity::class.java, videoIntent()).use { controller ->
            controller.create(saved)
            assertTrue(controller.get().isFinishing)
        }
    }

    @Test fun replacementStopsAndClosesOldHandleAndObservesNewCloseRequestsWhileStopped() {
        val first = RecordingVideoUiSession()
        val second = RecordingVideoUiSession()
        PlayerRuntime.videoSessionOpenerForTest = { request ->
            assertEquals("owner-a", request.expectedAccountKey)
            if (request.itemId == "episode-1") first else second
        }
        Robolectric.buildActivity(VideoPlayerActivity::class.java, videoIntent()).use { controller ->
            controller.create().start().resume()
            controller.newIntent(videoIntent("replacement"))
            assertEquals(listOf("start", "stop", "close"), first.hostEvents)
            assertEquals(listOf("start"), second.hostEvents)
            first.closeRequests.tryEmit(Unit)
            idleMain()
            assertFalse(controller.get().isFinishing)

            controller.pause().stop()
            second.closeRequests.tryEmit(Unit)
            idleMain()
            assertTrue(controller.get().isFinishing)
            assertEquals(listOf("start", "stop"), second.hostEvents)
        }
        assertEquals(listOf("start", "stop", "close"), second.hostEvents)
    }

    @Test fun pipReceiverIsScopedToTheHostAndAStoppedPipSurvivesUntilDismissal() {
        var toggles = 0
        val session = RecordingVideoUiSession(actions = VideoHudActions(onTogglePlay = { toggles++ }))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        PlayerRuntime.videoSessionOpenerForTest = { session }
        val action = VideoPlayerActivity.ACTION_PIP_TOGGLE

        fun hasReceiver() = shadowOf(app).registeredReceivers.any { it.intentFilter.hasAction(action) }

        Robolectric.buildActivity(VideoPlayerActivity::class.java, videoIntent()).use { controller ->
            val activity = controller.create().start().resume().get()
            idleMain()
            assertTrue(hasReceiver())
            app.sendBroadcast(Intent(action).setPackage(app.packageName))
            idleMain()
            assertEquals(0, toggles)
            val config = activity.resources.configuration
            activity.onPictureInPictureModeChanged(true, config)
            app.sendBroadcast(Intent(action).setPackage(app.packageName))
            idleMain()
            assertEquals(1, toggles)

            controller.pause().stop()
            assertFalse(activity.isFinishing)
            assertEquals(listOf("start", "pip:true", "stop"), session.hostEvents)
            controller.restart().start().resume()
            assertEquals("start", session.hostEvents.last())
            controller.pause().stop()
            activity.onPictureInPictureModeChanged(false, config)
            assertTrue(activity.isFinishing)
        }
        assertFalse(hasReceiver())
        assertEquals(1, session.hostEvents.count { it == "close" })
        app.sendBroadcast(Intent(action).setPackage(app.packageName))
        idleMain()
        assertEquals(1, toggles)
    }

    @Test fun appliesAspectAndManualOrientationOnlyOutsidePip() {
        val session = RecordingVideoUiSession()
        PlayerRuntime.videoSessionOpenerForTest = { session }
        Robolectric.buildActivity(VideoPlayerActivity::class.java, videoIntent()).use { controller ->
            val activity = controller.create().start().resume().get()
            session.videoAspectRatio.value = 1.5f
            idleMain()
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activity.requestedOrientation)
            activity.onPictureInPictureModeChanged(true, Configuration())
            session.videoAspectRatio.value = 0.8f
            idleMain()
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activity.requestedOrientation)
            activity.onPictureInPictureModeChanged(false, Configuration())
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, activity.requestedOrientation)
        }
    }

    @Test fun explicitZeroIsPreservedAndMinusOneUsesResume() {
        val intent = videoIntent().putExtra(VideoPlayerActivity.EXTRA_START_MS, 0L)
        assertEquals(VideoRequest("episode-1", 0L, expectedAccountKey = "owner-a"), readVideoRequest(intent))
        intent.putExtra(VideoPlayerActivity.EXTRA_START_MS, -1L)
        assertEquals(VideoRequest("episode-1", null, expectedAccountKey = "owner-a"), readVideoRequest(intent))
        assertNull(readVideoRequest(Intent()))
        assertEquals(VideoRequest("", null), readVideoRequest(Intent().putExtra(VideoPlayerActivity.EXTRA_ITEM_ID, "")))
    }

    @Test fun trackExtrasRoundTripThroughLaunchAndSavedState() {
        val selection = VideoTrackSelection(audioStreamIndex = 0, subtitleStreamIndex = -1,
            downloadId = "download-b", localOnly = true).also { it.mediaSourceId = "source-b" }
        val intent = videoIntent().putExtras(Bundle().apply { putVideoTrackSelection(selection) })
        val request = VideoRequest("episode-1", 12_345L, expectedAccountKey = "owner-a", selection = selection)
        val session = RecordingVideoUiSession(restorable = VideoRestoreState("episode-1", 12_345L, true, "owner-a", selection))
        PlayerRuntime.videoSessionOpenerForTest = { actual ->
            assertEquals(request, actual)
            assertEquals("source-b", actual.selection?.mediaSourceId)
            session
        }
        Robolectric.buildActivity(VideoPlayerActivity::class.java, intent).use { controller ->
            val saved = Bundle()
            controller.create().saveInstanceState(saved)
            assertEquals(request, readVideoRequest(videoIntent(), saved))
            assertEquals("source-b", readVideoRequest(videoIntent(), saved)?.selection?.mediaSourceId)
        }
        intent.removeExtra(VideoPlayerActivity.EXTRA_AUDIO_INDEX)
        intent.removeExtra(VideoPlayerActivity.EXTRA_SUBTITLE_INDEX)
        assertEquals(VideoTrackSelection(downloadId = "download-b", localOnly = true), readVideoRequest(intent)?.selection)
        assertEquals("source-b", readVideoRequest(intent)?.selection?.mediaSourceId)
        assertNull(readVideoRequest(videoIntent())?.selection)
    }

    @Test fun pipAspectMatchesVideoAndClampsUnsupportedShapes() {
        assertEquals(Rational(21, 50), videoPipRatio(0.1f))
        assertEquals(Rational(119, 50), videoPipRatio(4f))
        assertEquals(Rational(9, 16), videoPipRatio(9f / 16))
        assertEquals(16f / 9, videoPipRatio(null).toFloat(), 0.0001f)
        assertEquals(videoPipRatio(null), videoPipRatio(Float.NaN))
    }

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    private fun videoIntent(itemId: String = "episode-1") = Intent()
        .putExtra(VideoPlayerActivity.EXTRA_ITEM_ID, itemId)
        .putExtra(VideoPlayerActivity.EXTRA_START_MS, 12_345L)
        .putExtra(VideoPlayerActivity.EXTRA_OWNER, "owner-a")
}

internal class RecordingVideoUiSession(
    initial: VideoHudState = sampleHud,
    override val actions: VideoHudActions = VideoHudActions(),
    private val restorable: VideoRestoreState = VideoRestoreState("episode-1", 12_345L, true, "owner-a"),
) : VideoSessionHandle {
    override val state = MutableStateFlow(initial)
    override val player = MutableStateFlow<Player?>(null)
    override val videoAspectRatio = MutableStateFlow<Float?>(null)
    override val zoomScale = MutableStateFlow(1f)
    override val brightnessOverride = MutableStateFlow<Float?>(null)
    override val closeRequests = MutableSharedFlow<Unit>(replay = 1)
    val hostEvents = mutableListOf<String>()
    val gestures = mutableListOf<PlayerGesture>()
    var controlsTimeout: Long? = null
        private set

    override fun restoreState() = restorable
    override fun onControlsTimeout(millis: Long) { controlsTimeout = millis }
    override fun onGesture(gesture: PlayerGesture) { gestures += gesture }
    override fun onViewport(widthPx: Int, heightPx: Int) = Unit
    override fun onHostBrightness(level: Float) = Unit
    override fun onPictureInPictureChanged(inPictureInPicture: Boolean) {
        hostEvents += "pip:$inPictureInPicture"
        state.value = state.value.copy(isInPictureInPicture = inPictureInPicture)
    }
    override fun onHostStart() { hostEvents += "start" }
    override fun onHostStop() { hostEvents += "stop" }
    override fun currentPositionMs() = restorable.positionMs ?: 0L
    override fun currentItemId() = restorable.itemId
    override fun close() { hostEvents += "close" }
}
