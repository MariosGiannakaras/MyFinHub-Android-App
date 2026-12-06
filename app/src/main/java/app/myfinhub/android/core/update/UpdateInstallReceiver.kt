package app.myfinhub.android.core.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val versionCode = intent.getLongExtra(EXTRA_VERSION_CODE, -1L)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                }
                UpdateInstallStatusStore.write(context, InstallStatus.PENDING_USER_ACTION, versionCode)
                val launched = confirmation != null && runCatching {
                    context.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
                if (!launched) UpdateInstallStatusStore.write(context, InstallStatus.FAILURE, versionCode)
            }
            PackageInstaller.STATUS_SUCCESS ->
                UpdateInstallStatusStore.write(context, InstallStatus.SUCCESS, versionCode)
            // A verifier or system policy can block this package. Do not
            // convert a security rejection into a generic retry prompt.
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                UpdateInstallStatusStore.write(context, InstallStatus.BLOCKED, versionCode)
            else ->
                UpdateInstallStatusStore.write(context, InstallStatus.FAILURE, versionCode)
        }
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "app.myfinhub.android.action.UPDATE_INSTALL_STATUS"
        const val EXTRA_VERSION_CODE = "versionCode"
    }
}

enum class InstallStatus { NONE, PENDING_USER_ACTION, SUCCESS, FAILURE, BLOCKED }

object UpdateInstallStatusStore {
    private const val PREFS = "myfinhub_update_install"
    private const val KEY_STATUS = "status"
    private const val KEY_VERSION = "version"

    @Synchronized
    fun write(context: Context, status: InstallStatus, versionCode: Long) {
        if (versionCode <= 0L) return
        val (previous, previousVersion) = read(context)
        // Every newer release has its own identity. A late callback must not
        // erase a block recorded for this version or a newer release.
        if (versionCode < previousVersion ||
            (versionCode == previousVersion && previous == InstallStatus.BLOCKED)) return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_STATUS, status.name)
            .putLong(KEY_VERSION, versionCode)
            .apply()
    }

    @Synchronized
    fun read(context: Context): Pair<InstallStatus, Long> {
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val status = runCatching {
            InstallStatus.valueOf(preferences.getString(KEY_STATUS, null).orEmpty())
        }.getOrDefault(InstallStatus.NONE)
        return status to preferences.getLong(KEY_VERSION, -1L)
    }

    @Synchronized
    fun clearFailureForVersion(context: Context, versionCode: Long) {
        if (read(context) == (InstallStatus.FAILURE to versionCode)) clear(context)
    }

    @Synchronized
    internal fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
