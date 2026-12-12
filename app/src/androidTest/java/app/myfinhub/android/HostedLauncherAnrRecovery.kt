package app.myfinhub.android

import android.app.Activity
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Hosted emulator only: Launcher3 can leave its own system ANR dialog above an
 * otherwise attached test activity. Recover that external window once, only
 * when Android identifies both the exact blocking dialog and the expected app.
 * Never suppress an app ANR, manufacture window focus, grant clipboard access,
 * alter physical devices, or treat recovery as a passing assertion.
 */
internal class HostedLauncherAnrRecovery {
    private var recovered = false
    private var lastProbeAt = -1_000L
    private val isEmulator by lazy { shell("getprop ro.kernel.qemu").trim() == "1" }

    fun recoverIfBlocking(activity: Activity): Boolean {
        if (recovered || !isEmulator) return false
        val now = SystemClock.elapsedRealtime()
        if (now - lastProbeAt < 1_000L) return false
        lastProbeAt = now
        val lines = shell("dumpsys window displays").lineSequence().map(String::trim).toList()
        val launcherAnr = lines.any {
            it.startsWith("mCurrentFocus=") &&
                it.contains("Application Not Responding: com.android.launcher3}")
        }
        val expectedApp = lines.any {
            it.startsWith("mFocusedApp=") &&
                it.contains(" ${activity.componentName.flattenToShortString()} ")
        }
        if (!launcherAnr || !expectedApp) return false
        recovered = true
        Log.w("MyFinHubUiHarness", "Recovering blocking Launcher3 ANR on disposable emulator")
        shell("am force-stop com.android.launcher3")
        return true
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        ).bufferedReader().use { it.readText() }
}
