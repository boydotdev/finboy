package dev.boy.finboy.requests

internal fun JellyseerrMediaRequestDto.acknowledgedEntry(
    detail: RequestMediaDetail,
    submittedSeasons: Set<Int>,
    userName: String?,
): UserRequestEntry {
    val approval = RequestApprovalStatus.fromCode(status)
    val numbers = seasons.map { it.seasonNumber }.ifEmpty { submittedSeasons.toList() }.distinct().sorted()
    val existing = JellyseerrMediaInfoDto(status = detail.availability.code, seasons = detail.seasons.map {
        JellyseerrSeasonAvailabilityDto(seasonNumber = it.seasonNumber, status = it.availability.code)
    })
    val availability = requestedAvailability(detail.mediaType, numbers, media, existing, is4k)
    return UserRequestEntry(
        requestId = id, tmdbId = detail.tmdbId, mediaType = detail.mediaType, title = detail.title,
        year = detail.year, posterUrl = detail.posterUrl, requestStatus = approval,
        mediaAvailability = availability, seasons = numbers,
        createdAt = createdAt, jellyfinMediaId = detail.jellyfinMediaId, requestedByName = userName,
        canCancel = approval == RequestApprovalStatus.PENDING && canRemove != false, is4k = is4k,
    )
}

internal fun RequestMediaDetail.withAcknowledgements(entries: Collection<UserRequestEntry>): RequestMediaDetail {
    val active = entries.filter {
        it.tmdbId == tmdbId && it.mediaType == mediaType && !it.is4k
    }
    if (active.isEmpty()) return this
    val latest = active.maxBy { it.requestId }
    val outstanding = active.filter { it.requestStatus != RequestApprovalStatus.COMPLETED }
    val requested = outstanding.flatMapTo(mutableSetOf()) { it.seasons }
    val all = outstanding.any { it.seasons.isEmpty() } && mediaType == RequestMediaType.TV
    val unchanged = latest.requestId == existingRequestId
    return copy(
        existingRequestId = latest.requestId,
        existingRequestStatus = if (unchanged) existingRequestStatus ?: latest.requestStatus else latest.requestStatus,
        reportedRequests = reportedRequests + active.filter { entry ->
            entry.canCancel && reportedRequests.none { it.id == entry.requestId }
        }.map { entry ->
            JellyseerrMediaRequestDto(id = entry.requestId, status = entry.requestStatus.code, requestedBy = JellyseerrUserDto(viewerId),
                seasons = entry.seasons.map { JellyseerrRequestSeasonDto(seasonNumber = it) })
        },
        availability = if (availability in setOf(MediaAvailability.UNKNOWN, MediaAvailability.DELETED) &&
            !unchanged && mediaType == RequestMediaType.MOVIE) latest.mediaAvailability else availability,
        seasons = seasons.map { if (all || it.seasonNumber in requested) it.copy(alreadyRequested = true) else it },
    )
}
