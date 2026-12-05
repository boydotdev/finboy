package dev.boy.finboy.browse

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.ImageLoader
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult

/** Bright title art in the same part of the card as the app's title, with no network dependency. */
@Composable
internal fun rememberBusyBrowseArtwork(
    onMissingLogo: () -> Unit = {},
    onLoaded: () -> Unit = {},
): BrowseArtworkEnv {
    val context = LocalContext.current
    val artwork = remember(context) {
        val size = 640
        val image = Bitmap.createBitmap(size, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, 640f, 360f, intArrayOf(0xFF234673.toInt(), 0xFFF7A990.toInt(), 0xFFFFDB95.toInt()),
            null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, 640f, 360f, paint)
        paint.shader = null
        for (column in 0..7) {
            val x = column * 96f - 32f
            paint.color = if (column % 2 == 0) 0xB7FFF7C7.toInt() else 0xB79B5C7F.toInt()
            canvas.drawOval(x, 28f + column * 9f, x + 180f, 326f, paint)
        }
        paint.color = Color.WHITE
        paint.textSize = 79f
        paint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        canvas.drawText("NORTHERN SKY", 32f, 265f, paint)
        paint.textSize = 24f
        canvas.drawText("A STORM IS COMING", 38f, 298f, paint)
        val drawable = BitmapDrawable(context.resources, image)
        val logo = Bitmap.createBitmap(510, 142, Bitmap.Config.ARGB_8888)
        paint.textSize = 60f
        paint.color = 0xFFFFD9AC.toInt()
        Canvas(logo).drawText("S I G N A L", 0f, 88f, paint)
        val clearLogo = BitmapDrawable(context.resources, logo)
        val loader = ImageLoader.Builder(context).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain) = when (chain.request.data) {
                    "fixture:clear-logo" -> SuccessResult(clearLogo, chain.request, DataSource.MEMORY_CACHE)
                    "fixture:uncached-logo" -> ErrorResult(null, chain.request, IllegalStateException("Cache miss"))
                    else -> SuccessResult(drawable, chain.request, DataSource.MEMORY_CACHE)
                }
            })
        }.build()
        BrowseArtworkEnv(
            resolver = ArtworkResolver { ref, _ ->
                ImageRequest.Builder(context).apply {
                    when {
                        ref.imageType != "Logo" -> data("fixture:busy-backdrop")
                        ref.tag == "uncached" -> {
                            data("fixture:uncached-logo")
                            networkCachePolicy(CachePolicy.DISABLED)
                        }
                        else -> data("fixture:clear-logo")
                    }
                    listener(onSuccess = { _, _ -> onLoaded() }, onError = { _, _ -> onMissingLogo() })
                }.build()
            },
            imageLoader = loader,
        )
    }
    DisposableEffect(artwork) { onDispose { artwork.imageLoader?.shutdown() } }
    return artwork
}
