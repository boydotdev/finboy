package dev.boy.finboy.app

import dev.boy.finboy.core.api.Route
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.HomeSnapshot

internal fun offlineStartupRoute(
    firstEndpoint: Route,
    accountKey: String,
    home: HomeSnapshot,
    downloads: DownloadSnapshot,
): AppRoute {
    val hasHomeContent = home.accountKey == accountKey && (
        home.continueWatching.isNotEmpty() || home.nextUp.isNotEmpty() || home.libraries.isNotEmpty() ||
            home.recentlyAdded.values.any { it.isNotEmpty() }
        )
    return if (firstEndpoint == Route.OFFLINE && !hasHomeContent && downloads.completed.isNotEmpty()) {
        AppRoute.DOWNLOADS
    } else {
        AppRoute.HOME
    }
}
