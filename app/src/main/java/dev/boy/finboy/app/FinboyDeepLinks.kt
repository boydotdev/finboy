package dev.boy.finboy.app

import java.net.URI
import java.net.URISyntaxException

internal object FinboyDeepLinks {
    const val DOWNLOADS_URI = "finboy://downloads"
    private val itemPath = Regex("/[A-Za-z0-9-]{1,64}")

    sealed interface Destination {
        data class Tab(val route: AppRoute) : Destination
        data class Item(val id: String) : Destination
    }

    fun parse(value: String): Destination? {
        val uri = try { URI(value) } catch (_: URISyntaxException) { return null }
        if (uri.scheme != "finboy" || uri.rawQuery != null || uri.rawFragment != null) return null

        val path = uri.rawPath ?: return null
        if (uri.rawAuthority == "item" && itemPath.matches(path)) return Destination.Item(path.substring(1))
        if (path.isNotEmpty()) return null
        val route = when (uri.rawAuthority) {
            "home" -> AppRoute.HOME
            "library" -> AppRoute.LIBRARY
            "requests" -> AppRoute.REQUESTS
            "downloads" -> AppRoute.DOWNLOADS
            "search" -> AppRoute.SEARCH
            else -> return null
        }
        return Destination.Tab(route)
    }
}

/** Each delivery has its own identity, including repeated links to the same destination. */
internal class PendingDeepLink(
    val uri: String,
    val destination: FinboyDeepLinks.Destination,
    val accountKey: String? = null,
)
