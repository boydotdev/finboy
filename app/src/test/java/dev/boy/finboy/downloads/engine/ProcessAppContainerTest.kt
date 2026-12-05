package dev.boy.finboy.downloads.engine

import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import dev.boy.finboy.app.FinboyApplication
import dev.boy.finboy.app.ProcessAppContainer
import dev.boy.finboy.player.FinboyPlaybackController
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = FinboyApplication::class)
class ProcessAppContainerTest {
    @Test fun activityAndBackgroundContextsUseTheApplicationGraph() = runBlocking {
        val application = ApplicationProvider.getApplicationContext<FinboyApplication>()
        val fromActivity = async { ProcessAppContainer.get(ContextWrapper(application)) }
        val fromWorker = async { ProcessAppContainer.get(application) }

        val container = fromWorker.await()
        assertSame(container, fromActivity.await())
        assertSame(container, application.container)
        assertSame(container.playback, application.playbackController)
        assertTrue(container.playback is FinboyPlaybackController)
        assertTrue(container.downloads is EngineDownloadManager)
    }
}
