package dev.boy.finboy.requests

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun movieSheet() = RequestSheetState.Loaded(
    detail = JellyseerrMovieDetailsDto(id = 17, title = "L’Avventura", runtime = 144, releaseDate = "1960-05-15",
        overview = "A disappearance during a boating trip changes the lives of the passengers.").toDetail(1),
    permissions = 32,
    quota = JellyseerrQuotaDto(movie = JellyseerrQuotaLimitDto(limit = 0, restricted = false)),
)

internal fun seriesSheet() = RequestSheetState.Loaded(
    detail = JellyseerrTvDetailsDto(id = 92, name = "A series with a long title to wrap on narrow displays",
        numberOfSeasons = 3, mediaInfo = JellyseerrMediaInfoDto(status = 4, jellyfinMediaId = "series",
            seasons = listOf(JellyseerrSeasonAvailabilityDto(seasonNumber = 1, status = 5)))).toDetail(1),
    permissions = 32,
    settings = JellyseerrPublicSettingsDto(partialRequestsEnabled = true),
    quota = JellyseerrQuotaDto(tv = JellyseerrQuotaLimitDto(limit = 0, restricted = false)),
)

class RequestPolicyTest {
    @Test fun movieStatusesAndExplicitRequestsOverridePrivileges() {
        val movie = movieSheet()
        val states = mapOf(
            MediaAvailability.UNKNOWN to RequestAction.Movie,
            MediaAvailability.DELETED to RequestAction.Movie,
            MediaAvailability.PARTIALLY_AVAILABLE to RequestAction.Processing,
            MediaAvailability.AVAILABLE to RequestAction.Available,
            MediaAvailability.PROCESSING to RequestAction.Processing,
            MediaAvailability.PENDING to RequestAction.Requested,
        )
        for ((status, expected) in states) {
            assertEquals(status.name, expected, requestAction(movie.copy(detail = movie.detail.copy(availability = status))))
        }
        for ((approval, expected) in listOf(RequestApprovalStatus.PENDING to RequestAction.Requested,
            RequestApprovalStatus.APPROVED to RequestAction.Processing, RequestApprovalStatus.DECLINED to RequestAction.Movie)) {
            assertEquals(expected, requestAction(movie.copy(detail = movie.detail.copy(existingRequestStatus = approval))))
        }
        assertEquals(RequestAction.Available, requestAction(movie.copy(detail = movie.detail.copy(
            availability = MediaAvailability.AVAILABLE, existingRequestStatus = RequestApprovalStatus.PENDING), permissions = 0)))
    }

    @Test fun grantsAreSpecificToStandardQualityAndMediaType() {
        val movie = movieSheet()
        val show = seriesSheet()
        val grants = listOf(2, 32, 262144, 524288, 4, 8, 16, 64, 128, 256, 512, 1024, 2048, 4096, 8192,
            16384, 32768, 65536, 131072, 262144 or 4096, 524288 or 2048)
        for (mask in grants) {
            assertEquals("Movie mask $mask", mask and (2 or 32 or 262144) != 0,
                requestAction(movie.copy(permissions = mask)) == RequestAction.Movie)
            assertEquals("TV mask $mask", mask and (2 or 32 or 524288) != 0,
                requestAction(show.copy(permissions = mask)) is RequestAction.Seasons)
        }
    }

    @Test fun serverMediaBlocksAreIndependentOfApprovalAndUserGrants() {
        assertEquals(MediaAvailability.BLACKLISTED, MediaAvailability.fromCode(6))
        assertEquals(MediaAvailability.DELETED, MediaAvailability.fromCode(7))
        for (sheet in listOf(movieSheet(), seriesSheet())) {
            val blocked = sheet.detail.copy(availability = MediaAvailability.fromCode(6))
            assertTrue(requestAction(sheet.copy(detail = blocked, permissions = 2)) is RequestAction.NotPermitted)
        }
        val show = seriesSheet()
        val blocked = show.detail.seasons.map { if (it.seasonNumber == 2) it.copy(availability = MediaAvailability.BLACKLISTED) else it }
        assertEquals(RequestAction.Seasons(setOf(3), null), requestAction(show.copy(detail = show.detail.copy(seasons = blocked))))
        assertEquals(RequestApprovalStatus.FAILED, RequestApprovalStatus.fromCode(4))
        assertEquals(RequestApprovalStatus.COMPLETED, RequestApprovalStatus.fromCode(5))
    }

