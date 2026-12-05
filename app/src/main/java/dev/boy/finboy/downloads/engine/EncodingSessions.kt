package dev.boy.finboy.downloads.engine

import dev.boy.finboy.app.AppContainer
import dev.boy.finboy.core.api.ApiCredentials
import dev.boy.finboy.core.api.JellyfinApi
import dev.boy.finboy.core.data.DownloadEntry
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One discovery plus two negotiations, each of which can name both a reply and a URL session. */
private const val MAX_SESSIONS = 5
private const val RECOVERY_TIMEOUT_MS = 5_000L
private const val MAX_ID_BYTES = 128
private const val STOP_TIMEOUT_MS = 3_000L
private val sessionId = Regex("[A-Za-z0-9._~-]{1,$MAX_ID_BYTES}")

private fun File.sessionSlot(index: Int) = File(this, ".encoding-session-$index")

private suspend fun stopEncoding(api: JellyfinApi, credentials: ApiCredentials, id: String): Boolean =
    try {
        withTimeoutOrNull(STOP_TIMEOUT_MS) {
            api.stopEncoding(credentials, id)
            true
        } == true
    } catch (_: IOException) {
        false
    } catch (_: IllegalArgumentException) {
        // A saved route or authorization header can be rejected by the guarded API.
        false
    }

internal fun hasEncodingMarkers(folder: File): Boolean =
    Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS) &&
        (0 until MAX_SESSIONS).any { Files.isRegularFile(folder.sessionSlot(it).toPath(), NOFOLLOW_LINKS) }

/** Called by the sole writer before starting, or by removal after joining that writer. */
internal suspend fun recoverEncodingSessions(folder: File, api: JellyfinApi, credentialsForOwner: suspend () -> ApiCredentials?) {
    if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) return
    val slots = (0 until MAX_SESSIONS).map(folder::sessionSlot)
    val recorded = slots.filter { slot ->
        Files.isRegularFile(slot.toPath(), NOFOLLOW_LINKS) && slot.length() in 1L..MAX_ID_BYTES.toLong()
    }.groupBy { it.readText() }.filterKeys(sessionId::matches)
    if (recorded.isNotEmpty()) withTimeoutOrNull(RECOVERY_TIMEOUT_MS) {
        val credentials = credentialsForOwner() ?: return@withTimeoutOrNull
        for ((id, markers) in recorded) launch {
            if (id != credentials.accessToken) stopEncoding(api, credentials, id)
            for (marker in markers) Files.deleteIfExists(marker.toPath())
        }
    }
    // One bounded best-effort pass per abandoned attempt, even if the route timed out.
    for (slot in slots) Files.deleteIfExists(slot.toPath())
    Files.deleteIfExists(File(folder, ".encoding-session.part").toPath())
}

internal class EncodingSessions(
    private val folder: File,
    private val api: JellyfinApi,
    private val credentials: ApiCredentials,
    private val progress: TransferProgress,
) {
    private val active = linkedMapOf<String, File?>()

    suspend fun add(id: String) {
        if (id in active || id == credentials.accessToken) return
        // Keep the existing live cleanup for opaque server IDs outside the on-disk format.
        active[id] = null
        if (!sessionId.matches(id)) return
        val slot = (0 until MAX_SESSIONS).map(folder::sessionSlot).firstOrNull { it !in active.values } ?: return
        // Remember it before any interruptible disk work so finally also covers a failed write.
        active[id] = slot
        val part = File(folder, ".encoding-session.part")
        checkDownloadGrowth(folder, id.length.toLong())
        try {
            FileOutputStream(part).use { out ->
                out.write(id.toByteArray(Charsets.US_ASCII))
                out.fd.sync()
            }
            part.publishTo(slot)
            progress.changed(slot)
        } finally {
            Files.deleteIfExists(part.toPath())
        }
    }

    suspend fun stop(id: String) {
        if (stopEncoding(api, credentials, id)) forget(id)
    }

    suspend fun finish() {
        for (id in active.keys.toList()) {
            stop(id)
        }
    }

    private fun forget(id: String) {
        val slot = active.remove(id) ?: return
        slot.delete() // If unlink fails, recovery can still see the marker.
        progress.changed(slot)
    }
}

internal class AbandonedEncodingCleanup(
    private val api: JellyfinApi,
    private val credentialsFor: suspend (String) -> ApiCredentials?,
) {
    constructor(container: AppContainer) : this(container.api, { owner ->
        val auth = container.auth
        if (auth.session.value?.accountKey == owner && auth.credentialsFor(owner) == null) {
            // A notification can start a fresh process before the activity resolves a route.
            auth.resolveEndpoint()
        }
        auth.credentialsFor(owner)
    })

    suspend fun beforeRemoval(entry: DownloadEntry, folder: File) {
        val request = entry.request
        if (request.serverId.isBlank() || request.userId.isNullOrBlank()) return
        try {
            recoverEncodingSessions(folder, api) {
                credentialsFor("${request.serverId}:${request.userId}")?.takeIf { it.userId == request.userId }
            }
        } catch (_: IOException) {
            // An unreadable marker must not prevent removal of the local bundle.
        } catch (_: IllegalArgumentException) {
            // Route resolution rejected the saved endpoint.
        }
    }
}
