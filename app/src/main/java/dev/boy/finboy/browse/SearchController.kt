package dev.boy.finboy.browse

import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.AudioPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class SearchFilter(val label: String) {
    ALL("All"), MOVIES("Movies"), SHOWS("Shows"), EPISODES("Episodes"),
    SETS("Sets"), YT("YT"), DOWNLOADED("Downloaded"),
}

enum class SearchStatus { IDLE, LOADING, RESULTS, ERROR }

data class SearchUiState(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
    val isOffline: Boolean = false,
    val status: SearchStatus = SearchStatus.IDLE,
    val results: List<MediaItem> = emptyList(),
    val downloadedIds: Set<String> = emptySet(),
    val videoLibraryIds: Set<String> = emptySet(),
    val recentQuery: String? = null,
    val audioPositions: Map<String, AudioPosition> = emptyMap(),
)

/** The completed catalog is available immediately, including items outside the server search page. */
internal fun SearchUiState.withCatalog(
    input: String,
    selectedFilter: SearchFilter,
    offline: Boolean,
    completed: List<MediaItem>,
): SearchUiState {
    val term = input.trim()
    val sameTerm = term == query
    val page = if (sameTerm) results else emptyList()
    val rows = if (term.isNotEmpty() && selectedFilter == SearchFilter.DOWNLOADED) {
        val pageById = page.associateBy(MediaItem::id)
        completed.asSequence().filter { it.matches(term) }.distinctBy(MediaItem::id)
            .map { pageById[it.id] ?: it }.toList()
    } else page
    return copy(
        query = input,
        filter = selectedFilter,
        isOffline = offline,
        status = when {
            term.isEmpty() -> SearchStatus.IDLE
            selectedFilter == SearchFilter.DOWNLOADED -> SearchStatus.RESULTS
            !sameTerm -> SearchStatus.LOADING
            else -> status
        },
        results = rows,
        downloadedIds = completed.mapTo(mutableSetOf(), MediaItem::id),
    )
}

internal fun SearchUiState.filteredResults(): List<MediaItem> = results.filter { item ->
    when (filter) {
        SearchFilter.ALL -> true
        SearchFilter.MOVIES -> item.type.equals("Movie", true)
        SearchFilter.SHOWS -> item.type.equals("Series", true)
        SearchFilter.EPISODES -> item.type.equals("Episode", true)
        SearchFilter.SETS -> item.isAudio
        SearchFilter.YT -> item.isHomeVideo(videoLibraryIds)
        SearchFilter.DOWNLOADED -> item.id in downloadedIds
    }
}

internal fun MediaItem.isHomeVideo(videoLibraryIds: Set<String>): Boolean =
    type.equals("Video", true) || collectionType.equals("homevideos", true) ||
        (parentId in videoLibraryIds && !isFolder)

internal class SearchController(
    private val scope: CoroutineScope,
    private val search: suspend (String, Boolean) -> List<MediaItem>,
    private val downloadedItems: () -> List<MediaItem>,
    private val debounceMs: Long = 250,
) {
    private data class Request(val term: String, val offline: Boolean, val localMatches: List<MediaItem>)

    private val mutableState = MutableStateFlow(SearchUiState())
    val state = mutableState.asStateFlow()
    private var current: Request? = null
    private var startedTerm: String? = null
    private var job: Job? = null

    fun submit(query: String, offline: Boolean) {
        val term = query.trim()
        val matches = if (offline && term.isNotEmpty()) downloadedItems().filter { it.matches(term) } else emptyList()
        val request = Request(term, offline, matches)
        if (request != current) {
            if (term != current?.term) startedTerm = null
            run(request, if (startedTerm == term) 0 else debounceMs)
        }
    }

    fun retry() {
        current?.let { run(it.copy(), 0) }
    }

    fun updateOnlineResults(term: String, items: List<MediaItem>) {
        val request = current ?: return
        if (!request.offline && request.term == term && state.value.status == SearchStatus.RESULTS) {
            mutableState.value = state.value.copy(results = items.distinctBy(MediaItem::id))
        }
    }

    private fun run(request: Request, waitMs: Long) {
        current = request
        job?.cancel()
        if (request.term.isEmpty()) {
            mutableState.value = SearchUiState(isOffline = request.offline)
            return
        }
        mutableState.value = state.value.copy(
            query = request.term,
            isOffline = request.offline,
            status = SearchStatus.LOADING,
            results = if (state.value.query == request.term) state.value.results else emptyList(),
        )
        job = scope.launch {
            try {
                delay(waitMs)
                startedTerm = request.term
                val items = search(request.term, request.offline)
                if (current === request) {
                    mutableState.value = state.value.copy(
                        status = SearchStatus.RESULTS,
                        results = (items + request.localMatches).distinctBy(MediaItem::id),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (current === request) {
                    mutableState.value = state.value.copy(
                        status = SearchStatus.ERROR,
                        results = (state.value.results + request.localMatches).distinctBy(MediaItem::id),
                    )
                }
            }
        }
    }
}

private fun MediaItem.matches(term: String): Boolean =
    name.contains(term, ignoreCase = true) || seriesName?.contains(term, ignoreCase = true) == true ||
        artists.any { it.contains(term, ignoreCase = true) }