    @Test fun completedRequestsOnDeletedTitlesCanBeReplacedButPendingRequestsStillBlock() {
        val removed = JellyseerrMediaInfoDto(status = 7,
            requests = listOf(JellyseerrMediaRequestDto(id = 4, status = 5)))
        val film = JellyseerrMovieDetailsDto(id = 1, mediaInfo = removed)
        assertEquals(RequestAction.Movie, requestAction(movieSheet().copy(detail = film.toDetail(7))))
        val pending = removed.copy(requests = removed.requests + JellyseerrMediaRequestDto(id = 5, status = 1))
        assertEquals(RequestAction.Requested, requestAction(movieSheet().copy(detail = film.copy(mediaInfo = pending).toDetail(7))))
        val show = JellyseerrTvDetailsDto(id = 2, mediaInfo = removed, numberOfSeasons = 1)
        assertEquals(RequestAction.Seasons(setOf(1), null), requestAction(seriesSheet().copy(detail = show.toDetail(7))))
    }

    @Test fun deletedSeasonOnPartiallyAvailableCompletedSeriesCanBeRequestedAgain() {
        val completed = JellyseerrMediaRequestDto(id = 4, status = 5, seasons = listOf(1, 2).map {
            JellyseerrRequestSeasonDto(seasonNumber = it, status = 5)
        })
        for (request in listOf(completed, completed.copy(seasons = emptyList()))) {
            val show = JellyseerrTvDetailsDto(id = 2, numberOfSeasons = 2, mediaInfo = JellyseerrMediaInfoDto(
                status = 4, requests = listOf(request), seasons = listOf(
                    JellyseerrSeasonAvailabilityDto(seasonNumber = 1, status = 5),
                    JellyseerrSeasonAvailabilityDto(seasonNumber = 2, status = 7),
                )))
            assertEquals(RequestAction.Seasons(setOf(2), null), requestAction(seriesSheet().copy(detail = show.toDetail(1))))
        }
    }

    @Test fun cancellationTargetsSelectedHistoryIdOrUniqueOwnedStandardRequest() {
        val pending = JellyseerrMediaRequestDto(id = 1, status = 1, requestedBy = JellyseerrUserDto(1))
        val rows = listOf(pending, pending.copy(id = 2, is4k = true), pending.copy(id = 3, requestedBy = JellyseerrUserDto(2)),
            pending.copy(id = 4, status = 5))
        val movie = JellyseerrMovieDetailsDto(id = 17, mediaInfo = JellyseerrMediaInfoDto(requests = rows)).toDetail(1)
        assertEquals(1, movie.cancellationTarget(null)?.id)
        assertEquals(2, movie.cancellationTarget(2)?.id)
        assertEquals(null, movie.cancellationTarget(3))
        assertEquals(null, movie.cancellationTarget(4))
        assertEquals(null, movie.cancellationTarget(99))
        for (possible in listOf(pending, pending.copy(requestedBy = null), pending.copy(status = null))) {
            val ambiguous = movie.copy(reportedRequests = rows + possible.copy(id = 5))
            assertEquals(null, ambiguous.cancellationTarget(null))
            assertEquals(1, ambiguous.cancellationTarget(1)?.id)
        }
    }

    @Test fun permissionsQuotaAndUnverifiedPolicy() {
        val movie = movieSheet()
        for (mask in listOf(0, 8, 128, 1024)) {
            assertTrue("mask $mask", requestAction(movie.copy(permissions = mask)) is RequestAction.NotPermitted)
        }
        assertEquals(RequestAction.Movie, requestAction(movie.copy(permissions = 2)))
        assertEquals(RequestAction.Movie, requestAction(movie.copy(permissions = 32 or 128)))
        assertTrue(requestAction(movie.copy(quota = null)) is RequestAction.NotPermitted)
        for (malformed in listOf(JellyseerrQuotaLimitDto(), JellyseerrQuotaLimitDto(limit = 3))) {
            assertTrue(requestAction(movie.copy(quota = JellyseerrQuotaDto(movie = malformed))) is RequestAction.NotPermitted)
        }
        assertTrue(requestAction(movie.copy(refreshFailed = true)) is RequestAction.NotPermitted)
        val exhausted = JellyseerrQuotaLimitDto(limit = 2, used = 2, restricted = true, next = "2026-01-01")
        assertEquals(RequestAction.QuotaReached("2026-01-01"),
            requestAction(movie.copy(quota = JellyseerrQuotaDto(movie = exhausted))))
        assertEquals(RequestAction.QuotaReached(null),
            requestAction(movie.copy(quota = JellyseerrQuotaDto(movie = JellyseerrQuotaLimitDto(remaining = 0)))))
    }

