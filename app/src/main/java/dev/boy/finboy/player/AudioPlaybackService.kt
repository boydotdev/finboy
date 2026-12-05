package dev.boy.finboy.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal enum class AudioSkip(val icon: Int, val slot: Int, val label: String, val playerCommand: Int) {
    BACK(CommandButton.ICON_SKIP_BACK_30, CommandButton.SLOT_BACK, "Back 30 seconds", Player.COMMAND_SEEK_BACK),
    FORWARD(CommandButton.ICON_SKIP_FORWARD_30, CommandButton.SLOT_FORWARD, "Forward 30 seconds", Player.COMMAND_SEEK_FORWARD);

    val command = SessionCommand("dev.boy.finboy.player.SKIP_$name", Bundle.EMPTY)
    fun button() = CommandButton.Builder(icon).setDisplayName(label).setSessionCommand(command).setSlots(slot).build()
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AudioPlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: FinboyPlaybackController? = null
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val playback = PlayerRuntime.current ?: (application as? PlayerHost)?.playbackController as? FinboyPlaybackController
        controller = playback
        if (playback == null) { stopSelf(); return }
        scope.launch {
            playback.servicePlayer.collect { player ->
                if (session?.player !== player) {
                    releaseSession()
                    if (player != null) {
                        session = createSession(player, playback.artworkLoader()).also(::addSession)
                    }
                }
                if (player == null && !playback.audioServiceRequested) stopSelf()
            }
        }
    }

    internal fun createSession(player: Player, artwork: androidx.media3.common.util.BitmapLoader): MediaSession {
        val builder = MediaSession.Builder(this, player).setCallback(callback).setBitmapLoader(artwork)
            .setMediaButtonPreferences(AudioSkip.entries.map { it.button() })
        packageManager.getLaunchIntentForPackage(packageName)?.let { intent ->
            builder.setSessionActivity(PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        return builder.build()
    }
    internal val callback: MediaSession.Callback = object : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val accepted = controller.packageName == packageName || session.isMediaNotificationController(controller) ||
                session.isAutoCompanionController(controller) || session.isAutomotiveController(controller) || controller.isTrusted
            if (!accepted)
                return MediaSession.ConnectionResult.reject()
            val defaults = super.onConnect(session, controller)
            if (!defaults.isAccepted) return defaults
            val commands = defaults.availablePlayerCommands.buildUpon()
                .remove(Player.COMMAND_SEEK_TO_PREVIOUS).remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .remove(Player.COMMAND_SEEK_TO_NEXT).remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS).remove(Player.COMMAND_SET_MEDIA_ITEM).build()
            val available = defaults.availableSessionCommands.buildUpon().apply {
                AudioSkip.entries.forEach { add(it.command) }
            }.build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailablePlayerCommands(commands)
                .setAvailableSessionCommands(available).setMediaButtonPreferences(AudioSkip.entries.map { it.button() }).build()
        }
        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            val skip = AudioSkip.entries.firstOrNull { it.command == customCommand }
                ?: return super.onCustomCommand(session, controller, customCommand, args)
            if (!session.player.isCommandAvailable(skip.playerCommand))
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
            when (skip) {
                AudioSkip.BACK -> session.player.seekBack()
                AudioSkip.FORWARD -> session.player.seekForward()
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        controller?.checkpointAudio(player)
        if (!keepAudioOnTaskRemoved(player?.playWhenReady == true, player?.playbackState ?: Player.STATE_IDLE)) {
            controller?.stopAudio()
            stopSelf()
        }
    }
    private fun releaseSession() {
        session?.let { removeSession(it); it.release() }
        session = null
    }
    override fun onDestroy() {
        controller?.checkpointAudio(session?.player)
        scope.cancel()
        releaseSession()
        super.onDestroy()
    }
}

internal fun keepAudioOnTaskRemoved(playWhenReady: Boolean, state: Int) =
    playWhenReady && (state == Player.STATE_READY || state == Player.STATE_BUFFERING)
