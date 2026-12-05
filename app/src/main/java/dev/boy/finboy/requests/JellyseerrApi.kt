package dev.boy.finboy.requests

import dev.boy.finboy.BuildConfig
import dev.boy.finboy.core.api.EndpointSecurity
import dev.boy.finboy.core.api.JellyfinJson
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink

/**
 * Cleartext HTTP follows [EndpointSecurity.allowsCleartext]: loopback, private LAN, Tailscale and `.local`
 * hosts only. The raw URI host must match the parsed host so encoded or Unicode look-alikes cannot
 * slip past the private-host check. [allowDebugHttp] is kept for callers and has no extra effect.
 */
@Suppress("UNUSED_PARAMETER")
fun normalizeJellyseerrUrl(raw: String, allowDebugHttp: Boolean = false): String {
    val value = raw.trim()
    val uri = try {
        URI(value)
    } catch (_: URISyntaxException) {
        throw IllegalArgumentException("Invalid server URL")
    }
    require(!uri.rawAuthority.isNullOrBlank() && uri.rawUserInfo == null && '@' !in uri.rawAuthority) {
        "Enter a server URL with a host and no credentials"
    }
    require(uri.rawQuery == null && uri.rawFragment == null) { "Server URL cannot contain a query or fragment" }
    val url = value.toHttpUrl()
    require(url.isHttps || (uri.host?.removeSurrounding("[", "]")?.lowercase() == url.host && EndpointSecurity.allowsCleartext(url.host))) {
        "HTTPS is required for this server host"
    }
    return url.toString().trimEnd('/')
}

class JellyseerrEdgeException : IOException("Jellyseerr returned a web page. Check the server URL or Cloudflare access.")
class JellyseerrUnreachableException(cause: IOException) : IOException("Couldn’t reach Jellyseerr. Check your connection and server URL.", cause)

private val sessionErrors = setOf("unauthorized", "cookie 'connect.sid' required", "'x-api-key' header required")

class JellyseerrApiException(val statusCode: Int, val serverMessage: String?, val sessionExpired: Boolean = false) :
    IOException(serverMessage ?: when (statusCode) {
        in 300..399 -> "Jellyseerr redirected the request. Check the server URL or Cloudflare access."
        401 -> "Couldn’t verify sign-in with Jellyseerr (HTTP 401)."
        403 -> "Your account does not have permission for this action."
        in 500..599 -> "Jellyseerr is unavailable (HTTP $statusCode). Try again later."
        else -> "Jellyseerr request failed (HTTP $statusCode)."
    })

data class JellyseerrLogin(val user: JellyseerrUserDto, val sessionCookie: String) {
    override fun toString(): String = "JellyseerrLogin(userId=${user.id})"
}

