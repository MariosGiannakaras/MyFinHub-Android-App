package app.myfinhub.android.core.security

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Never let Android use an image of the activity as its Recents thumbnail.
 * API 33+ keeps user-initiated foreground screenshots independently available.
 */
internal fun protectRecentTasksSnapshot(activity: Activity) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        activity.setRecentsScreenshotEnabled(false)
    }
}

/**
 * Owner policy: every visible in-app screen, including explicitly revealed
 * card details, permits user-initiated capture. Only backgrounding secures
 * the host window; authentication, vault revocation and masking are separate.
 * On pre-33 Android there is no dedicated Recents API, so protect on pause
 * before a potential task snapshot and clear again on resume (best effort).
 */
internal fun installBackgroundCaptureProtection(activity: ComponentActivity) {
    protectRecentTasksSnapshot(activity)
    fun protect(blocked: Boolean) {
        if (blocked) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    // Before the first visible frame. Adding an observer to an already-started
    // host also delivers the corresponding lifecycle events synchronously.
    protect(true)
    activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) = protect(false)
        override fun onResume(owner: LifecycleOwner) = protect(false)

        override fun onPause(owner: LifecycleOwner) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) protect(true)
        }

        override fun onStop(owner: LifecycleOwner) = protect(true)
    })
}
