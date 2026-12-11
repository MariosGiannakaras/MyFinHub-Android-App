package app.myfinhub.android.feature.bankalert

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.Dialog
import app.myfinhub.android.designsystem.MyFinHubIcons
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
    var accessError by remember(owner) { mutableStateOf<String?>(null) }
    var aliasLookupFailed by remember(owner) { mutableStateOf(false) }
    var configurationExpanded by remember(owner) { mutableStateOf(false) }
    var optedIn by remember(owner) { mutableStateOf(store.enabled(owner)) }
    var smsGranted by remember { mutableStateOf(hasBankSmsPermission(context)) }
    var recoveryOptedIn by remember(owner) { mutableStateOf(store.recoveryConsent(owner) != null) }
    var readGranted by remember { mutableStateOf(hasBankSmsReadPermission(context)) }
    var lastBroadcast by remember(owner) { mutableStateOf<BankSmsBroadcastStatus?>(null) }
    var notificationPermissionGranted by remember { mutableStateOf(hasBankSmsNotificationPermission(context)) }
    var notificationsGranted by remember { mutableStateOf(bankSmsNotificationsEnabled(context)) }
    var settingsOpenFailed by remember(owner) { mutableStateOf(false) }
    var backgroundStatus by remember { mutableStateOf(BankSmsBackgroundStatus()) }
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
        if (readGranted && store.recoveryConsent(owner) != null && mayEdit()) onCheckNow()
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
        if (BuildConfig.BANK_SMS_CAPTURE_ENABLED) backgroundStatus = observeBankSmsBackground(context)
        notificationPermissionGranted = hasBankSmsNotificationPermission(context)
        notificationsGranted = bankSmsNotificationsEnabled(context)
        try {
            rows = withContext(Dispatchers.IO) { store.list(owner) }
            failed = false
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { rows = emptyList(); failed = true }
        loaded = true
        names = try {
            aliases.list(owner).associate { merchantAliasKey(it.bankName) to it.nickname }
                .also { aliasLookupFailed = false }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { aliasLookupFailed = true; emptyMap() }
    }
    fun requestAccess() {
        if (!mayEdit() || !BuildConfig.BANK_SMS_CAPTURE_ENABLED || optedIn) return
        accessError = null
        scope.launch {
            try {
                // Consent is explicit and owner-bound; Android permission must also be granted.
                val enabled = mayEdit() && store.enable(owner)
                if (!enabled) { accessError = "Δεν αποθηκεύτηκε η συναίνεση λήψης."; return@launch }
                if (!mayEdit()) return@launch
                optedIn = true
                val requested = buildList {
                    if (!hasBankSmsPermission(context)) add(Manifest.permission.RECEIVE_SMS)
                    if (!hasBankSmsNotificationPermission(context)) add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (requested.isNotEmpty()) permissions.launch(requested.toTypedArray())
                retry++
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { accessError = "Δεν ολοκληρώθηκε η ενεργοποίηση λήψης ή η αίτηση άδειας."; retry++ }
        }
    }
    fun requestRecovery() {
        if (!mayEdit() || !BuildConfig.BANK_SMS_CAPTURE_ENABLED || !optedIn || recoveryOptedIn) return
        accessError = null
        try {
            if (!store.enableRecovery(owner)) { accessError = "Δεν αποθηκεύτηκε η συναίνεση ανάκτησης."; return }
            if (!mayEdit()) return
            recoveryOptedIn = true
            if (!hasBankSmsReadPermission(context)) permissions.launch(arrayOf(Manifest.permission.READ_SMS))
            else onCheckNow()
            retry++
        } catch (_: Exception) { accessError = "Δεν ολοκληρώθηκε η ενεργοποίηση ανάκτησης ή η αίτηση άδειας."; retry++ }
    }
    fun openSettings(intents: () -> List<Intent>) {
        if (!mayEdit() || !BuildConfig.BANK_SMS_CAPTURE_ENABLED) return
        settingsOpenFailed = runCatching {
            startBankSmsSettings(intents(), mayEdit) { activityContext.startActivity(it) }
        }.getOrDefault(false).not()
    }
    fun openAppPermissions() = openSettings { listOf(bankSmsAppPermissionsIntent(context.packageName)) }
    fun openNotificationSettings() = openSettings { bankSmsNotificationSettingsIntents(context) }
    fun openOptimizationSettings() = openSettings {
        bankSmsBatteryOptimizationIntents(context.packageName, Build.MANUFACTURER.equals("samsung", ignoreCase = true))
    }
    val permissionUi = bankSmsPermissionUi(
        optedIn, smsGranted, notificationPermissionGranted, notificationsGranted, recoveryOptedIn, readGranted,
    )
    val visibleRows = rows.filterNot { it.id in discardedIds }
    Dialog(
        onDismissRequest = { if (!discarding) onDismiss() },
        properties = DialogProperties(
            securePolicy = SecureFlagPolicy.Inherit,
            usePlatformDefaultWidth = false,
        ),
    ) {
        BankSmsInboxFrame(
            count = visibleRows.count { it.eventId !in existingEventIds },
            closingEnabled = !discarding,
            onClose = onDismiss,
            onManual = { if (!discarding && mayEdit()) onManual() },
            manualEnabled = !discarding && mayEdit(),
        ) {
            if (BuildConfig.BANK_SMS_CAPTURE_ENABLED) {
                Text(permissionUi.captureStatus,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("bank_sms_capture_status"))
            }
            TextButton(
                onClick = { configurationExpanded = !configurationExpanded },
                modifier = Modifier.fillMaxWidth().testTag("bank_sms_configuration_toggle"),
            ) {
                Icon(MyFinHubIcons.Settings, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(if (configurationExpanded) "  Επιστροφή στις εκκρεμότητες" else "  Ρυθμίσεις λήψης και ανάκτησης")
            }
            accessError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("bank_sms_access_error"))
            }
            if (settingsOpenFailed) Text(
                "Δεν άνοιξαν οι ρυθμίσεις Android. Δοκίμασε από τις ρυθμίσεις της συσκευής.",
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("bank_sms_settings_error"),
            )
            if (!configurationExpanded) {
                if (BuildConfig.BANK_SMS_CAPTURE_ENABLED) {
                    if (permissionUi.showCaptureRequest) {
                        Text("Η λήψη αναγνωρίζει μόνο ειδοποιήσεις Πειραιώς, χωρίς αυτόματη καταχώριση ή αποθήκευση ωμού SMS.",
                            style = MaterialTheme.typography.bodySmall)
                        Button(onClick = ::requestAccess, enabled = loaded && !failed && mayEdit(),
                            modifier = Modifier.fillMaxWidth().testTag("bank_sms_enable")) {
                            Text(permissionUi.captureRequestLabel)
                        }
                    }
                    BankSmsCaptureSettings(
                        state = permissionUi,
                        canOpenSettings = mayEdit(),
                        onReceiveSettings = ::openAppPermissions,
                        onNotificationSettings = ::openNotificationSettings,
                    )
                    BankSmsReadPermissionSettings(
                        state = permissionUi, canOpenSettings = mayEdit(), onReadSettings = ::openAppPermissions,
                    )
                    if (optedIn && !recoveryOptedIn) {
                        TextButton(onClick = { configurationExpanded = true },
                            modifier = Modifier.testTag("bank_sms_recovery_setup")) { Text("Ρύθμιση ανάκτησης χαμένων SMS") }
                    }
                    if (recoveryOptedIn && readGranted) {
                            TextButton(onClick = { if (mayEdit()) onCheckNow() }, enabled = !scanning && mayEdit(),
                                modifier = Modifier.testTag("bank_sms_check_now")) { Text("Έλεγχος τώρα") }
                            if (scanning) Text("Έλεγχος πρόσφατων SMS…")
                            else scanResult?.let { result ->
                                Text(when {
                                    result.accessLost -> "Ο έλεγχος διακόπηκε: άλλαξε η άδεια ή η συναίνεση ανάκτησης."
                                    result.failed -> "Δεν ολοκληρώθηκε ο έλεγχος SMS. Δοκίμασε ξανά."
                                    result.limited -> "Ο έλεγχος έφτασε στο όριο. Έλεγξε τις εκκρεμότητες."
                                    result.added > 0 -> "Βρέθηκαν ${result.added} νέες εκκρεμείς κινήσεις."
                                    else -> "Δεν βρέθηκαν νέες αναγνωρισμένες κινήσεις."
                                }, modifier = Modifier.testTag("bank_sms_scan_result"))
                                if (result.missingSentTime > 0) Text("Ορισμένα SMS δεν είχαν ασφαλές αναγνωριστικό χρόνου και παραλείφθηκαν.")
                                if (result.unsupported > 0) Text("Υπήρχαν και μη υποστηριζόμενα μηνύματα, που αγνοήθηκαν.")
                            }
                    }
                }
                if (!loaded) Text("Φόρτωση εκκρεμοτήτων…", style = MaterialTheme.typography.bodyMedium)
                if (failed) {
                    Text("Δεν ήταν δυνατή η πρόσβαση στην τοπική ουρά.", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { retry++ }) { Text("Δοκίμασε ξανά") }
                } else if (loaded && visibleRows.isEmpty()) {
                    Text("Δεν υπάρχουν εκκρεμείς κινήσεις.", style = MaterialTheme.typography.bodyLarge)
                }
                if (aliasLookupFailed) {
                    Text("Δεν φορτώθηκαν τα τοπικά ψευδώνυμα. Εμφανίζονται οι αρχικές ονομασίες.",
                        color = MaterialTheme.colorScheme.error)
                }
                if (discarding) Text("Απόρριψη SMS…")
                if (visibleRows.size >= BankSmsInboxStore.MAX_PENDING) Text("Η ουρά είναι γεμάτη. Έλεγξε τις εκκρεμότητες πριν από νέα λήψη.", color = MaterialTheme.colorScheme.error)
                visibleRows.forEach { row ->
                    BankSmsInboxPendingRow(
                        row = row,
                        displayName = if (row.kind == BankAlertParser.Kind.INCOMING_TRANSFER.name) row.merchant
                            else names[merchantAliasKey(row.merchant)] ?: row.merchant,
                        amountsVisible = amountsVisible,
                        recorded = row.eventId in existingEventIds,
                        activeDraft = row.id == activeDraftId,
                        canHandle = canHandle(row),
                        onReview = { if (canHandle(row)) onReview(row) },
                        onDiscard = { if (canHandle(row)) discard = row },
                    )
                }
            }
            if (configurationExpanded) {
                Text("Μόνο αναγνωρισμένες κινήσεις Πειραιώς, με ρητή συναίνεση. Δεν αποθηκεύονται κείμενα SMS ή υπόλοιπα.",
                    style = MaterialTheme.typography.bodySmall)
                if (BuildConfig.BANK_SMS_CAPTURE_ENABLED) {
                    BankSmsCapturePermissionControls(
                        state = permissionUi,
                        showStatus = false,
                        canRequest = loaded && !failed && mayEdit(),
                        canOpenSettings = mayEdit(),
                        onRequest = ::requestAccess,
                        onReceiveSettings = ::openAppPermissions,
                        onNotificationSettings = ::openNotificationSettings,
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
                    BankSmsBackgroundControls(
                        state = backgroundStatus,
                        canOpenSettings = mayEdit(),
                        onOpenAppBattery = ::openAppPermissions,
                        onOpenOptimizationSettings = ::openOptimizationSettings,
                    )
                    Text("Ανάκτηση χαμένων SMS", style = MaterialTheme.typography.titleSmall)
                    Text("Προαιρετικά, με ξεχωριστή άδεια ανάγνωσης SMS, έλεγχος μόνο μηνυμάτων Πειραιώς των τελευταίων 48 ωρών όταν ανοίγει η εφαρμογή. Χωρίς ανάγνωση άλλων αποστολέων.")
                    if (!recoveryOptedIn || !readGranted) {
                        if (!recoveryOptedIn) TextButton(onClick = ::requestRecovery, enabled = optedIn && loaded && !failed && mayEdit(),
                            modifier = Modifier.testTag("bank_sms_enable_recovery")) {
                            Text("Ενεργοποίηση ανάκτησης")
                        }
                        if (!optedIn) Text("Ενεργοποίησε πρώτα τη λειτουργία SMS.")
                        if (recoveryOptedIn && !readGranted) Text("Η άδεια ανάγνωσης δεν έχει δοθεί. Η αυτόματη λήψη είναι ανεξάρτητη.")
                        BankSmsReadPermissionSettings(
                            state = permissionUi, canOpenSettings = mayEdit(), onReadSettings = ::openAppPermissions,
                        )
                    }
                    if (recoveryOptedIn) TextButton(onClick = {
                        if (mayEdit()) try { store.disableRecovery(owner); retry++ } catch (_: Exception) { accessError = "Δεν αποθηκεύτηκε η αλλαγή ρύθμισης."; retry++ }
                    }) { Text("Απενεργοποίηση ανάκτησης") }
                    if (optedIn) TextButton(onClick = {
                        if (mayEdit()) {
                            // Synchronous consent revocation precedes any further broadcasts.
                            try { store.disable(); retry++ }
                            catch (_: Exception) { accessError = "Δεν αποθηκεύτηκε η αλλαγή ρύθμισης."; retry++ }
                        }
                    }) { Text("Απενεργοποίηση λήψης") }
                } else Text("Η αυτόματη λήψη δεν διατίθεται σε αυτή την έκδοση.")
            }
        }
    }
    discard?.let { row ->
        AlertDialog(
            onDismissRequest = { discard = null },
            title = { Text("Απόρριψη εκκρεμούς SMS;") },
            text = { Text("Δεν θα καταχωριστεί συναλλαγή.") },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.Inherit),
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

/** Screen-like inbox surface: fixed navigation and manual fallback, independently scrollable work. */
@Composable
internal fun BankSmsInboxFrame(
    count: Int,
    closingEnabled: Boolean,
    onClose: () -> Unit,
    onManual: () -> Unit,
    manualEnabled: Boolean,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.90f),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(MyFinHubIcons.Message, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp))
                Column(Modifier.weight(1f)) {
                    Text("Εισερχόμενα τραπεζικά SMS", style = MaterialTheme.typography.titleLarge)
                    Text("$count εκκρεμείς κινήσεις", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onClose, enabled = closingEnabled) {
                    Icon(MyFinHubIcons.Clear, contentDescription = "Κλείσιμο")
                }
            }
            HorizontalDivider()
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
            HorizontalDivider()
            OutlinedButton(onClick = onManual, enabled = manualEnabled,
                modifier = Modifier.fillMaxWidth().testTag("bank_alert_import")) {
                Text("Επικόλληση SMS")
            }
        }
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
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(displayName, style = MaterialTheme.typography.titleMedium)
            Text(amountVisibilityText("${BigDecimal.valueOf(row.cents, 2).toPlainString()} €", amountsVisible),
                style = MaterialTheme.typography.titleLarge)
            Text("${row.date} · ${row.time}", color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
            when {
                row.kind == BankAlertParser.Kind.INCOMING_TRANSFER.name -> Text("Πίστωση λογαριασμού")
                row.lastFour.isNotEmpty() -> Text("Πιστωτική • ${row.lastFour}")
                else -> Text("Αγορά με κάρτα")
            }
            if (recorded) Text("Έχει ήδη καταχωριστεί ή περιμένει συγχρονισμό.")
            else if (activeDraft) Text(
                "Σε επεξεργασία στη φόρμα καταχώρισης. Αποθήκευσε ή απόρριψε πρώτα τη φόρμα.",
                modifier = Modifier.testTag("bank_sms_editing_${row.id}"),
            ) else {
                Button(onClick = onReview, enabled = canHandle,
                    modifier = Modifier.fillMaxWidth().testTag("bank_sms_review_${row.id}")) { Text("Έλεγχος κίνησης") }
                TextButton(onClick = onDiscard, enabled = canHandle,
                    modifier = Modifier.fillMaxWidth().testTag("bank_sms_discard_${row.id}")) { Text("Απόρριψη") }
            }
        }
    }
}
