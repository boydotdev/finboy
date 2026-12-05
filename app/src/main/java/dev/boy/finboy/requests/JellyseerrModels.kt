package dev.boy.finboy.requests

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Jellyseerr is optional and has no default server. Blank shows the Requests setup state. */
const val DEFAULT_JELLYSEERR_URL = ""

private fun tmdbImageUrl(path: String?, size: String): String? =
    path?.takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/$size/${it.trimStart('/')}" }

fun tmdbPosterUrl(path: String?, size: String = "w342"): String? = tmdbImageUrl(path, size)
fun tmdbBackdropUrl(path: String?, size: String = "w780"): String? = tmdbImageUrl(path, size)

@Serializable
data class JellyseerrStatusDto(
    val version: String,
    val updateAvailable: Boolean = false,
)

@Serializable
data class JellyseerrPublicSettingsDto(
    val initialized: Boolean = false,
    val applicationTitle: String = "",
    val mediaServerType: Int = 0,
    val localLogin: Boolean = true,
    val mediaServerLogin: Boolean = true,
    val partialRequestsEnabled: Boolean? = null,
    val movie4kEnabled: Boolean = false,
    val series4kEnabled: Boolean = false,
)

@Serializable
data class JellyseerrQuotaDto(
    val movie: JellyseerrQuotaLimitDto? = null,
    val tv: JellyseerrQuotaLimitDto? = null,
)

@Serializable
data class JellyseerrQuotaLimitDto(
    val restricted: Boolean? = null,
    val remaining: Int? = null,
    val next: String? = null,
    val limit: Int? = null,
    val used: Int? = null,
)

@Serializable
data class JellyseerrUserDto(
    val id: Int,
    val email: String = "",
    val username: String? = null,
    val jellyfinUsername: String? = null,
    @SerialName("displayName") private val serverDisplayName: String? = null,
    val permissions: Int = 0,
    val requestCount: Int = 0,
    val userType: Int = 0,
) {
    val displayName: String get() = serverDisplayName?.ifBlank { null } ?: username?.ifBlank { null } ?: jellyfinUsername?.ifBlank { null } ?: email
}

@Serializable
data class JellyseerrMediaInfoDto(
    val id: Int? = null,
    val tmdbId: Int? = null,
    val mediaType: String? = null,
    val status: Int = 1,
    val updatedAt: String? = null,
    val jellyfinMediaId: String? = null,
    val jellyfinMediaId4k: String? = null,
    val status4k: Int? = null,
    val seasons: List<JellyseerrSeasonAvailabilityDto> = emptyList(),
    val requests: List<JellyseerrMediaRequestDto> = emptyList(),
)

@Serializable
data class JellyseerrSeasonAvailabilityDto(
    val id: Int? = null,
    val seasonNumber: Int,
    val status: Int = 1,
    val status4k: Int? = null,
)

@Serializable
data class JellyseerrRequestSeasonDto(
    val id: Int? = null,
    val seasonNumber: Int,
    val status: Int = 1,
)

@Serializable
data class JellyseerrMediaRequestDto(
    val id: Int,
    val status: Int? = null,
    val canRemove: Boolean? = null,
    val type: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val is4k: Boolean = false,
    val media: JellyseerrMediaInfoDto? = null,
    val requestedBy: JellyseerrUserDto? = null,
    val seasons: List<JellyseerrRequestSeasonDto> = emptyList(),
)

@Serializable
data class JellyseerrRequestPageDto(
    val pageInfo: JellyseerrPageInfoDto = JellyseerrPageInfoDto(),
    val results: List<JellyseerrMediaRequestDto>,
)

@Serializable
data class JellyseerrPageInfoDto(
    val pages: Int = 1,
    val pageSize: Int = 20,
    val results: Int? = null,
    val page: Int? = null,
)

@Serializable
data class JellyseerrDiscoverPageDto(
    val page: Int = 1,
    val totalPages: Int = 1,
    val totalResults: Int = 0,
    val results: List<JellyseerrSearchResultDto>,
)

@Serializable
data class JellyseerrSearchResultDto(
    val id: Int,
    val mediaType: String? = null,
    val title: String? = null,
    val name: String? = null,
    val overview: String? = null,
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val releaseDate: String? = null,
    val firstAirDate: String? = null,
    val voteAverage: Double? = null,
    val mediaInfo: JellyseerrMediaInfoDto? = null,
)

@Serializable
data class JellyseerrGenreDto(
    val id: Int,
    val name: String,
)

@Serializable
data class JellyseerrMovieDetailsDto(
    val id: Int,
    val title: String = "",
    val overview: String? = null,
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val releaseDate: String? = null,
    val runtime: Int? = null,
    val voteAverage: Double? = null,
    val tagline: String? = null,
    val genres: List<JellyseerrGenreDto> = emptyList(),
    val mediaInfo: JellyseerrMediaInfoDto? = null,
)

