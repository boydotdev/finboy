package dev.boy.finboy.update

import android.content.pm.PackageInstaller
import dev.boy.finboy.core.api.JellyfinJson
import dev.boy.finboy.core.data.DiskStore
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateRepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val server = MockWebServer()

    private val bytes = "signed APK bytes".encodeToByteArray()
    private val feed = release(3, bytes)
    private val files get() = File(folder.root, "files")
    private val cacheDir get() = File(folder.root, "cache")
    private val cache get() = File(cacheDir, "updates")
    private val apk get() = File(cache, "Finboy.apk")
    private val partial get() = File(cache, "download.part")
    private var now = 10_000L
    private var automatic = true
    private var unmetered = false
    private var unmeteredCheck = { unmetered }
    private var visible = true
    private var playing = false
    private var downloading = false
    private val installer = FakeInstaller()
    private val store get() = DiskStore(File(files, "updates.json"), UpdateStoreData.serializer(), UpdateStoreData())
    private var beforeRequest: (String) -> Unit = {}

    @Test fun automaticTransportFailureDoesNotEmitAndManualFailurePreservesTheOfferWithAnError() = runBlocking {
        val repo = repository()
        offer(repo)
        val before = repo.state.value
        val observed = mutableListOf<UpdateUiState>()
        val collection = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            repo.state.collect { observed += it }
        }
        try {
            beforeRequest = { throw UnknownHostException("off tailnet") }
            now += SIX_HOURS
            repo.runAutomatic()
            assertEquals(listOf(before), observed)

            repo.checkManually()
            assertEquals(before.status, repo.state.value.status)
            assertEquals(before.lastCheckedAtMs, repo.state.value.lastCheckedAtMs)
            assertEquals("Couldn’t check for updates. Try again.", repo.state.value.message)
        } finally {
            collection.cancelAndJoin()
        }
    }

    @Test fun automaticCheckFailureKeepsVerifiedApkAndReadyStatus() = runBlocking {
        val repo = repository()
        ready(repo)
        val before = repo.state.value
        now += SIX_HOURS
        beforeRequest = { throw UnknownHostException("off tailnet") }

        repo.runAutomatic()

        assertEquals(before, repo.state.value)
        assertTrue(apk.isFile)
    }

    @Test fun successfulChecksThrottleForSixHoursAndFailuresForTwentyMinutesAcrossProcesses() = runBlocking {
        var attempts = 0
        beforeRequest = {
            attempts++
            if (attempts == 1) throw UnknownHostException("off tailnet")
        }
        repository().runAutomatic()
        val restarted = repository()

        now += TWENTY_MINUTES - 1
        restarted.runAutomatic()
        assertEquals(1, attempts)
        assertEquals(0L, restarted.state.value.lastCheckedAtMs)

        now++
        enqueue(feed.copy(versionCode = 2))
        restarted.runAutomatic()
        assertEquals(2, attempts)
        assertEquals(now, restarted.state.value.lastCheckedAtMs)

        now += SIX_HOURS - 1
        restarted.runAutomatic()
        assertEquals(2, attempts)
        now++
        enqueue(feed.copy(versionCode = 2))
        restarted.runAutomatic()
        assertEquals(3, attempts)
    }

    @Test fun offerAndSizeSurviveRestartWithAutomaticUpdatesOff() = runBlocking {
        val first = repository()
        offer(first)
        automatic = false
        val restarted = repository()
        restarted.runAutomatic()

        assertEquals(UpdateStatus.Available(feed, bytes.size.toLong()), restarted.state.value.status)
        assertEquals(first.state.value.lastCheckedAtMs, restarted.state.value.lastCheckedAtMs)
        assertEquals(2, server.requestCount)
    }

    @Test fun meteredNetworkShowsSizeWithoutDownloadingAndUnmeteredNetworkPrefetches() = runBlocking {
        val repo = repository()
        offer(repo)
        assertEquals(UpdateStatus.Available(feed, bytes.size.toLong()), repo.state.value.status)
        assertEquals("GET", server.takeRequest().method)
        assertEquals("HEAD", server.takeRequest().method)

        unmetered = true
        server.enqueue(apkResponse())
        repo.runAutomatic()
        assertEquals(UpdateStatus.ReadyToInstall(feed), repo.state.value.status)
        assertEquals("/downloads/Finboy.apk", server.takeRequest().path)
        assertTrue(bytes.contentEquals(apk.readBytes()))
    }

    @Test fun automaticDownloadFailureEmitsNothingAndCanRetryAfterBackoff() = runBlocking {
        val repo = repository()
        offer(repo)
        val before = repo.state.value
        val observed = mutableListOf<UpdateUiState>()
        val collection = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            repo.state.collect { observed += it }
        }
        try {
            unmetered = true
            beforeRequest = { throw UnknownHostException("off tailnet") }
            repo.runAutomatic()
            assertEquals(listOf(before), observed)
            assertFalse(partial.exists())
            beforeRequest = {}
            now += TWENTY_MINUTES
            server.enqueue(apkResponse())
            repo.runAutomatic()
            assertEquals(UpdateStatus.ReadyToInstall(feed), repo.state.value.status)
        } finally {
            collection.cancelAndJoin()
        }
    }

    @Test fun disablingAutomaticUpdatesLeavesManualCheckDownloadAndInstallAvailable() = runBlocking {
        automatic = false
        unmetered = true
        visible = false
        val repo = repository()
        repo.runAutomatic()
        assertEquals(0, server.requestCount)

        enqueue(feed)
        enqueueSize()
        repo.checkManually()
        assertEquals(UpdateStatus.Available(feed, bytes.size.toLong()), repo.state.value.status)
        repo.runAutomatic()
        assertEquals(2, server.requestCount)

        server.enqueue(apkResponse())
        repo.downloadManually()
        repo.runAutomatic()
        assertEquals(UpdateStatus.ReadyToInstall(feed), repo.state.value.status)
        assertTrue(installer.commits.isEmpty())

        repo.installManually()
        assertEquals(UpdateStatus.Installing(feed), repo.state.value.status)
        assertEquals(1, installer.commits.size)
    }

    @Test fun restartRestoresValidApkAndDeletesUntrackedFilesBeforeNetwork() = runBlocking {
        ready(repository())
        partial.writeText("interrupted download")
        val stray = File(cache, "Finboy-9.apk").also { it.writeText("untracked") }
        now += SIX_HOURS
        beforeRequest = {
            assertFalse(partial.exists())
            assertFalse(stray.exists())
            assertTrue(apk.exists())
            throw UnknownHostException("off tailnet")
        }
        val restarted = repository()
        restarted.runAutomatic()

        assertEquals(UpdateStatus.ReadyToInstall(feed), restarted.state.value.status)
    }

    @Test fun cacheReconciliationDeletesUntrackedCorruptAndAlreadyInstalledApks() = runBlocking {
        cache.mkdirs()
        apk.writeBytes(bytes)
        partial.writeText("partial")
        automatic = false
        val untracked = repository()
        untracked.runAutomatic()
        assertEquals(UpdateStatus.Idle, untracked.state.value.status)
        assertFalse(apk.exists())
        assertFalse(partial.exists())

        ready(repository())
        apk.appendText("corrupt")
        val corrupted = repository()
        corrupted.runAutomatic()
        assertEquals(UpdateStatus.Available(feed, bytes.size.toLong()), corrupted.state.value.status)
        assertFalse(apk.exists())

        server.enqueue(apkResponse())
        corrupted.downloadManually()
        val installed = repository(version = feed.versionCode)
        installed.runAutomatic()
        assertEquals(UpdateStatus.UpToDate, installed.state.value.status)
        assertFalse(apk.exists())
        assertNull(installed.state.value.whatsNew)
    }

    @Test fun checksumMismatchRefreshesOnceAndReusesBytesThatMatchTheNewFeed() = runBlocking {
        val repo = repository()
        offer(repo)
        val freshBytes = "newly published signed APK".encodeToByteArray()
        val fresh = release(4, freshBytes)
        unmetered = true
        server.enqueue(apkResponse(freshBytes))
        enqueue(fresh)

        repo.runAutomatic()

        assertEquals(4, server.requestCount)
        assertEquals(UpdateStatus.ReadyToInstall(fresh), repo.state.value.status)
        assertTrue(freshBytes.contentEquals(apk.readBytes()))
        assertFalse(partial.exists())
    }

    @Test fun repeatedChecksumMismatchKeepsFreshOfferAndDoesNotLoop() = runBlocking {
        val repo = repository()
        offer(repo)
        unmetered = true
        val fresh = release(4, "other APK".encodeToByteArray())
        server.enqueue(apkResponse("wrong".encodeToByteArray()))
        enqueue(fresh)
        server.enqueue(apkResponse())

        repo.downloadManually()

        assertEquals(5, server.requestCount)
        assertEquals(UpdateStatus.Available(fresh, null), repo.state.value.status)
        assertEquals("APK checksum mismatch.", repo.state.value.message)
        assertFalse(apk.exists())
        assertFalse(partial.exists())
    }

    @Test fun streamedApkThatExceedsTheCapWithNoContentLengthIsRejected() = runBlocking {
        val repo = repository(maxApkBytes = 32)
        offer(repo)
        server.enqueue(MockResponse().setChunkedBody("a".repeat(33), 8))

        repo.downloadManually()

        assertEquals("The update file is too large.", repo.state.value.message)
        assertFalse(apk.exists())
        assertFalse(partial.exists())
    }

    @Test fun apkWithAnOversizedContentLengthIsRejectedBeforeVerification() = runBlocking {
        val repo = repository()
        offer(repo)
        server.enqueue(MockResponse().setHeader("Content-Length", MAX_APK_BYTES + 1))

        repo.downloadManually()

        assertEquals("The update file is too large.", repo.state.value.message)
        assertFalse(apk.exists())
        assertFalse(partial.exists())
    }

    @Test fun truncatedResponseCleansPartialAndKeepsOffer() = runBlocking {
        val repo = repository()
        offer(repo)
        server.enqueue(apkResponse().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))

        repo.downloadManually()

        assertEquals(UpdateStatus.Available(feed, bytes.size.toLong()), repo.state.value.status)
        assertEquals("Couldn’t download the update. Try again.", repo.state.value.message)
        assertFalse(apk.exists())
        assertFalse(partial.exists())
    }

    @Test fun feedAndApkRedirectsAreRejectedWithoutFollowingThem() = runBlocking {
        val repo = repository()
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/other.json"))
        repo.checkManually()
        assertEquals(1, server.requestCount)
        assertEquals("The update server redirected the request.", repo.state.value.message)

        now += TWENTY_MINUTES
        offer(repo)
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/downloads/Finboy-9.apk"))
        repo.downloadManually()
        assertEquals(4, server.requestCount)
        assertFalse(apk.exists())
    }

    @Test fun malformedFeedPathsAndOversizedFeedAreRejected() = runBlocking {
        val repo = repository()
        val paths = listOf(
            "https://other.example/downloads/Finboy.apk", "//other.example/downloads/Finboy.apk",
            "/downloads/../downloads/Finboy.apk", "/downloads/Finboy.apk?token=x",
            "/downloads/Finboy-%33.apk", "/downloads/Other.apk",
        )
        val invalidFeeds = paths.map { feed.copy(url = it) } + listOf(
            feed.copy(versionCode = 0), feed.copy(versionName = " "), feed.copy(sha256 = "z".repeat(64)),
        )
        for (invalid in invalidFeeds) {
            enqueue(invalid)
            repo.checkManually()
            assertEquals("The update information is invalid.", repo.state.value.message)
        }
        server.enqueue(MockResponse().setChunkedBody(" ".repeat(65_537), 8192))
        repo.checkManually()
        assertEquals("The update information is too large.", repo.state.value.message)
        assertEquals(invalidFeeds.size + 1, server.requestCount)
    }

    @Test fun downloadDismissalDoesNotDismissTheReadyBanner() = runBlocking {
        val repo = repository()
        offer(repo)
        repo.dismissBanner(repo.state.value)
        assertNull(repo.state.value.bannerFeed)

        server.enqueue(apkResponse())
        repo.downloadManually()
        assertEquals(feed, repo.state.value.bannerFeed)
        repo.dismissBanner(repo.state.value)
        assertNull(repo.state.value.bannerFeed)

        val restarted = repository()
        restarted.runAutomatic()
        assertNull(restarted.state.value.bannerFeed)
        assertEquals(UpdateStatus.ReadyToInstall(feed), restarted.state.value.status)
    }

    @Test fun cachedApkIsVerifiedAgainBeforeOpeningInstallerSession() = runBlocking {
        val repo = repository()
        ready(repo)
        apk.appendText("corrupt")

        repo.installManually()

        assertEquals("APK checksum mismatch.", repo.state.value.message)
        assertTrue(installer.commits.isEmpty())
        assertFalse(apk.exists())
    }

    @Test fun automaticInstallWaitsForActivityPlaybackAndDownloadsToBeIdle() = runBlocking {
        val repo = repository()
        ready(repo)
        repo.runAutomatic(check = false)
        assertTrue(installer.commits.isEmpty())

        visible = false
        playing = true
        repo.runAutomatic(check = false)
        assertTrue(installer.commits.isEmpty())

        playing = false
        downloading = true
        repo.runAutomatic(check = false)
        assertTrue(installer.commits.isEmpty())

        downloading = false
        repo.runAutomatic(check = false)
        assertEquals(listOf(1), installer.commits)
        assertEquals(UpdateStatus.Installing(feed), repo.state.value.status)
    }

    @Test fun automaticInstallRechecksGateAtCommitAndAbandonsUncommittedSession() = runBlocking {
        val repo = repository()
        ready(repo)
        visible = false
        installer.onStage = { visible = true }

        repo.runAutomatic(check = false)

        assertTrue(installer.commits.isEmpty())
        assertEquals(listOf(1), installer.abandoned)
        assertEquals(UpdateStatus.ReadyToInstall(feed), repo.state.value.status)
    }

    @Test fun interruptedUncommittedAttemptAndOrphanSessionsAreAbandonedBeforeNetwork() = runBlocking {
        val repo = repository()
        ready(repo)
        store.write(store.read().copy(install = InstallAttempt(1, feed, now)))
        installer.open[1] = false
        installer.open[2] = true
        now += SIX_HOURS
        beforeRequest = {
            assertEquals(setOf(1, 2), installer.abandoned.toSet())
            throw UnknownHostException("off tailnet")
        }

        val restarted = repository()
        restarted.runAutomatic()

        assertEquals(UpdateStatus.ReadyToInstall(feed), restarted.state.value.status)
        assertEquals("Installation was interrupted. Try again.", restarted.state.value.message)
        assertTrue(installer.commits.isEmpty())
    }

    @Test fun whatsNewSurvivesPresentationAndRestartsUntilDismissed() = runBlocking {
        val old = repository()
        ready(old)
        installer.onCommit = { id ->
            val record = JellyfinJson.decodeFromString<UpdateStoreData>(File(files, "updates.json").readText())
            assertEquals(InstallAttempt(id, feed, now), record.install)
        }
        old.installManually()

        val installed = repository(version = 3)
        installed.runAutomatic()
        assertFalse(apk.exists())
        assertEquals(feed, installed.state.value.whatsNew)

        val restarted = repository(version = 3)
        restarted.runAutomatic()
        assertEquals(feed, restarted.state.value.whatsNew)
        restarted.dismissWhatsNew()
        assertNull(restarted.state.value.whatsNew)

        val afterDismissal = repository(version = 3)
        afterDismissal.runAutomatic()
        assertNull(afterDismissal.state.value.whatsNew)
    }

    @Test fun launcherRestoresNotesBeforeTheFirstUiStateAndCacheCleanup() = runBlocking {
        store.write(UpdateStoreData(verifiedFeed = feed, install = InstallAttempt(1, feed, now)))
        cache.mkdirs()
        apk.writeBytes(bytes)
        val repo = repository(version = feed.versionCode)

        repo.prepareForUi()

        assertEquals(feed, repo.state.value.whatsNew)
        assertEquals(feed, store.read().whatsNew)
        assertTrue(apk.exists())
    }

    @Test fun coldInstallResultPublishesNotesBeforeTheActivityArrives() = runBlocking {
        store.write(UpdateStoreData(install = InstallAttempt(1, feed, now)))
        val repo = repository(version = feed.versionCode)

        repo.onInstallResult(1, PackageInstaller.STATUS_SUCCESS, null)

        assertEquals(feed, store.read().whatsNew)
        assertEquals(feed, repo.state.value.whatsNew)
        repo.prepareForUi()
        assertEquals(feed, repo.state.value.whatsNew)
    }

    @Test fun workerPublishesPersistedNotesBeforeCacheReconciliation() = runBlocking {
        val newer = release(feed.versionCode + 1, bytes)
        store.write(UpdateStoreData(verifiedFeed = newer, whatsNew = feed))
        cache.mkdirs()
        apk.writeBytes(bytes)
        val repo = repository(
            version = feed.versionCode,
            verifier = ApkVerifierStub { throw IOException("Update cache is unavailable") },
        )

        repo.runAutomatic(check = false)

        assertEquals(feed, repo.state.value.whatsNew)
        repo.prepareForUi()
        assertEquals(feed, repo.state.value.whatsNew)
    }

    @Test fun freshInstallDoesNotShowWhatsNew() = runBlocking {
        val repo = repository()
        repo.runAutomatic(check = false)
        assertNull(repo.state.value.whatsNew)
    }

    @Test fun staleSuccessReleasesTheAttemptAfterTheResultGracePeriod() = runBlocking {
        val repo = repository()
        ready(repo)
        repo.installManually()
        now += SIX_HOURS
        repo.onInstallResult(installer.commits.single(), PackageInstaller.STATUS_SUCCESS, null)

        val restarted = repository()
        now += FIVE_MINUTES - 1
        restarted.runAutomatic(check = false)
        assertEquals(UpdateStatus.Installing(feed), restarted.state.value.status)

        now++
        enqueue(feed)
        restarted.checkManually()
        assertNull(store.read().install)
        assertEquals(UpdateStatus.ReadyToInstall(feed), restarted.state.value.status)
        assertEquals(now, restarted.state.value.lastCheckedAtMs)

        restarted.installManually()
        assertEquals(listOf(1, 2), installer.commits)
    }

    @Test fun legacySuccessRecordAlsoExpires() = runBlocking {
        store.write(UpdateStoreData(offer = feed, install = InstallAttempt(1, feed, now, succeeded = true)))
        now += FIVE_MINUTES
        val repo = repository()
        repo.runAutomatic(check = false)

        assertNull(store.read().install)
        assertEquals(UpdateStatus.Available(feed, null), repo.state.value.status)
    }

    @Test fun coldSuccessResultDoesNotQueueBehindTheNewVersionsFeedRequest() = runBlocking {
        store.write(UpdateStoreData(install = InstallAttempt(1, feed, now)))
        val entered = CompletableDeferred<Unit>()
        val releaseRequest = CompletableDeferred<Unit>()
        beforeRequest = {
            entered.complete(Unit)
            runBlocking { releaseRequest.await() }
            throw UnknownHostException("off tailnet")
        }
        val repo = repository(version = feed.versionCode)
        val checking = launch(Dispatchers.IO) { repo.runAutomatic() }
        entered.await()
        try {
            val result = launch(start = CoroutineStart.UNDISPATCHED) {
                repo.onInstallResult(1, PackageInstaller.STATUS_SUCCESS, null)
            }
            assertTrue(result.isCompleted)
            assertEquals(feed, store.read().whatsNew)
        } finally {
            releaseRequest.complete(Unit)
            checking.join()
        }
    }

    @Test fun unchangedChecksumMismatchRejectsTheIdentityWithoutASecondDownload() = runBlocking {
        val repo = repository()
        offer(repo)
        unmetered = true
        server.enqueue(apkResponse("wrong".encodeToByteArray()))
        enqueue(feed.copy(sha256 = feed.sha256.uppercase(), notes = "Edited notes"))

        repo.runAutomatic()

        assertEquals(4, server.requestCount)
        assertTrue(store.read().rejectedApk?.matches(feed) == true)
        assertEquals("APK checksum mismatch.", repo.state.value.message)
        assertFalse(partial.exists())
        repository().runAutomatic()
        assertEquals(4, server.requestCount)
    }

    @Test fun rejectedMetadataSuppressesAutomaticRetriesAcrossRestartButAllowsManualAndNewDigest() = runBlocking {
        val reject = ApkVerifierStub { VerificationResult.Invalid("Wrong signer") }
        val repo = repository(verifier = reject)
        offer(repo)
        unmetered = true
        server.enqueue(apkResponse())
        repo.runAutomatic()
        assertEquals(3, server.requestCount)

        now += TWENTY_MINUTES
        val restarted = repository(verifier = reject)
        restarted.runAutomatic()
        assertEquals(3, server.requestCount)

        server.enqueue(apkResponse())
        restarted.downloadManually()
        assertEquals(4, server.requestCount)

        now += SIX_HOURS
        val replacement = "different APK".encodeToByteArray()
        val revised = release(feed.versionCode, replacement)
        enqueue(revised)
        server.enqueue(apkResponse(replacement))
        val corrected = repository()
        corrected.runAutomatic()
        assertEquals(6, server.requestCount)
        assertEquals(UpdateStatus.ReadyToInstall(revised), corrected.state.value.status)
        assertNull(store.read().rejectedApk)
    }

    @Test fun olderReadyApkSurvivesFailedReplacementUntilTheNewApkVerifies() = runBlocking {
        val repo = repository()
        ready(repo)
        now += SIX_HOURS
        unmetered = true
        val newerBytes = "newer APK".encodeToByteArray()
        val newer = release(4, newerBytes)
        enqueue(newer)
        server.enqueue(MockResponse().setResponseCode(503))

        repo.runAutomatic()
        assertEquals(UpdateStatus.ReadyToInstall(feed, UpdateStatus.Available(newer, null)), repo.state.value.status)
        assertTrue(bytes.contentEquals(apk.readBytes()))
        assertEquals(newer, store.read().offer)

        val restarted = repository()
        now += TWENTY_MINUTES
        server.enqueue(apkResponse(newerBytes))
        restarted.runAutomatic()
        assertEquals(UpdateStatus.ReadyToInstall(newer), restarted.state.value.status)
        assertTrue(newerBytes.contentEquals(apk.readBytes()))
    }

    @Test fun interruptedPublicationRecoversTheReadyApkOnEitherSideOfRename() = runBlocking {
        val repo = repository()
        ready(repo)
        val successorBytes = "successor".encodeToByteArray()
        val successor = release(4, successorBytes)
        val pending = store.read().copy(offer = successor, pendingVerifiedFeed = successor)
        store.write(pending)
        partial.writeBytes(successorBytes)

        val beforeRename = repository()
        beforeRename.runAutomatic(check = false)
        assertEquals(
            UpdateStatus.ReadyToInstall(feed, UpdateStatus.Available(successor, pending.offerSizeBytes)),
            beforeRename.state.value.status,
        )
        assertFalse(partial.exists())

        store.write(pending)
        apk.writeBytes(successorBytes)
        val afterRename = repository()
        afterRename.runAutomatic(check = false)
        assertEquals(UpdateStatus.ReadyToInstall(successor), afterRename.state.value.status)
        assertNull(store.read().pendingVerifiedFeed)
    }

    @Test fun autoTransferStopsQuietlyWhenNetworkBecomesMeteredAndManualCanRetry() = runBlocking {
        val repo = repository()
        offer(repo)
        unmetered = true
        unmeteredCheck = {
            val progress = repo.state.value.status as? UpdateStatus.Downloading
            if (progress?.bytesRead == bytes.size.toLong()) unmetered = false
            unmetered
        }
        server.enqueue(apkResponse())
        repo.runAutomatic()

        assertFalse(unmetered)
        assertFalse(partial.exists())
        assertFalse(apk.exists())
        assertNull(repo.state.value.message)
        assertNull(store.read().downloadFailedAtMs)
        assertEquals(UpdateStatus.Available(feed, bytes.size.toLong()), repo.state.value.status)

        server.enqueue(apkResponse())
        repo.downloadManually()
        assertEquals(UpdateStatus.ReadyToInstall(feed), repo.state.value.status)
    }

    @Test fun streamingPublishesBytesReadWithAndWithoutContentLength() = runBlocking {
        for (knownLength in listOf(true, false)) {
            lateinit var repo: UpdateRepository
            var observed: UpdateStatus? = null
            repo = repository(verifier = ApkVerifierStub {
                observed = repo.state.value.status
                VerificationResult.Valid(bytes.size.toLong())
            })
            offer(repo)
            server.enqueue(if (knownLength) apkResponse() else MockResponse().setChunkedBody(Buffer().write(bytes), 4))

            repo.downloadManually()

            val total = bytes.size.toLong().takeIf { knownLength }
            assertEquals(UpdateStatus.Downloading(feed, bytes.size.toLong(), total), observed)
            repo.clearCache { apk.delete() }
            File(files, "updates.json").delete()
        }
    }

    @Test fun clearingSettingsCacheImmediatelyRestoresTheDownloadAction() = runBlocking {
        val repo = repository()
        ready(repo)

        repo.clearCache { cache.deleteRecursively() }

        assertEquals(UpdateStatus.Available(feed, bytes.size.toLong()), repo.state.value.status)
        assertNull(store.read().verifiedFeed)
    }

    @Test fun evictionDuringFeedCheckDoesNotSuppressAutomaticDownload() = runBlocking {
        val repo = repository()
        ready(repo)
        now += SIX_HOURS
        unmetered = true
        enqueue(feed)
        server.enqueue(apkResponse())
        beforeRequest = { if (it == "/downloads/finboy.json") assertTrue(apk.delete()) }

        repo.runAutomatic()

        assertEquals(5, server.requestCount)
        assertTrue(apk.exists())
        assertEquals(UpdateStatus.ReadyToInstall(feed), repo.state.value.status)
    }

    @Test fun installFailuresKeepUsableApksAndNeverRetryAutomatically() = runBlocking {
        val repo = repository()
        ready(repo)
        visible = false
        val failures = listOf(
            PackageInstaller.STATUS_FAILURE, PackageInstaller.STATUS_FAILURE_ABORTED,
            PackageInstaller.STATUS_FAILURE_BLOCKED, PackageInstaller.STATUS_FAILURE_CONFLICT,
            PackageInstaller.STATUS_FAILURE_STORAGE, PackageInstaller.STATUS_FAILURE_TIMEOUT,
        )
        for (status in failures) {
            repo.installManually()
            repo.onInstallResult(installer.commits.last(), status, null)
            assertEquals(UpdateStatus.ReadyToInstall(feed), repo.state.value.status)
            assertEquals(installFailure(status), repo.state.value.message)
            assertTrue(apk.exists())
            val commits = installer.commits.size
            repository().runAutomatic(check = false)
            assertEquals(commits, installer.commits.size)
        }
    }

    @Test fun installerRejectionOfThePackageDropsApkButRetainsTheOffer() = runBlocking {
        val repo = repository()
        ready(repo)
        for (status in listOf(PackageInstaller.STATUS_FAILURE_INVALID, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE)) {
            repo.installManually()
            repo.onInstallResult(installer.commits.last(), status, null)
            assertEquals(UpdateStatus.Available(feed, bytes.size.toLong()), repo.state.value.status)
            assertFalse(apk.exists())
            server.enqueue(apkResponse())
            repo.downloadManually()
        }
    }

    private suspend fun offer(repo: UpdateRepository) {
        enqueue(feed)
        enqueueSize()
        repo.runAutomatic()
    }

    private suspend fun ready(repo: UpdateRepository) {
        enqueue(feed)
        enqueueSize()
        repo.checkManually()
        server.enqueue(apkResponse())
        repo.downloadManually()
        assertEquals(UpdateStatus.ReadyToInstall(feed), repo.state.value.status)
    }

    @Test fun blankUpdateOriginMakesChecksCleanNoOps() = runBlocking {
        val repo = repository(configured = false)
        assertFalse(repo.state.value.configured)
        repo.runAutomatic()
        assertEquals(UpdateStatus.Idle, repo.state.value.status)
        assertNull(repo.state.value.message)
        repo.checkManually()
        repo.downloadManually()
        repo.installManually()
        assertEquals(UpdateStatus.Idle, repo.state.value.status)
        assertEquals(UPDATES_NOT_CONFIGURED, repo.state.value.message)
        assertEquals(0, server.requestCount)
        assertEquals("https://github.com/boydotdev/finboy/releases/latest", FINBOY_RELEASES_URL)
    }

    private fun repository(
        version: Long = 2,
        maxApkBytes: Long = MAX_APK_BYTES,
        verifier: ApkVerifier = checksumVerifier,
        configured: Boolean = true,
    ): UpdateRepository {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            beforeRequest(chain.request().url.encodedPath)
            chain.proceed(chain.request())
        }.build()
        return UpdateRepository(
            filesDir = files,
            cache = UpdateCache(cacheDir, verifier, "dev.boy.finboy", version),
            installedVersionName = "0.$version.0",
            installedVersionCode = version,
            network = UpdateNetwork(server.url("/").takeIf { configured }, maxApkBytes, client),
            configured = configured,
            installer = installer,
            automaticEnabled = { automatic },
            unmetered = { unmeteredCheck() },
            idle = { isInstallIdle(visible, playing, downloading) },
            launchConfirmation = { error("A JVM test cannot launch Android confirmation") },
            clock = { now },
            io = Dispatchers.Unconfined,
            main = Dispatchers.Unconfined,
        )
    }

    private fun enqueue(release: UpdateFeed) = server.enqueue(MockResponse().setBody(Json.encodeToString(release)))
    private fun enqueueSize() = server.enqueue(MockResponse().setHeader("Content-Length", bytes.size))
    private fun apkResponse(body: ByteArray = bytes) = MockResponse().setBody(Buffer().write(body))

    private companion object {
        const val SIX_HOURS = 6 * 60 * 60 * 1000L
        const val FIVE_MINUTES = 5 * 60 * 1000L
        const val TWENTY_MINUTES = 20 * 60 * 1000L
    }
}

