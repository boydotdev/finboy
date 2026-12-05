package dev.boy.finboy.browse

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.app.AppRouteActions
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.LocalPlayableMedia
import dev.boy.finboy.core.data.VideoTrackSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun ItemDetailScreen(
    container: AppContainer,
    itemId: String,
    actions: AppRouteActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session by container.auth.session.collectAsStateWithLifecycle()
    val accountKey = session?.accountKey ?: return
    key(accountKey, itemId) {
        BrowseDownloadHost(container) { downloads ->
            ItemDetailAdapter(container, accountKey, itemId, BrowseActions(actions, downloads), onBack, modifier)
        }
    }
}

@Composable
private fun ItemDetailAdapter(
    container: AppContainer,
    accountKey: String,
    itemId: String,
    actions: BrowseActions,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    val library = container.library
    val route by container.auth.routeState.collectAsStateWithLifecycle()
    val snapshot by container.downloads.snapshot.collectAsStateWithLifecycle()
    val positions by container.audioPositions.positions.collectAsStateWithLifecycle()
    val audioPosition = positions[itemId]
    val offline = route.route == Route.OFFLINE
    val scope = rememberCoroutineScope()

    var retry by remember { mutableIntStateOf(0) }
    var cached by remember { mutableStateOf<MediaItem?>(null) }
    var fetched by remember { mutableStateOf<MediaItem?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var edits by remember { mutableStateOf(DetailUserEdits()) }

    val matchingEntries = remember(snapshot) { snapshot.entries.filter { it.item.id == itemId } }
    val completedEntries = remember(matchingEntries) { matchingEntries.filter { it.status == DownloadStatus.COMPLETED } }
    val localLookup by produceState<Result<LocalPlayableMedia?>?>(initialValue = null, completedEntries, route, retry) {
        value = detailRead(container, accountKey) { container.downloads.localPlayableFor(itemId) }
    }
    val localMedia = localLookup?.getOrNull()
    val entryItem = completedEntries.maxByOrNull { it.createdAtMillis }?.item
        ?: matchingEntries.filter { it.status != DownloadStatus.CANCELED }.maxByOrNull { it.createdAtMillis }?.item

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(library, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            library.observeItem(itemId).flowOn(Dispatchers.Default).collect { observed ->
                if (container.auth.session.value?.accountKey == accountKey) {
                    cached = observed
                    edits = edits.observe(observed)
                }
            }
        }
    }
    LaunchedEffect(route, retry) {
        isLoading = true
        error = null
        detailRead(container, accountKey) { library.itemDetail(itemId) }
            .onSuccess { fetched = it }
            .onFailure {
                error = if (offline) "This item hasn’t been saved on this device." else "Couldn’t load this item."
            }
        isLoading = false
    }

    val item = (cached ?: fetched ?: localMedia?.item ?: entryItem ?: audioPosition?.item)?.let(edits::applyTo)
    val series = item?.detailVariant() == DetailVariant.SERIES
    val standaloneSeason = item?.takeIf { it.type.equals("Season", ignoreCase = true) }
    val episodeSeriesId = if (series) itemId else standaloneSeason?.seriesId?.takeIf { it.isNotBlank() }
        ?: standaloneSeason?.parentId?.takeIf { it.isNotBlank() }
    var seasons by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var seasonsError by remember { mutableStateOf<String?>(null) }
    var isLoadingSeasons by remember { mutableStateOf(true) }
    var episodeErrors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var episodesBySeason by remember { mutableStateOf<Map<String, List<MediaItem>>>(emptyMap()) }
    var resumeCount by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner, episodeSeriesId) {
        var paused = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) paused = true
            if (event == Lifecycle.Event.ON_RESUME && paused) {
                paused = false
                resumeCount++
            }
        }
        val lifecycle = lifecycleOwner.lifecycle
        if (episodeSeriesId != null) lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var loadedSeasonIds by remember(route, retry, resumeCount) { mutableStateOf<Set<String>>(emptySet()) }
    var selectedSeason by rememberSaveable { mutableStateOf<String?>(null) }
    var similar by remember { mutableStateOf<List<MediaItem>>(emptyList()) }

    LaunchedEffect(series, route, retry, resumeCount) {
        if (!series) return@LaunchedEffect
        isLoadingSeasons = true
        seasonsError = null
        detailRead(container, accountKey) { library.seriesSeasons(itemId) }
            .onSuccess { seasons = orderedSeasons(it) }
            .onFailure { seasonsError = if (offline) "Seasons aren’t saved on this device." else "Couldn’t load seasons." }
        isLoadingSeasons = false
    }
    val episodeReads = remember(route, retry, resumeCount) { Mutex() }
    suspend fun loadEpisodes(seasonId: String): Result<List<MediaItem>> = episodeReads.withLock {
        if (seasonId in loadedSeasonIds) return@withLock Result.success(episodesBySeason.getValue(seasonId))
        episodeErrors = episodeErrors - seasonId
        detailRead(container, accountKey) { orderedEpisodes(library.seasonEpisodes(requireNotNull(episodeSeriesId), seasonId)) }
            .onSuccess {
                episodesBySeason = episodesBySeason + (seasonId to it)
                loadedSeasonIds = loadedSeasonIds + seasonId
            }
            .onFailure {
                val issue = if (offline) "Episodes aren’t saved on this device." else "Couldn’t load episodes."
                episodeErrors = episodeErrors + (seasonId to issue)
            }
    }
    LaunchedEffect(standaloneSeason?.id, episodeSeriesId, route, retry, resumeCount) {
        if (standaloneSeason != null && episodeSeriesId != null) loadEpisodes(standaloneSeason.id)
    }
    // Season pages populate the item cache during revalidation. Observe watch state without issuing another fetch.
    for (seasonId in loadedSeasonIds) key(seasonId) {
        val ids = episodesBySeason.getValue(seasonId).map { it.id }
        LaunchedEffect(ids, lifecycleOwner) {
            if (ids.isEmpty()) return@LaunchedEffect
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val updates = ids.map { id -> library.observeItem(id).map { it?.userData }.distinctUntilChanged() }
                combine(updates) { it.toList() }.flowOn(Dispatchers.Default).collect { data ->
                    if (container.auth.session.value?.accountKey != accountKey) return@collect
                    val rows = episodesBySeason[seasonId].orEmpty()
                    if (rows.map { it.id } == ids) {
                        val latest = rows.mapIndexed { i, row -> data[i]?.let { row.copy(userData = it) } ?: row }
                        if (latest != rows) episodesBySeason = episodesBySeason + (seasonId to latest)
                    }
                }
            }
        }
    }
    val nextSeason = seasons.firstOrNull { nextUnwatchedEpisode(episodesBySeason[it.id].orEmpty()) != null }?.id
    LaunchedEffect(series, seasons, selectedSeason, route, retry, resumeCount, nextSeason) {
        if (!series) return@LaunchedEffect
        // Resolve the selected tab first, then read earlier seasons until the next episode is known.
        val selected = selectedSeason?.takeIf { id -> seasons.any { it.id == id } }
        val selectedResult = selected?.let { loadEpisodes(it) }
        for (season in seasons) {
            val result = if (season.id == selected && selectedResult != null) selectedResult else loadEpisodes(season.id)
            if (result.isFailure || nextUnwatchedEpisode(result.getOrThrow()) != null) break
        }
    }

    var resolvingNextBatch by remember(route) { mutableStateOf(false) }
    var nextBatchError by remember(route) { mutableStateOf<String?>(null) }
    LaunchedEffect(resolvingNextBatch, route, retry, resumeCount) {
        if (!resolvingNextBatch || offline) return@LaunchedEffect
        nextBatchError = null
        try {
            val candidates = resolveNextBatch(seasons, { container.downloads.snapshot.value }) { season ->
                loadEpisodes(season.id).getOrThrow()
            }
            if (container.auth.session.value?.accountKey == accountKey && container.auth.routeState.value.route != Route.OFFLINE) {
                if (candidates.isEmpty()) message = "No unwatched episodes available to download."
                else actions.downloads.onBatchDownload(BrowseBatchKind.NEXT_UNWATCHED, candidates, item?.name)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            nextBatchError = "Couldn’t load episodes for this download."
        } finally {
            resolvingNextBatch = false
        }
    }
    val canLoadSimilar = item != null && !offline
    LaunchedEffect(canLoadSimilar, route, retry) {
        if (canLoadSimilar) {
            detailRead(container, accountKey) { library.similarItems(itemId) }
                .onSuccess { similar = it.distinctBy(MediaItem::id) }
        }
    }

    val sourceId = item?.mediaSources?.firstOrNull()?.id?.takeIf { it.isNotBlank() }
    var audioChoice by key(sourceId) { rememberSaveable { mutableStateOf<Int?>(null) } }
    // A null choice follows the source default. A negative index is the explicit Off selection.
    var subtitleChoice by key(sourceId) { rememberSaveable { mutableStateOf<Int?>(null) } }
    val source = item?.mediaSources?.firstOrNull()
    val streams = item?.detailStreams().orEmpty()
    val audio = streams.filter { it.type.equals("Audio", true) }
    val subtitles = streams.filter { it.type.equals("Subtitle", true) }
    val audioIndex = audioChoice?.takeIf { choice -> audio.any { it.index == choice } }
        ?: audio.firstOrNull { it.index == source?.defaultAudioStreamIndex }?.index
        ?: audio.firstOrNull { it.isDefault }?.index
        ?: audio.firstOrNull()?.index
    val subtitleIndex = (subtitleChoice ?: source?.defaultSubtitleStreamIndex)?.takeIf { choice ->
        subtitles.any { it.index == choice }
    }
    val downloadStates = remember(snapshot) {
        snapshot.entries.groupBy { it.item.id }.mapValues { (id, entries) -> snapshot.copy(entries = entries).stateFor(id) }
    }

    fun toggle(change: UserDataMutation) {
        if (offline || edits.inFlight != null || item == null) return
        edits = edits.begin(change)
        message = null
        scope.launch {
            detailRead(container, accountKey) {
                if (change.favorite) library.toggleFavorite(itemId, change.value)
                else library.togglePlayed(itemId, change.value)
            }.onSuccess {
                edits = edits.succeeded()
            }.onFailure {
                edits = edits.failed()
                message = if (change.favorite) "Couldn’t update favorite." else "Couldn’t update watched status."
            }
        }
    }

    val context = LocalContext.current
    val remoteTrailer = item?.remoteTrailers.orEmpty().firstNotNullOfOrNull { trailer ->
        trailer.url?.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
    }
    val hasLocalTrailer = (item?.localTrailerCount ?: 0) > 0
    var openingTrailer by remember { mutableStateOf(false) }
    fun openTrailer() {
        if (openingTrailer || offline) return
        openingTrailer = true
        scope.launch {
            try {
                val localTrailer = if (hasLocalTrailer) detailRead(container, accountKey) {
                    val credentials = container.auth.credentialsFor(accountKey)
                    credentials?.let { container.api.localTrailers(it, itemId) }
                        ?.firstOrNull { it.id.isNotBlank() }
                }.getOrNull() else null
                if (localTrailer != null) {
                    actions.app.onPlayVideo(localTrailer.id, 0L)
                } else if (remoteTrailer != null) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(remoteTrailer.toString())))
                    } catch (_: ActivityNotFoundException) {
                        message = "No app can open this trailer."
                    }
                } else {
                    message = "Couldn’t open the trailer."
                }
            } finally {
                openingTrailer = false
            }
        }
    }

    ItemDetailContent(
        state = ItemDetailUiState(
            item = item,
            isLoading = isLoading || localLookup == null,
            isOffline = offline,
            error = error.takeIf { item == null },
            message = message,
            isUpdatingUserData = edits.inFlight != null,
            resolvingNextBatch = resolvingNextBatch,
            hasTrailer = hasLocalTrailer || remoteTrailer != null,
            isLoadingTrailer = openingTrailer,
            audioPosition = audioPosition,
            nextBatchError = nextBatchError,
            audioIndex = audioIndex,
            subtitleIndex = subtitleIndex,
            seasons = seasons,
            selectedSeasonId = selectedSeason,
            episodesBySeason = episodesBySeason,
            isLoadingSeasons = isLoadingSeasons,
            seasonsError = seasonsError,
            episodeErrors = episodeErrors,
            similar = similar,
            downloads = downloadStates,
            localHeroUri = localMedia?.takeIf { offline }?.let { it.artworkUri(wide = !it.isAudio) },
            localPlayableIds = if (localMedia == null) emptySet() else setOf(itemId),
        ),
        callbacks = ItemDetailCallbacks(
            onBack = onBack,
            onRetry = { retry++ },
            onDismissMessage = { message = null },
            onOpenItem = actions.app.onOpenItem,
            onPlayVideo = { id, startMs ->
                actions.app.playDetailVideo(id, startMs, itemId, sourceId,
                    audioChoice?.takeIf { choice -> audio.any { it.index == choice } },
                    subtitleChoice?.takeIf { choice -> choice == -1 || subtitles.any { it.index == choice } })
            },
            onPlayAudio = actions.app.onPlayAudio,
            onStartAudioOver = { actions.app.onPlayAudioFrom(it, 0L) },
            onTogglePlayed = { toggle(UserDataMutation(favorite = false, value = it)) },
            onToggleFavorite = { toggle(UserDataMutation(favorite = true, value = it)) },
            onSelectAudio = { audioChoice = it },
            onSelectSubtitle = { subtitleChoice = it ?: -1 },
            onSelectSeason = { selectedSeason = it },
            downloads = actions.downloads,
            onNextUnwatchedBatch = { resolvingNextBatch = true },
            onPlayTrailer = ::openTrailer,
        ),
        artwork = rememberBrowseArtworkEnv(container, accountKey, snapshot),
        modifier = modifier,
    )
}

internal fun AppRouteActions.playDetailVideo(
    targetId: String, startMs: Long?, displayedId: String, sourceId: String?, audioChoice: Int?, subtitleChoice: Int?,
) {
    if (targetId == displayedId && (audioChoice != null || subtitleChoice != null)) {
        onPlayVideoWithTracks(targetId, startMs, VideoTrackSelection(sourceId, audioChoice, subtitleChoice))
    } else {
        onPlayVideo(targetId, startMs)
    }
}

private suspend fun <T> detailRead(container: AppContainer, accountKey: String, block: suspend () -> T): Result<T> =
    try {
        val value = withContext(Dispatchers.IO) {
            if (container.auth.session.value?.accountKey != accountKey) throw CancellationException("Account changed")
            block()
        }
        if (container.auth.session.value?.accountKey != accountKey) throw CancellationException("Account changed")
        Result.success(value)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
