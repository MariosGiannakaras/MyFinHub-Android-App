package app.myfinhub.android.feature.bankalert

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.myfinhub.android.BuildConfig
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.myfinhub.android.feature.utilities.amountVisibilityText
import app.myfinhub.android.feature.utilities.rememberAmountVisibilityPreference
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BankSmsInboxDialog(
    owner: String,
    store: BankSmsInboxStore,
    aliases: BankMerchantAliasStore,
    existingEventIds: Set<String>,
    activeDraftId: String? = null,
    mayHandle: (PendingBankSms) -> Boolean = { true },
    mayEdit: () -> Boolean,
    onReview: (PendingBankSms) -> Unit,
    onManual: () -> Unit,
    onDismiss: () -> Unit,
    scanResult: BankSmsScanResult? = null,
    scanning: Boolean = false,
    onCheckNow: () -> Unit = {},
) {
    val amountsVisible = rememberAmountVisibilityPreference()
    val activityContext = LocalContext.current
    val context = activityContext.applicationContext
    val scope = rememberCoroutineScope()
    val revision by BankSmsInboxStore.revision.collectAsState()
    var retry by remember { mutableStateOf(0) }
    var rows by remember(owner) { mutableStateOf<List<PendingBankSms>>(emptyList()) }
    var names by remember(owner) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var failed by remember(owner) { mutableStateOf(false) }
    var loaded by remember(owner) { mutableStateOf(false) }
    var optedIn by remember(owner) { mutableStateOf(store.enabled(owner)) }
    var smsGranted by remember { mutableStateOf(hasBankSmsPermission(context)) }
    var recoveryOptedIn by remember(owner) { mutableStateOf(store.recoveryConsent(owner) != null) }
    var readGranted by remember { mutableStateOf(hasBankSmsReadPermission(context)) }
    var lastBroadcast by remember(owner) { mutableStateOf<BankSmsBroadcastStatus?>(null) }
    var notificationPermissionGranted by remember { mutableStateOf(hasBankSmsNotificationPermission(context)) }
    var notificationsGranted by remember { mutableStateOf(bankSmsNotificationsEnabled(context)) }
    var settingsOpenFailed by remember(owner) { mutableStateOf(false) }
    var discard by remember(owner) { mutableStateOf<PendingBankSms?>(null) }
    var discarding by remember(owner) { mutableStateOf(false) }
    // A previous async refresh must not re-expose a discarded row before a new read finishes.
    var discardedIds by remember(owner) { mutableStateOf(emptySet<String>()) }
    fun canHandle(row: PendingBankSms): Boolean = !discarding && row.id !in discardedIds &&
        row.id != activeDraftId && row.eventId !in existingEventIds && mayEdit() && mayHandle(row)
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        smsGranted = hasBankSmsPermission(context)
        notificationPermissionGranted = hasBankSmsNotificationPermission(context)
        notificationsGranted = bankSmsNotificationsEnabled(context)
        readGranted = hasBankSmsReadPermission(context)
        retry++
        if (readGranted) onCheckNow()
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) retry++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(owner, revision, retry) {
        optedIn = store.enabled(owner)
        smsGranted = hasBankSmsPermission(context)
        recoveryOptedIn = store.recoveryConsent(owner) != null
        readGranted = hasBankSmsReadPermission(context)
        lastBroadcast = store.broadcastStatus(owner)
        notificationPermissionGranted = hasBankSmsNotificationPermission(context)
        notificationsGranted = bankSmsNotificationsEnabled(context)
        try {
            rows = withContext(Dispatchers.IO) { store.list(owner) }
            failed = false
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { rows = emptyList(); failed = true }
        loaded = true
        names = try { aliases.list(owner).associate { merchantAliasKey(it.bankName) to it.nickname } }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { emptyMap() }
    }
    fun requestAccess() {
        if (!mayEdit() || !BuildConfig.BANK_SMS_CAPTURE_ENABLED) return
        scope.launch {
            try {
                // Consent is explicit and owner-bound; Android permission must also be granted.
                val enabled = mayEdit() && store.enable(owner)
                if (!enabled) { failed = true; return@launch }
                if (!mayEdit()) return@launch
                optedIn = true
                val requested = buildList {
                    if (!hasBankSmsPermission(context)) add(Manifest.permission.RECEIVE_SMS)
                    if (!hasBankSmsNotificationPermission(context)) add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (requested.isNotEmpty()) permissions.launch(requested.toTypedArray())
                retry++
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { failed = true }
        }
    }
    fun requestRecovery() {
        if (!mayEdit() || !BuildConfig.BANK_SMS_CAPTURE_ENABLED) return
        try {
            if (!store.enableRecovery(owner)) { failed = true; return }
            if (!mayEdit()) return
            recoveryOptedIn = true
            if (!hasBankSmsReadPermission(context)) permissions.launch(arrayOf(Manifest.permission.READ_SMS))
            else onCheckNow()
            retry++
        } catch (_: Exception) { failed = true }
    }
    fun openSettings(intent: () -> Intent) {
        if (!mayEdit()) return
        settingsOpenFailed = runCatching { activityContext.startActivity(intent()) }.isFailure
    }
    fun openAppPermissions() = openSettings {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
    }
    val permissionUi = bankSmsPermissionUi(
        optedIn, smsGranted, notificationPermissionGranted, notificationsGranted, recoveryOptedIn, readGranted,
    )
    AlertDialog(
        onDismissRequest = { if (!discarding) onDismiss() },
        title = { Text("Εισερχόμενα τραπεζικά SMS") },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Αναγνωρισμένες κινήσεις Πειραιώς, μόνο στη συσκευή. Δεν καταχωρίζονται αυτόματα και δεν αποθηκεύονται τα κείμενα SMS ή τα υπόλοιπα.")
                if (BuildConfig.BANK_SMS_CAPTURE_ENABLED) {
                    BankSmsCapturePermissionControls(
                        state = permissionUi,
                        canRequest = loaded && !failed && mayEdit(),
                        canOpenSettings = mayEdit(),
                        onRequest = ::requestAccess,
                        onReceiveSettings = ::openAppPermissions,
                        onNotificationSettings = { openSettings { bankSmsNotificationSettingsIntent(context) } },
                    )
                    if (optedIn && smsGranted) {
                        val broadcast = lastBroadcast
                        Text(if (broadcast == null) "Δεν έχει καταγραφεί ακόμη παράδοση SMS Πειραιώς."
                        else "Τελευταία λήψη · " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(broadcast.atMillis)) + ": " + when (broadcast.outcome) {
                            BankSmsAdmission.ADDED -> "Αναγνωρίστηκε συναλλαγή"
                            BankSmsAdmission.DUPLICATE -> "Ήδη εντοπισμένη συναλλαγή"
                            BankSmsAdmission.UNSUPPORTED -> "Μη υποστηριζόμενη μορφή"
                            BankSmsAdmission.FULL -> "Γεμάτη ουρά"
                            BankSmsAdmission.INACTIVE -> "Ανενεργή λήψη"
                            BankSmsAdmission.FAILED -> "Αποτυχία επεξεργασίας"
                        }, modifier = Modifier.testTag("bank_sms_last_delivery"))
                    }
                    Text("Ανάκτηση χαμένων SMS", style = MaterialTheme.typography.titleSmall)
                    Text("Προαιρετικά, με ξεχωριστή άδεια ανάγνωσης SMS, έλεγχος μόνο μηνυμάτων Πειραιώς των τελευταίων 48 ωρών όταν ανοίγει η εφαρμογή. Χωρίς ανάγνωση άλλων αποστολέων.")
                    if (!recoveryOptedIn || !readGranted) {
                        TextButton(onClick = ::requestRecovery, enabled = optedIn && loaded && !failed,
                            modifier = Modifier.testTag("bank_sms_enable_recovery")) {
                            Text(if (recoveryOptedIn) "Χορήγηση άδειας ανάγνωσης" else "Ενεργοποίηση ανάκτησης")
                        }
                        if (!optedIn) Text("Ενεργοποίησε πρώτα τη λειτουργία SMS.")
                        if (recoveryOptedIn && !readGranted) Text("Η άδεια ανάγνωσης δεν έχει δοθεί. Η αυτόματη λήψη είναι ανεξάρτητη.")
                        BankSmsReadPermissionSettings(
                            state = permissionUi, canOpenSettings = mayEdit(), onReadSettings = ::openAppPermissions,
                        )
                    } else {
                        TextButton(onClick = { if (mayEdit()) onCheckNow() }, enabled = !scanning,
                            modifier = Modifier.testTag("bank_sms_check_now")) { Text("Έλεγχος τώρα") }
                        if (scanning) Text("Έλεγχος πρόσφατων SMS…")
                        else scanResult?.let { result ->
                            Text(when {
                                result.failed -> "Δεν ολοκληρώθηκε ο έλεγχος SMS. Δοκίμασε ξανά."
                                result.limited -> "Ο έλεγχος έφτασε στο όριο. Έλεγξε τις εκκρεμότητες."
                                result.added > 0 -> "Βρέθηκαν ${result.added} νέες εκκρεμείς κινήσεις."
                                else -> "Δεν βρέθηκαν νέες αναγνωρισμένες κινήσεις."
                            }, modifier = Modifier.testTag("bank_sms_scan_result"))
                            if (result.missingSentTime > 0) Text("Ορισμένα SMS δεν είχαν ασφαλές αναγνωριστικό χρόνου και παραλείφθηκαν.")
                            if (result.unsupported > 0) Text("Υπήρχαν και μη υποστηριζόμενα μηνύματα, που αγνοήθηκαν.")
                        }
                    }
                    if (recoveryOptedIn) TextButton(onClick = {
                        if (mayEdit()) try { store.disableRecovery(owner); retry++ } catch (_: Exception) { failed = true }
                    }) { Text("Απενεργοποίηση ανάκτησης") }
                    if (optedIn) TextButton(onClick = {
                        if (mayEdit()) {
                            // Synchronous consent revocation precedes any further broadcasts.
                            try { store.disable(); clearBankSmsNotification(context); retry++ }
                            catch (_: Exception) { failed = true }
                        }
                    }) { Text("Απενεργοποίηση λήψης") }
                } else Text("Η αυτόματη λήψη δεν διατίθεται σε αυτή την έκδοση.")
                if (settingsOpenFailed) Text(
                    "Δεν άνοιξαν οι ρυθμίσεις Android. Δοκίμασε από τις ρυθμίσεις της συσκευής.",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("bank_sms_settings_error"),
                )
                if (failed) {
                    Text("Δεν ήταν δυνατή η πρόσβαση στην τοπική ουρά.", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { retry++ }) { Text("Δοκίμασε ξανά") }
                } else if (loaded && rows.none { it.id !in discardedIds }) Text("Δεν υπάρχουν εκκρεμείς κινήσεις.")
                if (discarding) Text("Απόρριψη SMS…")
                val visibleRows = rows.filterNot { it.id in discardedIds }
                if (visibleRows.size >= BankSmsInboxStore.MAX_PENDING) Text("Η ουρά είναι γεμάτη. Έλεγξε τις εκκρεμότητες πριν από νέα λήψη.", color = MaterialTheme.colorScheme.error)
                visibleRows.forEach { row ->
                    BankSmsInboxPendingRow(
                        row = row,
                        displayName = names[merchantAliasKey(row.merchant)] ?: row.merchant,
                        amountsVisible = amountsVisible,
                        recorded = row.eventId in existingEventIds,
                        activeDraft = row.id == activeDraftId,
                        canHandle = canHandle(row),
                        onReview = { if (canHandle(row)) onReview(row) },
                        onDiscard = { if (canHandle(row)) discard = row },
                    )
                }
                TextButton(onClick = { if (!discarding && mayEdit()) onManual() }, enabled = !discarding,
                    modifier = Modifier.testTag("bank_alert_import")) { Text("Χειροκίνητη εισαγωγή κειμένου (εφεδρικά)") }
            }
        },
        confirmButton = { TextButton(onClick = { if (!discarding) onDismiss() }, enabled = !discarding) { Text("Κλείσιμο") } },
    )
    discard?.let { row ->
        AlertDialog(
            onDismissRequest = { discard = null },
            title = { Text("Απόρριψη εκκρεμούς SMS;") },
            text = { Text("Δεν θα καταχωριστεί συναλλαγή.") },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            confirmButton = {
                TextButton(onClick = {
                    discard = null
                    if (canHandle(row)) {
                        discarding = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { store.discard(owner, row.id) }
                                discardedIds = discardedIds + row.id
                                retry++
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { failed = true }
                            finally { discarding = false }
                        }
                    }
                }, enabled = canHandle(row), modifier = Modifier.testTag("bank_sms_confirm_discard")) { Text("Απόρριψη") }
            },
            dismissButton = { TextButton(onClick = { discard = null }) { Text("Ακύρωση") } },
        )
    }
}

