package app.myfinhub.android.feature.bankalert

import android.Manifest
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.provider.Telephony
import androidx.core.content.ContextCompat
import app.myfinhub.android.BuildConfig
import app.myfinhub.android.MainActivity
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal const val BANK_INBOX_ACTION = "app.myfinhub.android.action.BANK_INBOX"

internal fun hasBankSmsPermission(context: Context): Boolean =
    BuildConfig.BANK_SMS_CAPTURE_ENABLED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

/** Only the system can invoke the exported receiver (BROADCAST_SMS signature permission). */
class BankSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION || !hasBankSmsPermission(context)) return
        val app = context.applicationContext
        val store = BankSmsInboxStore(app)
        val consent = store.captureConsent() ?: return
        val parts = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }.getOrNull() ?: return
        if (parts.size !in 1..10) return
        val sender = parts.first().originatingAddress
        if (!sender.orEmpty().trim().equals("Piraeus", ignoreCase = true) ||
            parts.any { !it.originatingAddress.orEmpty().trim().equals("Piraeus", ignoreCase = true) }) return
        val body = buildString {
            parts.forEach { append(it.messageBody.orEmpty()) }
        }
        val timestamp = parts.first().timestampMillis
        val pending = goAsync()
        try { executor.execute {
            try {
                if (hasBankSmsPermission(app)) {
                    val result = store.admit(consent, sender, timestamp, body)
                    store.recordBroadcast(consent, result)
                    if (result == BankSmsAdmission.ADDED) store.publishPendingNotification(consent)
                }
            } catch (_: Exception) {
                // Never log the message or derived financial details.
                runCatching { store.recordBroadcast(consent, BankSmsAdmission.FAILED) }
            } finally { pending.finish() }
        } } catch (_: java.util.concurrent.RejectedExecutionException) { pending.finish() }
    }

    private companion object {
        val executor = ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(16))
    }
}

/** One generic bank inbox notification, never financial content or owner identifiers. */
internal interface BankSmsNotificationGateway {
    fun post()
    fun clear()
}

internal class AndroidBankSmsNotificationGateway(context: Context) : BankSmsNotificationGateway {
    private val app = context.applicationContext
    override fun post() = notifyBankSms(app)
    override fun clear() = clearBankSmsNotification(app)
}

private const val BANK_CHANNEL = "bank_sms_review_v1"
private const val BANK_NOTIFICATION_ID = 4107

/** Android 13+ runtime permission and channel/app settings are distinct gates. */
internal fun hasBankSmsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

internal fun bankSmsNotificationsEnabled(context: Context): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return false
    return hasBankSmsNotificationPermission(context) && manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(BANK_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

/** Public SDK route to the app details page; Android has no public per-app SMS permission deep link. */
internal fun bankSmsAppPermissionsIntent(packageName: String): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

/** A blocked channel needs its own settings; globally disabled notifications need app settings. */
internal fun bankSmsNotificationSettingsIntents(context: Context): List<Intent> {
    val manager = context.getSystemService(NotificationManager::class.java)
    val channelBlocked = hasBankSmsNotificationPermission(context) &&
        manager != null && manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(BANK_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
    return bankSmsNotificationSettingsIntents(context.packageName, channelBlocked)
}

internal fun bankSmsNotificationSettingsIntents(packageName: String, channelBlocked: Boolean): List<Intent> =
    buildList {
        if (channelBlocked) add(
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, BANK_CHANNEL),
        )
        add(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        // OEMs may not expose the requested settings activity.
        add(bankSmsAppPermissionsIntent(packageName))
    }

/** These public Android APIs cannot inspect Samsung's proprietary sleeping-app list. */
internal fun observeBankSmsBackground(context: Context): BankSmsBackgroundStatus = BankSmsBackgroundStatus(
    restricted = if (Build.VERSION.SDK_INT >= 28) runCatching {
        context.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted
    }.getOrNull() else null,
    powerSave = runCatching {
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode
    }.getOrNull(),
    powerAllowlisted = runCatching {
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName)
    }.getOrNull(),
)

/** Samsung publishes a user-facing deeplink to its Never sleeping apps list.
 * Fall back to the public Android screens if One UI does not resolve it.
 * https://developer.samsung.com/mobile/app-management.html
 * No automatic exemption or access to the OEM list. */
internal fun bankSmsBatteryOptimizationIntents(
    packageName: String,
    samsung: Boolean,
): List<Intent> = buildList {
    if (samsung) add(
        Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY")
            .setPackage("com.samsung.android.lool")
            .putExtra("activity_type", 2),
    )
    add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    add(bankSmsAppPermissionsIntent(packageName))
}

/** Only a user action starts Settings; try a broader public destination if an OEM rejects one. */
internal fun startBankSmsSettings(
    intents: List<Intent>,
    mayEdit: () -> Boolean,
    start: (Intent) -> Unit,
): Boolean {
    for (intent in intents) {
        if (!mayEdit()) return false
        try {
            start(intent)
            return true
        } catch (_: RuntimeException) {
            // Missing/blocked Settings activity; never use hidden or privileged components.
        }
    }
    return false
}

internal fun clearBankSmsNotification(context: Context) {
    context.getSystemService(NotificationManager::class.java)?.cancel(BANK_NOTIFICATION_ID)
}

internal fun notifyBankSms(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    if (!bankSmsNotificationsEnabled(context)) return
    manager.createNotificationChannel(NotificationChannel(
        BANK_CHANNEL, "Τραπεζικά SMS προς έλεγχο", NotificationManager.IMPORTANCE_HIGH,
    ).apply { lockscreenVisibility = Notification.VISIBILITY_SECRET })
    val open = PendingIntent.getActivity(context, BANK_NOTIFICATION_ID,
        Intent(context, MainActivity::class.java).setAction(BANK_INBOX_ACTION)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    manager.notify(BANK_NOTIFICATION_ID, Notification.Builder(context, BANK_CHANNEL)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle("MyFinHub")
        .setContentText("Νέα τραπεζική κίνηση προς έλεγχο")
        .setVisibility(Notification.VISIBILITY_SECRET)
        .setContentIntent(open)
        .setAutoCancel(true)
        .build())
}
