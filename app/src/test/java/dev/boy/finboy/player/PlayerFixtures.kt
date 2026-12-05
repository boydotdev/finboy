package dev.boy.finboy.player

import dev.boy.finboy.core.api.*
import dev.boy.finboy.core.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.Closeable
import java.io.IOException
import okhttp3.OkHttpClient

internal class PlayerGraph(val root: File, val server: FixtureServer) : Closeable {
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        if (chain.request().url.host != server.server.url("/").host) throw IOException("Fixture origin required")
        chain.proceed(chain.request())
    }.build()
    val api = JellyfinApi(client, ClientIdentity("Test", "player-device", "1"))
    private val authFile = File(root, "auth").apply {
        if (!exists()) writeText(FixtureServer.fixture("player-auth.json"))
    }
    val auth = AuthRepository(authFile, api, ServerEndpointResolver(api))
    val outbox = PlaybackSyncOutbox(File(root, "outbox"), api, auth)
    val library = LibraryRepository(File(root, "library"), api, auth, playbackSyncOutbox = outbox)
    val downloads = TestDownloads()
    fun repo(owner: String = auth.session.value?.accountKey ?: "offline") = JellyfinPlayerRepository(owner, api, auth, library)
    /** Restore real saved accounts. Discovery has its own 1200 ms wall-clock tests in foundation.
     * Publish an already verified loopback route here so machine load cannot change the player fixture.
     * N4 cannot add a route-injection hook to the foundation repository. */
    suspend fun connect(userId: String = "fixture-user") = withContext(Dispatchers.IO) {
        val owner = "fixture-server:$userId"
        if (auth.session.value?.accountKey != owner) auth.switchAccount(owner)
        val publish = AuthRepository::class.java.getDeclaredMethod("publishRoute", RouteState::class.java)
        publish.isAccessible = true
        publish.invoke(auth, RouteState(Route.DIRECT, server.url, "fixture-server"))
        check(auth.credentialsFor(owner)?.baseUrl == server.url)
    }
    override fun close() { library.close() }
}
internal class TestDownloads : DownloadManager by NoOpDownloadManager() {
    override val snapshot = MutableStateFlow(DownloadSnapshot())
    val media = mutableMapOf<String, LocalPlayableMedia>()
    var beforePlaybackLookup: suspend (String) -> Unit = {}
    override fun localPlayableFor(itemId: String) = media[itemId]
    override suspend fun localPlayableForPlayback(itemId: String): LocalPlayableMedia? {
        beforePlaybackLookup(itemId)
        return localPlayableFor(itemId)
    }
    override fun localPlayableByDownloadId(downloadId: String) = snapshot.value.completed
        .lastOrNull { it.id == downloadId }?.localMedia?.copy(downloadId = downloadId)
    fun add(item: MediaItem, file: File, subs: List<LocalSubtitle> = emptyList()) {
        val local = LocalPlayableMedia(item.id, "fixture-server", file.toURI().toString(), item, subs)
        media[item.id] = local
        val entry = DownloadEntry(item.id, DownloadRequest(item), DownloadStatus.COMPLETED, localMedia = local)
        snapshot.value = DownloadSnapshot(snapshot.value.entries + entry)
    }
}
internal val movie = MediaItem("movie-1", "A fixture", type = "Movie", runTimeTicks = 1_000_000_000)
internal fun episode(id: String, season: Int, number: Int) = movie.copy(id = id, type = "Episode", name = "Episode $number",
    seriesId = "series", seasonId = "s$season", parentIndexNumber = season, indexNumber = number)

