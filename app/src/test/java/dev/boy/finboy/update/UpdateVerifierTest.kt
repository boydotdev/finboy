package dev.boy.finboy.update

import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UpdateVerifierTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun verifierRequiresHashPackageVersionAndTheExactCurrentSignerSet() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val name = "dev.boy.finboy"
        val packages = shadowOf(context.packageManager)
        val bytes = byteArrayOf(9, 8, 7)
        val apk = folder.newFile("Finboy.apk").apply { writeBytes(bytes) }
        val feed = release(3, bytes)
        val verifier = AndroidApkVerifier(context)
        packages.installPackage(packageInfo(name, 2, "aabb", "ccdd"))

        fun verify(archive: PackageInfo, release: UpdateFeed = feed, installedVersion: Long = 2): VerificationResult {
            packages.setPackageArchiveInfo(apk.absolutePath, archive)
            return verifier.verify(apk, release, name, installedVersion)
        }

        val valid = packageInfo(name, 3, "ccdd", "aabb")
        assertEquals(VerificationResult.Valid(bytes.size.toLong()), verify(valid))
        assertTrue((verify(valid, feed.copy(sha256 = "0".repeat(64))) as VerificationResult.Invalid).checksumMismatch)
        assertTrue(verify(packageInfo("dev.boy.other", 3, "aabb", "ccdd")) is VerificationResult.Invalid)
        assertTrue(verify(packageInfo(name, 4, "aabb", "ccdd")) is VerificationResult.Invalid)
        assertTrue(verify(valid, installedVersion = 3) is VerificationResult.Invalid)
        assertTrue(verify(packageInfo(name, 3, "aabb")) is VerificationResult.Invalid)
        assertTrue(verify(packageInfo(name, 3, "aabb", "eeff")) is VerificationResult.Invalid)
        assertTrue(verify(packageInfo(name, 3)) is VerificationResult.Invalid)
    }
}

internal fun packageInfo(name: String, version: Long, vararg signers: String) = PackageInfo().apply {
    packageName = name
    longVersionCode = version
    signingInfo = SigningInfo().also { info ->
        Shadow.extract<ShadowSigningInfo>(info).setSignatures(signers.map { Signature(it) }.toTypedArray())
    }
}
