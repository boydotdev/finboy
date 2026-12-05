package dev.boy.finboy

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRoute
import dev.boy.finboy.core.api.FixtureServer
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.*
import dev.boy.finboy.requests.DEFAULT_JELLYSEERR_URL
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppContainerTest {
 @Test fun offlineRefreshRetainsPlaybackAndSkipsTheHomeRefreshError() = runBlocking<Unit> {
  val app = ApplicationProvider.getApplicationContext<Application>()
  MockWebServer().use { offline ->
   offline.dispatcher = QueueDispatcher().apply {
    setFailFast(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
   }
   offline.start()
   val auth = FixtureServer.fixture("player-auth.json")
    .replace("https://fixture.invalid", "https://127.0.0.1:${offline.port}")
   app.filesDir.resolve("auth.json").writeText(auth)
   val container = AppContainer(app, downloadFactory = { NoOpDownloadManager() })
   try {
    val owner = requireNotNull(container.auth.session.value).accountKey
    container.playbackSyncOutbox.recordStopped("film", 100, true)
    container.refreshSession()
    assertEquals(Route.OFFLINE, container.auth.routeState.value.route)
    assertEquals(AppRoute.HOME, container.startupRoutes.value[owner])
    assertEquals("film", container.playbackSyncOutbox.pending.value.single().itemId)
    assertNull(container.library.home.value.error)
   } finally {
    container.library.close()
    container.imageLoader.shutdown()
   }
  }
 }

 @Test fun featureFactoriesShareRepositoriesAndPlayerReceivesDownloads() {
  val downloads = NoOpDownloadManager()
  val playback = NoOpPlaybackController()
  var sharedAuth: AuthRepository? = null
  val calls = mutableListOf<String>()
  val container = AppContainer(ApplicationProvider.getApplicationContext(), downloadFactory = {
   calls += "downloads"
   sharedAuth = it.auth
   assertNotNull(it.library)
   assertNotNull(it.playbackSyncOutbox)
   assertEquals(BuildConfig.VERSION_NAME, it.updateRepository.state.value.installedVersionName)
   assertEquals(BuildConfig.VERSION_CODE.toLong(), it.updateRepository.state.value.installedVersionCode)
   assertEquals(DEFAULT_JELLYSEERR_URL, it.jellyseerrRepository.state.value.baseUrl)
   downloads
  }, playbackFactory = {
   calls += "playback"
   assertSame(sharedAuth, it.auth)
   assertSame(downloads, it.downloads)
   playback
  })
  try {
   assertEquals(listOf("downloads", "playback"), calls)
   assertSame(downloads, container.downloads)
   assertSame(playback, container.playback)
   assertNull(container.auth.session.value)
  } finally { container.library.close(); container.imageLoader.shutdown() }
 }

 @Test fun legacySettingsDefaultToAutomaticUpdatesAndCanPersistOptOut() = runBlocking<Unit> {
  val app = ApplicationProvider.getApplicationContext<Application>()
  val file = app.filesDir.resolve("settings.json").apply { writeText("""{"wifiOnly":false}""") }
  val container = AppContainer(app, downloadFactory = { NoOpDownloadManager() })
  try {
   assertFalse(container.settings.settings.value.wifiOnly)
   assertTrue(container.settings.settings.value.autoCheckUpdates)
   container.settings.setAutoCheckUpdates(false)
   assertFalse(SettingsRepository(file).settings.value.autoCheckUpdates)
  } finally { container.library.close(); container.imageLoader.shutdown() }
 }
}
