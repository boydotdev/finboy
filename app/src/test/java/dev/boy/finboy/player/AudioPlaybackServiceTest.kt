package dev.boy.finboy.player

import android.app.Application
import android.os.Bundle
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AudioPlaybackServiceTest {
    @Test fun restoredServiceWithoutAControllerStopsItself() {
        val previous = PlayerRuntime.current
        PlayerRuntime.current = null
        try {
            val service = Robolectric.buildService(AudioPlaybackService::class.java).create()
            assertTrue(shadowOf(service.get()).isStoppedBySelf)
            service.destroy()
        } finally { PlayerRuntime.current = previous }
    }
    @Test fun notificationButtonsMapBackAndForwardSlotsToThirtySecondTransport() {
        val back = AudioSkip.BACK.button()
        val forward = AudioSkip.FORWARD.button()
        assertEquals(CommandButton.ICON_SKIP_BACK_30, back.icon)
        assertEquals(CommandButton.SLOT_BACK, back.slots[0])
        assertEquals(AudioSkip.BACK.command, back.sessionCommand)
        assertEquals(Player.COMMAND_SEEK_BACK, AudioSkip.BACK.playerCommand)
        assertEquals(CommandButton.ICON_SKIP_FORWARD_30, forward.icon)
        assertEquals(CommandButton.SLOT_FORWARD, forward.slots[0])
        assertEquals(AudioSkip.FORWARD.command, forward.sessionCommand)
        assertEquals(Player.COMMAND_SEEK_FORWARD, AudioSkip.FORWARD.playerCommand)
    }
    @Test fun sessionGrantsOnlyIntendedControllersAndOpensTheLauncher() {
        val lifecycle = Robolectric.buildService(AudioPlaybackService::class.java).create()
        val service = lifecycle.get()
        val player = ExoPlayer.Builder(service).build()
        val session = service.createSession(player, DataSourceBitmapLoader.Builder(service).build())
        fun accepted(pkg: String, trusted: Boolean = false, hints: Bundle = Bundle.EMPTY): Boolean {
            val info = MediaSession.ControllerInfo.createTestOnlyControllerInfo(pkg, 1, 2, 1, 1, trusted, hints, true)
            return service.callback.onConnect(session, info).isAccepted
        }
        try {
            assertFalse(accepted("other.fixture"))
            assertTrue(accepted(service.packageName))
            assertTrue(accepted("other.fixture", trusted = true))
            assertTrue(accepted("com.google.android.projection.gearhead"))
            assertTrue(accepted("com.android.car.media"))
            assertTrue(accepted(service.packageName, hints = Bundle().apply {
                putBoolean("androidx.media3.session.MediaNotificationManager", true)
            }))
            val intent = requireNotNull(session.sessionActivity)
            assertTrue(intent.isImmutable)
            assertEquals(service.packageManager.getLaunchIntentForPackage(service.packageName)?.component,
                shadowOf(intent).savedIntent.component)
        } finally { session.release(); player.release(); lifecycle.destroy() }
    }

    @Test fun keepsReadyAndBufferingPlaybackOnTaskRemoval() {
        for (state in listOf(Player.STATE_IDLE, Player.STATE_BUFFERING, Player.STATE_READY, Player.STATE_ENDED)) {
            assertFalse(keepAudioOnTaskRemoved(false, state))
            assertEquals(state == Player.STATE_BUFFERING || state == Player.STATE_READY, keepAudioOnTaskRemoved(true, state))
        }
    }

}
