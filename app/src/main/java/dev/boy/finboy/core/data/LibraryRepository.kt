package dev.boy.finboy.core.data

import dev.boy.finboy.core.api.*
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class HomeSnapshot(
    val continueWatching: List<MediaItem> = emptyList(), val nextUp: List<MediaItem> = emptyList(),
    val libraries: List<LibraryView> = emptyList(), val recentlyAdded: Map<String, List<MediaItem>> = emptyMap(),
    val updatedAtMillis: Long = 0, val isRefreshing: Boolean = false, val error: String? = null, val accountKey: String? = null,
) {
    fun librariesFor(ownerAccountKey: String?): List<LibraryView> =
        if (ownerAccountKey != null && accountKey == ownerAccountKey) libraries else emptyList()
}

@Serializable
data class BrowseQuery(
    val parentId: String? = null, val startIndex: Int = 0, val limit: Int = 60,
    val sortBy: String = "SortName", val sortOrder: String = "Ascending",
    val filters: List<String> = emptyList(), val genres: List<String> = emptyList(),
    val includeItemTypes: List<String> = emptyList(), val searchTerm: String? = null, val recursive: Boolean = true,
) {
    fun parameters(): Map<String, String?> {
        require(startIndex >= 0 && limit in 1..1000) { "Invalid paging parameters" }
        return mapOf("ParentId" to parentId, "StartIndex" to "$startIndex", "Limit" to "$limit",
            "SortBy" to sortBy, "SortOrder" to sortOrder, "Filters" to filters.takeIf { it.isNotEmpty() }?.joinToString(","),
            "Genres" to genres.takeIf { it.isNotEmpty() }?.joinToString("|"), "IncludeItemTypes" to includeItemTypes.takeIf { it.isNotEmpty() }?.joinToString(","),
            "SearchTerm" to searchTerm, "Recursive" to "$recursive")
    }
}

@Serializable private data class AccountLibraryCache(
    val home: HomeSnapshot = HomeSnapshot(), val items: Map<String, MediaItem> = emptyMap(),
    val pages: Map<String, ItemPage> = emptyMap(),
)
@Serializable private data class LibraryCache(val accounts: Map<String, AccountLibraryCache> = emptyMap())

private fun HomeSnapshot.offlineMetadata() = copy(
    continueWatching = continueWatching.map(MediaItem::offlineMetadata),
    nextUp = nextUp.map(MediaItem::offlineMetadata),
    libraries = libraries.map(MediaItem::offlineMetadata),
    recentlyAdded = recentlyAdded.mapValues { (_, items) -> items.map(MediaItem::offlineMetadata) },
)

private fun ItemPage.offlineMetadata() = copy(items = items.map(MediaItem::offlineMetadata))

private data class LocalPlayback(val positionTicks: Long, val completed: Boolean) {
    fun merge(newer: LocalPlayback) = newer.copy(completed = completed || newer.completed)

    fun applyTo(item: MediaItem): MediaItem = item.copy(userData = item.userData.copy(
        playbackPositionTicks = positionTicks, played = item.userData.played || completed,
    ))
}

private fun MediaItem.withPlayback(progress: Map<String, LocalPlayback>): MediaItem =
    progress[id]?.applyTo(this) ?: this

private class LibraryRead(val accountKey: String) {
    val playback = mutableMapOf<String, LocalPlayback>()
}

