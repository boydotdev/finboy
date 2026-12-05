package dev.boy.finboy.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import java.io.File
import java.io.IOException
import java.security.MessageDigest

interface ApkVerifier {
    fun verify(
        apkFile: File,
        expectedFeed: UpdateFeed,
        installedPackageName: String,
        installedVersionCode: Long,
    ): VerificationResult
}

sealed interface VerificationResult {
    data class Valid(val sizeBytes: Long) : VerificationResult
    data class Invalid(val reason: String, val checksumMismatch: Boolean = false) : VerificationResult
}

class AndroidApkVerifier(private val context: Context) : ApkVerifier {
    @Suppress("DEPRECATION")
    override fun verify(
        apkFile: File,
        expectedFeed: UpdateFeed,
        installedPackageName: String,
        installedVersionCode: Long,
    ): VerificationResult {
        if (!verifySha256(apkFile, expectedFeed.sha256)) {
            return VerificationResult.Invalid("The update file is missing or its checksum is incorrect.", checksumMismatch = true)
        }

        val packageManager = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val archive = packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: return VerificationResult.Invalid("Android could not read the update package.")
        if (archive.packageName != installedPackageName) {
            return VerificationResult.Invalid("The update package is for a different app.")
        }
        if (archive.longVersionCode != expectedFeed.versionCode ||
            archive.longVersionCode <= installedVersionCode
        ) {
            return VerificationResult.Invalid("The update package has an unexpected version.")
        }
        val installed = try {
            packageManager.getPackageInfo(installedPackageName, flags)
        } catch (_: PackageManager.NameNotFoundException) {
            return VerificationResult.Invalid("Android could not find the installed app.")
        }
        val installedSigners = installed.signerDigests()
        if (installedSigners.isEmpty() || archive.signerDigests() != installedSigners) {
            return VerificationResult.Invalid("The update signature does not match the installed app.")
        }
        return VerificationResult.Valid(apkFile.length())
    }

    private fun PackageInfo.signerDigests(): Set<String> =
        signingInfo?.apkContentsSigners.orEmpty().map {
            MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex()
        }.toSet()
}

fun verifySha256(file: File, expectedHex: String): Boolean = try {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            digest.update(buffer, 0, count)
        }
    }
    digest.digest().toHex().equals(expectedHex, ignoreCase = true)
} catch (_: IOException) {
    false
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