class JellyseerrApi(
    client: OkHttpClient = OkHttpClient(),
    private val json: Json = JellyfinJson,
    private val allowDebugHttp: Boolean = BuildConfig.DEBUG,
) {
    private val httpClient = client.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun normalizeUrl(raw: String): String = normalizeJellyseerrUrl(raw, allowDebugHttp)

    private class Payload(val body: String, val cookie: String?)
    private fun apiError(response: Response, prefix: String): JellyseerrApiException {
        val error = runCatching { json.parseToJsonElement(prefix) as? JsonObject }.getOrNull()
        val message = (error?.get("message") as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)
        val subtype = response.body?.contentType()?.subtype
        val jsonResponse = subtype == null || subtype == "json"
        val expired = response.code == 401 && jsonResponse && error != null &&
            error.keys.all { it == "message" || it == "errors" } && (error["errors"] == null || error["errors"] is JsonArray) &&
            message?.trim()?.lowercase()?.trimEnd('.') in sessionErrors
        return JellyseerrApiException(response.code, message, expired)
    }

    // A create may have reached Jellyseerr even if a gateway or connection asks OkHttp to retry.
    private fun RequestBody.oneShot() = object : RequestBody() {
        override fun isOneShot() = true
        override fun contentType() = this@oneShot.contentType()
        override fun contentLength() = this@oneShot.contentLength()
        override fun writeTo(sink: BufferedSink) = this@oneShot.writeTo(sink)
    }

    private suspend fun request(
        baseUrl: String, path: String, sessionCookie: String? = null, method: String = "GET",
        query: Map<String, String> = emptyMap(), body: JsonObject? = null, captureCookie: Boolean = false,
    ): Payload {
        val url = normalizeUrl(baseUrl).toHttpUrl().newBuilder().addPathSegments("api/v1/$path").apply {
            query.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        val requestBody = when {
            body != null -> body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()).let {
                if (method == "POST" && path == "request") it.oneShot() else it
            }
            method == "POST" -> "".toRequestBody(null)
            else -> null
        }
        val request = Request.Builder().url(url).method(method, requestBody).header("Accept", "application/json").apply {
            if (sessionCookie != null) {
                require(sessionCookie.startsWith("connect.sid=") && ';' !in sessionCookie) { "Invalid session cookie" }
                header("Cookie", sessionCookie)
            }
        }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = httpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(JellyseerrUnreachableException(e))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val payload = response.use {
                            if (method == "DELETE" && it.isSuccessful && (it.code == 204 || it.body?.source()?.exhausted() != false))
                                return@use Payload("", null)
                            val prefix = it.peekBody(8192).string().trimStart().removePrefix("\uFEFF").trimStart()
                            if (it.code !in 300..399 && (it.body?.contentType()?.subtype?.contains("html", true) == true ||
                                    prefix.startsWith("<"))) throw JellyseerrEdgeException()
                            if (!it.isSuccessful) throw apiError(it, prefix)
                            if (method == "DELETE") throw JellyseerrApiException(it.code, "Jellyseerr didn’t confirm the cancellation.")
                            val cookie = if (captureCookie) Cookie.parseAll(url, it.headers)
                                .lastOrNull { c -> c.name == "connect.sid" && c.value.isNotEmpty() && c.expiresAt > System.currentTimeMillis() }
                                ?.let { c -> "connect.sid=${c.value}" } else null
                            Payload(it.body?.string().orEmpty(), cookie)
                        }
                        if (continuation.isActive) continuation.resume(payload)
                    } catch (e: Exception) {
                        val failure = if (e is IOException && e !is JellyseerrApiException && e !is JellyseerrEdgeException)
                            JellyseerrUnreachableException(e) else e
                        if (continuation.isActive) continuation.resumeWithException(failure)
                    }
                }
            })
        }
    }

    private suspend inline fun <reified T> decode(payload: Payload): T = withContext(Dispatchers.Default) {
        try {
            json.decodeFromString<T>(payload.body)
        } catch (_: SerializationException) {
            throw IOException("Invalid Jellyseerr response")
        }
    }

    suspend fun getStatus(baseUrl: String): JellyseerrStatusDto = decode(request(baseUrl, "status"))
    suspend fun getPublicSettings(baseUrl: String): JellyseerrPublicSettingsDto = decode(request(baseUrl, "settings/public"))

    private suspend fun login(baseUrl: String, path: String, body: JsonObject): JellyseerrLogin {
        val response = try {
            request(baseUrl, path, method = "POST", body = body, captureCookie = true)
        } catch (e: JellyseerrApiException) {
            if (e.statusCode == 403 && e.serverMessage.isNullOrBlank())
                throw JellyseerrApiException(403, "Jellyseerr refused sign-in. Check your credentials or ask your administrator to enable sign-in.")
            throw e
        }
        return JellyseerrLogin(decode(response), response.cookie ?: throw IOException("Missing Jellyseerr session cookie"))
    }

    suspend fun signInJellyfin(baseUrl: String, username: String, password: String): JellyseerrLogin =
        login(baseUrl, "auth/jellyfin", buildJsonObject { put("username", username); put("password", password) })

    suspend fun signInLocal(baseUrl: String, email: String, password: String): JellyseerrLogin =
        login(baseUrl, "auth/local", buildJsonObject { put("email", email); put("password", password) })

    private suspend fun validateEmptyOrJson(payload: Payload) {
        if (payload.body.isNotBlank()) decode<JsonObject>(payload)
    }

    suspend fun getQuota(baseUrl: String, sessionCookie: String?, userId: Int): JellyseerrQuotaDto =
        decode(request(baseUrl, "user/$userId/quota", sessionCookie))

    suspend fun getMe(baseUrl: String, sessionCookie: String?): JellyseerrUserDto =
        decode(request(baseUrl, "auth/me", sessionCookie))

    suspend fun logout(baseUrl: String, sessionCookie: String?) {
        validateEmptyOrJson(request(baseUrl, "auth/logout", sessionCookie, "POST"))
    }

    private suspend fun discover(baseUrl: String, cookie: String?, path: String, page: Int): JellyseerrDiscoverPageDto =
        decode(request(baseUrl, "discover/$path", cookie, query = mapOf("page" to page.toString())))

    suspend fun discoverTrending(baseUrl: String, sessionCookie: String?, page: Int = 1) =
        discover(baseUrl, sessionCookie, "trending", page)
    suspend fun discoverMovies(baseUrl: String, sessionCookie: String?, page: Int = 1) =
        discover(baseUrl, sessionCookie, "movies", page)
    suspend fun discoverTv(baseUrl: String, sessionCookie: String?, page: Int = 1) =
        discover(baseUrl, sessionCookie, "tv", page)
    suspend fun discoverUpcoming(baseUrl: String, sessionCookie: String?, page: Int = 1) =
        discover(baseUrl, sessionCookie, "movies/upcoming", page)

    suspend fun discoverUpcomingTv(baseUrl: String, sessionCookie: String?, page: Int = 1) =
        discover(baseUrl, sessionCookie, "tv/upcoming", page)

    suspend fun search(baseUrl: String, sessionCookie: String?, query: String, page: Int = 1): JellyseerrDiscoverPageDto =
        decode(request(baseUrl, "search", sessionCookie, query = mapOf("query" to query, "page" to page.toString())))

    suspend fun getMovieDetails(baseUrl: String, sessionCookie: String?, tmdbId: Int): JellyseerrMovieDetailsDto =
        decode(request(baseUrl, "movie/$tmdbId", sessionCookie))

    suspend fun getTvDetails(baseUrl: String, sessionCookie: String?, tmdbId: Int): JellyseerrTvDetailsDto =
        decode(request(baseUrl, "tv/$tmdbId", sessionCookie))

    suspend fun listRequests(baseUrl: String, sessionCookie: String?, userId: Int, take: Int = 25, skip: Int = 0): JellyseerrRequestPageDto =
        decode(request(baseUrl, "request", sessionCookie, query = mapOf(
            "take" to take.toString(), "skip" to skip.toString(), "requestedBy" to userId.toString(),
            "sort" to "added", "sortDirection" to "desc", "filter" to "all",
        )))

    suspend fun createMovieRequest(baseUrl: String, sessionCookie: String?, tmdbId: Int): JellyseerrMediaRequestDto =
        decode(request(baseUrl, "request", sessionCookie, "POST", body = buildJsonObject {
            put("mediaType", "movie")
            put("mediaId", tmdbId)
        }))

    suspend fun createTvRequest(baseUrl: String, sessionCookie: String?, tmdbId: Int, seasons: List<Int>?): JellyseerrMediaRequestDto {
        require(seasons == null || seasons.isNotEmpty() && seasons.all { it >= 0 }) { "Choose at least one valid season" }
        return decode(request(baseUrl, "request", sessionCookie, "POST", body = buildJsonObject {
            put("mediaType", "tv")
            put("mediaId", tmdbId)
            if (seasons == null) put("seasons", "all")
            else putJsonArray("seasons") { seasons.distinct().sorted().forEach { add(it) } }
        }))
    }

    suspend fun deleteRequest(baseUrl: String, sessionCookie: String?, requestId: Int) {
        request(baseUrl, "request/$requestId", sessionCookie, "DELETE")
    }
}
