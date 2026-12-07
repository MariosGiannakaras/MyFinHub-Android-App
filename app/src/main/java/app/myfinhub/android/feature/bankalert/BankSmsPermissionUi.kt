package app.myfinhub.android.feature.bankalert

import androidx.compose.material3.MaterialTheme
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
        !smsGranted -> "Δεν δόθηκε άδεια SMS. Άνοιξε τις άδειες Android και επίλεξε SMS. Η άδεια διατίθεται μόνο αν την επιτρέπει η εγκατάσταση."
        !notificationPermissionGranted -> "Η λήψη είναι ενεργή. Χωρίς άδεια ειδοποιήσεων, οι κινήσεις παραμένουν εδώ."
        !notificationsEnabled -> "Η λήψη είναι ενεργή. Οι ειδοποιήσεις είναι απενεργοποιημένες. Οι κινήσεις παραμένουν εδώ."
        else -> "Η αυτόματη λήψη και οι ειδοποιήσεις είναι ενεργές."
    },
    captureRequestLabel = "Ενεργοποίηση αυτόματης λήψης",
    showCaptureRequest = !optedIn,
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
    BankSmsCaptureSettings(state, canOpenSettings, onReceiveSettings, onNotificationSettings)
}

/** The same direct links are available from the inbox and its configuration. */
@Composable
internal fun BankSmsCaptureSettings(
    state: BankSmsPermissionUi,
    canOpenSettings: Boolean,
    onReceiveSettings: () -> Unit,
    onNotificationSettings: () -> Unit,
) {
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


/** Diagnostics remain separate from consent and permission: a positive status is not delivery proof. */
@Composable
internal fun BankSmsBackgroundControls(
    state: BankSmsBackgroundStatus,
    canOpenSettings: Boolean,
    onOpenAppBattery: () -> Unit,
    onOpenOptimizationSettings: () -> Unit,
) {
    Text("Λήψη με κλειστή εφαρμογή", style = MaterialTheme.typography.titleSmall)
    Text("Το Android παραδίδει νέα SMS στην εφαρμογή χωρίς να χρειάζεται συνεχής υπηρεσία. Η αναγκαστική διακοπή ή οι περιορισμοί της συσκευής μπορούν να εμποδίσουν τη λήψη.")
    Text(
        state.restrictionText,
        color = if (state.restricted == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("bank_sms_background_restricted"),
    )
    Text(state.powerSaveText, modifier = Modifier.testTag("bank_sms_power_save"))
    Text(state.optimizationText, modifier = Modifier.testTag("bank_sms_power_optimization"))
    Text("Σε Samsung: Μπαταρία → Όρια χρήσης στο παρασκήνιο. Έλεγξε αν το MyFinHub είναι σε αδράνεια ή βαθιά αδράνεια. Αν χρειάζεται, πρόσθεσέ το στις εφαρμογές που δεν τίθενται ποτέ σε αδράνεια. Οι ενδείξεις Android δεν επιβεβαιώνουν την παράδοση SMS.")
    TextButton(onClick = onOpenAppBattery, enabled = canOpenSettings,
        modifier = Modifier.testTag("bank_sms_background_app_settings")) {
        Text("Άνοιγμα ρυθμίσεων εφαρμογής / μπαταρίας")
    }
    TextButton(onClick = onOpenOptimizationSettings, enabled = canOpenSettings,
        modifier = Modifier.testTag("bank_sms_background_optimization_settings")) {
        Text("Άνοιγμα ρυθμίσεων αδράνειας / βελτιστοποίησης")
    }
}
