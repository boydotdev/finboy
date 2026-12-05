package dev.boy.finboy.app

import android.app.Application
import android.content.Context
import android.os.Build
import dev.boy.finboy.BuildConfig
import dev.boy.finboy.core.api.*
import dev.boy.finboy.core.data.*
import dev.boy.finboy.downloads.engine.EngineDownloadManager
import dev.boy.finboy.player.FinboyPlayback
import dev.boy.finboy.player.PlayerHost
import dev.boy.finboy.requests.JellyseerrRepository
import dev.boy.finboy.update.UpdateActivities
import dev.boy.finboy.update.UpdateRuntime
import java.io.File
import java.util.UUID
import coil.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Feature factories share the account-scoped repositories and may be replaced in tests. */
class AppContainer(
 context: Context,
 downloadFactory: (AppContainer) -> DownloadManager = ::EngineDownloadManager,
 playbackFactory: (AppContainer) -> PlaybackController = { NoOpPlaybackController() },
) {
 val appContext: Context = context.applicationContext
 private val files = appContext.filesDir
 private val deviceId = context.getSharedPreferences("installation", Context.MODE_PRIVATE).let { prefs ->
  prefs.getString("deviceId", null) ?: UUID.randomUUID().toString().also { check(prefs.edit().putString("deviceId", it).commit()) }
 }
 val api = JellyfinApi(identity = ClientIdentity(Build.MODEL, deviceId, BuildConfig.VERSION_NAME))
 val resolver = ServerEndpointResolver(api)
 val imageLoader = ImageLoader.Builder(appContext).okHttpClient(api.httpClient).build()
 val auth = AuthRepository(File(files, "auth.json"), api, resolver)
 val artwork = ArtworkRequests(appContext, api, auth)
 internal val updateRuntime = (appContext as? FinboyApplication)?.updates
  ?: UpdateRuntime(appContext, UpdateActivities())
 val settings = updateRuntime.settings
 val jellyseerrRepository = JellyseerrRepository(files)
 val audioPositions = AudioPositionRepository(File(files, "audio-positions.json"), auth.session)
 val playbackSyncOutbox = PlaybackSyncOutbox(File(files, "playback-outbox.json"), api, auth)
 val library = LibraryRepository(File(files, "library.json"), api, auth, playbackSyncOutbox = playbackSyncOutbox)
 val updateRepository get() = updateRuntime.repository
 // All repositories exist before factories execute; playback can also use the download manager.
 val downloads: DownloadManager = downloadFactory(this)
 val playback: PlaybackController = playbackFactory(this)
 private val endpointRefresh = Mutex()
 private val mutableStartupRoutes = MutableStateFlow<Map<String, AppRoute>>(emptyMap())
 internal val startupRoutes = mutableStartupRoutes.asStateFlow()

 suspend fun refreshSession() {
  auth.session.value?.accountKey?.let { refreshSession(it) }
 }

 internal suspend fun refreshSession(owner: String) {
  endpointRefresh.withLock {
   if (auth.session.value?.accountKey != owner) return
   val resolved = auth.resolveEndpoint()
   if (auth.session.value?.accountKey != owner) return
   val routes = mutableStartupRoutes.value
   if (owner !in routes) {
    val home = if (resolved.route == Route.OFFLINE) {
     // After an account switch, wait for the repository to publish that owner's cached Home.
     combine(auth.session, library.home) { session, snapshot ->
      snapshot.takeIf { it.accountKey == owner || session?.accountKey != owner }
     }.filterNotNull().first()
    } else library.home.value
    if (auth.session.value?.accountKey != owner) return
    val startupRoute = offlineStartupRoute(resolved.route, owner, home, downloads.snapshot.value)
    mutableStartupRoutes.value = routes + (owner to startupRoute)
   }
  }
  if (auth.session.value?.accountKey != owner) return
  playbackSyncOutbox.flushPending()
  if (auth.session.value?.accountKey == owner && auth.routeState.value.route != Route.OFFLINE) library.refreshHome()
 }
}

class FinboyApplication : Application(), PlayerHost {
 private val updateActivities = UpdateActivities()
 internal val updates by lazy { UpdateRuntime(this, updateActivities) }
 private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

 override fun onCreate() {
  super.onCreate()
  registerActivityLifecycleCallbacks(updateActivities)
  updateScope.launch { updates.start(updateScope) }
 }

 val container: AppContainer by lazy {
  AppContainer(this, playbackFactory = { c ->
   FinboyPlayback.create(c.appContext, c.api, c.auth, c.library, c.downloads, c.settings, c.playbackSyncOutbox, c.imageLoader, c.audioPositions)
  }).also(ProcessAppContainer::start)
 }

 override val playbackController: PlaybackController get() = container.playback
}
