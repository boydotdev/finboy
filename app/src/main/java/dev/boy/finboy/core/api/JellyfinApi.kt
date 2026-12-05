package dev.boy.finboy.core.api

import dev.boy.finboy.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val DIRECT_PROBE_TIMEOUT_MILLIS = 1_200L
internal const val PRIMARY_PROBE_TIMEOUT_MILLIS = 5_000L
internal const val DISCOVERY_TIMEOUT_MILLIS = 10_000L

/** Stable deviceId must be persisted by the application, rather than regenerated per request. */
data class ClientIdentity(val device: String, val deviceId: String, val version: String, val client: String = "Finboy")

object AuthorizationHeader {
    fun build(identity: ClientIdentity, token: String? = null): String {
        fun quote(value: String): String {
            require(value.none { it.code < 32 || it.code == 127 }) { "Invalid authorization field" }
            return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        }
        return buildString {
            append("MediaBrowser Client=${quote(identity.client)}, Device=${quote(identity.device)}, DeviceId=${quote(identity.deviceId)}, Version=${quote(identity.version)}")
            if (!token.isNullOrBlank()) append(", Token=${quote(token)}")
        }
    }
}

data class ApiCredentials(
    val baseUrl: String, val accessToken: String, val userId: String,
    internal val route: Route = Route.REMOTE,
) {
    override fun toString(): String = "ApiCredentials(userId=$userId, accessToken=<redacted>)"
}

/** Enforced for all calls, including probes and media URL helpers. Never follows credential redirects. */
object EndpointSecurity {
    /**
     * Cleartext HTTP is limited to hosts that cannot be reached across the public internet:
     * loopback (including the emulator's 10.0.2.2), RFC 1918 LAN ranges, Tailscale's CGNAT range
     * 100.64.0.0/10, IPv6 loopback and unique-local addresses, and `.local` mDNS names.
     * Every other host requires HTTPS. The platform network security config permits cleartext,
     * so this check is the enforcement point.
     */
    fun allowsCleartext(host: String): Boolean {
        val name = host.lowercase()
        if (name == "localhost" || name == "::1") return true
        if (name.length > ".local".length && name.endsWith(".local") && name.all { it.isLetterOrDigit() || it == '-' || it == '.' } &&
            name.split('.').none(String::isEmpty)
        ) return true
        if (':' in name) return name.substringBefore(':').let { it.length == 4 && it[0] == 'f' && it[1] in "cd" }
        val octets = name.split('.')
        if (octets.size != 4 || octets.any { it.isEmpty() || it.length > 3 || !it.all(Char::isDigit) }) return false
        val (a, b) = octets.map(String::toInt).also { parts -> if (parts.any { it > 255 }) return false }
        return a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127)
    }

    fun allowsPrimary(url: HttpUrl): Boolean = url.isHttps || (url.scheme == "http" && allowsCleartext(url.host))

    fun validate(url: HttpUrl): HttpUrl {
        require(url.username.isEmpty() && url.password.isEmpty()) { "URL credentials are not supported" }
        require(url.scheme == "https" || (url.scheme == "http" && allowsCleartext(url.host))) {
            "HTTPS is required for this server host"
        }
        return url
    }
    fun baseUrl(value: String): HttpUrl {
        val url = validate(value.trim().toHttpUrl())
        require(url.query == null && url.fragment == null) { "Server URL must not contain a query or fragment" }
        return url.newBuilder().apply { if (!url.encodedPath.endsWith('/')) addPathSegment("") }.build()
    }
    fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean = a.scheme == b.scheme && a.host == b.host && a.port == b.port
}

class EndpointSecurityInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        try {
            EndpointSecurity.validate(request.url)
        } catch (_: IllegalArgumentException) {
            throw IOException("Request URL violates endpoint security policy")
        }
        return chain.proceed(request)
    }
}

class JellyfinApiException(val statusCode: Int) : IOException("Jellyfin request failed (HTTP $statusCode)")

