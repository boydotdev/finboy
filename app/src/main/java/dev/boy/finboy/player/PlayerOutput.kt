package dev.boy.finboy.player

import android.content.Context
import android.media.MediaRouter
import android.media.MediaRouter2
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

internal data class AudioOutput(
    val current: String = "Phone",
    val routes: List<MediaRouter.RouteInfo> = emptyList(),
    val selected: MediaRouter.RouteInfo? = null,
    val showSystemPicker: () -> Boolean = { false },
    val select: (MediaRouter.RouteInfo) -> Unit = {},
)

@Composable
internal fun rememberAudioOutput(): AudioOutput {
    val context = LocalContext.current
    val router = remember(context) { context.getSystemService(Context.MEDIA_ROUTER_SERVICE) as? MediaRouter }
    val output = remember(router) { mutableStateOf(router?.audioOutput(context) ?: AudioOutput()) }
    DisposableEffect(router, context) {
        if (router == null) return@DisposableEffect onDispose {}
        val callback = object : MediaRouter.SimpleCallback() {
            private fun refresh() { output.value = router.audioOutput(context) }

            override fun onRouteSelected(router: MediaRouter, type: Int, info: MediaRouter.RouteInfo) = refresh()
            override fun onRouteUnselected(router: MediaRouter, type: Int, info: MediaRouter.RouteInfo) = refresh()
            override fun onRouteAdded(router: MediaRouter, info: MediaRouter.RouteInfo) = refresh()
            override fun onRouteRemoved(router: MediaRouter, info: MediaRouter.RouteInfo) = refresh()
            override fun onRouteChanged(router: MediaRouter, info: MediaRouter.RouteInfo) = refresh()
        }
        router.addCallback(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, callback)
        output.value = router.audioOutput(context)
        onDispose { router.removeCallback(callback) }
    }
    return output.value
}

private fun MediaRouter.audioOutput(context: Context): AudioOutput {
    val type = MediaRouter.ROUTE_TYPE_LIVE_AUDIO
    val selected = getSelectedRoute(type)
    val routes = List(routeCount) { getRouteAt(it) }.filter { it.isEnabled && it.supportedTypes and type != 0 }
    return AudioOutput(
        current = selected?.takeUnless { it == defaultRoute }?.name?.toString() ?: "Phone",
        routes = routes,
        selected = selected,
        showSystemPicker = {
            Build.VERSION.SDK_INT >= 34 && bestEffort(false) {
                MediaRouter2.getInstance(context).showSystemOutputSwitcher()
            }
        },
        select = { selectRoute(type, it) },
    )
}
