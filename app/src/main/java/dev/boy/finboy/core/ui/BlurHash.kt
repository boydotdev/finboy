package dev.boy.finboy.core.ui

import android.graphics.Bitmap
import android.util.LruCache
import kotlin.math.*

/** Bounded BlurHash decoder. Invalid/untrusted artwork hashes simply yield no placeholder. */
object BlurHash {
 private const val BASE83 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~"
 private val cache = LruCache<String, Bitmap>(128)

 @Synchronized fun decode(hash: String?, width: Int = 32, height: Int = 32): Bitmap? {
  if (hash == null || hash.length !in 6..166 || width !in 1..128 || height !in 1..128) return null
  val key = "$hash|$width|$height"
  cache.get(key)?.let { return it }
  return runCatching {
   fun value(start: Int, end: Int): Int {
    var result = 0
    for (index in start until end) { val digit = BASE83.indexOf(hash[index]); require(digit >= 0); result = result * 83 + digit }
    return result
   }
   val size = value(0, 1); val nx = size % 9 + 1; val ny = size / 9 + 1
   require(nx in 1..9 && ny in 1..9 && hash.length == 4 + 2 * nx * ny)
   val maximum = (value(1, 2) + 1) / 166f
   fun linear(v: Int): Float { val s = v / 255f; return if (s <= 0.04045f) s / 12.92f else ((s + 0.055f) / 1.055f).pow(2.4f) }
   fun signedSquare(v: Float) = sign(v) * v * v
   val colors = Array(nx * ny) { i ->
    if (i == 0) { val dc = value(2, 6); require(dc <= 0xFFFFFF); floatArrayOf(linear(dc shr 16), linear((dc shr 8) and 255), linear(dc and 255)) }
    else { val ac = value(4 + i * 2, 6 + i * 2); require(ac < 19 * 19 * 19); floatArrayOf(signedSquare((ac / (19 * 19) - 9) / 9f) * maximum, signedSquare((ac / 19 % 19 - 9) / 9f) * maximum, signedSquare((ac % 19 - 9) / 9f) * maximum) }
   }
   fun srgb(v: Float): Int { val c = v.coerceIn(0f, 1f); return ((if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1 / 2.4f) - 0.055f) * 255 + 0.5f).toInt() }
   val pixels = IntArray(width * height)
   for (y in 0 until height) for (x in 0 until width) {
    var r = 0f; var g = 0f; var b = 0f
    for (j in 0 until ny) for (i in 0 until nx) {
     val basis = (cos(PI * x * i / width) * cos(PI * y * j / height)).toFloat(); val c = colors[i + j * nx]
     r += c[0] * basis; g += c[1] * basis; b += c[2] * basis
    }
    pixels[x + y * width] = (255 shl 24) or (srgb(r) shl 16) or (srgb(g) shl 8) or srgb(b)
   }
   Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
  }.getOrNull()?.also { cache.put(key, it) }
 }
}
