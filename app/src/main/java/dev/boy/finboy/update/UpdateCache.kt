package dev.boy.finboy.update

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class UpdateCache(
    cacheDir: File,
    private val verifier: ApkVerifier,
    private val packageName: String,
    private val installedVersionCode: Long,
) {
    private val directory = File(cacheDir, "updates")
    val apk = File(directory, "Finboy.apk")
    val partial = File(directory, "download.part")

    fun prepareTransfer() {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create the update folder.")
    }

    fun cleanInterruptedTransfer() {
        directory.listFiles()?.filter { it != apk }?.forEach { it.deleteRecursively() }
    }

    fun verify(file: File, feed: UpdateFeed): VerificationResult = when {
        !file.isFile -> VerificationResult.Invalid("The update file is missing. Download it again.")
        file.length() > MAX_APK_BYTES -> VerificationResult.Invalid("The update file is too large.")
        !feed.isValid() || feed.versionCode <= installedVersionCode ->
            VerificationResult.Invalid("The update version is invalid.")
        else -> verifier.verify(file, feed, packageName, installedVersionCode)
    }

    fun publish() {
        Files.move(partial.toPath(), apk.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    fun removeApk() {
        if (apk.isDirectory) apk.deleteRecursively()
        Files.deleteIfExists(apk.toPath())
    }
}
