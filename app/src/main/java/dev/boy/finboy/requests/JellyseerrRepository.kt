package dev.boy.finboy.requests

import dev.boy.finboy.core.data.DiskStore
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private data class PendingSubmission(val owner: String, val url: String, val media: MediaKey)

private const val ACK_GRACE_MILLIS = 30_000L
private fun UserRequestEntry.inAcknowledgementGrace(readAt: Long) =
    acknowledgedAtMillis != null && readAt - acknowledgedAtMillis < ACK_GRACE_MILLIS

private const val HISTORY_PAGE_SIZE = 25
private const val EXPIRED_MESSAGE = "Session expired — sign in again"

private fun List<RequestCatalogItem>.uniqueMedia() = distinctBy { it.mediaType to it.tmdbId }

// Each activation gets a new identity, including A -> B -> A and a fresh login by the same user.
private class ActiveSession(val owner: String, val account: JellyseerrAccountSession) {
    val url get() = account.baseUrl
    val cookie get() = requireNotNull(account.sessionCookie) { "Sign in to Jellyseerr" }
    val userId get() = requireNotNull(account.userId) { "Sign in to Jellyseerr" }
    val metadata = ConcurrentHashMap<MediaKey, CardMetadata>()
    val verificationLock = Mutex()
    val historyRevision = AtomicLong()
    var historyIds: List<Int> = emptyList()
    var historyHead: List<JellyseerrMediaRequestDto> = emptyList()
    val discoverLock = Mutex()
    val requestsLock = Mutex()
    val mutationLock = Mutex()
    val searchVersion = AtomicLong()
    val sheetVersion = AtomicLong()
    @Volatile var permissions = account.userPermissions
    val acknowledgements = ConcurrentHashMap(account.acknowledgements.associateBy { it.requestId })
    val navigationVersion = AtomicLong()
}

