package dev.boy.finboy.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.PictureInPictureUiState
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.boy.finboy.core.data.AppSettings
import dev.boy.finboy.core.data.ThemeMode
import dev.boy.finboy.core.data.VideoTrackSelection
import dev.boy.finboy.core.ui.FinboyTheme
import dev.boy.finboy.core.ui.jelly.ProvideJellyPerformance
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class VideoPlayerActivity : ComponentActivity() {
    private var session by mutableStateOf<VideoSessionHandle?>(null)
    private var sessionObservers: Job? = null
    private var brightnessJob: Job? = null
    private var receiverRegistered = false
    private var inPip by mutableStateOf(false)
    private var enteringPip by mutableStateOf(false)
    private var manualOrientation: Int? = null
    private var pendingSheet = PlayerSheet.NONE
    private var hostStarted = false
    private var hostBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    private val supportsPip by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }
    private val pipToggleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_PIP_TOGGLE && inPip) session?.actions?.onTogglePlay?.invoke()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = readVideoRequest(intent, savedInstanceState)
        val runtime = resolveRuntime()
        if (request == null || (runtime == null && PlayerRuntime.videoSessionOpenerForTest == null)) {
            finish()
            return
        }

        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        hostBrightness = window.attributes.screenBrightness
        inPip = isInPictureInPictureMode
        if (!inPip) hideSystemBars()
        if (!open(runtime, request, savedInstanceState)) return
        if (supportsPip) {
            ContextCompat.registerReceiver(
                this, pipToggleReceiver, IntentFilter(ACTION_PIP_TOGGLE), ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
        setContent {
            val appearance = runtime?.appearanceSettings?.collectAsStateWithLifecycle()?.value ?: AppSettings()
            val dark = when (appearance.theme) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            val current = session
            if (current != null) {
                FinboyTheme(dark, motionLevel = appearance.motionLevel, tiltEnabled = appearance.tiltEffects) {
                    ProvideJellyPerformance(monitor = false) {
                        key(current) {
                            VideoPlayerScreen(current, hideChromeForPip = enteringPip || inPip, onExit = ::finish)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val request = readVideoRequest(intent)
        val runtime = resolveRuntime()
        if (request == null || (runtime == null && PlayerRuntime.videoSessionOpenerForTest == null)) {
            finish()
            return
        }
        setIntent(intent)
        open(runtime, request)
    }

    private fun resolveRuntime(): FinboyPlaybackController? =
        PlayerRuntime.current ?: (application as? PlayerHost)?.playbackController as? FinboyPlaybackController

    private fun open(runtime: FinboyPlaybackController?, request: VideoRequest, saved: Bundle? = null): Boolean {
        sessionObservers?.cancel()
        brightnessJob?.cancel()
        val previous = session
        session = null
        if (previous != null) {
            if (hostStarted) previous.onHostStop()
            previous.close()
        }
        applyBrightness(null)
        manualOrientation = saved?.getInt(SAVED_ORIENTATION)?.takeIf {
            it == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT || it == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        pendingSheet = PlayerSheet.entries.find { it.name == saved?.getString(SAVED_SHEET) } ?: PlayerSheet.NONE
        val testOpener = PlayerRuntime.videoSessionOpenerForTest
        val next = if (testOpener != null) {
            testOpener(request)
        } else {
            runtime?.openVideoSession(request.itemId, request.positionMs, request.startPlaying,
                request.expectedAccountKey, request.selection, request.streamQuality)
        }
        if (next == null) {
            finish()
            return false
        }
        session = object : VideoSessionHandle by next {
            override val actions = next.actions.copy(
                onEnterPictureInPicture = ::enterVideoPip,
                onRotate = ::rotateVideo,
            )
        }
        if (hostBrightness >= 0f) {
            next.onHostBrightness(hostBrightness.coerceIn(0f, 1f))
        } else {
            brightnessJob = lifecycleScope.launch {
                next.onHostBrightness(withContext(Dispatchers.IO) { readHostBrightness() })
            }
        }
        if (inPip) next.onPictureInPictureChanged(true)
        if (hostStarted) next.onHostStart()
        sessionObservers = lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
            // Ownership changes must close the Activity even while its window is stopped.
            launch(start = CoroutineStart.UNDISPATCHED) { next.closeRequests.collect { finish() } }
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (pendingSheet != PlayerSheet.NONE) launch {
                    val ready = next.state.first { !it.isLoading }
                    val sheet = pendingSheet
                    pendingSheet = PlayerSheet.NONE
                    if (ready.error == null && !ready.isInPictureInPicture && next.currentItemId() == request.itemId &&
                        (sheet != PlayerSheet.QUALITY || !ready.isOffline)
                    ) next.actions.onOpenSheet(sheet)
                }
                launch { next.brightnessOverride.collect(::applyBrightness) }
                launch { next.videoAspectRatio.collect(::applyVideoOrientation) }
                if (supportsPip) launch {
                    combine(
                        next.state.map { it.playWhenReady to it.canEnterPictureInPicture }.distinctUntilChanged(),
                        next.videoAspectRatio,
                    ) { (playWhenReady, allowed), aspect -> PipPlayback(playWhenReady, allowed, aspect) }
                        .distinctUntilChanged().collect { updatePipParams(it) }
                }
            }
        }
        return true
    }

    private fun applyVideoOrientation(aspect: Float?) {
        if (inPip || isInPictureInPictureMode || enteringPip) return
        val orientation = playerVideoOrientation(aspect, manualOrientation)
        if (requestedOrientation != orientation) requestedOrientation = orientation
    }

    private fun rotateVideo() {
        if (inPip || isInPictureInPictureMode || enteringPip) return
        val aspect = session?.videoAspectRatio?.value
        manualOrientation = rotatedVideoOrientation(
            manualOrientation ?: playerVideoOrientation(aspect),
            resources.configuration.orientation,
        )
        applyVideoOrientation(aspect)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !inPip && session != null) hideSystemBars()
    }

    override fun onStart() {
        super.onStart()
        hostStarted = true
        session?.onHostStart()
    }

    override fun onStop() {
        hostStarted = false
        session?.onHostStop()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        session?.let { current ->
            val restore = current.restoreState()
            outState.putString(EXTRA_ITEM_ID, restore.itemId)
            outState.putLong(EXTRA_START_MS, restore.positionMs ?: -1L)
            outState.putBoolean(SAVED_PLAY_WHEN_READY, restore.playWhenReady)
            outState.putString(EXTRA_OWNER, restore.accountKey)
            restore.selection?.let { outState.putVideoTrackSelection(it) }
            restore.streamQuality?.let { outState.putString(SAVED_STREAM_QUALITY, it.name) }
            manualOrientation?.let { outState.putInt(SAVED_ORIENTATION, it) }
            val sheet = pendingSheet.takeUnless { it == PlayerSheet.NONE } ?: current.state.value.sheet
            outState.putString(SAVED_SHEET, sheet.name)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val wasInPip = inPip
        inPip = isInPictureInPictureMode
        enteringPip = false
        session?.onPictureInPictureChanged(inPip)
        if (!inPip) {
            if (wasInPip && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                finish()
            } else if (hostStarted) {
                hideSystemBars()
                applyVideoOrientation(session?.videoAspectRatio?.value)
            }
        }
    }

    @RequiresApi(35)
    override fun onPictureInPictureUiStateChanged(pipState: PictureInPictureUiState) {
        super.onPictureInPictureUiStateChanged(pipState)
        enteringPip = pipState.isTransitioningToPip
    }

    override fun onDestroy() {
        sessionObservers?.cancel()
        brightnessJob?.cancel()
        if (receiverRegistered) unregisterReceiver(pipToggleReceiver)
        if (!inPip && !isInPictureInPictureMode && !enteringPip &&
            requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_USER
        ) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
        }
        val current = session
        session = null
        super.onDestroy()
        // A replacement instance restores the request and opens a new handle.
        current?.close()
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun readHostBrightness(): Float {
        return Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            .coerceIn(0, 255) / 255f
    }

    private fun applyBrightness(level: Float?) {
        val attributes = window.attributes
        val brightness = level?.coerceIn(0.01f, 1f) ?: hostBrightness
        if (attributes.screenBrightness != brightness) {
            attributes.screenBrightness = brightness
            window.attributes = attributes
        }
    }

    private fun enterVideoPip() {
        if (!supportsPip || inPip || enteringPip) return
        val current = session ?: return
        if (!current.state.value.canEnterPictureInPicture) return
        val params = updatePipParams(
            PipPlayback(current.state.value.playWhenReady, true, current.videoAspectRatio.value),
        )
        enterPictureInPictureMode(params)
    }

    private fun updatePipParams(playback: PipPlayback): PictureInPictureParams {
        val label = if (playback.playWhenReady) "Pause" else "Play"
        val icon = if (playback.playWhenReady) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val intent = Intent(ACTION_PIP_TOGGLE).setPackage(packageName)
        val toggle = PendingIntent.getBroadcast(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(videoPipRatio(playback.aspectRatio))
            .setAutoEnterEnabled(playback.playWhenReady && playback.allowed)
            .setSeamlessResizeEnabled(true)
            .setActions(listOf(RemoteAction(Icon.createWithResource(this, icon), label, label, toggle)))
            .build()
        setPictureInPictureParams(params)
        return params
    }

    companion object {
        const val EXTRA_ITEM_ID = "dev.boy.finboy.player.ITEM_ID"
        const val EXTRA_START_MS = "dev.boy.finboy.player.START_MS"
        const val EXTRA_OWNER = "dev.boy.finboy.player.OWNER"
        const val EXTRA_MEDIA_SOURCE_ID = "dev.boy.finboy.player.MEDIA_SOURCE_ID"
        const val EXTRA_AUDIO_INDEX = "dev.boy.finboy.player.AUDIO_INDEX"
        const val EXTRA_SUBTITLE_INDEX = "dev.boy.finboy.player.SUBTITLE_INDEX"
        const val EXTRA_DOWNLOAD_ID = "dev.boy.finboy.player.DOWNLOAD_ID"
        const val EXTRA_LOCAL_ONLY = "dev.boy.finboy.player.LOCAL_ONLY"
        internal const val SAVED_PLAY_WHEN_READY = "dev.boy.finboy.player.PLAY_WHEN_READY"
        internal const val SAVED_STREAM_QUALITY = "dev.boy.finboy.player.STREAM_QUALITY"
        private const val SAVED_SHEET = "playerSheet"
        private const val SAVED_ORIENTATION = "manualOrientation"
        internal const val ACTION_PIP_TOGGLE = "dev.boy.finboy.player.PIP_TOGGLE"
    }
}

internal data class VideoRequest(
    val itemId: String,
    val positionMs: Long?,
    val startPlaying: Boolean = true,
    val expectedAccountKey: String? = null,
    val selection: VideoTrackSelection? = null,
    val streamQuality: StreamQuality? = null,
)
private data class PipPlayback(val playWhenReady: Boolean, val allowed: Boolean, val aspectRatio: Float?)

internal fun readVideoRequest(intent: Intent, saved: Bundle? = null): VideoRequest? {
    if (saved != null) {
        val restoredId = saved.getString(VideoPlayerActivity.EXTRA_ITEM_ID)?.takeIf(String::isNotBlank) ?: return null
        val owner = saved.getString(VideoPlayerActivity.EXTRA_OWNER)?.takeIf(String::isNotBlank) ?: return null
        return VideoRequest(
            restoredId,
            saved.getLong(VideoPlayerActivity.EXTRA_START_MS, -1).takeIf { it >= 0 },
            saved.getBoolean(VideoPlayerActivity.SAVED_PLAY_WHEN_READY, true),
            owner,
            saved.videoTrackSelection(),
            StreamQuality.entries.firstOrNull { it.name == saved.getString(VideoPlayerActivity.SAVED_STREAM_QUALITY) },
        )
    }
    val id = intent.getStringExtra(VideoPlayerActivity.EXTRA_ITEM_ID) ?: return null
    return VideoRequest(
        id, intent.getLongExtra(VideoPlayerActivity.EXTRA_START_MS, -1).takeIf { it >= 0 },
        expectedAccountKey = intent.getStringExtra(VideoPlayerActivity.EXTRA_OWNER),
        selection = intent.extras?.videoTrackSelection(),
    )
}

internal fun Bundle.putVideoTrackSelection(selection: VideoTrackSelection) {
    selection.mediaSourceId?.let { putString(VideoPlayerActivity.EXTRA_MEDIA_SOURCE_ID, it) }
    selection.audioStreamIndex?.let { putInt(VideoPlayerActivity.EXTRA_AUDIO_INDEX, it) }
    selection.subtitleStreamIndex?.let { putInt(VideoPlayerActivity.EXTRA_SUBTITLE_INDEX, it) }
    selection.downloadId?.let { putString(VideoPlayerActivity.EXTRA_DOWNLOAD_ID, it) }
    if (selection.localOnly) putBoolean(VideoPlayerActivity.EXTRA_LOCAL_ONLY, true)
}

private fun Bundle.videoTrackSelection(): VideoTrackSelection? {
    val source = getString(VideoPlayerActivity.EXTRA_MEDIA_SOURCE_ID)?.takeIf(String::isNotBlank)
    val audio = getInt(VideoPlayerActivity.EXTRA_AUDIO_INDEX, -1).takeIf { it >= 0 }
    val subtitle = getInt(VideoPlayerActivity.EXTRA_SUBTITLE_INDEX, -2).takeIf { it >= -1 }
    val downloadId = getString(VideoPlayerActivity.EXTRA_DOWNLOAD_ID)
    val localOnly = getBoolean(VideoPlayerActivity.EXTRA_LOCAL_ONLY)
    return if (source == null && audio == null && subtitle == null && downloadId == null && !localOnly) null
        else VideoTrackSelection(audio, subtitle, downloadId, localOnly).also { it.mediaSourceId = source }
}

internal fun playerVideoOrientation(aspect: Float?, manual: Int? = null): Int =
    manual ?: if (aspect != null && aspect.isFinite() && aspect >= 1.2f) {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    } else {
        ActivityInfo.SCREEN_ORIENTATION_USER
    }

internal fun rotatedVideoOrientation(orientation: Int, configurationOrientation: Int): Int =
    when (orientation) {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else -> if (configurationOrientation == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

internal fun videoPipRatio(aspect: Float?): Rational {
    val ratio = aspect?.takeIf { it.isFinite() }?.coerceIn(0.42f, 2.38f) ?: (16f / 9)
    return Rational((ratio * 10_000).roundToInt(), 10_000)
}
