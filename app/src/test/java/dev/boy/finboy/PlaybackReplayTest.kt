package dev.boy.finboy

import dev.boy.finboy.app.retryPlaybackWithBackoff
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackReplayTest {
 @Test fun transientFailuresRetryWithoutAnotherNetworkEvent() = runTest {
  var pending = true
  val attempts = mutableListOf<Long>()
  retryPlaybackWithBackoff({ pending }) {
   attempts += currentTime
   if (attempts.size < 3) throw IOException("Fixture transient failure")
   pending = false
  }
  assertEquals(listOf(1_000L, 3_000L, 7_000L), attempts)
  assertFalse(pending)
 }
 @Test fun backoffNeverExceedsThirtySeconds() = runTest {
  var count = 0; val attempts = mutableListOf<Long>()
  retryPlaybackWithBackoff({ count < 10 }) { attempts += currentTime; count++ }
  assertEquals(10, count)
  assertEquals(30_000L, attempts.last() - attempts[attempts.lastIndex - 1])
  assertTrue(attempts.zipWithNext().all { (a, b) -> b - a <= 30_000L })
 }
 @Test fun queueDrainedDuringBackoffSkipsTheRetry() = runTest {
  var pending = true
  var attempts = 0
  launch { delay(500); pending = false }
  retryPlaybackWithBackoff({ pending }) { attempts++ }
  assertEquals(0, attempts)
 }
 @Test fun ownerCancellationStopsFurtherReplay() = runTest {
  var attempts = 0
  val job = launch { retryPlaybackWithBackoff({ true }) { attempts++ } }
  advanceTimeBy(1_001)
  job.cancelAndJoin()
  advanceTimeBy(60_000)
  assertEquals(1, attempts)
 }
}