@Serializable
data class JellyseerrTvSeasonDto(
    val id: Int? = null,
    val seasonNumber: Int,
    val name: String = "",
    val episodeCount: Int = 0,
    val airDate: String? = null,
    val posterPath: String? = null,
    val overview: String? = null,
)

@Serializable
data class JellyseerrTvDetailsDto(
    val id: Int,
    val name: String = "",
    val overview: String? = null,
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val firstAirDate: String? = null,
    val numberOfSeasons: Int? = null,
    val numberOfSeason: Int? = null,
    val numberOfEpisodes: Int? = null,
    val episodeRunTime: List<Int> = emptyList(),
    val voteAverage: Double? = null,
    val tagline: String? = null,
    val status: String? = null,
    val genres: List<JellyseerrGenreDto> = emptyList(),
    val seasons: List<JellyseerrTvSeasonDto> = emptyList(),
    val mediaInfo: JellyseerrMediaInfoDto? = null,
)

enum class RequestMediaType { MOVIE, TV }

enum class MediaAvailability(val code: Int) {
    UNKNOWN(1), PENDING(2), PROCESSING(3), PARTIALLY_AVAILABLE(4), AVAILABLE(5), BLACKLISTED(6), DELETED(7);

    companion object {
        fun fromCode(code: Int?): MediaAvailability = entries.find { it.code == code } ?: UNKNOWN
    }
}

enum class RequestApprovalStatus(val code: Int) {
    UNKNOWN(0), PENDING(1), APPROVED(2), DECLINED(3), FAILED(4), COMPLETED(5);

    companion object {
        fun fromCode(code: Int?): RequestApprovalStatus = entries.find { it.code == code } ?: UNKNOWN
    }
}

@Serializable
data class RequestCatalogItem(
    val tmdbId: Int,
    val mediaType: RequestMediaType,
    val title: String,
    val year: String?,
    val overview: String?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val rating: Double?,
    val availability: MediaAvailability,
    val jellyfinMediaId: String?,
)

data class RequestSeasonOption(
    val seasonNumber: Int,
    val name: String,
    val episodeCount: Int,
    val year: String?,
    val availability: MediaAvailability,
    val alreadyRequested: Boolean,
) {
    val selectable: Boolean get() = availability != MediaAvailability.AVAILABLE &&
        availability != MediaAvailability.PROCESSING && availability != MediaAvailability.PENDING &&
        availability != MediaAvailability.BLACKLISTED && !alreadyRequested
}

data class RequestMediaDetail(
    val tmdbId: Int,
    val mediaType: RequestMediaType,
    val title: String,
    val year: String?,
    val runtimeMinutes: Int?,
    val rating: Double?,
    val tagline: String?,
    val overview: String?,
    val genres: List<String>,
    val posterUrl: String?,
    val backdropUrl: String?,
    val availability: MediaAvailability,
    val jellyfinMediaId: String?,
    val seasons: List<RequestSeasonOption>,
    val existingRequestId: Int?,
    val existingRequestStatus: RequestApprovalStatus?,
    val viewerId: Int,
    val reportedRequests: List<JellyseerrMediaRequestDto> = emptyList(),
) {
    fun cancellationTarget(historyRequestId: Int?): JellyseerrMediaRequestDto? {
        if (historyRequestId != null) return reportedRequests.singleOrNull { it.id == historyRequestId && it.canCancel(viewerId) }
        return reportedRequests.singleOrNull { request ->
            val status = RequestApprovalStatus.fromCode(request.status)
            !request.is4k && request.canRemove != false && (request.requestedBy == null || request.requestedBy.id == viewerId) &&
                (status == RequestApprovalStatus.PENDING || status == RequestApprovalStatus.UNKNOWN)
        }?.takeIf { it.canCancel(viewerId) }
    }
}

@Serializable
data class UserRequestEntry(
    val requestId: Int,
    val tmdbId: Int,
    val mediaType: RequestMediaType,
    val title: String,
    val year: String?,
    val posterUrl: String?,
    val requestStatus: RequestApprovalStatus,
    val mediaAvailability: MediaAvailability,
    val seasons: List<Int>,
    val createdAt: String?,
    val jellyfinMediaId: String?,
    val requestedByName: String?,
    val canCancel: Boolean,
    val is4k: Boolean = false,
    val acknowledgedAtMillis: Long? = null,
) {
    val awaitingFulfillment: Boolean get() = requestStatus == RequestApprovalStatus.PENDING ||
        (requestStatus == RequestApprovalStatus.APPROVED && mediaAvailability != MediaAvailability.AVAILABLE &&
            mediaAvailability != MediaAvailability.DELETED && mediaAvailability != MediaAvailability.BLACKLISTED)
}

internal fun String?.requestType(): RequestMediaType? = when (this) {
    "movie" -> RequestMediaType.MOVIE
    "tv" -> RequestMediaType.TV
    else -> null
}

