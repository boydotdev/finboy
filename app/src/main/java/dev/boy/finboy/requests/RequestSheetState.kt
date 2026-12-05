package dev.boy.finboy.requests

sealed interface RequestSheetState {
    data object Hidden : RequestSheetState
    data class Loading(val tmdbId: Int, val mediaType: RequestMediaType) : RequestSheetState
    data class Error(val message: String, val tmdbId: Int, val mediaType: RequestMediaType, val historyRequestId: Int? = null) : RequestSheetState
    data class Loaded(
        val detail: RequestMediaDetail,
        val selectedSeasons: Set<Int> = emptySet(),
        val submitting: Boolean = false,
        val feedbackMessage: String? = null,
        val errorMessage: String? = null,
        val permissions: Int = 0,
        val quota: JellyseerrQuotaDto? = null,
        val settings: JellyseerrPublicSettingsDto? = null,
        val refreshFailed: Boolean = false,
        val historyRequestId: Int? = null,
        val checking: Boolean = false,
    ) : RequestSheetState {
        val cancelTarget get() = detail.cancellationTarget(historyRequestId)
    }
}

internal sealed interface RequestAction {
    data object Movie : RequestAction
    data class Seasons(val eligible: Set<Int>, val maxCount: Int?) : RequestAction {
        val regularSelection: Set<Int> get() = eligible.filter { it > 0 }.sorted().take(maxCount ?: eligible.size).toSet()
    }
    data class WholeSeries(val eligible: Set<Int>) : RequestAction
    data object Checking : RequestAction
    data object Requested : RequestAction
    data object Processing : RequestAction
    data object Available : RequestAction
    data class Recorded(val status: RequestApprovalStatus) : RequestAction
    data class NotPermitted(val reason: String, val retryable: Boolean = false) : RequestAction
    data class QuotaReached(val reset: String?) : RequestAction
}

private const val ADMIN_PERMISSION = 2
private const val REQUEST_PERMISSION = 32
private const val REQUEST_MOVIE_PERMISSION = 262144
private const val REQUEST_TV_PERMISSION = 524288

internal fun requestAction(sheet: RequestSheetState.Loaded): RequestAction {
    if (sheet.checking) return RequestAction.Checking
    val detail = sheet.detail
    val series = detail.mediaType == RequestMediaType.TV
    if (detail.availability == MediaAvailability.BLACKLISTED) return RequestAction.NotPermitted("This title is blocked on this server.")
    val seasons = detail.seasons.filter { it.seasonNumber > 0 || sheet.settings?.partialRequestsEnabled == true }
    val missing = seasons.filter { it.selectable }
        .mapTo(linkedSetOf()) { it.seasonNumber }
    if (detail.availability == MediaAvailability.AVAILABLE && (!series || seasons.isEmpty()) ||
        (seasons.isNotEmpty() && seasons.all { it.availability == MediaAvailability.AVAILABLE })
    ) return RequestAction.Available

    // A series-level status can describe just one season. Trust the narrower status when supplied.
    val hasSeasonStatus = seasons.any { !it.selectable }
    if (!series || missing.isEmpty() || !hasSeasonStatus) {
        val recorded = detail.existingRequestStatus
        if (detail.existingRequestId != null && recorded != null &&
            !(series && missing.isNotEmpty() && recorded == RequestApprovalStatus.COMPLETED) &&
            recorded != RequestApprovalStatus.PENDING && recorded != RequestApprovalStatus.APPROVED) {
            return RequestAction.Recorded(recorded)
        }
        when {
            !series && detail.availability == MediaAvailability.PARTIALLY_AVAILABLE -> return RequestAction.Processing
            detail.availability == MediaAvailability.PROCESSING ||
                detail.existingRequestStatus == RequestApprovalStatus.APPROVED -> return RequestAction.Processing
            detail.availability == MediaAvailability.PENDING ||
                detail.existingRequestStatus == RequestApprovalStatus.PENDING -> return RequestAction.Requested
            series && missing.isEmpty() && seasons.any { it.availability == MediaAvailability.PROCESSING } ->
                return RequestAction.Processing
            series && missing.isEmpty() && seasons.any { it.alreadyRequested || it.availability == MediaAvailability.PENDING } ->
                return RequestAction.Requested
        }
    }

    val typeGrant = if (series) REQUEST_TV_PERMISSION else REQUEST_MOVIE_PERMISSION
    if (sheet.permissions and (ADMIN_PERMISSION or REQUEST_PERMISSION or typeGrant) == 0) {
        return RequestAction.NotPermitted("Your account cannot request ${if (series) "shows" else "movies"}.")
    }
    if (sheet.refreshFailed) return RequestAction.NotPermitted("Refresh this title before requesting again.")
    if (series && seasons.isEmpty()) return RequestAction.NotPermitted("Season information is unavailable.", retryable = true)
    if (series && missing.isEmpty()) return RequestAction.NotPermitted("No seasons are available to request.")
    val partial = sheet.settings?.partialRequestsEnabled
    if (series && partial == null) return RequestAction.NotPermitted("Couldn’t verify the server’s season request settings.", retryable = true)

    val quota = if (series) sheet.quota?.tv else sheet.quota?.movie
    if (quota == null || quota.limit == null && quota.remaining == null && quota.restricted != true) {
        return RequestAction.NotPermitted("Couldn’t verify your request quota.", retryable = true)
    }
    val remaining = if (quota.limit == 0) null
        else quota.remaining ?: quota.limit?.let { limit -> quota.used?.let { limit - it } }
    if (quota.restricted == true || (remaining != null && remaining <= 0)) {
        return RequestAction.QuotaReached(quota.next)
    }
    if (remaining == null && quota.limit != 0) return RequestAction.NotPermitted("Couldn’t verify your remaining quota.", retryable = true)
    if (!series) return RequestAction.Movie
    if (partial == false) {
        if (remaining != null && missing.size > remaining) return RequestAction.QuotaReached(quota.next)
        return RequestAction.WholeSeries(missing)
    }
    return RequestAction.Seasons(missing, remaining)
}