class JellyfinApi internal constructor(
    mediaTimeouts: MediaHttpTimeouts,
    client: OkHttpClient = OkHttpClient(),
    val identity: ClientIdentity = ClientIdentity("Android", "finboy", BuildConfig.VERSION_NAME),
    val json: Json = JellyfinJson,
) {
    constructor(
        client: OkHttpClient = OkHttpClient(),
        identity: ClientIdentity = ClientIdentity("Android", "finboy", BuildConfig.VERSION_NAME),
        json: Json = JellyfinJson,
    ) : this(MediaHttpTimeouts(), client, identity, json)

    // Disable both redirect modes: no passwords, tokens, or Quick Connect secrets cross origins,
    // and no replay of sensitive POST bodies to a downgraded or alternate endpoint.
    val httpClient: OkHttpClient = client.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .addInterceptor(EndpointSecurityInterceptor())
        .build()

    internal val mediaClients = MediaHttpClients(httpClient, mediaTimeouts)

    private val probeClients = listOf(DIRECT_PROBE_TIMEOUT_MILLIS, PRIMARY_PROBE_TIMEOUT_MILLIS, DISCOVERY_TIMEOUT_MILLIS)
        .associateWith { timeout ->
            httpClient.newBuilder().callTimeout(timeout, TimeUnit.MILLISECONDS)
                .connectTimeout(timeout, TimeUnit.MILLISECONDS).readTimeout(timeout, TimeUnit.MILLISECONDS).build()
        }

    fun url(baseUrl: String, path: String, query: Map<String, String?> = emptyMap()): HttpUrl {
        val base = EndpointSecurity.baseUrl(baseUrl)
        val builder = base.newBuilder()
        path.trim('/').split('/').filter { it.isNotEmpty() }.forEach(builder::addPathSegment)
        query.forEach { (key, value) -> if (value != null) builder.addQueryParameter(key, value) }
        return builder.build().also { require(it.encodedPath.startsWith(base.encodedPath)) { "Request URL outside the server mount" } }
    }

    /** Resolves server-returned paths inside the configured Jellyfin mount. */
    fun resolveMediaUrl(credentials: ApiCredentials, relativeOrAbsolute: String): HttpUrl {
        val base = EndpointSecurity.baseUrl(credentials.baseUrl)
        val mount = base.encodedPath.trimEnd('/')
        val reference = if (relativeOrAbsolute.startsWith("/") && !relativeOrAbsolute.startsWith("//") && mount.isNotEmpty() &&
            relativeOrAbsolute != mount && !relativeOrAbsolute.startsWith("$mount/")) mount + relativeOrAbsolute else relativeOrAbsolute
        return validateMediaUrl(base, requireNotNull(base.resolve(reference)) { "Invalid media URL" })
    }

    private fun validateMediaUrl(base: HttpUrl, url: HttpUrl): HttpUrl {
        EndpointSecurity.validate(url)
        require(EndpointSecurity.sameOrigin(base, url)) { "Cross-origin media URL refused" }
        require(url.encodedPath.startsWith(base.encodedPath)) { "Media URL outside the server mount" }
        require(url.pathSegments.none { '/' in it || '\\' in it }) { "Invalid media path segment" }
        return url.newBuilder().apply {
            for (key in url.queryParameterNames) {
                if (key.lowercase() in mediaCredentialKeys) removeAllQueryParameters(key)
            }
            fragment(null)
        }.build()
    }

    /** Applies the same policy to every media request, including URLs read from playlists. */
    internal fun authorizeMediaRequest(credentials: ApiCredentials, request: Request): Request {
        val url = validateMediaUrl(EndpointSecurity.baseUrl(credentials.baseUrl), request.url)
        return request.newBuilder().url(url).withMediaAuthorization(credentials)
    }

    private fun Request.Builder.withMediaAuthorization(credentials: ApiCredentials): Request =
        removeHeader("Host")
            .removeHeader("X-Emby-Token").removeHeader("X-MediaBrowser-Token").removeHeader("X-Emby-Authorization")
            .header("Authorization", authorization(credentials.accessToken)).build()

    fun mediaRequest(credentials: ApiCredentials, relativeOrAbsolute: String, rangeStart: Long? = null): Request {
        require(rangeStart == null || rangeStart >= 0) { "Invalid byte range" }
        return Request.Builder().url(resolveMediaUrl(credentials, relativeOrAbsolute))
            .apply { if (rangeStart != null) header("Range", "bytes=$rangeStart-") }
            .withMediaAuthorization(credentials)
    }

    fun authorization(token: String? = null): String = AuthorizationHeader.build(identity, token)

    private suspend fun request(
        base: String, path: String, token: String? = null, method: String = "GET",
        query: Map<String, String?> = emptyMap(), body: String? = null, expectedStatus: Int? = null,
        requestClient: OkHttpClient = httpClient,
    ): String {
        val requestBody = when {
            body != null -> body.toRequestBody("application/json; charset=utf-8".toMediaType())
            method == "POST" -> "".toRequestBody(null)
            else -> null
        }
        val request = Request.Builder().url(url(base, path, query))
            .header("Authorization", authorization(token)).header("Accept", "application/json")
            .method(method, requestBody).build()
        return suspendCancellableCoroutine { continuation ->
            val call = requestClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            if (!it.isSuccessful || (expectedStatus != null && it.code != expectedStatus)) throw JellyfinApiException(it.code)
                            it.body?.string().orEmpty()
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }
    }

    private suspend inline fun <reified T> decode(body: String): T = withContext(Dispatchers.Default) {
        try {
            json.decodeFromString<T>(body)
        } catch (_: SerializationException) {
            // Decoder exceptions may include the raw response, including credentials.
            throw IOException("Invalid Jellyfin response")
        }
    }

    suspend fun publicInfo(baseUrl: String, probe: Boolean = false): PublicSystemInfo =
        if (probe) publicInfo(baseUrl, timeoutMillis = DIRECT_PROBE_TIMEOUT_MILLIS)
        else fetchPublicInfo(baseUrl, httpClient)

    // The outer deadline also covers OkHttp dispatcher queue time and response decoding.
    internal suspend fun publicInfo(baseUrl: String, timeoutMillis: Long): PublicSystemInfo =
        withTimeoutOrNull(timeoutMillis) { fetchPublicInfo(baseUrl, probeClients.getValue(timeoutMillis)) }
            ?: throw IOException("Server probe timed out")

    private suspend fun fetchPublicInfo(baseUrl: String, client: OkHttpClient): PublicSystemInfo =
        decode(request(baseUrl, "System/Info/Public", expectedStatus = 200, requestClient = client))

    suspend fun quickConnectEnabled(baseUrl: String): Boolean = decode(request(baseUrl, "QuickConnect/Enabled"))
    suspend fun initiateQuickConnect(baseUrl: String): QuickConnectResult =
        decode(request(baseUrl, "QuickConnect/Initiate", method = "POST"))
    suspend fun connectQuickConnect(baseUrl: String, secret: String): QuickConnectResult =
        decode(request(baseUrl, "QuickConnect/Connect", query = mapOf("secret" to secret)))
    suspend fun authenticateWithQuickConnect(baseUrl: String, secret: String): AuthenticationResult =
        decode(request(baseUrl, "Users/AuthenticateWithQuickConnect", method = "POST", body = json.encodeToString(QuickConnectAuth(secret))))
    suspend fun authenticateByName(baseUrl: String, username: String, password: String): AuthenticationResult =
        decode(request(baseUrl, "Users/AuthenticateByName", method = "POST", body = json.encodeToString(PasswordAuth(username, password))))

    suspend fun userViews(c: ApiCredentials): ItemPage = decode(request(c.baseUrl, "UserViews", c.accessToken, query = mapOf("UserId" to c.userId)))
    suspend fun resume(c: ApiCredentials, limit: Int = 20): ItemPage = decode(request(c.baseUrl, "UserItems/Resume", c.accessToken, query = fields(c) + mapOf("Limit" to "$limit", "MediaTypes" to "Video,Audio")))
    suspend fun nextUp(c: ApiCredentials, limit: Int = 20): ItemPage = decode(request(c.baseUrl, "Shows/NextUp", c.accessToken, query = fields(c) + mapOf("Limit" to "$limit")))
    suspend fun latest(c: ApiCredentials, parentId: String, limit: Int = 20): List<MediaItem> = decode(request(c.baseUrl, "Items/Latest", c.accessToken, query = fields(c) + mapOf("ParentId" to parentId, "Limit" to "$limit")))
    suspend fun items(c: ApiCredentials, query: Map<String, String?> = emptyMap()): ItemPage = decode(request(c.baseUrl, "Items", c.accessToken, query = fields(c) + query))
    suspend fun item(c: ApiCredentials, id: String): MediaItem = decode(request(c.baseUrl, "Items/${segment(id)}", c.accessToken, query = fields(c)))
    suspend fun localTrailers(c: ApiCredentials, id: String): List<MediaItem> =
        decode(request(c.baseUrl, "Items/${segment(id)}/LocalTrailers", c.accessToken, query = mapOf("UserId" to c.userId)))
    suspend fun seasons(c: ApiCredentials, seriesId: String): ItemPage = decode(request(c.baseUrl, "Shows/${segment(seriesId)}/Seasons", c.accessToken, query = fields(c)))
    suspend fun episodes(c: ApiCredentials, seriesId: String, seasonId: String? = null): ItemPage = decode(request(c.baseUrl, "Shows/${segment(seriesId)}/Episodes", c.accessToken, query = fields(c) + mapOf("SeasonId" to seasonId)))
    suspend fun similar(c: ApiCredentials, itemId: String, limit: Int = 12): ItemPage = decode(request(c.baseUrl, "Items/${segment(itemId)}/Similar", c.accessToken, query = fields(c) + mapOf("Limit" to "$limit")))
    suspend fun playbackInfo(c: ApiCredentials, itemId: String, request: PlaybackInfoRequest): PlaybackInfo =
        decode(request(c.baseUrl, "Items/${segment(itemId)}/PlaybackInfo", c.accessToken, "POST",
            body = json.encodeToString(request.copy(userId = c.userId)), requestClient = mediaClients.playbackInfo))
    suspend fun mediaSegments(c: ApiCredentials, itemId: String): MediaSegmentsResult = decode(request(c.baseUrl, "MediaSegments/${segment(itemId)}", c.accessToken))

    fun imageUrl(baseUrl: String, itemId: String, imageType: String = "Primary", tag: String? = null, fillWidth: Int = 600, quality: Int = 85): String {
        val width = fillWidth.coerceIn(1, 3840).toString()
        val size = if (imageType.equals("Logo", ignoreCase = true)) {
            mapOf("maxWidth" to width, "format" to "Png")
        } else {
            mapOf("fillWidth" to width)
        }
        return url(baseUrl, "Items/${segment(itemId)}/Images/${segment(imageType)}",
            mapOf("tag" to tag) + size + ("quality" to quality.coerceIn(1, 100).toString())).toString()
    }
    fun downloadUrl(c: ApiCredentials, itemId: String): HttpUrl = url(c.baseUrl, "Items/${segment(itemId)}/Download")
    fun subtitleUrl(c: ApiCredentials, itemId: String, mediaSourceId: String, index: Int): HttpUrl =
        url(c.baseUrl, "Videos/${segment(itemId)}/${segment(mediaSourceId)}/Subtitles/$index/Stream.vtt")
    fun trickplayPlaylistUrl(c: ApiCredentials, itemId: String, width: Int): HttpUrl = url(c.baseUrl, "Videos/${segment(itemId)}/Trickplay/$width/tiles.m3u8")
    fun trickplayTileUrl(c: ApiCredentials, itemId: String, width: Int, index: Int): HttpUrl = url(c.baseUrl, "Videos/${segment(itemId)}/Trickplay/$width/$index.jpg")
    fun audioStreamUrl(c: ApiCredentials, itemId: String, bitrate: Int = 96_000, universal: Boolean = false): HttpUrl =
        url(c.baseUrl, "Audio/${segment(itemId)}/${if (universal) "universal" else "stream.m4a"}", mapOf("UserId" to c.userId, "DeviceId" to identity.deviceId, "AudioCodec" to "aac", "AudioBitRate" to "$bitrate", "MaxAudioChannels" to "2", "Container" to "m4a", "Static" to "false"))
    suspend fun stopEncoding(c: ApiCredentials, playSessionId: String) {
        request(c.baseUrl, "Videos/ActiveEncodings", c.accessToken, "DELETE", mapOf("deviceId" to identity.deviceId, "playSessionId" to playSessionId))
    }
    suspend fun reportPlaying(c: ApiCredentials, report: PlaybackReport) { request(c.baseUrl, "Sessions/Playing", c.accessToken, "POST", body = json.encodeToString(report)) }
    suspend fun reportProgress(c: ApiCredentials, report: PlaybackReport) { request(c.baseUrl, "Sessions/Playing/Progress", c.accessToken, "POST", body = json.encodeToString(report)) }
    suspend fun reportStopped(c: ApiCredentials, report: PlaybackReport) { request(c.baseUrl, "Sessions/Playing/Stopped", c.accessToken, "POST", body = json.encodeToString(report)) }
    suspend fun setPlayed(c: ApiCredentials, itemId: String, played: Boolean): UserData = decode(request(c.baseUrl, "UserPlayedItems/${segment(itemId)}", c.accessToken, if (played) "POST" else "DELETE", mapOf("UserId" to c.userId)))
    suspend fun setFavorite(c: ApiCredentials, itemId: String, favorite: Boolean): UserData = decode(request(c.baseUrl, "UserFavoriteItems/${segment(itemId)}", c.accessToken, if (favorite) "POST" else "DELETE", mapOf("UserId" to c.userId)))

    private fun fields(c: ApiCredentials): Map<String, String?> = mapOf("UserId" to c.userId, "Fields" to ITEM_FIELDS, "ImageTypeLimit" to "1", "EnableImageTypes" to "Primary,Backdrop,Thumb,Logo")
    private fun segment(value: String): String {
        require(value.isNotBlank() && value.none { it == '/' || it == '\\' || it == '?' || it == '#' } && value != "." && value != "..") { "Invalid path identifier" }
        return value
    }
    companion object {
        private val mediaCredentialKeys = setOf("api_key", "apikey", "access_token", "x-emby-token", "x-mediabrowser-token")
        const val ITEM_FIELDS = "PrimaryImageAspectRatio,BasicSyncInfo,Overview,MediaSources,MediaStreams,RunTimeTicks,Genres,UserData,People,Chapters,Trickplay,SortName,DateCreated"
    }
}

@Serializable private data class PasswordAuth(@SerialName("Username") val username: String, @SerialName("Pw") val password: String)
@Serializable private data class QuickConnectAuth(@SerialName("Secret") val secret: String)
