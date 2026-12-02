package app.myfinhub.android.feature.bankalert

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/** Runtime permission requests do not change app-wide or per-channel notification settings. */
internal data class BankSmsPermissionUi(
    val captureStatus: String,
    val captureRequestLabel: String,
    val showCaptureRequest: Boolean,
    val showReceiveSettings: Boolean,
    val showNotificationSettings: Boolean,
    val showReadSettings: Boolean,
)

internal fun bankSmsPermissionUi(
    optedIn: Boolean,
    smsGranted: Boolean,
    notificationPermissionGranted: Boolean,
    notificationsEnabled: Boolean,
    recoveryOptedIn: Boolean,
    readGranted: Boolean,
): BankSmsPermissionUi = BankSmsPermissionUi(
    captureStatus = when {
        !optedIn -> "Η αυτόματη λήψη είναι απενεργοποιημένη."
        !smsGranted -> "Δεν δόθηκε άδεια SMS. Επιτρέπεται μόνο αν το υποστηρίζει η εγκατάσταση Android. Δοκίμασε ξανά ή έλεγξε τις άδειες εφαρμογής."
        !notificationPermissionGranted -> "Η λήψη είναι ενεργή. Χωρίς άδεια ειδοποιήσεων, οι κινήσεις παραμένουν εδώ."
        !notificationsEnabled -> "Η λήψη είναι ενεργή. Οι ειδοποιήσεις είναι απενεργοποιημένες. Οι κινήσεις παραμένουν εδώ."
        else -> "Η αυτόματη λήψη και οι ειδοποιήσεις είναι ενεργές."
    },
    captureRequestLabel = if (optedIn) "Ενεργοποίηση αδειών" else "Ενεργοποίηση αυτόματης λήψης",
    showCaptureRequest = !optedIn || !smsGranted || !notificationPermissionGranted,
    showReceiveSettings = optedIn && !smsGranted,
    showNotificationSettings = optedIn && (!notificationPermissionGranted || !notificationsEnabled),
    showReadSettings = optedIn && recoveryOptedIn && !readGranted,
)

@Composable
internal fun BankSmsCapturePermissionControls(
    state: BankSmsPermissionUi,
    canRequest: Boolean,
    canOpenSettings: Boolean,
    onRequest: () -> Unit,
    onReceiveSettings: () -> Unit,
    onNotificationSettings: () -> Unit,
    showStatus: Boolean = true,
) {
    if (showStatus) Text(state.captureStatus, modifier = Modifier.testTag("bank_sms_capture_status"))
    if (state.showCaptureRequest) TextButton(
        onClick = onRequest, enabled = canRequest, modifier = Modifier.testTag("bank_sms_enable"),
    ) { Text(state.captureRequestLabel) }
    if (state.showReceiveSettings) TextButton(
        onClick = onReceiveSettings, enabled = canOpenSettings, modifier = Modifier.testTag("bank_sms_receive_settings"),
    ) { Text("Άνοιγμα αδειών Android") }
    if (state.showNotificationSettings) TextButton(
        onClick = onNotificationSettings, enabled = canOpenSettings, modifier = Modifier.testTag("bank_sms_notification_settings"),
    ) { Text("Άνοιγμα ρυθμίσεων ειδοποιήσεων") }
}

@Composable
internal fun BankSmsReadPermissionSettings(
    state: BankSmsPermissionUi,
    canOpenSettings: Boolean,
    onReadSettings: () -> Unit,
) {
    if (state.showReadSettings) TextButton(
        onClick = onReadSettings, enabled = canOpenSettings, modifier = Modifier.testTag("bank_sms_read_settings"),
    ) { Text("Άνοιγμα αδειών ανάγνωσης Android") }
}
