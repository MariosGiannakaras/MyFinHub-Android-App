package app.myfinhub.android.feature.utilities

import android.content.Intent
import android.content.Context
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import app.myfinhub.android.designsystem.MyFinHubIcons
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import app.myfinhub.android.BuildConfig
import app.myfinhub.android.app.DeviceSessionsUiSnapshot
import app.myfinhub.android.core.network.normalizedDeviceNickname
import app.myfinhub.android.core.network.DeviceSessionRecord
import app.myfinhub.android.core.network.revocableDeviceSession
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import app.myfinhub.android.designsystem.MyFinHubOutlinedField
import app.myfinhub.android.core.update.LocalUpdateController
import app.myfinhub.android.designsystem.MyFinHubBackButton
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubScreenHeader
import app.myfinhub.android.designsystem.MyFinHubSettingsLinkRow
import app.myfinhub.android.designsystem.MyFinHubSettingsSection
import app.myfinhub.android.designsystem.MyFinHubSettingsToggleRow
import app.myfinhub.android.designsystem.MyFinHubSpacing

/** Local Android preferences and app information; no Web financial administration. */
@Composable
fun MobileDeviceSettingsScreen(
    onBack: () -> Unit,
    onLogout: (() -> Unit)?,
    noticeHistoryCount: Int = 0,
    onOpenNoticeHistory: (() -> Unit)? = null,
    onOpenDiagnostics: (() -> Unit)? = null,
    deviceSessions: DeviceSessionsUiSnapshot = DeviceSessionsUiSnapshot(),
    onRenameDeviceSession: ((String, String) -> Unit)? = null,
    onOpenBankSms: (() -> Unit)? = null,
    pendingBankSmsCount: Int = 0,
    onRevokeDeviceSession: ((String) -> Unit)? = null,
    bankSmsSupported: Boolean = onOpenBankSms != null,
) {
    val context = LocalContext.current
    val updater = LocalUpdateController.current
    val largeFont = LocalDensity.current.fontScale >= 1.3f
    val preferences = remember(context) {
        context.applicationContext.getSharedPreferences(
            AppAppearancePreference.PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        )
    }
    var appearance by remember(context) { mutableStateOf(AppAppearancePreference.read(context)) }
    var amountsVisible by remember(context) { mutableStateOf(AmountVisibilityPreference.read(context)) }
    // Home has a quick privacy toggle: keep a retained Settings route in sync.
    DisposableEffect(preferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                AppAppearancePreference.KEY -> appearance = AppAppearancePreference.read(context)
                AmountVisibilityPreference.KEY -> amountsVisible = AmountVisibilityPreference.read(context)
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            MyFinHubScreenHeader(
                title = "Ρυθμίσεις",
                navigation = { MyFinHubBackButton(onBack) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = MyFinHubDesignMetrics.screenHorizontalPadding,
                    vertical = MyFinHubSpacing.sm,
                ),
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.md),
        ) {
            MyFinHubSettingsSection(title = "Εμφάνιση") {
                val appearanceOption: @Composable (AppAppearance, Modifier) -> Unit = { option, modifier ->
                    FilterChip(
                        selected = appearance == option,
                        onClick = {
                            appearance = option
                            AppAppearancePreference.write(context, option)
                        },
                        label = { Text(option.label) },
                        modifier = modifier.heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget),
                    )
                }
                if (largeFont) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
                    ) {
                        AppAppearance.entries.forEach { appearanceOption(it, Modifier.fillMaxWidth()) }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
                    ) {
                        AppAppearance.entries.forEach { appearanceOption(it, Modifier.weight(1f)) }
                    }
                }
                MyFinHubSettingsToggleRow(
                    label = "Εμφάνιση ποσών",
                    checked = amountsVisible,
                    onCheckedChange = { visible ->
                        amountsVisible = visible
                        AmountVisibilityPreference.write(context, visible)
                    },
                    supporting = "Η απόκρυψη καλύπτει ποσά, όχι γραφήματα ή την κατεύθυνση των μεταβολών.",
                )
            }

            MyFinHubSettingsSection(title = "Ασφάλεια και ειδοποιήσεις") {
                Text(
                    "Το PIN και τα βιομετρικά προστατεύουν την υπάρχουσα συνεδρία.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MyFinHubSettingsLinkRow(
                    label = "Ειδοποιήσεις Android",
                    leadingIcon = MyFinHubIcons.Bell,
                    supporting = "Διαχείριση από τις ρυθμίσεις συσκευής",
                    onClick = {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        runCatching { context.startActivity(intent) }.onFailure {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + context.packageName),
                                    ),
                                )
                            }.onFailure { showAndroidSettingsUnavailable(context) }
                        }
                    },
                )
                if (bankSmsSupported) {
                    MyFinHubSettingsLinkRow(
                        label = "Τραπεζικά SMS",
                        leadingIcon = MyFinHubIcons.Message,
                        supporting = when {
                            onOpenBankSms == null -> "Προσωρινά μη διαθέσιμα · έλεγχος συνεδρίας"
                            pendingBankSmsCount > 0 -> "Εκκρεμείς κινήσεις: $pendingBankSmsCount"
                            else -> "Αυτόματη λήψη, ανάκτηση και άδειες"
                        },
                        onClick = { onOpenBankSms?.invoke() },
                        enabled = onOpenBankSms != null,
                        modifier = Modifier.testTag("mobile_settings_bank_sms"),
                    )
                }
                onOpenNoticeHistory?.let { openHistory ->
                    MyFinHubSettingsLinkRow(
                        leadingIcon = MyFinHubIcons.Activity,
                        label = if (noticeHistoryCount > 0) {
                            "Ιστορικό ειδοποιήσεων · $noticeHistoryCount"
                        } else {
                            "Ιστορικό ειδοποιήσεων"
                        },
                        onClick = openHistory,
                        modifier = Modifier.testTag("mobile_settings_notice_history"),
                    )
                }
            }

            ConnectedDeviceSettings(
                snapshot = deviceSessions,
                onRename = onRenameDeviceSession,
                onRevoke = onRevokeDeviceSession,
            )

            if (BuildConfig.SELF_UPDATE_ENABLED) {
                UpdateSettingsCard(
                    currentVersionName = BuildConfig.VERSION_NAME,
                    state = updater.state,
                    onCheck = updater.check,
                    onDownload = updater.download,
                    onInstall = updater.install,
                    onOpenInstallPermission = updater.openInstallPermission,
                    onAuthRecovery = onLogout ?: {},
                )
            }

            MyFinHubSettingsSection(title = "Σχετικά με την εφαρμογή") {
                Text(
                    "MyFinHub Android · Έκδοση " + BuildConfig.VERSION_NAME + " (build " + BuildConfig.VERSION_CODE + ")",
                    style = MaterialTheme.typography.bodyMedium,
                )
                onOpenDiagnostics?.let { openDiagnostics ->
                    MyFinHubSettingsLinkRow(
                        label = "Διαγνωστικά και υποστήριξη",
                        leadingIcon = MyFinHubIcons.Info,
                        onClick = openDiagnostics,
                        modifier = Modifier.testTag("mobile_settings_diagnostics"),
                    )
                }
                MyFinHubSettingsLinkRow(
                    label = "Πληροφορίες και άδειες Android",
                    leadingIcon = MyFinHubIcons.Settings,
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:" + context.packageName),
                                ),
                            )
                        }.onFailure { showAndroidSettingsUnavailable(context) }
                    },
                )
            }

            onLogout?.let { logout ->
                TextButton(
                    onClick = logout,
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget),
                ) {
                    Text(
                        "Αποσύνδεση από αυτή τη συσκευή",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

private fun showAndroidSettingsUnavailable(context: Context) {
    Toast.makeText(context, "Δεν ήταν δυνατό το άνοιγμα των ρυθμίσεων Android.", Toast.LENGTH_SHORT).show()
}

/** Only server-confirmed, uniquely identified devices from the current authenticated frame. */
@Composable
private fun ConnectedDeviceSettings(
    snapshot: DeviceSessionsUiSnapshot,
    onRename: ((String, String) -> Unit)?,
    onRevoke: ((String) -> Unit)?,
) {
    val busy = snapshot.renamingSessionId != null || snapshot.revokingSessionId != null
    var expanded by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    // A destructive confirmation must never survive a lock or route recreation.
    var pendingRevoke by remember { mutableStateOf<DeviceSessionRecord?>(null) }
    val confirmRevoke = pendingRevoke?.takeIf { reviewed ->
        snapshot.loaded && !busy && onRevoke != null &&
            revocableDeviceSession(reviewed.sessionId, snapshot.devices) == reviewed
    }
    LaunchedEffect(pendingRevoke, confirmRevoke) {
        if (pendingRevoke != null && confirmRevoke == null) pendingRevoke = null
    }
    if (confirmRevoke != null && onRevoke != null) {
        AlertDialog(
            onDismissRequest = { pendingRevoke = null },
            title = { Text("Αποσύνδεση συσκευής;") },
            text = { Text("Η συσκευή «${confirmRevoke.label}» θα αποσυνδεθεί. Τα συγχρονισμένα οικονομικά δεδομένα δεν διαγράφονται.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val reviewed = pendingRevoke
                        pendingRevoke = null
                        val target = revocableDeviceSession(reviewed?.sessionId, snapshot.devices)
                        if (reviewed != null && target != null && target == reviewed && snapshot.loaded && !busy) {
                            onRevoke(target.sessionId)
                        }
                    },
                    modifier = Modifier.testTag("device_revoke_confirm"),
                ) { Text("Αποσύνδεση", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRevoke = null }) { Text("Ακύρωση") }
            },
        )
    }
    // A new mount after a same-owner lock can start without the server's
    // device metadata. Keep draft text hidden until revalidation returns.
    // Losing an already loaded registry while mounted remains a real revocation.
    var hasLoadedThisMount by remember { mutableStateOf(snapshot.loaded) }
    val editing = snapshot.devices.singleOrNull { it.sessionId == editingId && it.defaultLabel != null }
    LaunchedEffect(snapshot.loaded, snapshot.devices, busy, onRename == null) {
        if (snapshot.loaded) hasLoadedThisMount = true
        if ((!snapshot.loaded && hasLoadedThisMount) ||
            (snapshot.loaded && editing == null) || busy || onRename == null) {
            editingId = null
            draft = ""
        }
    }
    if (snapshot.loaded && editing != null && !busy && onRename != null) {
        val normalized = normalizedDeviceNickname(draft)
        AlertDialog(
            onDismissRequest = { editingId = null; draft = "" },
            title = { Text("Όνομα συσκευής") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
                    Text(editing.defaultLabel.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                    MyFinHubOutlinedField(
                        label = "Προαιρετικό όνομα (έως 60 χαρακτήρες)",
                        value = draft,
                        onValueChange = { if (it.length <= 120) draft = it },
                        modifier = Modifier.testTag("device_nickname_field"),
                    )
                    Text("Κενό όνομα επαναφέρει την προεπιλεγμένη ονομασία.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = normalized != null,
                    onClick = {
                        val target = snapshot.devices.singleOrNull { it.sessionId == editingId && it.defaultLabel != null }
                        val name = normalizedDeviceNickname(draft)
                        editingId = null
                        draft = ""
                        if (target != null && name != null && snapshot.loaded && !busy) {
                            onRename(target.sessionId, name)
                        }
                    },
                    modifier = Modifier.testTag("device_nickname_confirm"),
                ) { Text("Αποθήκευση") }
            },
            dismissButton = {
                TextButton(onClick = { editingId = null; draft = "" }) { Text("Ακύρωση") }
            },
        )
    }
    if (!snapshot.loaded || snapshot.devices.none {
            it.defaultLabel != null || onRevoke != null
        }) return
    MyFinHubSettingsSection(title = "Συνδεδεμένες συσκευές") {
        // Long-lived browser sessions must not bury updates, support or sign-out.
        // Opening the group is explicit; current-session entries appear first.
        Row(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                .clickable(role = Role.Button) { expanded = !expanded }
                .semantics { stateDescription = if (expanded) "Αναπτυγμένη λίστα" else "Συμπτυγμένη λίστα" }
                .testTag("mobile_settings_device_sessions")
                .padding(vertical = MyFinHubSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (expanded) "Απόκρυψη συσκευών" else "Προβολή συσκευών",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "Καταγεγραμμένες συνεδρίες: ${snapshot.devices.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = MyFinHubIcons.ChevronDown,
                contentDescription = null,
                modifier = Modifier.size(MyFinHubDesignMetrics.compactIconSize)
                    .rotate(if (expanded) 180f else 0f),
            )
        }
        if (expanded) snapshot.devices.sortedWith(
            compareByDescending<DeviceSessionRecord> { it.current }
                .thenByDescending { runCatching { Instant.parse(it.lastSeenAt) }.getOrNull() },
        ).forEach { device ->
            val details = listOfNotNull(
                device.systemName,
                device.browserName,
                device.deviceType,
            ).distinct().joinToString(" · ")
            val lastSeen = runCatching {
                Instant.parse(device.lastSeenAt).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.forLanguageTag("el-GR")))
            }.getOrNull()
            val supporting = listOfNotNull(
                "Αυτή η συνεδρία".takeIf { device.current },
                details.takeIf(String::isNotBlank) ?: device.platform,
                lastSeen?.let { "Τελευταία δραστηριότητα: $it" },
            ).joinToString("\n")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (device.defaultLabel != null && onRename != null && !busy) {
                        MyFinHubSettingsLinkRow(
                            label = device.label,
                            leadingIcon = MyFinHubIcons.Edit,
                            supporting = supporting,
                            onClick = {
                                draft = device.nickname.orEmpty()
                                editingId = device.sessionId
                            },
                            modifier = Modifier.testTag("device_nickname_" + device.sessionId),
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
                            Text(device.label, style = MaterialTheme.typography.bodyMedium)
                            Text(supporting, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (snapshot.revokingSessionId == device.sessionId) {
                        Text("Αποσύνδεση σε εξέλιξη…", style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("device_revoking_${device.sessionId}"))
                    }
                }
                if (onRevoke != null && revocableDeviceSession(device.sessionId, snapshot.devices) != null) {
                    IconButton(
                        enabled = !busy,
                        onClick = {
                            if (!busy && snapshot.loaded) {
                                pendingRevoke = revocableDeviceSession(device.sessionId, snapshot.devices)
                            }
                        },
                        modifier = Modifier.testTag("device_revoke_${device.sessionId}"),
                    ) {
                        Icon(MyFinHubIcons.Clear, contentDescription = "Αποσύνδεση ${device.label}",
                            tint = if (busy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
