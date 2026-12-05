package dev.boy.finboy.requests

import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.api.MediaItem
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

internal fun seerrFixture(name: String): String =
    checkNotNull(JellyseerrFixtureTest::class.java.getResource("/fixtures/jellyseerr/$name.json")).readText()

class JellyseerrFixtureTest {
    private val server = MockWebServer()
    private val api = JellyseerrApi(allowDebugHttp = true)
    private val base get() = server.url("/").toString()
    private val cookie = "connect.sid=fixture"

    @Before fun start() = server.start()
    @After fun stop() = server.shutdown()

    private fun enqueue(name: String) {
        val response = MockResponse().setBody(seerrFixture(name))
        if (name == "login") response.setHeader("Set-Cookie", "$cookie; Path=/; HttpOnly")
        server.enqueue(response)
    }

    @Test fun jellyfinLoginAndMeReturnTheSameAdminAndUnlimitedQuotas() = runBlocking<Unit> {
        enqueue("login")
        val login = api.signInJellyfin(base, "aster", "fixture")
        assertEquals(cookie, login.sessionCookie)
        enqueue("me")
        val me = api.getMe(base, cookie)
        for (user in listOf(login.user, me)) {
            assertEquals(7, user.id)
            assertEquals(2, user.permissions)
            assertNull(user.username)
            assertEquals("aster", user.jellyfinUsername)
            assertEquals("Aster Reed", user.displayName)
        }
        enqueue("quota")
        val quota = api.getQuota(base, cookie, me.id)
        val unlimited = JellyseerrQuotaLimitDto(limit = 0, used = 0, restricted = false)
        assertEquals(unlimited, quota.movie)
        assertEquals(unlimited, quota.tv)
        assertEquals(RequestAction.Movie, requestAction(movieSheet().copy(permissions = me.permissions, quota = quota)))
    }

    @Test fun eachDiscoveryAndSearchPageDecodesMatchesDatesAndArtwork() = runBlocking<Unit> {
        val feeds: Map<String, suspend () -> JellyseerrDiscoverPageDto> = mapOf(
            "trending" to { api.discoverTrending(base, cookie) },
            "movies" to { api.discoverMovies(base, cookie) },
            "tv" to { api.discoverTv(base, cookie) },
            "movies-upcoming" to { api.discoverUpcoming(base, cookie) },
            "tv-upcoming" to { api.discoverUpcomingTv(base, cookie) },
            "search" to { api.search(base, cookie, "the matrix") },
        )
        for ((name, load) in feeds) {
            val wire = JellyfinJson.parseToJsonElement(seerrFixture(name)).jsonObject
            val results = wire.getValue("results").jsonArray
            enqueue(name)
            val page = load()
            assertEquals(1, page.page)
            assertEquals(wire.getValue("totalPages").toString().toInt(), page.totalPages)
            assertEquals(wire.getValue("totalResults").toString().toInt(), page.totalResults)
            val cards = page.catalogItems()
            assertEquals(results.size, cards.size)
            for ((card, result) in cards.zip(results)) {
                fun field(key: String) = result.jsonObject.getValue(key).jsonPrimitive.content
                fun artwork(key: String, size: String) = result.jsonObject[key]?.jsonPrimitive?.contentOrNull
                    ?.let { "https://image.tmdb.org/t/p/$size$it" }
                val movie = field("mediaType") == "movie"
                assertEquals(field("id").toInt(), card.tmdbId)
                assertEquals(if (movie) RequestMediaType.MOVIE else RequestMediaType.TV, card.mediaType)
                assertEquals(field(if (movie) "title" else "name"), card.title)
                assertEquals(field(if (movie) "releaseDate" else "firstAirDate").take(4).ifBlank { null }, card.year)
                assertEquals(artwork("posterPath", "w342"), card.posterUrl)
                assertEquals(artwork("backdropPath", "w780"), card.backdropUrl)
                assertEquals(field("overview"), card.overview)
                assertEquals(field("voteAverage").toDouble(), requireNotNull(card.rating), 0.0)
                val media = result.jsonObject["mediaInfo"]?.jsonObject
                assertEquals(media?.get("status")?.jsonPrimitive?.content?.toInt() ?: 1, card.availability.code)
                assertEquals(media?.get("jellyfinMediaId")?.jsonPrimitive?.contentOrNull, card.jellyfinMediaId)
            }
            if (name == "search") {
                assertEquals(MediaAvailability.AVAILABLE, cards.first().availability)
                assertEquals("ab00000000000000000000000000025b", cards.first().jellyfinMediaId)
            }
        }
    }

