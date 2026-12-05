package dev.boy.finboy.player

import dev.boy.finboy.core.api.*
import dev.boy.finboy.core.data.AuthRepository
import dev.boy.finboy.core.data.LibraryRepository
import kotlinx.coroutines.CancellationException
import dev.boy.finboy.core.data.PlaybackSyncOutbox
import dev.boy.finboy.core.data.primaryArtwork
import dev.boy.finboy.core.data.validatedPlaySessionId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call

internal interface PlayerRepository {
    val accountKey: String
    val baseUrl: String?
    fun ownerActive(): Boolean
    fun isOnline(): Boolean
    suspend fun item(itemId: String): MediaItem
    suspend fun playbackInfo(itemId: String, request: PlaybackInfoRequest): PlaybackInfo
    suspend fun mediaSegments(itemId: String): List<MediaSegment>
    suspend fun trickplayTile(itemId: String, width: Int, index: Int, sourceId: String?): ByteArray?
    suspend fun seasonEpisodes(seriesId: String, seasonId: String): List<MediaItem>
    suspend fun seriesSeasons(seriesId: String): List<MediaItem>
    suspend fun reportStart(report: PlaybackReport): Boolean
    suspend fun reportProgress(report: PlaybackReport): Boolean
    suspend fun reportStopped(report: PlaybackReport): Boolean
    suspend fun stopEncoding(playSessionId: String)
    fun callFactory(mediaRequest: MediaHttpRequest): Call.Factory
    fun stream(item: MediaItem, sourceId: String?, session: String?): String
    fun resolveUrl(path: String): String
    fun subtitle(itemId: String, source: String, index: Int): String
    fun audioFallback(itemId: String): String
    fun artwork(item: MediaItem): String?
}

internal inline fun <T> bestEffort(fallback: T, block: () -> T): T = try { block() }
catch (e: CancellationException) { throw e }
catch (_: Exception) { fallback }

internal class JellyfinPlayerRepository(
    override val accountKey: String, private val api: JellyfinApi,
    private val auth: AuthRepository, private val library: LibraryRepository,
) : PlayerRepository {
    private fun credentials() = auth.credentialsFor(accountKey) ?: throw PlaybackUnavailableException(OFFLINE_MESSAGE)
    override val baseUrl get() = auth.credentialsFor(accountKey)?.baseUrl
    override fun ownerActive() = auth.session.value?.accountKey == accountKey
    override fun isOnline() = auth.routeState.value.route != Route.OFFLINE && auth.credentialsFor(accountKey) != null
    private suspend fun <T> forOwner(block: suspend () -> T): T {
        if (!ownerActive()) throw PlaybackUnavailableException(OFFLINE_MESSAGE)
        return block().also { if (!ownerActive()) throw PlaybackUnavailableException(OFFLINE_MESSAGE) }
    }
    suspend fun localProgress(item: MediaItem, outbox: PlaybackSyncOutbox): MediaItem {
        if (!ownerActive()) throw PlaybackUnavailableException(OFFLINE_MESSAGE)
        val cached = withTimeoutOrNull(250L) { library.observeItem(item.id).first() }
        if (!ownerActive()) throw PlaybackUnavailableException(OFFLINE_MESSAGE)
        return (cached?.let { item.copy(userData = it.userData) } ?: item).withPendingProgress(accountKey, outbox.pending.value)
    }
    override suspend fun item(itemId: String) = forOwner { library.itemDetail(itemId) }
    override suspend fun playbackInfo(itemId: String, request: PlaybackInfoRequest) = api.playbackInfo(credentials(), itemId, request)
    override suspend fun mediaSegments(itemId: String) = bestEffort(emptyList()) {
        api.mediaSegments(credentials(), itemId).items.filter { it.itemId == null || it.itemId == itemId }
    }
    override suspend fun trickplayTile(itemId: String, width: Int, index: Int, sourceId: String?): ByteArray? = withContext(Dispatchers.IO) {
        bestEffort(null) {
            val c = credentials()
            val tile = api.trickplayTileUrl(c, itemId, width, index).newBuilder().apply {
                if (sourceId != null && sourceId != itemId) addQueryParameter("MediaSourceId", sourceId)
            }.build()
            val request = api.mediaRequest(c, tile.toString())
            api.httpClient.newCall(request).execute().use { if (it.isSuccessful) it.body?.bytes() else null }
        }
    }
    override suspend fun seasonEpisodes(seriesId: String, seasonId: String) = forOwner { library.seasonEpisodes(seriesId, seasonId) }
    override suspend fun seriesSeasons(seriesId: String) = forOwner { library.seriesSeasons(seriesId) }
    override suspend fun reportStart(report: PlaybackReport) = bestEffort(false) { api.reportPlaying(credentials(), report); true }
    override suspend fun reportProgress(report: PlaybackReport) = bestEffort(false) { api.reportProgress(credentials(), report); true }
    override suspend fun reportStopped(report: PlaybackReport) = bestEffort(false) { api.reportStopped(credentials(), report); true }
    override suspend fun stopEncoding(playSessionId: String) = bestEffort(Unit) {
        val c = credentials()
        val id = validatedPlaySessionId(playSessionId, c.accessToken) ?: return@bestEffort
        api.stopEncoding(c, id)
    }
    override fun callFactory(mediaRequest: MediaHttpRequest) = AuthorizedMediaCallFactory(api, mediaRequest) {
        auth.credentialsFor(accountKey)
    }
    override fun stream(item: MediaItem, sourceId: String?, session: String?) = api.url(credentials().baseUrl,
        "${if (item.isAudio) "Audio" else "Videos"}/${item.id}/stream", mapOf("Static" to "true", "MediaSourceId" to sourceId,
            "PlaySessionId" to session, "DeviceId" to api.identity.deviceId)).toString()
    override fun resolveUrl(path: String) = api.resolveMediaUrl(credentials(), path).toString()
    override fun subtitle(itemId: String, source: String, index: Int) = api.subtitleUrl(credentials(), itemId, source, index).toString()
    override fun audioFallback(itemId: String) = api.audioStreamUrl(credentials(), itemId, 160_000).toString()
    override fun artwork(item: MediaItem): String? {
        val base = baseUrl ?: return null
        if (item.isAudio) {
            return item.primaryArtwork()?.let { api.imageUrl(base, it.itemId, it.imageType, it.tag) }
        }
        val (id, tag) = listOf(item.id to item.imageTags["Primary"], item.albumId to item.albumPrimaryImageTag,
            item.seriesId to item.seriesPrimaryImageTag).firstOrNull { !it.first.isNullOrBlank() && !it.second.isNullOrBlank() }
            ?: return null
        return api.imageUrl(base, requireNotNull(id), tag = tag)
    }
}
