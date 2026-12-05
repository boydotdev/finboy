package dev.boy.finboy.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Session-scoped retries. Backoff is capped; cancellation stops immediately on owner change. */
internal suspend fun retryPlaybackWithBackoff(
 hasPending: () -> Boolean,
 replay: suspend () -> Unit,
) {
 var backoffMillis = 1_000L
 while (currentCoroutineContext().isActive && hasPending()) {
  delay(backoffMillis)
  if (!hasPending()) return
  try { replay() }
  catch (cancel: CancellationException) { throw cancel }
  catch (_: Exception) { /* The durable queue remains the source of truth. */ }
  backoffMillis = (backoffMillis * 2).coerceAtMost(30_000L)
 }
}
