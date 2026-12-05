package dev.boy.finboy.player

import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import dev.boy.finboy.app.ProcessAppContainer
import dev.boy.finboy.browse.BrowseArtworkEnv
import dev.boy.finboy.browse.LocalBrowseArtwork
import dev.boy.finboy.browse.rememberBrowseArtworkEnv
import dev.boy.finboy.core.ui.jelly.JellyField
import dev.boy.finboy.core.ui.jelly.LocalJellyField
import dev.boy.finboy.core.ui.jelly.rememberJellyField

@Composable
fun VideoPlayerScreen(session: VideoSessionHandle, onExit: () -> Unit) =
    VideoPlayerScreen(session, hideChromeForPip = false, onExit = onExit)

@OptIn(UnstableApi::class)
@Composable
internal fun VideoPlayerScreen(session: VideoSessionHandle, hideChromeForPip: Boolean, onExit: () -> Unit) {
    val state by session.state.collectAsStateWithLifecycle()
    val player by session.player.collectAsStateWithLifecycle()
    val zoomScale by session.zoomScale.collectAsStateWithLifecycle()
    val exit by rememberUpdatedState(onExit)
    val hideChrome = state.isInPictureInPicture || hideChromeForPip
    val resizeMode = if (state.isInPictureInPicture) ZoomMode.FIT else state.zoomMode
    val surfaceScale = if (resizeMode == ZoomMode.ZOOM) zoomScale else 1f
    val keepScreenOn = state.playWhenReady
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val subtitleClearance = if (!hideChrome && state.controlsVisible && !state.controlsLocked && !state.isLoading && state.error == null) {
        if (largeText) 116.dp else 104.dp
    } else 0.dp
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(session, accessibility) {
        session.onControlsTimeout(accessibility?.calculateRecommendedTimeoutMillis(
            3_500, containsIcons = true, containsText = true, containsControls = true,
        ) ?: 3_500)
    }
    val context = LocalContext.current
    val supportsPip = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }
    val actions = remember(session, context) {
        val castIntent = Intent(Settings.ACTION_CAST_SETTINGS)
        session.actions.copy(
            onBack = {
                session.actions.onBack()
                exit()
            },
            onCast = session.actions.onCast ?: {
                val opened = bestEffort(false) {
                    context.startActivity(castIntent)
                    true
                }
                if (!opened) Toast.makeText(context, "Cast is unavailable on this device", Toast.LENGTH_SHORT).show()
            },
        )
    }

    BackHandler(enabled = !hideChrome && state.controlsLocked, onBack = actions.onToggleLock)
    BackHandler(enabled = !hideChrome && state.sheet != PlayerSheet.NONE, onBack = actions.onDismissSheet)
    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { session.onViewport(it.width, it.height) }) {
        AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    useController = false
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setEnableComposeSurfaceSyncWorkaround(true)
                    subtitleView?.visibility = View.GONE
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = { view ->
                view.player = null
                view.keepScreenOn = false
            },
            update = { view ->
                if (view.player !== player) view.player = player
                view.resizeMode = if (resizeMode == ZoomMode.FIT) AspectRatioFrameLayout.RESIZE_MODE_FIT
                    else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                view.videoSurfaceView?.let {
                    it.scaleX = surfaceScale
                    it.scaleY = surfaceScale
                }
                view.keepScreenOn = keepScreenOn
            },
        )
        PlayerSubtitleOverlay(player, state.subtitleScale, subtitleClearance)
        if (!hideChrome) {
            PlayerGestureLayer(
                enabled = state.sheet == PlayerSheet.NONE && state.error == null && !state.isLoading,
                controlsVisible = state.controlsVisible, onGesture = session::onGesture, modifier = Modifier.fillMaxSize(),
                onToggleControls = actions.onToggleControls,
            )
            // Use the playback owner's artwork cache across online and downloaded episodes.
            val container = ProcessAppContainer.current
            val accountKey = if (state.nextUp != null && container != null) {
                remember(session) { session.restoreState().accountKey }
            } else null
            val nextArtwork = if (accountKey != null && container != null) {
                val downloads by container.downloads.snapshot.collectAsStateWithLifecycle()
                rememberBrowseArtworkEnv(container, accountKey, downloads)
            } else BrowseArtworkEnv()
            val field = if (state.hasVisibleJellyChrome) rememberJellyField()
                else remember { JellyField.fixed() }
            CompositionLocalProvider(LocalBrowseArtwork provides nextArtwork, LocalJellyField provides field) {
                VideoHudContent(
                    state.copy(canEnterPictureInPicture = state.canEnterPictureInPicture && supportsPip),
                    actions, Modifier.windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.captionBar)),
                )
                PlayerSheetHost(state, actions)
            }
        }
    }
}

private val VideoHudState.hasVisibleJellyChrome: Boolean
    get() = controlsVisible || isLoading || error != null || sheet != PlayerSheet.NONE ||
        nextUp != null || scrub != null || gesture != null || skipPrompt != null

@OptIn(UnstableApi::class)
@Composable
internal fun PlayerSubtitleOverlay(player: Player?, scale: Float, bottomClearance: Dp) {
    if (player == null) return
    var cues by remember(player) { mutableStateOf<List<Cue>>(emptyList()) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) {
                cues = cueGroup.cues
            }
        }
        player.addListener(listener)
        if (player.isCommandAvailable(Player.COMMAND_GET_TEXT)) cues = player.currentCues.cues
        onDispose { player.removeListener(listener) }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { SubtitleView(it).apply {
                setUserDefaultStyle()
            } },
            modifier = Modifier.fillMaxSize().padding(bottom = bottomClearance.coerceAtMost(maxHeight / 3)),
            update = { view ->
                view.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale)
                view.setCues(cues)
            },
        )
    }
}
