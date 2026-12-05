package dev.boy.finboy.downloads.engine

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.DelegatingWorkerFactory
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.DownloadEntry
import dev.boy.finboy.core.data.DownloadRequest
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DownloadWorkerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun unreachableRoutePersistsRetryReasonOnOwnersQueueHeadBeforeDrain() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        MockWebServer().use { offline ->
            offline.dispatcher = QueueDispatcher().apply {
                setFailFast(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
            }
            offline.start()
            app.filesDir.resolve("auth.json").writeText(FixtureServer.fixture("player-auth.json")
                .replace("https://fixture.invalid", "https://127.0.0.1:${offline.port}"))
            val store = DownloadStore(temporary.root)
            fun row(id: String, userId: String, reason: String? = null) = DownloadEntry(id,
                DownloadRequest(MediaItem(id = id, type = "Movie"), serverId = "fixture-server", userId = userId),
                lastRetryReason = reason)
            val foreign = row("foreign", "second-user")
            val head = row("head", "fixture-user", "Previous retry")
            val next = row("next", "fixture-user")
            store.write(listOf(foreign, head, next))
            val container = AppContainer(app, downloadFactory = { graph ->
                EngineDownloadManager(store, graph.auth.session, graph.settings.settings, graph.playbackSyncOutbox.pending,
                    transfer = { _, _, _ -> error("An unreachable route should stop the worker before drain") },
                    schedule = { _, _ -> }, observeItem = { emptyFlow() })
            })
            val engine = container.downloads as EngineDownloadManager
            try {
                val executor = Executor { it.run() }
                val parameters = WorkerParameters(UUID.randomUUID(), Data.EMPTY, emptyList(),
                    WorkerParameters.RuntimeExtras(), 0, 0, executor, EmptyCoroutineContext,
                    WorkManagerTaskExecutor(executor), DelegatingWorkerFactory(),
                    { _, _, _ -> error("Unexpected progress") }, { _, _, _ -> error("Unexpected foreground work") })

                assertEquals(Result.retry(), DownloadWorker(app, parameters).runQueue(container))

                val reason = "Server unreachable — retrying automatically"
                assertEquals(Route.OFFLINE, container.auth.routeState.value.route)
                assertEquals(listOf(head.copy(lastRetryReason = reason), next), engine.snapshot.value.queued)
                assertEquals(listOf(foreign, head.copy(lastRetryReason = reason), next), store.recover())
                assertNull(engine.snapshot.value.preparingDownloadId)
            } finally {
                engine.close()
                container.library.close()
                container.imageLoader.shutdown()
            }
        }
    }
}
