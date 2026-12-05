package dev.boy.finboy.player

import dev.boy.finboy.core.api.ApiCredentials
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.api.MediaHttpRequest
import java.io.IOException
import okhttp3.Call
import okhttp3.Request

internal class AuthorizedMediaCallFactory(
    private val api: JellyfinApi,
    private val mediaRequest: MediaHttpRequest = MediaHttpRequest.STATIC,
    private val credentials: () -> ApiCredentials?,
) : Call.Factory {
    override fun newCall(request: Request): Call {
        val account = credentials() ?: throw IOException("Playback account unavailable")
        val authorized = try {
            api.authorizeMediaRequest(account, request)
        } catch (_: IllegalArgumentException) {
            throw IOException("Media request violates endpoint security policy")
        }
        return api.mediaClients.forRequest(mediaRequest, account.route).newCall(authorized)
    }
}
