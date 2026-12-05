package dev.boy.finboy.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import coil.ImageLoader
import coil.request.ImageRequest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.MediaHttpRequest
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

interface PlayerHost { val playbackController: PlaybackController }

object PlayerRuntime {
    internal var videoSessionOpenerForTest: ((VideoRequest) -> VideoSessionHandle?)? = null
    @Volatile var current: FinboyPlaybackController? = null
}

object FinboyPlayback {
    fun create(context: Context, api: JellyfinApi, auth: AuthRepository, library: LibraryRepository,
        downloads: DownloadManager, settings: SettingsRepository, playbackSyncOutbox: PlaybackSyncOutbox,
        imageLoader: ImageLoader? = null, audioPositions: AudioPositionRepository? = null): FinboyPlaybackController = FinboyPlaybackController(context.applicationContext,
            api, auth, library, downloads, settings, playbackSyncOutbox, imageLoader, audioPositions = audioPositions)
}

class FinboyPlaybackController internal constructor(
    private val context: Context, private val api: JellyfinApi, private val auth: AuthRepository,
    private val library: LibraryRepository, private val downloads: DownloadManager, private val settings: SettingsRepository,
    private val outbox: PlaybackSyncOutbox, val imageLoader: ImageLoader?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    audioPositions: AudioPositionRepository? = null,
    elapsedTime: () -> Long = SystemClock::elapsedRealtime,
    private val engineFactory: (MediaSourceBuilder, Boolean) -> PlayerEngine = { sources, audio -> ExoPlayerEngine(context, sources, audio) },
) : PlaybackController, AudioTransport {
    private val errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    override val playbackErrors = errors.asSharedFlow()
    internal val appearanceSettings get() = settings.settings
    private val reports = ReportQueue(scope, io) { errors.tryEmit("Playback progress couldn't be saved.") }
    private val sources = MediaSourceBuilder { owner, mediaRequest -> repository(owner).callFactory(mediaRequest) }
    private val audio = AudioPlayback(scope, { engineFactory(sources, true) }, System::currentTimeMillis,
        { start ->
            val intent = Intent(context, AudioPlaybackService::class.java)
            if (start) context.startService(intent) else context.stopService(intent)
        }, { errors.tryEmit(it) }, auth.session, audioPositions, elapsedTime)
    internal val servicePlayer get() = audio.servicePlayer
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal fun artworkLoader(): DataSourceBitmapLoader {
        val p = audio.activePlan
        val data = if (p == null || p.isOffline) FileDataSource.Factory()
            else OkHttpDataSource.Factory(repository(p.accountKey).callFactory(MediaHttpRequest.BASE))
        return DataSourceBitmapLoader.Builder(context).setDataSourceFactory(data).setMaximumOutputDimension(512).build()
    }
    internal val audioServiceRequested get() = audio.serviceStarted
    private var video: VideoPlayerSession? = null

    private val covers = ArtworkRequests(context, api, auth)

    internal fun artworkRequest(current: AudioNowPlaying): ImageRequest? {
        val owner = audio.owner?.takeIf { it == auth.session.value?.accountKey } ?: return null
        if (audio.nowPlayingAudio.value?.item !== current.item) return null
        val uri = current.artworkUri
        if (uri?.startsWith("file:") == true) return artworkRequest(context, uri)
        return current.item.primaryArtwork()?.let { covers.request(owner, it, 600) }
            ?.newBuilder()?.crossfade(false)?.build()
    }

    fun artworkRequest(context: Context, uri: String): ImageRequest {
        val request = ImageRequest.Builder(context)
        if (uri.startsWith("file:")) return request.data(uri).build()
        val url = uri.toHttpUrlOrNull() ?: return request.build()
        val owner = audio.owner
        val credentials = owner?.let(auth::credentialsFor)
        if (credentials != null && owner == audio.owner && owner == auth.session.value?.accountKey) {
            val authorized = bestEffort(null) { api.authorizeMediaRequest(credentials, Request.Builder().url(url).build()) }
            if (authorized != null) {
                request.data(authorized.url.toString())
                    .setHeader("Authorization", requireNotNull(authorized.header("Authorization")))
            }
        }
        return request.build()
    }

    override val nowPlayingAudio = audio.nowPlayingAudio
    override val audioBuffering = audio.audioBuffering

    init {
        PlayerRuntime.current = this
        scope.launch {
            auth.session.collect {
                val owner = auth.session.value?.accountKey
                if (audio.owner != null && audio.owner != owner) audio.stopAudio()
                video?.takeIf { it.accountKey != owner }?.requestClose()
            }
        }
    }

    private fun repository(key: String) = JellyfinPlayerRepository(key, api, auth, library)
    private inner class Binding {
        val recorder = if (auth.session.value == null) null else bestEffort(null) { outbox.bindToCurrentAccount() }
        val repo = repository(recorder?.accountKey.orEmpty())
        val resolver = PlaybackSourceResolver(repo, downloads, io, ownerActive = repo::ownerActive,
            localProgress = { repo.localProgress(it, outbox) }, supportsDecoding = ::hasPlatformDecoder)
        fun reporter(plan: PlaybackPlan) = PlaybackReporter(plan, repo, requireNotNull(recorder), reports,
            { outbox.pending.value.any { it.accountKey == recorder.accountKey && it.terminalStatusCode == null } },
            outbox::flushPending, library::updateLocalProgress, SystemClock::elapsedRealtime)
    }
    override fun openVideo(itemId: String, startPositionMs: Long?) = openVideo(itemId, startPositionMs, null)

    override fun openVideo(itemId: String, startPositionMs: Long?, selection: VideoTrackSelection?) {
        val owner = auth.session.value?.accountKey ?: return
        scope.launch {
            if (owner != auth.session.value?.accountKey) return@launch
            audio.stopAudio()
            video?.requestClose()
            val intent = Intent(context, VideoPlayerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(VideoPlayerActivity.EXTRA_ITEM_ID, itemId)
                .putExtra(VideoPlayerActivity.EXTRA_OWNER, owner)
                .putExtra(VideoPlayerActivity.EXTRA_START_MS, startPositionMs ?: -1L)
            if (selection != null) intent.putExtras(Bundle().apply { putVideoTrackSelection(selection) })
            context.startActivity(intent)
        }
    }
    fun openVideoSession(itemId: String, startPositionMs: Long?, startPlaying: Boolean = true,
        expectedAccountKey: String? = null, selection: VideoTrackSelection? = null): VideoSessionHandle? =
        openVideoSession(itemId, startPositionMs, startPlaying, expectedAccountKey, selection, streamQuality = null)

    internal fun openVideoSession(itemId: String, startPositionMs: Long?, startPlaying: Boolean,
        expectedAccountKey: String?, selection: VideoTrackSelection?, streamQuality: StreamQuality?): VideoSessionHandle? {
        val b = Binding()
        val owner = b.recorder?.accountKey ?: return null
        if (!b.repo.ownerActive() || expectedAccountKey != null && expectedAccountKey != owner) return null
        audio.stopAudio()
        video?.requestClose()
        return VideoPlayerSession(itemId, startPositionMs, engineFactory(sources, false), b.resolver, b.repo,
            NextEpisodeResolver(b.repo, downloads, io), b::reporter, settings, MusicVolume(context), SystemClock::elapsedRealtime,
            startPlaying = startPlaying, selection = selection, streamQuality = streamQuality,
            onClosed = { if (video === it) video = null }).also { video = it }
    }
    override fun playAudio(itemId: String) = playAudio(itemId, null)

    override fun playAudio(itemId: String, startPositionMs: Long?) {
        val owner = auth.session.value?.accountKey ?: return
        scope.launch {
            if (owner != auth.session.value?.accountKey) return@launch
            if (startPositionMs == null && audio.keepPlaying(owner, itemId)) return@launch
            val b = Binding()
            if (b.recorder?.accountKey != owner || !b.repo.ownerActive()) return@launch
            video?.requestClose()
            audio.play({ b.resolver.resolve(itemId) }, owner, b.repo::ownerActive, startPositionMs, itemId, b::reporter)
        }
    }
    internal suspend fun audioQueue(current: AudioNowPlaying): List<MediaItem> {
        val item = current.item
        val album = item.albumId ?: return listOf(item)
        val owner = audio.owner ?: return listOf(item)
        val repo = repository(owner)
        val tracks = if (repo.isOnline()) {
            bestEffort(emptyList()) {
                library.browseLibrary(BrowseQuery(parentId = album, includeItemTypes = listOf("Audio"), limit = 1000)).items
            }
        } else {
            downloads.snapshot.value.completed.map { it.item }
                .filter { it.albumId == album && downloads.localPlayableFor(it.id) != null }
        }
        if (!repo.ownerActive() || audio.owner != owner) return listOf(item)
        return (listOf(item) + tracks).filter { it.isAudio }.distinctBy { it.id }.sortedWith(
            compareBy<MediaItem> { it.parentIndexNumber ?: 0 }.thenBy { it.indexNumber ?: Int.MAX_VALUE }.thenBy { it.name },
        )
    }

    override fun toggleAudioPlayPause() { scope.launch { audio.toggleAudioPlayPause() } }
    internal fun checkpointAudio(player: Player?) {
        if (player != null && audio.servicePlayer.value === player) audio.checkpoint()
    }
    override fun stopAudio() { scope.launch { audio.stopAudio() } }
    override fun seekAudioBy(deltaMs: Long) { scope.launch { audio.seekAudioBy(deltaMs) } }
    override fun seekAudioTo(positionMs: Long) { scope.launch { audio.seekAudioTo(positionMs) } }
    override fun setSleepTimer(minutes: Int?) { scope.launch { audio.setSleepTimer(minutes) } }
}