    @Test fun fulfilledMovieHasAVerifiablePlaybackTarget() = runBlocking<Unit> {
        enqueue("movie")
        val detail = api.getMovieDetails(base, cookie, 603).toDetail(7)
        assertEquals(603, detail.tmdbId)
        assertEquals("The Matrix", detail.title)
        assertEquals("1999", detail.year)
        assertEquals(136, detail.runtimeMinutes)
        assertEquals("https://image.tmdb.org/t/p/w342/dXNAPwY7VrqMAo51EKhhCJfaGb5.jpg", detail.posterUrl)
        assertEquals("https://image.tmdb.org/t/p/w780/tlm8UkiQsitc8rSuIAscQDCnP8d.jpg", detail.backdropUrl)
        assertEquals(20, detail.existingRequestId)
        assertEquals(RequestApprovalStatus.COMPLETED, detail.existingRequestStatus)
        assertEquals(null, detail.cancellationTarget(null))
        assertEquals(RequestAction.Available, requestAction(RequestSheetState.Loaded(detail)))
        val libraryMovie = JellyfinJson.decodeFromString<MediaItem>(
            """{"Id":"ab00000000000000000000000000025b","Type":"Movie","ProviderIds":{"Tmdb":"603"}}""")
        assertTrue(detail.libraryTarget()!!.matches(libraryMovie))
    }

    @Test fun untrackedShowHasEightRegularSeasonsAndOptionalSpecials() = runBlocking<Unit> {
        enqueue("tvshow")
        val dto = api.getTvDetails(base, cookie, 1399)
        assertNull(dto.mediaInfo)
        val detail = dto.toDetail(7)
        assertEquals("Game of Thrones", detail.title)
        assertEquals("2011", detail.year)
        assertEquals("https://image.tmdb.org/t/p/w342/1XS1oqL89opfnbLl8WnZY1O1uJx.jpg", detail.posterUrl)
        assertEquals("https://image.tmdb.org/t/p/w780/zZqpAXxVSBtxV9qPBcscfXBcL2w.jpg", detail.backdropUrl)
        assertEquals(MediaAvailability.UNKNOWN, detail.availability)
        assertNull(detail.libraryTarget())
        assertEquals((0..8).toList(), detail.seasons.map { it.seasonNumber })
        assertEquals("Specials", detail.seasons.first().name)
        assertEquals(300, detail.seasons.first().episodeCount)
        assertEquals("2010", detail.seasons.first().year)
        enqueue("quota")
        val sheet = RequestSheetState.Loaded(detail, permissions = 2, quota = api.getQuota(base, cookie, 7),
            settings = JellyseerrPublicSettingsDto(partialRequestsEnabled = true))
        val action = requestAction(sheet) as RequestAction.Seasons
        assertEquals((0..8).toSet(), action.eligible)
        assertEquals((1..8).toSet(), action.regularSelection)
    }

    @Test fun historyUsesTheFilteredTotalAndKeepsRequestSeasonStatusSeparateFromMedia() = runBlocking<Unit> {
        enqueue("requests")
        val page = api.listRequests(base, cookie, 7, take = 5)
        assertEquals(JellyseerrPageInfoDto(pages = 74, pageSize = 5, results = 367, page = 1), page.pageInfo)
        assertEquals(listOf(53, 52, 51), page.results.map { it.id })
        assertEquals(listOf(2, 5, 5), page.results.map { it.status })
        assertEquals(listOf("movie", "movie", "tv"), page.results.map { it.type })
        assertEquals(listOf(801, 802, 803), page.results.map { it.media?.tmdbId })
        assertEquals(listOf(3, 5, 4), page.results.map { it.media?.status })
        assertTrue(page.results.all { !it.is4k && it.canRemove == true && !it.canCancel(7) })
        val show = page.results.last()
        assertEquals("Aster Reed", show.requestedBy?.displayName)
        assertEquals(listOf(1 to 5, 2 to 5), show.seasons.map { it.seasonNumber to it.status })
        assertTrue(show.media!!.seasons.isEmpty())
        assertEquals(RequestApprovalStatus.COMPLETED, show.historyEntry(MediaKey(803, RequestMediaType.TV), 7, null, null).requestStatus)

        val global = JellyfinJson.decodeFromString<Map<String, Int>>(seerrFixture("requestcount"))
        assertEquals(368, global.getValue("total"))
        enqueue("requestcount")
        assertTrue(runCatching { api.listRequests(base, cookie, 7) }.exceptionOrNull() is java.io.IOException)
    }
}