private suspend inline fun <T> resultOf(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

class JellyseerrRepository(
    filesDir: File,
    private val api: JellyseerrApi = JellyseerrApi(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val logoutScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val storeFile = File(filesDir, "jellyseerr.json")
    private val store = DiskStore(storeFile, JellyseerrStoreData.serializer(), JellyseerrStoreData())
    private var stored = store.read()
    private val lock = Mutex()
    private val pendingSubmissions = mutableSetOf<PendingSubmission>()
    @Volatile private var active: ActiveSession? = null
    private val mutableState = MutableStateFlow(RequestsUiState())
    val state: StateFlow<RequestsUiState> = mutableState.asStateFlow()

    // Called with lock held. Commit disk and memory together even if the caller leaves the screen.
    private suspend fun persist(owner: String, account: JellyseerrAccountSession) = withContext(NonCancellable) {
        val next = stored.copy(accounts = stored.accounts + (owner to account))
        store.write(next)
        stored = next
    }

    private fun activate(owner: String?, account: JellyseerrAccountSession, suggestion: String?, message: String? = null) {
        active = owner?.let { ActiveSession(it, account) }
        val auth = when {
            owner == null -> RequestsAuthState.Unconfigured
            account.sessionCookie != null && account.userId != null -> RequestsAuthState.SignedIn(account.userId, account.userName.orEmpty())
            else -> RequestsAuthState.SignedOut(message)
        }
        mutableState.value = RequestsUiState(
            ownerKey = owner, authState = auth, baseUrl = account.baseUrl,
            suggestedUsername = suggestion, loginName = account.loginName, preferLocalLogin = account.localLogin,
            myRequests = account.cachedRequests, shelves = account.cachedShelves,
            myRequestsTotal = account.cachedTotal ?: account.cachedRequests.size,
        )
    }

    private fun ensureCurrent(session: ActiveSession) {
        if (active !== session) throw CancellationException("Jellyseerr account changed")
    }

    private suspend fun edit(session: ActiveSession, transform: (RequestsUiState) -> RequestsUiState) = lock.withLock {
        ensureCurrent(session)
        mutableState.value = transform(mutableState.value)
    }

    private suspend fun replace(session: ActiveSession, clearStoreCopies: Boolean = false, transform: (JellyseerrAccountSession) -> JellyseerrAccountSession) = lock.withLock {
        ensureCurrent(session)
        val account = transform(stored.accounts[session.owner] ?: session.account)
        persist(session.owner, account)
        activate(session.owner, account, state.value.suggestedUsername)
        if (clearStoreCopies) removeStoreCopies()
        requireNotNull(active)
    }

    suspend fun setActiveOwner(ownerKey: String?, suggestedUsername: String?) = lock.withLock {
        if (active?.owner != ownerKey) {
            activate(ownerKey, stored.accounts[ownerKey] ?: JellyseerrAccountSession(), suggestedUsername)
        } else if (ownerKey != null) {
            mutableState.value = state.value.copy(suggestedUsername = suggestedUsername)
        }
    }

    suspend fun verifySession() = withSession { session ->
        if (!session.verificationLock.tryLock()) return@withSession
        try {
            val user = authenticated(session) { api.getMe(session.url, session.cookie) }
            lock.withLock {
                ensureCurrent(session)
                val previous = stored.accounts.getValue(session.owner)
                val next = previous.withUser(user, session.cookie)
                if (next != previous) persist(session.owner, next)
                if (previous.userId != user.id) activate(session.owner, next, state.value.suggestedUsername)
                active?.permissions = user.permissions
                mutableState.value = state.value.copy(authState = RequestsAuthState.SignedIn(user.id, user.displayName),
                    verification = RequestsVerification.CONNECTED, verificationMessage = null,
                    sheet = (state.value.sheet as? RequestSheetState.Loaded)?.copy(permissions = user.permissions) ?: state.value.sheet)
            }
        } catch (e: Exception) {
            if (e !is CancellationException) cleanup(session) { ui ->
                val unreachable = e is JellyseerrUnreachableException || (e is JellyseerrApiException && e.statusCode in 500..599)
                ui.copy(verification = if (unreachable) RequestsVerification.UNREACHABLE else RequestsVerification.FAILED,
                    verificationMessage = e.message)
            }
            throw e
        } finally {
            session.verificationLock.unlock()
        }
    }

    // DiskStore can create a recovery copy while replacing a corrupt main file.
    // Remove siblings only after that write, under the same repository lock.
    private suspend fun removeStoreCopies() = withContext(NonCancellable + Dispatchers.IO) {
        Files.newDirectoryStream(storeFile.absoluteFile.toPath().parent).use { files ->
            for (file in files) {
                val name = file.fileName.toString().removePrefix(".")
                if (name.startsWith("${storeFile.name}.") || name == "${storeFile.name}~") {
                    Files.deleteIfExists(file)
                }
            }
        }
    }

    suspend fun forgetOwner(ownerKey: String) {
        val removed = lock.withLock {
            val previous = stored.accounts[ownerKey]
            withContext(NonCancellable) {
                val next = stored.copy(accounts = stored.accounts - ownerKey)
                store.write(next)
                stored = next
                if (active?.owner == ownerKey) activate(null, JellyseerrAccountSession(), null)
                removeStoreCopies()
            }
            previous
        }
        removed?.sessionCookie?.let { cookie -> logoutScope.launch { resultOf { api.logout(removed.baseUrl, cookie) } } }
    }

    suspend fun probeServer(baseUrl: String): Result<JellyseerrPublicSettingsDto> = resultOf {
        val url = api.normalizeUrl(baseUrl)
        coroutineScope {
            val status = async { api.getStatus(url) }
            val settings = async { api.getPublicSettings(url) }
            status.await()
            settings.await()
        }
    }

    suspend fun saveServerUrl(rawUrl: String): Result<String> = resultOf {
        val session = requireNotNull(active) { "Choose a Finboy account" }
        val url = api.normalizeUrl(rawUrl)
        if (url != session.url) replace(session) { JellyseerrAccountSession(baseUrl = url) }
        url
    }

    private fun JellyseerrAccountSession.withUser(user: JellyseerrUserDto, cookie: String) =
        (if (userId == user.id) this else JellyseerrAccountSession(baseUrl = baseUrl)).copy(
            sessionCookie = cookie, userId = user.id, userName = user.displayName,
            userEmail = user.email, userPermissions = user.permissions, loginName = loginName, localLogin = localLogin,
        )

    private suspend fun login(name: String, local: Boolean, action: suspend (String) -> JellyseerrLogin): Result<JellyseerrUserDto> = resultOf {
        val session = requireNotNull(active) { "Choose a Finboy account" }
        session.mutationLock.withLock {
            ensureCurrent(session)
            val login = action(session.url)
            val signedIn = replace(session) { it.withUser(login.user, login.sessionCookie).copy(loginName = name, localLogin = local) }
            edit(signedIn) { it.copy(verification = RequestsVerification.CONNECTED) }
            login.user
        }
    }

    suspend fun signInWithJellyfin(username: String, password: String) = login(username, local = false) { api.signInJellyfin(it, username, password) }
    suspend fun signInLocal(email: String, password: String) = login(email, local = true) { api.signInLocal(it, email, password) }

    suspend fun signOut(): Result<Unit> = resultOf {
        val session = active ?: return@resultOf
        val signedOut = replace(session, clearStoreCopies = true) { JellyseerrAccountSession(baseUrl = session.url) }
        try {
            session.account.sessionCookie?.let { cookie -> api.logout(session.url, cookie) }
        } catch (e: JellyseerrApiException) {
            if (!e.sessionExpired) throw e
            cleanup(signedOut) { it.copy(authState = RequestsAuthState.SignedOut(EXPIRED_MESSAGE)) }
        }
        Unit
    }

    private suspend fun <T> authenticated(session: ActiveSession, call: suspend () -> T): T {
        ensureCurrent(session)
        try {
            return call()
        } catch (e: JellyseerrApiException) {
            if (e.sessionExpired) withContext(NonCancellable) {
                lock.withLock {
                    val saved = stored.accounts[session.owner]
                    if (saved?.baseUrl == session.url && saved.sessionCookie == session.cookie) {
                        val cleared = JellyseerrAccountSession(baseUrl = session.url, loginName = saved.loginName, localLogin = saved.localLogin)
                        persist(session.owner, cleared)
                        val current = active
                        if (current?.owner == session.owner && current.account.sessionCookie == session.cookie) {
                            activate(session.owner, cleared, state.value.suggestedUsername, EXPIRED_MESSAGE)
                        }
                    }
                }
            }
            throw e
        }
    }

    private suspend fun <T> withSession(block: suspend (ActiveSession) -> T): Result<T> = resultOf {
        val session = requireNotNull(active) { "Choose a Finboy account" }
        require(session.account.userId != null && session.account.sessionCookie != null) { "Sign in to Jellyseerr" }
        block(session)
    }

    suspend fun loadDiscover(force: Boolean = false) = withSession { session ->
        session.discoverLock.withLock {
            ensureCurrent(session)
            if (!force && state.value.shelves.size == RequestShelf.entries.size && state.value.shelfErrors.isEmpty()) return@withLock
            edit(session) { it.copy(isLoadingDiscover = true, shelfErrors = emptyMap()) }
            try {
                coroutineScope {
                    RequestShelf.entries.map { shelf -> async {
                        val result = resultOf { shelfPage(session, shelf, 1).catalogItems(shelf.defaultType).uniqueMedia() }
                        result.onSuccess { items -> edit(session) { it.copy(shelves = it.shelves + (shelf to items)) } }
                        result.onFailure { failure ->
                            if (failure is JellyseerrApiException && failure.statusCode == 401) throw failure
                            edit(session) { it.copy(shelfErrors = it.shelfErrors + (shelf to failure.message.orEmpty())) }
                        }
                    } }.forEach { it.await() }
                }
                lock.withLock {
                    ensureCurrent(session)
                    val previous = stored.accounts.getValue(session.owner)
                    if (previous.cachedShelves != state.value.shelves) persist(session.owner, previous.copy(cachedShelves = state.value.shelves))
                }
            } finally {
                cleanup(session) { it.copy(isLoadingDiscover = false) }
            }
        }
    }

    private suspend fun shelfPage(session: ActiveSession, shelf: RequestShelf, page: Int) = authenticated(session) {
        when (shelf) {
            RequestShelf.TRENDING -> api.discoverTrending(session.url, session.cookie, page)
            RequestShelf.MOVIES -> api.discoverMovies(session.url, session.cookie, page)
            RequestShelf.SHOWS -> api.discoverTv(session.url, session.cookie, page)
            RequestShelf.UPCOMING_MOVIES -> api.discoverUpcoming(session.url, session.cookie, page)
            RequestShelf.UPCOMING_SHOWS -> api.discoverUpcomingTv(session.url, session.cookie, page)
        }
    }

    suspend fun openShelf(shelf: RequestShelf) = navigate(when (shelf) {
        RequestShelf.MOVIES -> RequestsTabMode.MOVIES
        RequestShelf.SHOWS -> RequestsTabMode.SHOWS
        else -> RequestsTabMode.DISCOVER
    }, shelf)

    suspend fun selectTab(mode: RequestsTabMode) = navigate(mode, when (mode) {
        RequestsTabMode.MOVIES -> RequestShelf.MOVIES
        RequestsTabMode.SHOWS -> RequestShelf.SHOWS
        else -> null
    })

    private suspend fun navigate(mode: RequestsTabMode, shelf: RequestShelf?) = lock.withLock {
        active?.navigationVersion?.incrementAndGet()
        active?.searchVersion?.incrementAndGet()
        mutableState.value = state.value.copy(tabMode = mode, gridShelf = shelf,
            gridItems = shelf?.let { state.value.shelves[it] }.orEmpty(), gridPage = RequestPageState(),
            searchQuery = "", searchResults = emptyList(), searchPage = RequestPageState(), errorMessage = null)
    }

    suspend fun search(query: String, online: Boolean = true) = withSession { session ->
        val version = session.searchVersion.incrementAndGet()
        edit(session) { it.copy(searchQuery = query, searchResults = emptyList(),
            searchPage = RequestPageState(loading = query.isNotBlank() && online), errorMessage = null) }
        if (query.isBlank() && online) {
            val ui = state.value
            if (ui.gridShelf != null && !ui.gridPage.loaded && !ui.gridPage.loading) catalogPage(session, refresh = true)
        } else if (query.isNotBlank() && online) {
            try {
                delay(250)
                if (version == session.searchVersion.get()) catalogPage(session, refresh = true, searchVersion = version)
            } finally {
                cleanup(session) { if (session.searchVersion.get() == version) it.copy(searchPage = it.searchPage.copy(loading = false)) else it }
            }
        }
    }

    suspend fun loadNextPage() = loadVisible(refresh = false)
    suspend fun refreshVisible(firstVisibleRequestId: Int? = null) = loadVisible(refresh = true, firstVisibleRequestId)

    private suspend fun loadVisible(refresh: Boolean, firstVisibleRequestId: Int? = null) = withSession { session ->
        val ui = state.value
        when {
            ui.searchQuery.isNotBlank() || ui.gridShelf != null -> catalogPage(session, refresh)
            ui.tabMode == RequestsTabMode.MY_REQUESTS -> myRequests(session, refresh, firstVisibleRequestId)
            refresh -> loadDiscover(force = true).getOrThrow()
        }
        Unit
    }

    private suspend fun catalogPage(session: ActiveSession, refresh: Boolean, searchVersion: Long? = null) {
        val version = session.navigationVersion.get()
        val queryVersion = searchVersion ?: session.searchVersion.get()
        val ui = state.value
        val term = ui.searchQuery.trim()
        val search = term.isNotEmpty()
        fun current() = version == session.navigationVersion.get() && (!search || queryVersion == session.searchVersion.get())
        val shelf = ui.gridShelf
        if (!search && shelf == null) return
        fun RequestsUiState.page() = if (search) searchPage else gridPage
        fun RequestsUiState.withPage(page: RequestPageState) = if (search) copy(searchPage = page) else copy(gridPage = page)
        val page = lock.withLock {
            ensureCurrent(session)
            val page = state.value.page()
            if (!current() || (page.loading && searchVersion == null) || (!refresh && page.loaded && !page.hasMore && page.error == null)) return
            mutableState.value = state.value.withPage(page.copy(loading = true, error = null))
            if (refresh) 1 else page.next
        }
        try {
            val response = if (search) authenticated(session) { api.search(session.url, session.cookie, term, page) }
                else shelfPage(session, requireNotNull(shelf), page)
            val items = response.catalogItems(if (search) null else shelf?.defaultType)
            edit(session) { state ->
                if (!current()) state
                else if (response.page != page) state.withPage(RequestPageState(loaded = true, next = page))
                else {
                    val existing = if (page == 1) emptyList() else if (search) state.searchResults else state.gridItems
                    val results = (existing + items).uniqueMedia()
                    val next = RequestPageState(loaded = true, hasMore = results.size > existing.size && page < response.totalPages, next = page + 1)
                    if (search) state.copy(searchResults = results, searchPage = next)
                    else state.copy(gridItems = results, gridPage = next)
                }
            }
        } catch (e: Exception) {
            cleanup(session) { state ->
                if (!current()) state else state.withPage(state.page().copy(loading = false, next = page,
                    error = if (e is CancellationException) null else e.message))
            }
            throw e
        }
    }

    private suspend fun fetchDetail(session: ActiveSession, key: MediaKey): RequestMediaDetail = authenticated(session) {
        val (detail, info) = when (key.type) {
            RequestMediaType.MOVIE -> api.getMovieDetails(session.url, session.cookie, key.id).let { it.toDetail(session.userId) to it.mediaInfo }
            RequestMediaType.TV -> api.getTvDetails(session.url, session.cookie, key.id).let { it.toDetail(session.userId) to it.mediaInfo }
        }
        session.metadata[key] = CardMetadata(detail.title, detail.year, detail.posterUrl, info)
        detail
    }

    private fun JellyseerrAccountSession.unconfirmed(key: MediaKey) =
        unconfirmedRequests.firstOrNull { it.tmdbId == key.id && it.mediaType == key.type }

    private suspend fun reconcileSubmission(session: ActiveSession, pending: UnconfirmedRequest, detail: RequestMediaDetail) {
        fun matches(row: JellyseerrMediaRequestDto) = !row.is4k &&
            row.status !in listOf(RequestApprovalStatus.DECLINED.code, RequestApprovalStatus.FAILED.code, RequestApprovalStatus.COMPLETED.code) &&
            (pending.seasons.isEmpty() || row.seasons.isEmpty() || row.seasons.any { it.seasonNumber in pending.seasons })

        check(detail.tmdbId == pending.tmdbId) { "Couldn’t verify this title." }
        val matched = detail.reportedRequests.filter { it.requestedBy?.id == session.userId && matches(it) }.associateBy { it.id }.toMutableMap()
        var skip = 0
        var requestedPage = 1
        val seen = mutableSetOf<Int>()
        var incomplete = false
        do {
            val page = authenticated(session) { api.listRequests(session.url, session.cookie, session.userId, HISTORY_PAGE_SIZE, skip) }
            val pageNumber = page.pageInfo.page
            check(pageNumber == null || pageNumber == requestedPage) { "Couldn’t verify request history." }
            for (row in page.results) {
                if (row.requestedBy?.id?.let { it != session.userId } == true || !matches(row)) continue
                val id = row.media?.tmdbId
                val type = (row.type ?: row.media?.mediaType).requestType()
                if (id != null && id != pending.tmdbId || type != null && type != pending.mediaType) continue
                if (id == null || type == null) incomplete = true else matched[row.id] = row
            }
            val covered = matched.values.flatMap { row -> row.seasons.map { it.seasonNumber } }.toSet()
            if (matched.isNotEmpty() && (covered.containsAll(pending.seasons) || matched.values.any { it.seasons.isEmpty() })) break
            check(page.results.all { seen.add(it.id) }) { "Couldn’t verify request history." }
            skip += page.results.size
            val total = page.pageInfo.results
            val complete = total?.let { skip >= it }
                ?: (requestedPage >= page.pageInfo.pages && page.results.size < HISTORY_PAGE_SIZE)
            if (complete) {
                check(!incomplete) { "Couldn’t verify request history." }
                break
            }
            check(page.results.isNotEmpty()) { "Couldn’t verify request history." }
            requestedPage++
        } while (true)

        for (row in matched.values) {
            recordAcknowledgement(session, row.acknowledgedEntry(detail, pending.seasons, session.account.userName), pending)
        }
        lock.withLock {
            ensureCurrent(session)
            val account = stored.accounts.getValue(session.owner)
            if (account.unconfirmedRequests.any { it === pending })
                persist(session.owner, account.copy(unconfirmedRequests = account.unconfirmedRequests.filterNot { it === pending }))
        }
    }

    private suspend fun readSheet(session: ActiveSession, key: MediaKey): RequestSheetState.Loaded = coroutineScope {
        val readAt = nowMillis()
        val pending = lock.withLock { stored.accounts[session.owner]?.unconfirmed(key) }
        val title = async { fetchDetail(session, key) }
        val quota = async { resultOf { authenticated(session) { api.getQuota(session.url, session.cookie, session.userId) } } }
        val settings = if (key.type == RequestMediaType.TV) async { resultOf { api.getPublicSettings(session.url) } } else null
        val detail = title.await()
        reconcileTitleAcknowledgements(session, detail, readAt)
        val check = pending?.let { resultOf { reconcileSubmission(session, it, detail) } }
        val limits = quota.await()
        val publicSettings = settings?.await()
        val error = check?.exceptionOrNull() ?: limits.exceptionOrNull() ?: publicSettings?.exceptionOrNull()
        if (error is JellyseerrApiException && error.statusCode == 401) throw error
        RequestSheetState.Loaded(
            detail = detail, permissions = session.permissions, quota = limits.getOrNull(), settings = publicSettings?.getOrNull(),
            errorMessage = error?.message, refreshFailed = error != null, checking = check?.isFailure == true,
        )
    }

    suspend fun loadMediaDetail(tmdbId: Int, mediaType: RequestMediaType, historyRequestId: Int? = null) = withSession { session ->
        val key = MediaKey(tmdbId, mediaType)
        val version = session.sheetVersion.incrementAndGet()
        edit(session) { if (version == session.sheetVersion.get()) it.copy(sheet = RequestSheetState.Loading(tmdbId, mediaType)) else it }
        try {
            val loaded = readSheet(session, key)
            var checkAgain = false
            edit(session) { ui ->
                if (version != session.sheetVersion.get()) ui
                else {
                    val sheet = loaded.copy(detail = loaded.detail.withAcknowledgements(session.acknowledgements.values), historyRequestId = historyRequestId,
                        checking = stored.accounts[session.owner]?.unconfirmed(key) != null)
                    // A POST can lose its response while a reopened sheet is still loading.
                    checkAgain = sheet.checking && !loaded.checking
                    val picker = requestAction(sheet) as? RequestAction.Seasons
                    ui.copy(sheet = sheet.copy(selectedSeasons = picker?.regularSelection.orEmpty()))
                }
            }
            if (checkAgain) refreshSheet(session, key, version)
            loaded.detail
        } catch (e: Exception) {
            cleanup(session) {
                if (version != session.sheetVersion.get()) it
                else it.copy(sheet = if (e is CancellationException) RequestSheetState.Hidden
                    else RequestSheetState.Error(e.message.orEmpty(), tmdbId, mediaType, historyRequestId))
            }
            throw e
        }
    }

    suspend fun retrySheet() {
        when (val current = state.value.sheet) {
            is RequestSheetState.Error -> loadMediaDetail(current.tmdbId, current.mediaType, current.historyRequestId)
            is RequestSheetState.Loaded -> withSession { session ->
                refreshSheet(session, MediaKey(current.detail.tmdbId, current.detail.mediaType), session.sheetVersion.get())
            }
            else -> Unit
        }
    }

    private suspend fun refreshSheet(session: ActiveSession, key: MediaKey, version: Long) {
        if (!session.sheetVersion.compareAndSet(version, version + 1)) return
        val result = resultOf { readSheet(session, key) }
        edit(session) { ui ->
            val current = ui.sheet as? RequestSheetState.Loaded
            if (version + 1 != session.sheetVersion.get() || current?.detail?.tmdbId != key.id ||
                current.detail.mediaType != key.type || current.submitting) return@edit ui
            val next = result.fold(
                onSuccess = { loaded ->
                    val detail = loaded.detail.withAcknowledgements(session.acknowledgements.values)
                    val sheet = loaded.copy(detail = detail, feedbackMessage = current.feedbackMessage, historyRequestId = current.historyRequestId,
                        checking = stored.accounts[session.owner]?.unconfirmed(key) != null)
                    val picker = requestAction(sheet) as? RequestAction.Seasons
                    val selected = current.selectedSeasons.intersect(picker?.eligible.orEmpty()).sorted()
                    sheet.copy(selectedSeasons = selected.take(picker?.maxCount ?: selected.size).toSet())
                },
                onFailure = { current.copy(errorMessage = "Refresh failed: ${it.message}", refreshFailed = true) },
            )
            ui.copy(sheet = next)
        }
    }

    suspend fun dismissSheet() = lock.withLock {
        active?.sheetVersion?.incrementAndGet()
        mutableState.value = state.value.copy(sheet = RequestSheetState.Hidden)
    }

    suspend fun toggleSeason(number: Int) = lock.withLock {
        val sheet = state.value.sheet as? RequestSheetState.Loaded ?: return@withLock
        val action = requestAction(sheet) as? RequestAction.Seasons ?: return@withLock
        if (sheet.submitting || number !in action.eligible) return@withLock
        val selected = sheet.selectedSeasons
        val next = if (number in selected) selected - number else selected + number
        if (action.maxCount == null || next.size <= action.maxCount) {
            mutableState.value = state.value.copy(sheet = sheet.copy(selectedSeasons = next))
        }
    }

    suspend fun selectSeasons(numbers: Set<Int>) = lock.withLock {
        val sheet = state.value.sheet as? RequestSheetState.Loaded ?: return@withLock
        val action = requestAction(sheet) as? RequestAction.Seasons ?: return@withLock
        if (!sheet.submitting) {
            val eligible = action.eligible.intersect(numbers)
            val selected = action.maxCount?.let { eligible.sorted().take(it).toSet() } ?: eligible
            mutableState.value = state.value.copy(sheet = sheet.copy(selectedSeasons = selected))
        }
    }

    suspend fun refreshRequestCount() = withSession { session ->
        if (session.mutationLock.isLocked) return@withSession
        val revision = session.historyRevision.get()
        val page = authenticated(session) { api.listRequests(session.url, session.cookie, session.userId, take = 1) }
        val total = page.pageInfo.results ?: return@withSession
        lock.withLock {
            ensureCurrent(session)
            if (revision != session.historyRevision.get() || session.mutationLock.isLocked) return@withLock
            val previous = stored.accounts.getValue(session.owner)
            if (total != previous.cachedTotal) persist(session.owner, previous.copy(cachedTotal = total))
            mutableState.value = state.value.copy(myRequestsTotal = total)
        }
    }

    suspend fun loadMyRequests(firstVisibleRequestId: Int? = null) =
        withSession { myRequests(it, refresh = true, firstVisibleRequestId) }

    suspend fun pollMyRequests() = withSession { myRequests(it, refresh = true, firstVisibleRequestId = null, poll = true) }

    private suspend fun myRequests(session: ActiveSession, refresh: Boolean, firstVisibleRequestId: Int?, poll: Boolean = false) = session.requestsLock.withLock {
        val revision = session.historyRevision.get()
        val readAt = nowMillis()
        val ui = state.value
        if (!refresh && ui.myRequestsPage.loaded && !ui.myRequestsPage.hasMore && ui.myRequestsPage.error == null) return@withLock
        val skip = if (refresh) 0 else ui.myRequestsPage.next
        val loadedCount = if (ui.myRequestsPage.loaded) ui.myRequests.size else 0
        val take = if (skip == 0 && !poll) maxOf(HISTORY_PAGE_SIZE, ui.myRequestsPage.next, loadedCount) else HISTORY_PAGE_SIZE
        edit(session) { it.copy(myRequestsPage = it.myRequestsPage.copy(loading = true, error = null), errorMessage = null) }
        try {
            val page = authenticated(session) { api.listRequests(session.url, session.cookie, session.userId, take, skip) }
            if (page.pageInfo.page != null && page.pageInfo.page != skip / take + 1) {
                edit(session) { it.copy(myRequestsPage = it.myRequestsPage.copy(loaded = true, loading = false, hasMore = false)) }
                return@withLock
            }
            val rows = page.results.mapNotNull { row ->
                if (row.requestedBy != null && row.requestedBy.id != session.userId) return@mapNotNull null
                val id = row.media?.tmdbId ?: return@mapNotNull null
                val type = (row.type ?: row.media.mediaType).requestType() ?: return@mapNotNull null
                MediaKey(id, type) to row
            }
            val cached = ui.myRequests.associateBy { MediaKey(it.tmdbId, it.mediaType) }
            val firstVisible = rows.indexOfFirst { it.second.id == firstVisibleRequestId }.coerceAtLeast(0)
            val visible = rows.drop(firstVisible).take(HISTORY_PAGE_SIZE)
            hydrateHistoryPage(session, if (poll) visible.filterNot { (_, row) -> row in session.historyHead } else visible)
            val entries = rows.map { (key, row) -> row.historyEntry(key, session.userId, session.metadata[key], cached[key]) }
            lock.withLock publish@{
                ensureCurrent(session)
                if (revision != session.historyRevision.get()) {
                    mutableState.value = state.value.copy(myRequestsPage = state.value.myRequestsPage.copy(loading = false))
                    return@publish
                }
                val previous = stored.accounts.getValue(session.owner)
                entries.forEach { row ->
                    session.acknowledgements[row.requestId]?.let { ack ->
                        if (row.requestStatus == RequestApprovalStatus.DECLINED || row.requestStatus == RequestApprovalStatus.FAILED ||
                            row.mediaAvailability == MediaAvailability.AVAILABLE ||
                            row.requestStatus == RequestApprovalStatus.COMPLETED && row.mediaAvailability == MediaAvailability.DELETED)
                            session.acknowledgements.remove(row.requestId)
                        else session.acknowledgements[row.requestId] = row.copy(acknowledgedAtMillis = ack.acknowledgedAtMillis)
                    }
                }
                val pageIds = page.results.map { it.id }
                val reported = pageIds.toSet()
                val complete = skip == 0 && page.pageInfo.pages <= 1 && reported.size == pageIds.size &&
                    (page.pageInfo.results?.let { reported.size >= it } ?: (pageIds.size < take))
                // The last common raw row anchors the old suffix even when the server inserts or removes head rows.
                val overlap = if (poll && !complete) session.historyIds.indexOfLast { it in reported } else -1
                val covered = session.historyIds.take(overlap + 1).toSet()
                session.acknowledgements.values.removeAll { ack ->
                    (complete || ack.requestId in covered) && ack.requestId !in reported && !ack.inAcknowledgementGrace(readAt)
                }
                val earlier = when {
                    skip != 0 -> state.value.myRequests
                    poll && !complete -> state.value.myRequests.filter { row ->
                        row.requestId !in covered && (session.acknowledgements[row.requestId]?.inAcknowledgementGrace(readAt) != false ||
                            row.requestId in session.historyIds)
                    }
                    else -> emptyList()
                }
                val ids = earlier.mapTo(mutableSetOf()) { it.requestId }
                val added = ids.addAll(entries.map { it.requestId })
                session.historyIds = when {
                    skip != 0 -> session.historyIds + pageIds
                    overlap >= 0 -> pageIds + session.historyIds.drop(overlap + 1)
                    else -> pageIds
                }
                val headChanged = session.historyHead != page.results
                if (skip == 0) session.historyHead = page.results.take(HISTORY_PAGE_SIZE)
                val awaitingList = session.acknowledgements.values.filter { it.requestId !in ids && it.inAcknowledgementGrace(readAt) }
                val cards = (awaitingList + entries + earlier).distinctBy { it.requestId }
                    .sortedWith(compareByDescending<UserRequestEntry> { it.createdAt ?: "\uFFFF" }.thenByDescending { it.requestId })
                val next = session.historyIds.size
                val total = page.pageInfo.results ?: cards.size
                val canAdvance = if (poll) pageIds.isNotEmpty() && (ui.myRequestsPage.hasMore || headChanged)
                    else added
                session.historyRevision.incrementAndGet()
                val nextAccount = previous.copy(cachedRequests = cards, cachedTotal = total,
                    acknowledgements = session.acknowledgements.values.toList())
                if (nextAccount != previous) persist(session.owner, nextAccount)
                mutableState.value = state.value.copy(myRequests = cards, myRequestsTotal = total,
                    myRequestsPage = RequestPageState(loaded = true, hasMore = canAdvance && next < total, next = next))
            }
        } catch (e: Exception) {
            cleanup(session) { it.copy(myRequestsPage = it.myRequestsPage.copy(loading = false, next = if (poll) it.myRequestsPage.next else skip,
                error = if (e is CancellationException) null else e.message)) }
            throw e
        }
    }

    private suspend fun hydrateHistoryPage(session: ActiveSession, rows: List<Pair<MediaKey, JellyseerrMediaRequestDto>>) = coroutineScope {
        for ((key, group) in rows.groupBy { it.first }) {
            val cached = session.metadata[key]
            if (cached != null && group.none { (_, row) -> row.needsSeasonRefresh(cached) }) continue
            launch {
                try {
                    fetchDetail(session, key)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: JellyseerrApiException) {
                    if (e.statusCode == 401) throw e
                } catch (_: java.io.IOException) {
                    // The row can still render from the list response and its cached title.
                }
            }
        }
    }

    private suspend fun recordAcknowledgement(session: ActiveSession, received: UserRequestEntry, pending: UnconfirmedRequest? = null) = lock.withLock {
        val account = stored.accounts[session.owner] ?: return@withLock
        if (account.baseUrl != session.url || account.sessionCookie != session.cookie) return@withLock
        if (pending != null && account.unconfirmedRequests.none { it === pending }) return@withLock
        val entry = received.copy(acknowledgedAtMillis = nowMillis())
        session.acknowledgements[entry.requestId] = entry
        val acknowledgements = (account.acknowledgements + entry).associateBy { it.requestId }.values.toList()
        val entries = listOf(entry) + account.cachedRequests.filter { it.requestId != entry.requestId }
        val total = maxOf(entries.size, (account.cachedTotal ?: account.cachedRequests.size) + if (account.cachedRequests.none { it.requestId == entry.requestId }) 1 else 0)
        fun List<RequestCatalogItem>.updated() = map { item ->
            if (item.tmdbId == entry.tmdbId && item.mediaType == entry.mediaType && item.availability == MediaAvailability.UNKNOWN)
                item.copy(availability = when (entry.requestStatus) {
                    RequestApprovalStatus.APPROVED -> MediaAvailability.PROCESSING
                    RequestApprovalStatus.PENDING -> MediaAvailability.PENDING
                    else -> entry.mediaAvailability
                })
            else item
        }
        val shelves = account.cachedShelves.mapValues { it.value.updated() }
        if (active?.owner == session.owner && active?.url == session.url && active?.account?.sessionCookie == session.cookie) {
            active?.historyRevision?.incrementAndGet()
            active?.acknowledgements?.put(entry.requestId, entry)
            val ui = state.value
            val open = (ui.sheet as? RequestSheetState.Loaded)?.takeIf {
                it.detail.tmdbId == entry.tmdbId && it.detail.mediaType == entry.mediaType
            }
            val feedback = if (entry.mediaType == RequestMediaType.MOVIE) "Movie requested" else "Seasons requested"
            mutableState.value = ui.copy(myRequests = entries, myRequestsTotal = total,
                sheet = open?.copy(detail = open.detail.withAcknowledgements(listOf(entry)), submitting = false,
                    selectedSeasons = emptySet(), feedbackMessage = feedback) ?: ui.sheet,
                shelves = ui.shelves.mapValues { it.value.updated() }, searchResults = ui.searchResults.updated(), gridItems = ui.gridItems.updated())
        }
        persist(session.owner, account.copy(cachedRequests = entries, cachedTotal = total, acknowledgements = acknowledgements, cachedShelves = shelves))
    }

    private suspend fun reconcileTitleAcknowledgements(session: ActiveSession, detail: RequestMediaDetail, readAt: Long) = lock.withLock {
        ensureCurrent(session)
        val acks = session.acknowledgements.values.filter { it.tmdbId == detail.tmdbId && it.mediaType == detail.mediaType }
        if (acks.isEmpty()) return@withLock
        val reported = detail.reportedRequests.mapTo(mutableSetOf()) { it.id }
        val missing = acks.filter { it.requestId !in reported && !it.inAcknowledgementGrace(readAt) }.map { it.requestId }.toSet()
        val retired = acks.filter { ack -> ack.requestId in reported && (!ack.inAcknowledgementGrace(readAt) ||
            ack.seasons.all { number -> detail.seasons.any { it.seasonNumber == number && !it.selectable } })
        }.map { it.requestId } + missing
        if (retired.isEmpty()) return@withLock
        retired.forEach(session.acknowledgements::remove)
        val previous = stored.accounts.getValue(session.owner)
        val cards = previous.cachedRequests.filter { it.requestId !in missing }
        val total = previous.cachedTotal?.let { (it - (previous.cachedRequests.size - cards.size)).coerceAtLeast(cards.size) }
        if (missing.isNotEmpty()) {
            session.historyRevision.incrementAndGet()
            session.historyIds = session.historyIds.filter { it !in missing }
            mutableState.value = state.value.copy(myRequests = state.value.myRequests.filter { it.requestId !in missing },
                myRequestsTotal = total ?: cards.size, myRequestsPage = state.value.myRequestsPage.copy(next = session.historyIds.size))
        }
        persist(session.owner, previous.copy(cachedRequests = cards, cachedTotal = total,
            acknowledgements = previous.acknowledgements.filter { it.requestId !in retired }))
    }

    suspend fun requestMovie(tmdbId: Int) = withSession { submit(it, MediaKey(tmdbId, RequestMediaType.MOVIE), emptySet()) }

    suspend fun requestTv(tmdbId: Int, seasons: List<Int>) =
        withSession { submit(it, MediaKey(tmdbId, RequestMediaType.TV), seasons.toSet()) }

    private suspend fun checkUnknownSubmission(session: ActiveSession, key: MediaKey, requested: Set<Int>) {
        val pending = UnconfirmedRequest(key.id, key.type, requested)
        val openSession = lock.withLock {
            val account = stored.accounts[session.owner]
            if (account?.sessionCookie != session.cookie || account.baseUrl != session.url) return@withLock null
            persist(session.owner, account.copy(unconfirmedRequests = account.unconfirmedRequests + pending))
            val current = active
            val open = state.value.sheet as? RequestSheetState.Loaded
            if (current?.owner != session.owner || current.account.sessionCookie != session.cookie || current.url != session.url ||
                open?.detail?.tmdbId != key.id || open.detail.mediaType != key.type) return@withLock null
            mutableState.value = state.value.copy(sheet = open.copy(checking = true, submitting = false))
            current to current.sheetVersion.get()
        }
        if (openSession != null) refreshSheet(openSession.first, key, openSession.second)
    }

    private suspend fun submit(session: ActiveSession, key: MediaKey, seasons: Set<Int>) {
        check(session.mutationLock.tryLock()) { "A request is already in progress" }
        val version = session.sheetVersion.get()
        val submission = PendingSubmission(session.owner, session.url, key)
        var registered = false
        try {
            val (sheet, action) = lock.withLock {
                ensureCurrent(session)
                val loaded = state.value.sheet as? RequestSheetState.Loaded ?: error("Open this title to request it.")
                check(!loaded.submitting && loaded.detail.tmdbId == key.id && loaded.detail.mediaType == key.type) {
                    "This title is no longer open."
                }
                check(stored.accounts[session.owner]?.unconfirmed(key) == null) { "Checking request status." }
                val checked = loaded.copy(detail = loaded.detail.withAcknowledgements(session.acknowledgements.values),
                    permissions = session.permissions)
                val action = requestAction(checked)
                check(action == RequestAction.Movie || action is RequestAction.WholeSeries ||
                    action is RequestAction.Seasons && seasons.isNotEmpty() && action.eligible.containsAll(seasons) &&
                    (action.maxCount == null || seasons.size <= action.maxCount)) { "This request is no longer available." }
                check(pendingSubmissions.add(submission)) { "A request for this title is already in progress." }
                registered = true
                mutableState.value = state.value.copy(sheet = checked.copy(submitting = true, errorMessage = null, feedbackMessage = null))
                checked to action
            }
            val confirmed = withContext(NonCancellable) {
                val requested = if (action is RequestAction.WholeSeries) action.eligible else seasons
                val response = try {
                    authenticated(session) {
                        when (action) {
                            RequestAction.Movie -> api.createMovieRequest(session.url, session.cookie, key.id)
                            is RequestAction.WholeSeries -> api.createTvRequest(session.url, session.cookie, key.id, null)
                            else -> api.createTvRequest(session.url, session.cookie, key.id, seasons.sorted())
                        }
                    }
                } catch (error: IOException) {
                    if (error is JellyseerrApiException) throw error
                    checkUnknownSubmission(session, key, requested)
                    return@withContext false
                }
                val entry = response.acknowledgedEntry(sheet.detail, requested, session.account.userName)
                recordAcknowledgement(session, entry)
                true
            }
            if (!confirmed) return
        } catch (e: Exception) {
            if (e !is CancellationException) cleanup(session) { ui ->
                val open = ui.sheet as? RequestSheetState.Loaded
                if (version != session.sheetVersion.get() || open == null || !open.submitting) ui
                else ui.copy(sheet = open.copy(submitting = false, errorMessage = e.message))
            }
            throw e
        } finally {
            if (registered) withContext(NonCancellable) { lock.withLock { pendingSubmissions.remove(submission) } }
            session.mutationLock.unlock()
        }
        if (active === session && version == session.sheetVersion.get()) refreshSheet(session, key, version)
    }

    suspend fun cancelRequest(requestId: Int) = withSession { session ->
        check(session.mutationLock.tryLock()) { "A request is already in progress" }
        try {
            withContext(NonCancellable) {
                session.requestsLock.withLock {
                    val ui = state.value
                    val entry = ui.myRequests.find { it.requestId == requestId }
                    val sheet = (ui.sheet as? RequestSheetState.Loaded)?.takeIf { it.cancelTarget?.id == requestId }
                    require(entry?.canCancel == true || sheet != null) { "Only your pending requests can be cancelled." }
                    session.historyRevision.incrementAndGet()
                    val index = ui.myRequests.indexOfFirst { it.requestId == requestId }
                    edit(session) { it.copy(myRequests = it.myRequests.filter { row -> row.requestId != requestId },
                        myRequestsTotal = (it.myRequestsTotal - 1).coerceAtLeast(0), errorMessage = null) }
                    try {
                        authenticated(session) { api.deleteRequest(session.url, session.cookie, requestId) }
                    } catch (e: Exception) {
                        cleanup(session) { current ->
                            val rows = current.myRequests.toMutableList()
                            if (index >= 0 && entry != null && rows.none { it.requestId == requestId })
                                rows.add(index.coerceAtMost(rows.size), entry)
                            current.copy(myRequests = rows, myRequestsTotal = maxOf(ui.myRequestsTotal, rows.size), errorMessage = e.message,
                                sheet = (current.sheet as? RequestSheetState.Loaded)?.takeIf { it.cancelTarget?.id == requestId }
                                    ?.copy(errorMessage = e.message) ?: current.sheet)
                        }
                        throw e
                    }
                    val refresh = lock.withLock commit@{
                        val account = stored.accounts[session.owner] ?: return@commit null
                        if (account.baseUrl != session.url || account.sessionCookie != session.cookie) return@commit null
                        val remaining = account.cachedRequests.filter { it.requestId != requestId }
                        val total = ((account.cachedTotal ?: account.cachedRequests.size) - 1).coerceAtLeast(remaining.size)
                        val current = active?.takeIf { it.owner == session.owner && it.url == session.url && it.account.sessionCookie == session.cookie }
                        if (current != null) {
                            current.historyRevision.incrementAndGet()
                            current.acknowledgements.remove(requestId)
                            current.historyIds = current.historyIds.filter { it != requestId }
                            val live = state.value
                            val page = live.myRequestsPage
                            mutableState.value = live.copy(myRequests = live.myRequests.filter { it.requestId != requestId },
                                myRequestsTotal = total, myRequestsPage = page.copy(next = current.historyIds.size))
                        }
                        persist(session.owner, account.copy(cachedRequests = remaining, cachedTotal = total,
                            acknowledgements = account.acknowledgements.filter { it.requestId != requestId }))
                        val open = (state.value.sheet as? RequestSheetState.Loaded)?.detail
                        if (current != null && open != null && open.reportedRequests.any { it.id == requestId })
                            Triple(current, MediaKey(open.tmdbId, open.mediaType), current.sheetVersion.get())
                        else null
                    }
                    refresh?.let { (current, media, version) -> refreshSheet(current, media, version) }
                }
            }
        } finally {
            session.mutationLock.unlock()
        }
    }

    private suspend fun cleanup(session: ActiveSession, transform: (RequestsUiState) -> RequestsUiState) = withContext(NonCancellable) {
        lock.withLock { if (active === session) mutableState.value = transform(state.value) }
    }
}
