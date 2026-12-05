package dev.boy.finboy.update

import android.content.Intent
import android.content.pm.PackageInstaller
import dev.boy.finboy.core.data.DiskStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L
private const val FAILURE_BACKOFF_MS = 20 * 60 * 1000L
private const val SESSION_RESULT_GRACE_MS = 5 * 60 * 1000L
private const val SESSION_MAX_AGE_MS = 24 * 60 * 60 * 1000L

class UpdateRepository internal constructor(
    filesDir: File,
    private val cache: UpdateCache,
    installedVersionName: String,
    private val installedVersionCode: Long,
    private val network: UpdateNetwork,
    /** False when the build has no update origin. Automatic runs become no-ops. */
    private val configured: Boolean = true,
    internal val installer: UpdateInstaller,
    private val automaticEnabled: () -> Boolean,
    private val unmetered: () -> Boolean,
    private val connected: () -> Boolean = { true },
    private val idle: () -> Boolean,
    private val launchConfirmation: (Intent) -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val main: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val store = DiskStore(File(filesDir, "updates.json"), UpdateStoreData.serializer(), UpdateStoreData())
    private val operations = Mutex()
    // The receiver uses only this lock. Keep HTTP, APK verification, and session staging outside it.
    private val transactions = Mutex()
    @Volatile private var runningAutomatic: Job? = null
    @Volatile private var stored = UpdateStoreData()
    private var loaded = false
    private var initialized = false
    private var confirmation: Intent? = null
    private val mutableState = MutableStateFlow(UpdateUiState(installedVersionName, installedVersionCode, configured = configured))
    val state = mutableState.asStateFlow()

    internal suspend fun prepareForUi() = withContext(io) {
        transactions.withLock {
            try {
                load()
            } catch (_: IOException) {
                // Keep startup usable if update storage is unavailable. The next operation can retry.
            }
        }
    }

    internal fun stopAutomatic() {
        runningAutomatic?.cancel()
    }

    internal suspend fun runAutomatic(check: Boolean = true, install: Boolean = true) = coroutineScope {
        if (!configured) return@coroutineScope
        val run = launch(io) {
            operations.withLock {
                runningAutomatic = currentCoroutineContext().job
                try {
                    initialize(recheckCache = check)
                    transactions.withLock { recoverInterruptedInstall() }
                    if (!automaticEnabled()) return@withLock
                    if (check && stored.install == null && connected()) {
                        if (shouldCheck()) checkFeed(manual = false)
                        stored.offer?.takeIf { canDownloadAutomatically(it) }?.let { download(it, manual = false) }
                    }
                    if (install && idle()) installReady(automatic = true)
                } catch (_: IOException) {
                    // Local storage can become available again on the next run.
                } finally {
                    runningAutomatic = null
                }
            }
        }
        run.join()
    }

    suspend fun checkManually() {
        if (!configured) {
            mutableState.update { it.copy(message = UPDATES_NOT_CONFIGURED) }
            return
        }
        stopAutomatic()
        var checked = false
        serialized(recheckCache = true) {
            transactions.withLock { recoverInterruptedInstall() }
            if (stored.install == null) checked = checkFeed(manual = true)
        }
        if (checked) runAutomatic(install = false)
    }

    suspend fun downloadManually() {
        if (!configured) return
        serialized(recheckCache = true) { stored.offer?.takeIf { needsDownload(it) }?.let { download(it, manual = true) } }
    }

    suspend fun installManually() {
        if (!configured) return
        stopAutomatic()
        serialized {
            val intent = transactions.withLock {
                recoverInterruptedInstall()
                val attempt = stored.install ?: return@withLock null
                if (!attempt.needsConfirmation) return@serialized
                confirmation?.let { return@withLock it }
                installer.abandon(attempt.sessionId)
                save(stored.copy(install = null))
                render()
                null
            }
            if (intent != null) {
                if (!withContext(main) { launchConfirmation(intent) }) {
                    mutableState.update { it.copy(message = "Couldn’t open Android’s confirmation. Try again.") }
                }
            } else {
                installReady(automatic = false)
            }
        }
    }

    suspend fun dismissBanner(current: UpdateUiState) = updateDisplay {
        val feed = current.bannerFeed ?: return@updateDisplay
        save(
            if (current.status is UpdateStatus.Available) stored.copy(dismissedVersionCode = feed.versionCode)
            else stored.copy(dismissedReadyVersionCode = feed.versionCode),
        )
        mutableState.update {
            it.copy(dismissedVersionCode = stored.dismissedVersionCode, dismissedReadyVersionCode = stored.dismissedReadyVersionCode)
        }
    }

    suspend fun dismissWhatsNew() = updateDisplay {
        save(stored.copy(whatsNew = null))
        mutableState.update { it.copy(whatsNew = null) }
    }

    internal suspend fun clearCache(clear: () -> Unit) = withContext(io) {
        stopAutomatic()
        operations.withLock {
            try {
                clear()
            } finally {
                withContext(NonCancellable) { initialize(recheckCache = true) }
            }
        }
    }

    internal suspend fun onInstallResult(sessionId: Int, status: Int, intent: Intent?) = withContext(io) {
        val confirmationToLaunch = transactions.withLock {
            load()
            val attempt = stored.install?.takeIf { it.sessionId == sessionId && !it.succeeded } ?: return@withLock null
            when (status) {
                PackageInstaller.STATUS_SUCCESS -> {
                    // The new running version also consumes the durable attempt if Android kills
                    // this process before it receives SUCCESS.
                    save(stored.copy(install = attempt.copy(needsConfirmation = false, succeeded = true, succeededAtMs = clock())))
                    confirmation = null
                    render()
                    null
                }
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    save(stored.copy(install = attempt.copy(needsConfirmation = true), dismissedReadyVersionCode = 0))
                    confirmation = intent
                    render()
                    intent
                }
                else -> {
                    val discard = status == PackageInstaller.STATUS_FAILURE_INVALID ||
                        status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE
                    finishFailedInstall(attempt, installFailure(status), discard)
                    null
                }
            }
        }
        if (confirmationToLaunch != null) withContext(main) { launchConfirmation(confirmationToLaunch) }
    }

    // The result receiver can load the record without verifying an APK or enumerating sessions.
    private suspend fun load() {
        if (loaded) return
        stored = store.read()
        val attempt = stored.install
        val offer = (stored.offer ?: stored.verifiedFeed)
            ?.takeIf { it.isValid() && it.versionCode > installedVersionCode }
        save(stored.copy(
            offer = offer,
            offerSizeBytes = stored.offerSizeBytes.takeIf { offer != null },
            install = attempt?.takeIf { it.feed.versionCode > installedVersionCode },
            whatsNew = attempt?.feed?.takeIf { it.versionCode == installedVersionCode }
                ?: stored.whatsNew?.takeIf { it.versionCode == installedVersionCode },
            installFailure = stored.installFailure?.takeIf { it.versionCode > installedVersionCode },
        ))
        loaded = true
        // Make recovered notes visible before cache reconciliation or session lookup.
        mutableState.update { it.copy(whatsNew = stored.whatsNew) }
    }

    private suspend fun initialize(recheckCache: Boolean = false) {
        if (initialized) {
            if (recheckCache) reconcileReady()
            return
        }
        transactions.withLock { load() }
        cache.cleanInterruptedTransfer()
        reconcileReady()
        transactions.withLock {
            installer.sessions().keys.filter { it != stored.install?.sessionId }.forEach(installer::abandon)
            render()
        }
        initialized = true
    }

    private suspend fun reconcileReady(reportError: Boolean = false) {
        val snapshot = stored
        val pending = snapshot.pendingVerifiedFeed
        val previous = snapshot.verifiedFeed
        val pendingValid = pending != null && cache.verify(cache.apk, pending) is VerificationResult.Valid
        val result = previous?.takeUnless { pendingValid }?.let { cache.verify(cache.apk, it) }
        val verified = when {
            pendingValid -> pending
            result is VerificationResult.Valid -> previous
            else -> null
        }
        transactions.withLock {
            // A terminal result can discard the cached APK while it is being verified.
            if (stored.verifiedFeed != previous || stored.pendingVerifiedFeed != pending) return@withLock
            if (verified == null) cache.removeApk()
            if (verified != previous || pending != null) {
                val offer = stored.offer ?: verified ?: previous?.takeIf { it.versionCode > installedVersionCode }
                save(stored.copy(
                    offer = offer,
                    verifiedFeed = verified,
                    pendingVerifiedFeed = null,
                    offerSizeBytes = if (verified != null && offer?.sameApk(verified) == true) cache.apk.length()
                    else stored.offerSizeBytes,
                ))
                render(if (reportError && result is VerificationResult.Invalid) result.reason else currentInstallFailure())
            }
        }
    }

    private suspend fun recoverInterruptedInstall() {
        val attempt = stored.install ?: return
        if (attempt.succeeded) {
            if (!recent(attempt.succeededAtMs ?: attempt.startedAtMs, SESSION_RESULT_GRACE_MS)) {
                save(stored.copy(install = null))
                render()
            }
            return
        }
        val submitted = installer.sessions()[attempt.sessionId]
        // Android can remove a finished session before delivering its result broadcast.
        val lost = submitted == null && !recent(attempt.startedAtMs, SESSION_RESULT_GRACE_MS)
        if (submitted == false || lost || !recent(attempt.startedAtMs, SESSION_MAX_AGE_MS)) {
            finishFailedInstall(attempt, "Installation was interrupted. Try again.")
        }
    }

    private fun shouldCheck(): Boolean {
        val failure = stored.checkFailedAtMs
        return if (failure != null) !recent(failure, FAILURE_BACKOFF_MS)
        else stored.lastSuccessAtMs == 0L || !recent(stored.lastSuccessAtMs, CHECK_INTERVAL_MS)
    }

    private fun needsDownload(feed: UpdateFeed): Boolean {
        val snapshot = stored
        val verified = snapshot.verifiedFeed
        return snapshot.install == null &&
            (verified == null || (feed.versionCode >= verified.versionCode && !verified.sameApk(feed)))
    }

    private fun canDownloadAutomatically(feed: UpdateFeed): Boolean =
        automaticEnabled() && unmetered() && needsDownload(feed) &&
            feed.versionCode != stored.installFailure?.versionCode && stored.rejectedApk?.matches(feed) != true &&
            stored.downloadFailedAtMs?.let { !recent(it, FAILURE_BACKOFF_MS) } != false

    private fun recent(then: Long, interval: Long) = clock() - then in 0 until interval

    private suspend fun checkFeed(manual: Boolean): Boolean {
        val previous = state.value
        if (manual) mutableState.update { it.copy(status = UpdateStatus.Checking, message = null) }
        return try {
            acceptFeed(network.feed())
            transactions.withLock { render() }
            true
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            transactions.withLock {
                save(stored.copy(checkFailedAtMs = clock()))
                if (manual) render(failure.userMessage("Couldn’t check for updates. Try again."))
            }
            false
        } finally {
            mutableState.update { if (it.status == UpdateStatus.Checking) it.copy(status = previous.status, message = previous.message) else it }
        }
    }

    private suspend fun acceptFeed(feed: UpdateFeed) {
        val checkedAt = clock()
        reconcileReady()
        val offer = feed.takeIf { it.versionCode > installedVersionCode } ?: stored.verifiedFeed
        val sameOffer = offer != null && stored.offer?.sameApk(offer) == true
        val size = when {
            offer == null -> null
            stored.verifiedFeed?.sameApk(offer) == true -> cache.apk.length()
            sameOffer && stored.offerSizeBytes != null -> stored.offerSizeBytes
            !automaticEnabled() || !unmetered() -> try {
                network.size(offer)
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
                null
            }
            else -> null
        }
        transactions.withLock {
            save(stored.copy(
                lastSuccessAtMs = checkedAt,
                checkFailedAtMs = null,
                downloadFailedAtMs = stored.downloadFailedAtMs.takeIf { sameOffer },
                rejectedApk = stored.rejectedApk?.takeIf { offer != null && it.matches(offer) },
                offer = offer,
                offerSizeBytes = size,
            ))
        }
    }

    private suspend fun download(original: UpdateFeed, manual: Boolean) {
        val previousMessage = state.value.message
        if (manual) showProgress(original, 0, null)
        try {
            cache.prepareTransfer()
            var feed = original
            var result = transfer(feed, manual)
            if (result is VerificationResult.Invalid && result.checksumMismatch) {
                val fresh = network.feed()
                acceptFeed(fresh)
                val refreshed = stored.offer ?: return
                if (!feed.sameApk(refreshed)) {
                    if (!needsDownload(refreshed) || (!manual && !canDownloadAutomatically(refreshed))) return
                    feed = refreshed
                    // The first response may already contain the newly advertised APK.
                    result = verifyTransfer(feed)
                    if (result is VerificationResult.Invalid && result.checksumMismatch) result = transfer(feed, manual)
                }
            }
            currentCoroutineContext().ensureActive()
            transactions.withLock {
                if (result is VerificationResult.Invalid) {
                    save(stored.copy(rejectedApk = RejectedApk(feed.versionCode, feed.sha256)))
                    render(result.reason)
                } else {
                    withContext(NonCancellable) {
                        // Recover either side of the rename after a process death.
                        save(stored.copy(pendingVerifiedFeed = feed))
                        cache.publish()
                        save(stored.copy(
                            verifiedFeed = feed,
                            pendingVerifiedFeed = null,
                            downloadFailedAtMs = null,
                            rejectedApk = null,
                            offerSizeBytes = cache.apk.length(),
                        ))
                        render()
                    }
                }
            }
        } catch (_: UpdateDownloadMetered) {
            // The next eligible run can retry without a failure backoff.
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            transactions.withLock {
                save(stored.copy(downloadFailedAtMs = clock()))
                if (manual || failure is UpdateRejected) {
                    render(failure.userMessage("Couldn’t download the update. Try again."))
                }
            }
        } finally {
            cache.partial.delete()
            if (state.value.status is UpdateStatus.Downloading) {
                withContext(NonCancellable) { transactions.withLock { render(previousMessage) } }
            }
        }
    }

    private suspend fun transfer(feed: UpdateFeed, manual: Boolean): VerificationResult {
        network.download(feed, cache.partial, allowed = { manual || unmetered() }) { bytesRead, totalBytes ->
            showProgress(feed, bytesRead, totalBytes)
        }
        return verifyTransfer(feed)
    }

    private fun verifyTransfer(feed: UpdateFeed): VerificationResult {
        val result = cache.verify(cache.partial, feed)
        if (!cache.partial.isFile) throw IOException("The partial APK was removed.")
        return result
    }

    private fun showProgress(feed: UpdateFeed, bytesRead: Long, totalBytes: Long?) {
        mutableState.update { it.copy(status = UpdateStatus.Downloading(feed, bytesRead, totalBytes), message = null) }
    }

    private suspend fun installReady(automatic: Boolean) {
        if (stored.install != null) return
        reconcileReady(reportError = !automatic)
        val feed = stored.verifiedFeed ?: return
        if (!installer.canInstall()) return
        if (automatic && (!automaticEnabled() || !idle() || stored.installFailure?.versionCode == feed.versionCode)) return

        var sessionId: Int? = null
        var committed = false
        try {
            val id = installer.stage(cache.apk)
            sessionId = id
            transactions.withLock {
                confirmation = null
                save(stored.copy(install = InstallAttempt(id, feed, clock())))
            }
            currentCoroutineContext().ensureActive()
            withContext(main) {
                if (!automatic || (automaticEnabled() && idle())) {
                    installer.commit(id)
                    committed = true
                }
            }
            if (committed) transactions.withLock { render() }
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            transactions.withLock {
                save(stored.copy(installFailure = InstallFailure(feed.versionCode, installFailure(PackageInstaller.STATUS_FAILURE))))
                render()
            }
        } finally {
            if (!committed && sessionId != null) withContext(NonCancellable) {
                transactions.withLock {
                    installer.abandon(sessionId)
                    save(stored.copy(install = null))
                    render()
                }
            }
        }
    }

    private suspend fun finishFailedInstall(attempt: InstallAttempt, message: String, discard: Boolean = false) {
        installer.abandon(attempt.sessionId)
        confirmation = null
        if (discard) cache.removeApk()
        save(stored.copy(
            install = null,
            verifiedFeed = stored.verifiedFeed.takeUnless { discard },
            pendingVerifiedFeed = stored.pendingVerifiedFeed.takeUnless { discard },
            installFailure = InstallFailure(attempt.feed.versionCode, message),
        ))
        render()
    }

    private suspend fun updateDisplay(block: suspend () -> Unit) = withContext(io) {
        transactions.withLock {
            reportWriteFailure {
                load()
                block()
            }
        }
    }

    private suspend fun serialized(recheckCache: Boolean = false, block: suspend () -> Unit) = withContext(io) {
        operations.withLock {
            reportWriteFailure {
                initialize(recheckCache)
                block()
            }
        }
    }

    private suspend fun reportWriteFailure(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: IOException) {
            mutableState.update { it.copy(message = "Couldn’t save the update. Try again.") }
        }
    }

    private suspend fun save(next: UpdateStoreData) {
        if (next == stored) return
        withContext(NonCancellable) {
            store.write(next)
            stored = next
        }
    }

    private fun currentInstallFailure(): String? {
        val currentVersion = (stored.verifiedFeed ?: stored.offer)?.versionCode
        return stored.installFailure?.takeIf { stored.install == null && it.versionCode == currentVersion }?.message
    }

    private fun render(message: String? = currentInstallFailure()) {
        val attempt = stored.install
        val verified = stored.verifiedFeed
        val offer = stored.offer
        val status = when {
            attempt?.needsConfirmation == true -> UpdateStatus.AwaitingConfirmation(attempt.feed)
            attempt != null -> UpdateStatus.Installing(attempt.feed)
            verified != null -> UpdateStatus.ReadyToInstall(
                verified,
                offer?.takeIf(::needsDownload)?.let { UpdateStatus.Available(it, stored.offerSizeBytes) },
            )
            offer != null -> UpdateStatus.Available(offer, stored.offerSizeBytes)
            stored.lastSuccessAtMs > 0 -> UpdateStatus.UpToDate
            else -> UpdateStatus.Idle
        }
        mutableState.update {
            it.copy(
                status = status,
                message = message,
                lastCheckedAtMs = stored.lastSuccessAtMs,
                dismissedVersionCode = stored.dismissedVersionCode,
                dismissedReadyVersionCode = stored.dismissedReadyVersionCode,
                whatsNew = stored.whatsNew,
            )
        }
    }
}

private fun UpdateFeed.sameApk(other: UpdateFeed): Boolean =
    versionCode == other.versionCode && sha256.equals(other.sha256, ignoreCase = true)

private fun IOException.userMessage(fallback: String) = if (this is UpdateRejected) message ?: fallback else fallback