internal fun release(version: Long, bytes: ByteArray) = UpdateFeed(
    versionCode = version,
    versionName = "0.$version.0",
    sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) },
    url = "/downloads/Finboy.apk",
    notes = "Release $version notes",
)

private class ApkVerifierStub(private val result: () -> VerificationResult) : ApkVerifier {
    override fun verify(apkFile: File, expectedFeed: UpdateFeed, installedPackageName: String, installedVersionCode: Long) =
        result()
}

internal val checksumVerifier = object : ApkVerifier {
    override fun verify(apkFile: File, expectedFeed: UpdateFeed, installedPackageName: String, installedVersionCode: Long) =
        if (verifySha256(apkFile, expectedFeed.sha256)) VerificationResult.Valid(apkFile.length())
        else VerificationResult.Invalid("APK checksum mismatch.", checksumMismatch = true)
}

internal class FakeInstaller : UpdateInstaller {
    private var lastSession = 0
    var permitted = true
    var onStage: () -> Unit = {}
    var onCommit: (Int) -> Unit = {}
    val open = mutableMapOf<Int, Boolean>()
    val commits = mutableListOf<Int>()
    val abandoned = mutableListOf<Int>()

    override fun canInstall() = permitted
    override fun sessions() = open.toMap()
    override fun stage(apk: File): Int {
        check(apk.isFile)
        val id = ++lastSession
        open[id] = false
        onStage()
        return id
    }
    override fun commit(sessionId: Int) {
        onCommit(sessionId)
        open[sessionId] = true
        commits += sessionId
    }
    override fun abandon(sessionId: Int) {
        open.remove(sessionId)
        abandoned += sessionId
    }
}