/** Owner-independent render of one already-authorized pending record. */
@Composable
internal fun BankSmsInboxPendingRow(
    row: PendingBankSms,
    displayName: String,
    amountsVisible: Boolean,
    recorded: Boolean,
    activeDraft: Boolean,
    canHandle: Boolean,
    onReview: () -> Unit,
    onDiscard: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(displayName, style = MaterialTheme.typography.titleSmall)
        Text("${row.date} ${row.time} · " + amountVisibilityText("${BigDecimal.valueOf(row.cents, 2).toPlainString()} €", amountsVisible))
        if (row.lastFour.isNotEmpty()) Text("Πιστωτική • ${row.lastFour}") else Text("Αγορά με κάρτα")
        if (recorded) Text("Έχει ήδη καταχωριστεί ή περιμένει συγχρονισμό.")
        else if (activeDraft) Text(
            "Σε επεξεργασία στη φόρμα καταχώρισης. Αποθήκευσε ή απόρριψε πρώτα τη φόρμα.",
            modifier = Modifier.testTag("bank_sms_editing_${row.id}"),
        ) else Row {
            TextButton(onClick = onReview, enabled = canHandle,
                modifier = Modifier.testTag("bank_sms_review_${row.id}")) { Text("Έλεγχος") }
            TextButton(onClick = onDiscard, enabled = canHandle,
                modifier = Modifier.testTag("bank_sms_discard_${row.id}")) { Text("Απόρριψη") }
        }
    }
}
