package dev.boy.finboy.requests

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.ImageLoader
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.SuccessResult

/** Offline art with both bright and dark areas to exercise scrims, cropping and glass edges. */
@Composable
internal fun WithRequestsScreenshotArtwork(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val loader = remember(context) {
        val landscape = BitmapDrawable(context.resources, screenshotLandscape(840, 400))
        val portrait = BitmapDrawable(context.resources, screenshotLandscape(180, 270))
        ImageLoader.Builder(context).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain) = SuccessResult(
                    drawable = if (chain.request.data == "fixture:backdrop") landscape else portrait,
                    request = chain.request,
                    dataSource = DataSource.MEMORY,
                )
            })
        }.build()
    }
    DisposableEffect(loader) { onDispose { loader.shutdown() } }
    CompositionLocalProvider(LocalRequestImageLoader provides loader, content = content)
}

private fun screenshotLandscape(width: Int, height: Int): Bitmap {
    val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(image).apply { scale(width / 840f, height / 400f) }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(
        0f, 0f, 0f, 325f,
        intArrayOf(Color.rgb(17, 21, 47), Color.rgb(87, 91, 148), Color.rgb(247, 175, 156)),
        null, Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, 840f, 400f, paint)
    paint.shader = null
    paint.color = Color.rgb(255, 219, 187)
    canvas.drawCircle(544f, 131f, 55f, paint)
    fun ridge(color: Int, elevation: Float) {
        paint.color = color
        val path = Path().apply {
            moveTo(0f, 240f + elevation)
            cubicTo(155f, 165f + elevation, 244f, 262f + elevation, 383f, 272f + elevation)
            cubicTo(550f, 290f + elevation, 626f, 190f + elevation, 840f, 205f + elevation)
            lineTo(840f, 400f)
            lineTo(0f, 400f)
            close()
        }
        canvas.drawPath(path, paint)
    }
    ridge(Color.rgb(80, 76, 117), 0f)
    ridge(Color.rgb(57, 48, 94), 45f)
    ridge(Color.rgb(27, 25, 58), 94f)
    return image
}
