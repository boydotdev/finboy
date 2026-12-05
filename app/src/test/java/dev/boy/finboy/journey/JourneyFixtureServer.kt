package dev.boy.finboy.journey

import dev.boy.finboy.core.api.*
import java.io.Closeable
import java.io.Writer
import java.net.InetAddress
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer

/** The HTTP listener and all catalog/media responses are local to this instance. */
internal class JourneyFixtureServer(port: Int, private val ledger: Writer) : Closeable {
    private val tone = fixtureBytes("journey/tone.m4a")
    private val library = JourneyLibrary(tone.size)
    private val userData = mutableMapOf<String, UserData>()
    private var playSessions = 0
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = handle(request)
        }
        start(InetAddress.getByName("127.0.0.1"), port)
    }
    val port get() = server.port
    override fun close() = server.shutdown()

    @Synchronized
    private fun handle(request: RecordedRequest): MockResponse {
        val url = requireNotNull(request.requestUrl)
        val response = try {
            when (request.method) {
                "GET" -> read(url, request.getHeader("Range"))
                "POST", "DELETE" -> write(request, url)
                else -> null
            }
        } catch (_: kotlinx.serialization.SerializationException) {
            status(400)
        }
        if (request.method != "GET" || response == null) record(request, url, unhandled = response == null)
        return response ?: status(404)
    }

    private fun record(request: RecordedRequest, url: HttpUrl, unhandled: Boolean) {
        val location = url.newBuilder().apply {
            for (name in url.queryParameterNames) {
                if (name.lowercase() in setOf("api_key", "accesstoken", "token", "secret")) {
                    setQueryParameter(name, "REDACTED")
                }
            }
        }.build()
        if (unhandled) ledger.append("UNHANDLED ")
        ledger.append(request.method).append(' ').append(location.encodedPath)
        location.encodedQuery?.let { ledger.append('?').append(it) }
        if (request.getHeader("Authorization") != null) ledger.append(" Authorization=REDACTED")
        if (request.bodySize > 0) {
            ledger.append(" body=")
            if (url.encodedPath == "/Users/AuthenticateByName") ledger.append("REDACTED")
            else {
                val body = request.body.clone()
                ledger.append(body.readUtf8(minOf(body.size, 2048L)).replace("\r", "\\r").replace("\n", "\\n"))
                if (body.size > 0) ledger.append("…")
            }
        }
        ledger.appendLine()
        ledger.flush()
    }

    private fun read(url: HttpUrl, range: String?): MockResponse? {
        when (url.encodedPath) {
            "/System/Info/Public" -> return json(PublicSystemInfo(SERVER_ID, "Fixture Fin", "12.4.0"))
            "/QuickConnect/Enabled" -> return json(false)
            "/UserViews" -> return page(library.views, url)
            "/Items" -> return page(items(url), url)
            "/Items/Latest" -> return json(slice(library.catalog.filter { it.parentId == url.queryParameter("ParentId") }, url)
                .map(::withUserData))
            "/UserItems/Resume" -> return page(library.catalog.filter {
                val data = withUserData(it).userData
                data.playbackPositionTicks > 0 && !data.played
            }, url)
            "/Shows/NextUp" -> return page(library.episodes.filterNot { withUserData(it).userData.played }.take(1), url)
            "/Shows/$SERIES_ID/Seasons" -> return page(listOf(library.season), url)
            "/Shows/$SERIES_ID/Episodes" -> return page(library.episodes.filter {
                url.queryParameter("SeasonId") == null || it.seasonId == url.queryParameter("SeasonId")
            }, url)
        }
        val parts = url.pathSegments
        val item = library.byId[parts.getOrNull(1)] ?: return null
        val tail = parts.drop(2)
        return when (parts.first()) {
            "Items" -> when {
                tail.isEmpty() -> json(withUserData(item))
                tail == listOf("Similar") -> page(emptyList(), url)
                tail.size >= 2 && tail.first() == "Images" -> asset("poster.jpg", "image/jpeg")
                tail == listOf("Download") && item.mediaSources.isNotEmpty() -> stream(item, range)
                else -> null
            }
            "MediaSegments" -> if (tail.isEmpty()) json(MediaSegmentsResult()) else null
            "Audio" -> if (item.isAudio && tail.singleOrNull() in listOf("stream", "stream.m4a", "universal"))
                stream(item, range) else null
            "Videos" -> if (item.mediaType == "Video") video(item, tail, range) else null
            else -> null
        }
    }

    private fun items(url: HttpUrl): List<MediaItem> {
        val parent = url.queryParameter("ParentId")
        val types = url.queryParameter("IncludeItemTypes")?.split(',')
        val term = url.queryParameter("SearchTerm").orEmpty()
        val recursive = url.queryParameter("Recursive").toBoolean()
        val filters = url.queryParameter("Filters").orEmpty().split(',')
        val genres = url.queryParameter("Genres")?.split('|')
        return library.catalog.map(::withUserData).filter { item ->
            val parents = generateSequence(item.parentId) { library.byId[it]?.parentId }
            (parent == null || item.parentId == parent || (recursive && parent in parents)) &&
                (types == null || item.type in types) &&
                (item.name.contains(term, true) || item.seriesName.orEmpty().contains(term, true) ||
                    item.artists.any { it.contains(term, true) }) &&
                ("IsUnplayed" !in filters || !item.userData.played) &&
                ("IsFavorite" !in filters || item.userData.isFavorite) &&
                (genres == null || item.genres.any { it in genres })
        }
    }

    private fun withUserData(item: MediaItem) = userData[item.id]?.let { item.copy(userData = it) } ?: item

    private fun slice(items: List<MediaItem>, url: HttpUrl): List<MediaItem> =
        items.drop(offset(url)).take(url.queryParameter("Limit")?.toIntOrNull()?.coerceAtLeast(0) ?: items.size)

    private fun offset(url: HttpUrl) = url.queryParameter("StartIndex")?.toIntOrNull()?.coerceAtLeast(0) ?: 0

    private fun page(items: List<MediaItem>, url: HttpUrl) =
        json(ItemPage(slice(items, url).map(::withUserData), items.size, offset(url)))

    private fun write(request: RecordedRequest, url: HttpUrl): MockResponse? {
        val post = request.method == "POST"
        when (url.encodedPath) {
            "/Users/AuthenticateByName" -> if (post) {
                val login = JellyfinJson.decodeFromString<Login>(request.body.clone().readUtf8())
                if (login.username != "journey" || login.password != "journey") return status(401)
                return json(AuthenticationResult(UserInfo(USER_ID, "journey", SERVER_ID), "journey-token", SERVER_ID,
                    SessionInfo("journey-session", userId = USER_ID)))
            }
            "/Sessions/Playing", "/Sessions/Playing/Progress" -> if (post) return status(204)
            "/Sessions/Playing/Stopped" -> if (post) {
                val report = JellyfinJson.decodeFromString<PlaybackReport>(request.body.clone().readUtf8())
                val item = library.byId[report.itemId] ?: return null
                val position = report.positionTicks.coerceIn(0L, item.runTimeTicks ?: 0L)
                userData[item.id] = withUserData(item).userData.copy(playbackPositionTicks = position)
                return status(204)
            }
            "/Videos/ActiveEncodings" -> if (!post) return status(204)
        }
        val parts = url.pathSegments
        val item = library.byId[parts.getOrNull(1)] ?: return null
        if (post && parts == listOf("Items", item.id, "PlaybackInfo")) {
            val source = item.mediaSources.singleOrNull() ?: return null
            val session = "journey-play-${++playSessions}"
            val negotiated = if (item.isAudio) source else source.copy(
                transcodingUrl = "/Videos/${item.id}/master.m3u8?VideoCodec=hevc&PlaySessionId=$session",
                transcodingSubProtocol = "hls", transcodingContainer = "mp4",
            )
            return json(PlaybackInfo(listOf(negotiated), session))
        }
        if (parts.size != 2) return null
        val data = withUserData(item).userData
        val updated = when (parts.first()) {
            "UserPlayedItems" -> data.copy(played = post, playbackPositionTicks = 0)
            "UserFavoriteItems" -> data.copy(isFavorite = post)
            else -> return null
        }
        userData[item.id] = updated
        return json(updated)
    }

    private fun video(item: MediaItem, tail: List<String>, range: String?): MockResponse? {
        val source = item.mediaSources.single()
        return when (tail.joinToString("/")) {
            "stream" -> stream(item, range)
            "master.m3u8" -> asset("master.m3u8", HLS)
            "variants/main.m3u8" -> asset("video.m3u8", HLS)
            "init.mp4" -> asset("init.mp4", "video/mp4", range)
            "variants/parts/first.m4s" -> asset("segment-0.m4s", "video/mp4", range)
            "variants/parts/last.m4s" -> asset("segment-1.m4s", "video/mp4", range)
            "${source.id}/Subtitles/2/Stream.vtt", "${source.id}/Subtitles/2/0/Stream.vtt" ->
                asset("english.vtt", "text/vtt")
            else -> null
        }
    }

    private fun stream(item: MediaItem, range: String?): MockResponse {
        if (item.isAudio) return bytes(tone, "audio/mp4", range)
        val movie = listOf("init.mp4", "segment-0.m4s", "segment-1.m4s")
            .map { fixtureBytes("downloads/$it") }.reduce(ByteArray::plus)
        return bytes(movie, "video/mp4", range)
    }

    private fun asset(file: String, mime: String, range: String? = null) =
        bytes(fixtureBytes("downloads/$file"), mime, range)

    private fun bytes(data: ByteArray, mime: String, range: String?): MockResponse {
        val response = MockResponse().setHeader("Content-Type", mime).setHeader("Accept-Ranges", "bytes")
        if (range == null) return response.setBody(Buffer().write(data))
        val size = data.size.toLong()
        fun unsatisfiable() = response.setResponseCode(416).setHeader("Content-Range", "bytes */$size")
        val match = BYTE_RANGE.matchEntire(range) ?: return unsatisfiable()
        val (from, to) = match.destructured
        val start = if (from.isEmpty()) (size - (to.toLongOrNull() ?: return unsatisfiable())).coerceAtLeast(0)
            else from.toLongOrNull() ?: return unsatisfiable()
        val end = if (from.isEmpty() || to.isEmpty()) size - 1
            else (to.toLongOrNull() ?: return unsatisfiable()).coerceAtMost(size - 1)
        if (start > end || start >= size) return unsatisfiable()
        return response.setResponseCode(206).setHeader("Content-Range", "bytes $start-$end/$size")
            .setBody(Buffer().write(data, start.toInt(), (end - start + 1).toInt()))
    }

    private fun status(code: Int) = MockResponse().setResponseCode(code)
    @Serializable private data class Login(
        @SerialName("Username") val username: String,
        @SerialName("Pw") val password: String,
    )
    private inline fun <reified T> json(value: T) = MockResponse().setHeader("Content-Type", "application/json")
        .setBody(JellyfinJson.encodeToString(value))

    companion object {
        private const val HLS = "application/vnd.apple.mpegurl"
        private val BYTE_RANGE = Regex("bytes=([0-9]*)-([0-9]*)")
    }
}