/** Persisted stale-while-revalidate. Cache keys include server AND user to isolate watch state. */
class LibraryRepository(
    file: File, private val api: JellyfinApi, private val auth: AuthRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    pendingPlayback: StateFlow<List<PendingPlaybackEvent>>? = null,
    playbackSyncOutbox: PlaybackSyncOutbox? = null,
) : Closeable {
    private val pendingPlayback = playbackSyncOutbox?.pending ?: pendingPlayback
    private val store = DiskStore(file, LibraryCache.serializer(), LibraryCache())
    private var saved = store.read().let { cache ->
        cache.copy(accounts = cache.accounts.mapValues { (_, account) ->
            account.copy(home = account.home.offlineMetadata(), items = account.items.mapValues { it.value.offlineMetadata() },
                pages = account.pages.mapValues { it.value.offlineMetadata() })
        })
    }
    private val cacheState = MutableStateFlow(saved)
    private val mutex = Mutex()
    private val homeRefreshMutex = Mutex()
    private val activeReads = mutableSetOf<LibraryRead>()
    private val mutableHome = MutableStateFlow(currentCache().home.copy(isRefreshing = false))
    private val mutableCacheStorageError = MutableStateFlow<String?>(null)
    val home: StateFlow<HomeSnapshot> = mutableHome.asStateFlow()

    /** Library rows for the active account, empty while Home belongs to another account. */
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    val views: StateFlow<List<LibraryView>> = object : StateFlow<List<LibraryView>> {
        override val value: List<LibraryView>
            get() = home.value.librariesFor(auth.session.value?.accountKey)
        override val replayCache: List<List<LibraryView>>
            get() = listOf(value)

        override suspend fun collect(collector: FlowCollector<List<LibraryView>>): Nothing {
            // A combine notification can lag behind the current session. Recheck ownership on delivery.
            combine(auth.session, home) { _, _ -> value }
                .distinctUntilChanged()
                .collect(collector)
            error("Session and Home state flows never complete")
        }
    }

    val cacheStorageError: StateFlow<String?> = mutableCacheStorageError.asStateFlow()
    private val acknowledgement = playbackSyncOutbox?.onAcknowledged { event ->
        mirrorPlayback(event.accountKey, event.itemId, LocalPlayback(event.positionTicks, event.completed))
    }

    init {
        scope.launch { auth.session.collect { mutex.withLock { publishCurrent() } } }
        this.pendingPlayback?.let { pending ->
            scope.launch {
                pending.collect { events ->
                    events.map { it.accountKey }.distinct().forEach { key ->
                        update(key, bestEffort = true) { it }
                    }
                }
            }
        }
    }

    private fun currentCache(): AccountLibraryCache {
        val key = auth.session.value?.accountKey ?: return AccountLibraryCache()
        return overlayPending(key, saved.accounts[key] ?: AccountLibraryCache()).let { it.copy(home = it.home.copy(accountKey = key)) }
    }
    private fun accountKey(): String = auth.session.value?.accountKey ?: throw IOException("Not signed in")
    private fun publishCurrent() {
        mutableHome.value = currentCache().home.copy(isRefreshing = false)
    }
    private suspend fun update(
        key: String, bestEffort: Boolean = false, transform: (AccountLibraryCache) -> AccountLibraryCache,
    ): AccountLibraryCache = mutex.withLock {
        val account = overlayPending(key, transform(saved.accounts[key] ?: AccountLibraryCache()))
        val next = saved.copy(accounts = saved.accounts + (key to account))
        withContext(NonCancellable) {
            try {
                store.write(next)
                mutableCacheStorageError.value = null
            } catch (e: IOException) {
                if (!bestEffort) throw e
                mutableCacheStorageError.value = "Unable to save the library cache. Playback progress is available in memory."
            }
            saved = next
            cacheState.value = next
            if (key == auth.session.value?.accountKey) publishCurrent()
        }
        account
    }

    private fun overlayPending(key: String, cache: AccountLibraryCache): AccountLibraryCache {
        val progress = linkedMapOf<String, LocalPlayback>()
        pendingPlayback?.value.orEmpty().forEach { event ->
            if (event.accountKey == key && event.terminalStatusCode == null) {
                val latest = LocalPlayback(event.positionTicks, event.completed)
                progress[event.itemId] = progress.remove(event.itemId)?.merge(latest) ?: latest
            }
        }
        return cache.withPlayback(progress)
    }

    private fun AccountLibraryCache.withPlayback(progress: Map<String, LocalPlayback>): AccountLibraryCache {
        if (progress.isEmpty()) return this
        fun MediaItem.canResume(): Boolean = !isFolder && !userData.played && userData.playbackPositionTicks > 0 &&
            (runTimeTicks?.takeIf { it > 0 }?.let { userData.playbackPositionTicks < it } ?: true)

        val updatedItems = items.mapValues { it.value.withPlayback(progress) }
        val resume = home.continueWatching.map { it.withPlayback(progress) }
            .filter { !it.userData.played && (it.id !in progress || it.canResume()) }
        val resumeIds = resume.mapTo(hashSetOf()) { it.id }
        val startedLocally = progress.keys.toList().asReversed().mapNotNull(updatedItems::get)
            .filter { it.id !in resumeIds && it.canResume() }
        return copy(
            items = updatedItems,
            pages = pages.mapValues { (_, page) -> page.copy(items = page.items.map { it.withPlayback(progress) }) },
            home = home.copy(
                continueWatching = startedLocally + resume,
                nextUp = home.nextUp.map { it.withPlayback(progress) }.filterNot { it.userData.played },
                recentlyAdded = home.recentlyAdded.mapValues { (_, items) -> items.map { it.withPlayback(progress) } },
            ),
        )
    }

    private suspend fun mirrorPlayback(key: String, id: String, progress: LocalPlayback) {
        update(key, bestEffort = true) { cache ->
            activeReads.filter { it.accountKey == key }.forEach { read ->
                read.playback[id] = read.playback[id]?.merge(progress) ?: progress
            }
            cache.withPlayback(mapOf(id to progress))
        }
    }

    private suspend fun <T> fetchAndUpdate(
        key: String, fetch: suspend (ApiCredentials) -> T,
        merge: (AccountLibraryCache, T, Map<String, LocalPlayback>) -> AccountLibraryCache,
    ): AccountLibraryCache {
        val c = auth.credentialsFor(key) ?: throw IOException("Server account changed or is offline")
        val read = LibraryRead(key)
        mutex.withLock { activeReads.add(read) }
        try {
            val result = fetch(c)
            return update(key) { merge(it, result, read.playback) }
        } finally {
            withContext(NonCancellable) { mutex.withLock { activeReads.remove(read) } }
        }
    }

    suspend fun refreshHome() = homeRefreshMutex.withLock {
        val key = accountKey()
        mutableHome.value = mutex.withLock { currentCache().home.copy(isRefreshing = true, error = null) }
        try {
            fetchAndUpdate(key, fetch = { c ->
                coroutineScope {
                    val libraries = async { api.userViews(c).items }
                    val resume = async { api.resume(c).items }
                    val nextUp = async { api.nextUp(c).items }
                    val libraryList = libraries.await()
                    val shelves = libraryList.map { view -> async { view.id to api.latest(c, view.id) } }.awaitAll().toMap()
                    HomeSnapshot(resume.await(), nextUp.await(), libraryList, shelves, System.currentTimeMillis(), accountKey = key)
                }
            }) { old, result, progress ->
                val fresh = result.offlineMetadata()
                val items = (fresh.continueWatching + fresh.nextUp + fresh.libraries + fresh.recentlyAdded.values.flatten())
                    .associateBy(MediaItem::id)
                val candidates = old.items.filterKeys { it in progress } + items
                val protected = AccountLibraryCache(home = fresh, items = candidates).withPlayback(progress)
                old.copy(home = protected.home, items = old.items + protected.items.filterKeys { it in items })
            }
        } catch (e: CancellationException) {
            if (key == auth.session.value?.accountKey) mutableHome.value = mutableHome.value.copy(isRefreshing = false)
            throw e
        } catch (_: Exception) {
            if (key == auth.session.value?.accountKey) mutableHome.value = mutableHome.value.copy(isRefreshing = false, error = "Unable to refresh. Showing saved library.")
        }
    }

    /** Observe these alongside suspend fetch methods to receive stale then revalidated detail/page. */
    fun observeItem(id: String): Flow<MediaItem?> = combine(auth.session, cacheState) { session, cache -> cache.accounts[session?.accountKey]?.items?.get(id) }
    fun observeBrowse(query: BrowseQuery): Flow<ItemPage?> {
        val key = "browse:${JellyfinJson.encodeToString(query)}"
        return combine(auth.session, cacheState) { session, cache -> cache.accounts[session?.accountKey]?.pages?.get(key) }
    }

    suspend fun browseLibrary(query: BrowseQuery): ItemPage {
        val parameters = query.parameters()
        return page("browse:${JellyfinJson.encodeToString(query)}") { api.items(it, parameters) }
    }

    internal suspend fun libraryCount(owner: String, query: BrowseQuery): Int? {
        val credentials = auth.credentialsFor(owner) ?: return null
        val options = mapOf(
            "Limit" to "1", "Fields" to null, "EnableImages" to "false",
            "EnableUserData" to "false", "EnableTotalRecordCount" to "true",
        )
        return api.items(credentials, query.parameters() + options).totalRecordCount
    }

    suspend fun itemDetail(id: String): MediaItem {
        val key = accountKey()
        val cached = mutex.withLock { saved.accounts[key]?.items?.get(id) }
        suspend fun fetch(): MediaItem = fetchAndUpdate(key, { api.item(it, id) }) { cache, item, progress ->
            cache.copy(items = cache.items + (id to item.offlineMetadata().withPlayback(progress)))
        }.items.getValue(id)
        if (cached != null) {
            revalidate { fetch() }
            return cached
        }
        return fetch()
    }

    suspend fun seriesSeasons(id: String): List<MediaItem> = page("seasons:$id") { api.seasons(it, id) }.items
    suspend fun seasonEpisodes(seriesId: String, seasonId: String): List<MediaItem> = page("episodes:$seriesId:$seasonId") { api.episodes(it, seriesId, seasonId) }.items
    suspend fun similarItems(id: String): List<MediaItem> = page("similar:$id") { api.similar(it, id) }.items

    suspend fun search(query: String, offlineOnly: Boolean = false): List<MediaItem> {
        val term = query.trim()
        if (term.isEmpty()) return emptyList()
        val key = accountKey()
        if (offlineOnly || auth.routeState.value.route == Route.OFFLINE) return mutex.withLock {
            saved.accounts[key]?.items?.values.orEmpty().filter {
                it.name.contains(term, ignoreCase = true) || it.seriesName?.contains(term, ignoreCase = true) == true || it.artists.any { artist -> artist.contains(term, ignoreCase = true) }
            }.sortedBy { it.name.lowercase() }
        }
        return browseLibrary(BrowseQuery(searchTerm = term, limit = 100)).items
    }

    suspend fun togglePlayed(id: String, played: Boolean) {
        val key = accountKey()
        val result = api.setPlayed(auth.credentialsFor(key) ?: throw IOException("Server account changed or is offline"), id, played)
        updateUserData(key, id, result)
    }
    suspend fun toggleFavorite(id: String, fav: Boolean) {
        val key = accountKey()
        val result = api.setFavorite(auth.credentialsFor(key) ?: throw IOException("Server account changed or is offline"), id, fav)
        updateUserData(key, id, result)
    }

    /** Lets the player apply locally persisted progress to every cached appearance of an item. */
    suspend fun updateLocalProgress(id: String, positionTicks: Long, completed: Boolean = false, ownerAccountKey: String = accountKey()) {
        mirrorPlayback(ownerAccountKey, id, LocalPlayback(positionTicks.coerceAtLeast(0), completed))
    }

    private suspend fun updateUserData(key: String, id: String, userData: UserData) = update(key) { old ->
        fun MediaItem.changed() = if (this.id == id) copy(userData = userData) else this
        val h = old.home
        old.copy(items = old.items.mapValues { it.value.changed() }, pages = old.pages.mapValues { (_, page) -> page.copy(items = page.items.map { it.changed() }) },
            home = h.copy(continueWatching = h.continueWatching.map { it.changed() }, nextUp = h.nextUp.map { it.changed() },
                recentlyAdded = h.recentlyAdded.mapValues { (_, items) -> items.map { it.changed() } }))
    }

    private suspend fun page(cacheKey: String, fetcher: suspend (ApiCredentials) -> ItemPage): ItemPage {
        val key = accountKey()
        val cached = mutex.withLock { saved.accounts[key]?.pages?.get(cacheKey) }
        suspend fun fetch(): ItemPage = fetchAndUpdate(key, fetcher) { cache, result, progress ->
            val page = result.copy(items = result.items.map { it.offlineMetadata().withPlayback(progress) })
            cache.copy(pages = cache.pages + (cacheKey to page), items = cache.items + page.items.associateBy(MediaItem::id))
        }.pages.getValue(cacheKey)
        if (cached != null) {
            revalidate { fetch() }
            return cached
        }
        return fetch()
    }
    private fun revalidate(block: suspend () -> Unit) {
        scope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { /* Keep stale cache. */ }
        }
    }
    override fun close() {
        acknowledgement?.close()
        scope.cancel()
    }
}
