package dev.boy.finboy.core.data

import android.content.Context
import coil.request.CachePolicy
import coil.request.ImageRequest
import dev.boy.finboy.core.api.JellyfinApi

class ArtworkRequests(
    private val context: Context,
    private val api: JellyfinApi,
    private val auth: AuthRepository,
) {
    fun request(accountKey: String, ref: ArtworkRef, widthPx: Int): ImageRequest? =
        request(accountKey, ref.itemId, ref.imageType, ref.tag, widthPx)

    fun request(accountKey: String, itemId: String, imageType: String, tag: String?, widthPx: Int): ImageRequest? {
        val credentials = auth.credentialsFor(accountKey)
        val baseUrl = credentials?.baseUrl
            ?: auth.accounts.value.firstOrNull { it.accountKey == accountKey }?.server?.primaryUrl
            ?: return null
        val key = "$accountKey|$itemId|$imageType|$tag|$widthPx"
        return ImageRequest.Builder(context)
            .data(api.imageUrl(baseUrl, itemId, imageType, tag, fillWidth = widthPx))
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .crossfade(180)
            .apply {
                if (credentials == null) networkCachePolicy(CachePolicy.DISABLED)
                else addHeader("Authorization", api.authorization(credentials.accessToken))
            }
            .build()
    }
}