private fun String?.year(): String? = this?.substringBefore('-')?.takeIf { it.length == 4 && it.all(Char::isDigit) }

internal val JellyseerrMediaInfoDto?.playableId: String?
    get() = this?.jellyfinMediaId?.ifBlank { null }

fun JellyseerrDiscoverPageDto.catalogItems(defaultType: RequestMediaType? = null): List<RequestCatalogItem> =
    results.mapNotNull { item ->
        val type = (if (item.mediaType == null) defaultType else item.mediaType.requestType()) ?: return@mapNotNull null
        val movie = type == RequestMediaType.MOVIE
        RequestCatalogItem(item.id, type, (if (movie) item.title else item.name).orEmpty(),
            (if (movie) item.releaseDate else item.firstAirDate).year(), item.overview, tmdbPosterUrl(item.posterPath),
            tmdbBackdropUrl(item.backdropPath), item.voteAverage, MediaAvailability.fromCode(item.mediaInfo?.status),
            item.mediaInfo.playableId)
    }

internal fun JellyseerrMediaRequestDto.canCancel(userId: Int): Boolean =
    requestedBy?.id == userId && status == RequestApprovalStatus.PENDING.code && canRemove != false

private fun JellyseerrMediaInfoDto?.standardRequests(): List<JellyseerrMediaRequestDto> =
    this?.requests.orEmpty().filter { request ->
        !request.is4k && when (RequestApprovalStatus.fromCode(request.status)) {
            RequestApprovalStatus.DECLINED, RequestApprovalStatus.FAILED -> false
            RequestApprovalStatus.COMPLETED -> this?.status != MediaAvailability.DELETED.code
            else -> true
        }
    }

private fun List<JellyseerrMediaRequestDto>.existingRequest(userId: Int): JellyseerrMediaRequestDto? {
    return firstOrNull { it.canCancel(userId) } ?: firstOrNull { it.requestedBy?.id == userId } ?: firstOrNull()
}

internal fun JellyseerrMovieDetailsDto.toDetail(userId: Int): RequestMediaDetail {
    val existing = mediaInfo.standardRequests().existingRequest(userId)
    return RequestMediaDetail(id, RequestMediaType.MOVIE, title, releaseDate.year(), runtime, voteAverage, tagline,
        overview, genres.map { it.name }, tmdbPosterUrl(posterPath), tmdbBackdropUrl(backdropPath),
        MediaAvailability.fromCode(mediaInfo?.status), mediaInfo.playableId, emptyList(), existing?.id,
        existing?.let { RequestApprovalStatus.fromCode(it.status) }, userId, mediaInfo?.requests.orEmpty())
}

internal fun JellyseerrTvDetailsDto.toDetail(userId: Int): RequestMediaDetail {
    val activeRequests = mediaInfo.standardRequests()
    val existing = activeRequests.existingRequest(userId)
    // A completed request describes past fulfillment. The current season status determines availability.
    val outstanding = activeRequests.filter { it.status != RequestApprovalStatus.COMPLETED.code }
    val wholeSeriesRequested = outstanding.any { it.seasons.isEmpty() }
    val requested = outstanding.flatMap { it.seasons }.filter { it.status != RequestApprovalStatus.DECLINED.code && it.status != RequestApprovalStatus.FAILED.code }.map { it.seasonNumber }.toSet()
    val availability = mediaInfo?.seasons.orEmpty().associate { it.seasonNumber to MediaAvailability.fromCode(it.status) }
    val byNumber = seasons.associateBy { it.seasonNumber }
    val numbered = if (seasons.isEmpty()) (1..(numberOfSeasons ?: numberOfSeason ?: 0)).toList() else byNumber.keys
    val options = (numbered + availability.keys + requested).distinct().sorted().map { number ->
        val dto = byNumber[number]
        val status = availability[number] ?: if (number > 0 && mediaInfo?.status == MediaAvailability.AVAILABLE.code)
            MediaAvailability.AVAILABLE else MediaAvailability.UNKNOWN
        val alreadyRequested = (number > 0 && wholeSeriesRequested) || number in requested || status == MediaAvailability.PENDING
        val name = dto?.name?.ifBlank { null } ?: if (number == 0) "Specials" else "Season $number"
        RequestSeasonOption(number, name, dto?.episodeCount ?: 0, dto?.airDate.year(), status, alreadyRequested)
    }
    return RequestMediaDetail(id, RequestMediaType.TV, name, firstAirDate.year(), episodeRunTime.firstOrNull { it > 0 }, voteAverage, tagline,
        overview, genres.map { it.name }, tmdbPosterUrl(posterPath), tmdbBackdropUrl(backdropPath),
        MediaAvailability.fromCode(mediaInfo?.status), mediaInfo.playableId, options, existing?.id,
        existing?.let { RequestApprovalStatus.fromCode(it.status) }, userId, mediaInfo?.requests.orEmpty())
}
