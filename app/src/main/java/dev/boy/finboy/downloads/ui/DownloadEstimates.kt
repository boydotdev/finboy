package dev.boy.finboy.downloads.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.boy.finboy.core.api.MediaItem
import dev.boy.finboy.core.data.DownloadEstimate
import dev.boy.finboy.core.data.DownloadManager
import dev.boy.finboy.core.data.DownloadSnapshot
import dev.boy.finboy.core.data.DownloadStatus
import dev.boy.finboy.core.data.QualityProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.conflate

internal data class EstimateKey(val item: MediaItem, val profile: QualityProfile)

@Composable
internal fun rememberDownloadEstimates(
    manager: DownloadManager,
    requests: List<EstimateKey>,
    capBytes: Long?,
    snapshot: DownloadSnapshot,
): Map<EstimateKey, DownloadEstimate?> {
    // A missing key is loading. A present null means the storage check failed.
    var results by remember(manager, requests, capBytes) { mutableStateOf(emptyMap<EstimateKey, DownloadEstimate?>()) }
    val currentSnapshot by rememberUpdatedState(snapshot)
    LaunchedEffect(manager, requests, capBytes) {
        snapshotFlow {
            val reserved = unwrittenReservations(currentSnapshot)
            currentSnapshot.totalFinboyBytes.addBytes(reserved) to (currentSnapshot.deviceFreeBytes - reserved)
        }.conflate().collect {
            results = coroutineScope {
                requests.map { key ->
                    async {
                        val estimate = try {
                            manager.estimate(key.item, key.profile)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        key to estimate
                    }
                }.awaitAll().toMap()
            }
        }
    }
    return results
}

internal fun Long.addBytes(bytes: Long): Long =
    if (Long.MAX_VALUE - this < bytes) Long.MAX_VALUE else this + bytes

private fun unwrittenReservations(snapshot: DownloadSnapshot): Long =
    snapshot.entries.asSequence()
        .filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
        .fold(0L) { used, row ->
            used.addBytes((row.estimatedBytes - row.onDiskBytes.coerceAtLeast(0)).coerceAtLeast(0))
        }

internal fun capHeadroom(snapshot: DownloadSnapshot, capBytes: Long): Long =
    capBytes - snapshot.totalFinboyBytes.coerceAtLeast(0).addBytes(unwrittenReservations(snapshot))

internal fun downloadError(exception: Exception, fallback: String): String {
    if (exception is CancellationException) throw exception
    return when (exception.message) {
        "Download storage cap reached" -> "Your download storage cap has been reached. Free up space or raise the cap in Settings."
        "Insufficient free storage" -> "There isn’t enough free storage on this device. Free some space and try again."
        "Sign in to download", "Download account changed" -> "Sign in to the current account and try again."
        "Select a playable item" -> "Choose a playable title to download."
        else -> fallback
    }
}
