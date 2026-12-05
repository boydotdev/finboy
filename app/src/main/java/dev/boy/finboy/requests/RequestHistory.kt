package dev.boy.finboy.requests

internal data class MediaKey(val id: Int, val type: RequestMediaType)

internal data class CardMetadata(
    val title: String,
    val year: String?,
    val posterUrl: String?,
    val media: JellyseerrMediaInfoDto?,
)

internal fun JellyseerrMediaRequestDto.needsSeasonRefresh(cached: CardMetadata): Boolean {
    if ((type ?: media?.mediaType) != "tv" || seasons.isEmpty() || !media?.seasons.isNullOrEmpty()) return false
    if (status == RequestApprovalStatus.APPROVED.code || status == RequestApprovalStatus.PENDING.code) return true
    return media?.updatedAt != null && media.updatedAt != cached.media?.updatedAt
}

internal fun JellyseerrMediaRequestDto.historyEntry(
    key: MediaKey,
    userId: Int,
    metadata: CardMetadata?,
    cached: UserRequestEntry?,
): UserRequestEntry {
    val approval = RequestApprovalStatus.fromCode(status)
    val numbers = seasons.map { it.seasonNumber }.distinct().sorted()
    val availability = requestedAvailability(key.type, numbers, media, metadata?.media, is4k)
    val idForQuality = if (is4k) media?.jellyfinMediaId4k ?: metadata?.media?.jellyfinMediaId4k
        else media?.jellyfinMediaId ?: metadata?.media?.jellyfinMediaId
    return UserRequestEntry(id, key.id, key.type, metadata?.title ?: cached?.title ?: when (key.type) {
        RequestMediaType.MOVIE -> "Movie #${key.id}"
        RequestMediaType.TV -> "Series #${key.id}"
    }, metadata?.year ?: cached?.year, metadata?.posterUrl ?: cached?.posterUrl, approval, availability,
        numbers, createdAt, idForQuality, requestedBy?.displayName, canCancel(userId), is4k)
}

internal fun requestedAvailability(
    type: RequestMediaType,
    requested: List<Int>,
    listMedia: JellyseerrMediaInfoDto?,
    detailMedia: JellyseerrMediaInfoDto?,
    is4k: Boolean,
): MediaAvailability {
    val wholeTitle = MediaAvailability.fromCode(if (is4k) listMedia?.status4k ?: detailMedia?.status4k
        else listMedia?.status ?: detailMedia?.status)
    if (wholeTitle == MediaAvailability.BLACKLISTED || wholeTitle == MediaAvailability.DELETED ||
        type == RequestMediaType.MOVIE || requested.isEmpty()) return wholeTitle
    val bySeason = (detailMedia?.seasons.orEmpty() + listMedia?.seasons.orEmpty()).associateBy { it.seasonNumber }
    val statuses = requested.map {
        val season = bySeason[it]
        if (season == null && wholeTitle == MediaAvailability.AVAILABLE) MediaAvailability.AVAILABLE
        else MediaAvailability.fromCode(if (is4k) season?.status4k else season?.status)
    }
    return when {
        statuses.all { it == MediaAvailability.AVAILABLE } -> MediaAvailability.AVAILABLE
        statuses.any { it == MediaAvailability.AVAILABLE || it == MediaAvailability.PARTIALLY_AVAILABLE } -> MediaAvailability.PARTIALLY_AVAILABLE
        MediaAvailability.PROCESSING in statuses -> MediaAvailability.PROCESSING
        MediaAvailability.PENDING in statuses -> MediaAvailability.PENDING
        MediaAvailability.BLACKLISTED in statuses -> MediaAvailability.BLACKLISTED
        statuses.all { it == MediaAvailability.DELETED } -> MediaAvailability.DELETED
        else -> MediaAvailability.UNKNOWN
    }
}
