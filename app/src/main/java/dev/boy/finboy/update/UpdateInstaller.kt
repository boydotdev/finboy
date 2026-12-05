package dev.boy.finboy.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.io.File

internal interface UpdateInstaller {
    fun canInstall(): Boolean
    fun sessions(): Map<Int, Boolean>
    fun stage(apk: File): Int
    fun commit(sessionId: Int)
    fun abandon(sessionId: Int)
}

internal class AndroidUpdateInstaller(private val context: Context) : UpdateInstaller {
    private val installer get() = context.packageManager.packageInstaller

    override fun canInstall() = context.packageManager.canRequestPackageInstalls()

    override fun sessions(): Map<Int, Boolean> = installer.mySessions
        .filter { it.appPackageName == context.packageName }
        .associate { it.sessionId to (it.isSealed || it.isCommitted) }

    override fun stage(apk: File): Int {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { source ->
                    session.openWrite("base.apk", 0, apk.length()).use { target ->
                        source.copyTo(target)
                        session.fsync(target)
                    }
                }
            }
            return sessionId
        } catch (failure: Exception) {
            abandon(sessionId)
            throw failure
        }
    }

    override fun commit(sessionId: Int) {
        val result = Intent(context, UpdateResultReceiver::class.java)
            .setAction(UpdateResultReceiver.ACTION)
            .putExtra(UpdateResultReceiver.SESSION_ID, sessionId)
        // PackageInstaller adds result extras and can send confirmation followed by a terminal result.
        val callback = PendingIntent.getBroadcast(context, sessionId, result, PendingIntent.FLAG_MUTABLE)
        installer.openSession(sessionId).use { it.commit(callback.intentSender) }
    }

    override fun abandon(sessionId: Int) {
        try {
            installer.abandonSession(sessionId)
        } catch (_: IllegalArgumentException) {
            // PackageInstaller has already removed the session.
        } catch (_: SecurityException) {
            // PackageInstaller no longer grants access to the session.
        }
    }
}

internal fun installPermissionIntent(context: Context) = Intent(
    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
    Uri.fromParts("package", context.packageName, null),
)

internal fun installFailure(status: Int): String = when (status) {
    PackageInstaller.STATUS_FAILURE_ABORTED -> "Installation was canceled."
    PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android blocked this update. Check install permissions and try again."
    PackageInstaller.STATUS_FAILURE_CONFLICT -> "Android found a conflicting package."
    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This update is incompatible with your device."
    PackageInstaller.STATUS_FAILURE_INVALID -> "Android rejected the update package."
    PackageInstaller.STATUS_FAILURE_STORAGE -> "Free some storage and try installing again."
    PackageInstaller.STATUS_FAILURE_TIMEOUT -> "Installation timed out. Try again."
    else -> "Android couldn’t install the update. Try again."
}