    @Test fun missingSeasonPolicyUsesNarrowestKnownStatus() {
        val show = seriesSheet()
        assertEquals(RequestAction.Seasons(setOf(2, 3), null), requestAction(show))
        for (availability in listOf(MediaAvailability.AVAILABLE, MediaAvailability.PROCESSING, MediaAvailability.PENDING)) {
            val seasons = show.detail.seasons.map {
                if (it.seasonNumber == 2) it.copy(availability = availability) else it
            }
            assertEquals(RequestAction.Seasons(setOf(3), null), requestAction(show.copy(detail = show.detail.copy(
                seasons = seasons, existingRequestStatus = RequestApprovalStatus.APPROVED))))
        }
        val seasons = show.detail.seasons.map { if (it.seasonNumber == 3) it.copy(alreadyRequested = true) else it }
        assertEquals(RequestAction.Seasons(setOf(2), null), requestAction(show.copy(detail = show.detail.copy(seasons = seasons))))
        assertEquals(RequestAction.Seasons(setOf(2, 3), null),
            requestAction(show.copy(detail = show.detail.copy(availability = MediaAvailability.AVAILABLE))))
        val full = show.detail.copy(seasons = show.detail.seasons.map { it.copy(availability = MediaAvailability.AVAILABLE) })
        assertEquals(RequestAction.Available, requestAction(show.copy(detail = full)))
        val pending = show.detail.copy(availability = MediaAvailability.PENDING, seasons = emptyList())
        assertEquals(RequestAction.Requested, requestAction(show.copy(detail = pending)))
        assertTrue(requestAction(show.copy(detail = show.detail.copy(seasons = emptyList()))) is RequestAction.NotPermitted)
    }

    @Test fun partialDisabledSubmitsWholeSeriesOnlyWhenQuotaPermits() {
        val show = seriesSheet()
        val whole = show.copy(settings = JellyseerrPublicSettingsDto(partialRequestsEnabled = false))
        assertEquals(RequestAction.WholeSeries(setOf(2, 3)), requestAction(whole))
        val limited = JellyseerrQuotaDto(tv = JellyseerrQuotaLimitDto(limit = 3, used = 2, next = "tomorrow"))
        assertEquals(RequestAction.QuotaReached("tomorrow"), requestAction(whole.copy(quota = limited)))
        assertEquals(RequestAction.Seasons(setOf(2, 3), 1), requestAction(show.copy(quota = limited)))
        assertTrue(requestAction(show.copy(settings = null)) is RequestAction.NotPermitted)
    }

    @Test fun acknowledgementUsesAvailabilityOfRequestedSeasons() {
        val show = seriesSheet()
        val reply = JellyseerrMediaRequestDto(id = 98, status = 2, media = JellyseerrMediaInfoDto(status = 4))
        val row = reply.acknowledgedEntry(show.detail, setOf(3), "Alice")
        assertEquals(RequestApprovalStatus.APPROVED, row.requestStatus)
        assertEquals(MediaAvailability.UNKNOWN, row.mediaAvailability)
        assertEquals(listOf(3), row.seasons)
        val overlay = show.detail.copy(existingRequestId = 73, existingRequestStatus = RequestApprovalStatus.PENDING)
            .withAcknowledgements(listOf(row))
        assertEquals(98, overlay.existingRequestId)
        assertEquals(RequestApprovalStatus.APPROVED, overlay.existingRequestStatus)
        assertTrue(overlay.seasons.single { it.seasonNumber == 3 }.alreadyRequested)
    }

    @Test fun unknownAndTerminalAcknowledgementsNeverOfferADuplicateOrCancellation() {
        val sheet = movieSheet()
        for (code in listOf(null, 3, 4, 5, 17)) {
            val row = JellyseerrMediaRequestDto(id = 101, status = code).acknowledgedEntry(sheet.detail, emptySet(), "Alice")
            assertTrue(!row.canCancel)
            val detail = sheet.detail.withAcknowledgements(listOf(row))
            assertEquals(RequestAction.Recorded(RequestApprovalStatus.fromCode(code)), requestAction(sheet.copy(detail = detail)))
        }
        val protected = JellyseerrMediaRequestDto(id = 101, status = 1, canRemove = false)
            .acknowledgedEntry(sheet.detail, emptySet(), "Alice")
        assertTrue(!protected.canCancel)
    }

    @Test fun standardRequestsIgnoreExisting4kRequest() {
        val pending4k = JellyseerrMediaRequestDto(id = 1, status = 1, is4k = true)
        val info = JellyseerrMediaInfoDto(requests = listOf(pending4k), status4k = 5, jellyfinMediaId4k = "4k-only")
        val movie = movieSheet().copy(detail = JellyseerrMovieDetailsDto(id = 17, mediaInfo = info).toDetail(1))
        assertEquals(RequestAction.Movie, requestAction(movie))
        assertEquals(null, movie.detail.libraryCandidate())
    }
}
