package dev.boy.finboy.requests

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.CachePolicy
import coil.request.ImageRequest
import dev.boy.finboy.core.ui.FinboyMotion
import dev.boy.finboy.core.ui.LocalReduceMotion

internal val LocalRequestImageLoader = staticCompositionLocalOf<ImageLoader?> { null }
internal val LocalRequestsOffline = staticCompositionLocalOf { false }

internal fun requestArtworkModel(context: Context, url: String, offline: Boolean, animate: Boolean): ImageRequest =
    ImageRequest.Builder(context).data(url)
        .networkCachePolicy(if (offline) CachePolicy.DISABLED else CachePolicy.ENABLED)
        .crossfade(if (animate) FinboyMotion.Fast else 0)
        .build()

@Composable
internal fun RequestArtwork(
    url: String?,
    modifier: Modifier,
    contentDescription: String? = null,
    onState: ((AsyncImagePainter.State) -> Unit)? = null,
) {
    val loader = LocalRequestImageLoader.current
    if (loader == null || url == null) {
        Box(modifier)
        return
    }
    val context = LocalContext.current
    val offline = LocalRequestsOffline.current
    val animate = !LocalReduceMotion.current
    val model = remember(context, url, offline, animate) { requestArtworkModel(context, url, offline, animate) }
    AsyncImage(
        model = model,
        contentDescription = contentDescription,
        imageLoader = loader,
        modifier = modifier,
        contentScale = ContentScale.Crop,
        onState = onState,
    )
}
