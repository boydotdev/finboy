package dev.boy.finboy.update

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class UpdateActivities : Application.ActivityLifecycleCallbacks {
    private val started = mutableSetOf<Activity>()
    private val resumed = mutableSetOf<Activity>()
    private val mutableVisible = MutableStateFlow(false)
    private val mutableForeground = MutableStateFlow(false)
    val visible = mutableVisible.asStateFlow()
    val foreground = mutableForeground.asStateFlow()

    override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) = show(activity)
    override fun onActivityPreStarted(activity: Activity) = show(activity)
    override fun onActivityPostStopped(activity: Activity) = hide(activity)
    override fun onActivityDestroyed(activity: Activity) {
        hide(activity)
        onActivityPrePaused(activity)
    }

    private fun show(activity: Activity) {
        started += activity
        mutableVisible.value = true
    }

    private fun hide(activity: Activity) {
        started -= activity
        mutableVisible.value = started.isNotEmpty()
    }

    override fun onActivityPostResumed(activity: Activity) {
        resumed += activity
        mutableForeground.value = true
    }

    override fun onActivityPrePaused(activity: Activity) {
        resumed -= activity
        mutableForeground.value = resumed.isNotEmpty()
    }

    fun confirm(intent: Intent): Boolean {
        val activity = resumed.lastOrNull { !it.isInPictureInPictureMode && !it.isFinishing } ?: return false
        return try {
            activity.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
}
