package dev.boy.finboy.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class UpdateResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION || !intent.hasExtra(PackageInstaller.EXTRA_STATUS)) return
        val sessionId = intent.getIntExtra(SESSION_ID, -1)
        if (sessionId < 0 || intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, sessionId) != sessionId) return

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        @Suppress("DEPRECATION")
        val confirmation = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                processUpdates(context).repository.onInstallResult(sessionId, status, confirmation)
            } catch (failure: Exception) {
                Log.w("FinboyUpdates", "Couldn’t record install result (${failure.javaClass.simpleName})")
            } finally {
                pending.finish()
            }
        }
    }

    internal companion object {
        const val ACTION = "dev.boy.finboy.update.INSTALL_RESULT"
        const val SESSION_ID = "dev.boy.finboy.update.SESSION_ID"
    }
}
