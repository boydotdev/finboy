package dev.boy.finboy.requests

import kotlinx.serialization.Serializable

typealias CachedUserRequest = UserRequestEntry

@Serializable
data class UnconfirmedRequest(val tmdbId: Int, val mediaType: RequestMediaType, val seasons: Set<Int>)

@Serializable
data class JellyseerrAccountSession(
    val baseUrl: String = DEFAULT_JELLYSEERR_URL,
    val sessionCookie: String? = null,
    val userId: Int? = null,
    val userName: String? = null,
    val userEmail: String? = null,
    val userPermissions: Int = 0,
    val cachedRequests: List<CachedUserRequest> = emptyList(),
    val cachedTotal: Int? = null,
    val cachedShelves: Map<RequestShelf, List<RequestCatalogItem>> = emptyMap(),
    val acknowledgements: List<UserRequestEntry> = emptyList(),
    val loginName: String? = null,
    val localLogin: Boolean = false,
    val unconfirmedRequests: List<UnconfirmedRequest> = emptyList(),
) {
    override fun toString(): String = "JellyseerrAccountSession(baseUrl=$baseUrl, userId=$userId)"
}

@Serializable
data class JellyseerrStoreData(val accounts: Map<String, JellyseerrAccountSession> = emptyMap())

enum class RequestsTabMode { DISCOVER, MOVIES, SHOWS, MY_REQUESTS }

enum class RequestShelf(val defaultType: RequestMediaType?) {
    TRENDING(null), MOVIES(RequestMediaType.MOVIE), SHOWS(RequestMediaType.TV),
    UPCOMING_MOVIES(RequestMediaType.MOVIE), UPCOMING_SHOWS(RequestMediaType.TV)
}

enum class RequestsVerification { UNVERIFIED, CONNECTED, UNREACHABLE, FAILED }

data class RequestPageState(
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
    val next: Int = 1,
)

sealed interface RequestsAuthState {
    data object Unconfigured : RequestsAuthState
    data class SignedOut(val message: String? = null) : RequestsAuthState
    data class SignedIn(val userId: Int, val userName: String) : RequestsAuthState
}

data class RequestsUiState(
    val authState: RequestsAuthState = RequestsAuthState.Unconfigured,
    val baseUrl: String = DEFAULT_JELLYSEERR_URL,
    val suggestedUsername: String? = null,
    val loginName: String? = null,
    val preferLocalLogin: Boolean = false,
    val tabMode: RequestsTabMode = RequestsTabMode.DISCOVER,
    val ownerKey: String? = null,
    val verification: RequestsVerification = RequestsVerification.UNVERIFIED,
    val verificationMessage: String? = null,
    val shelves: Map<RequestShelf, List<RequestCatalogItem>> = emptyMap(),
    val shelfErrors: Map<RequestShelf, String> = emptyMap(),
    val gridShelf: RequestShelf? = null,
    val gridItems: List<RequestCatalogItem> = emptyList(),
    val gridPage: RequestPageState = RequestPageState(),
    val myRequests: List<UserRequestEntry> = emptyList(),
    val myRequestsTotal: Int = 0,
    val myRequestsPage: RequestPageState = RequestPageState(next = 0),
    val searchQuery: String = "",
    val searchResults: List<RequestCatalogItem> = emptyList(),
    val searchPage: RequestPageState = RequestPageState(),
    val isLoadingDiscover: Boolean = false,
    val sheet: RequestSheetState = RequestSheetState.Hidden,
    val errorMessage: String? = null,
)
