package dev.boy.finboy

import dev.boy.finboy.core.ui.BlurHash
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BlurHashTest {
 @Test fun cachedImagesMatchHashAndBothDimensions() {
  val black = requireNotNull(BlurHash.decode("000000", 7, 11))
  assertSame(black, BlurHash.decode("000000", 7, 11))
  assertNotSame(black, BlurHash.decode("000001", 7, 11))
  assertNotSame(black, BlurHash.decode("000000", 8, 11))
  assertNotSame(black, BlurHash.decode("000000", 7, 12))
 }
 @Test fun cacheReleasesLeastRecentlyUsedPlaceholder() {
  val first = requireNotNull(BlurHash.decode("000000", 1, 1))
  for (width in 1..128) requireNotNull(BlurHash.decode("000000", width, 2))
  assertNotSame(first, BlurHash.decode("000000", 1, 1))
 }
 @Test fun singleComponentBlackIsUniformAndOpaque() {
  val image = requireNotNull(BlurHash.decode("000000", 7, 11))
  assertEquals(7, image.width); assertEquals(11, image.height)
  for (y in 0 until 11) for (x in 0 until 7) assertEquals(0xFF000000.toInt(), image.getPixel(x, y))
 }
 @Test fun malformedHashesAndOversizedAllocationDegradeSafely() {
  listOf(null, "", "invalid", "💥00000", "~00000").forEach { assertNull(BlurHash.decode(it)) }
  assertNull(BlurHash.decode("000000", 4096, 4096))
 }
 @Test fun referenceHashHasVaryingPixelsAndRequestedBounds() {
  val image = requireNotNull(BlurHash.decode("LEHV6nWB2yk8pyo0adR*.7kCMdnj", 32, 18))
  assertEquals(32, image.width); assertEquals(18, image.height)
  assertNotEquals(image.getPixel(0, 0), image.getPixel(31, 17))
 }
}
