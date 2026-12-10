package app.myfinhub.android.feature.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import app.myfinhub.android.designsystem.UnavailableEditorTargetDialog
import app.myfinhub.android.core.data.RecurringDefinitionChange
import app.myfinhub.android.designsystem.MyFinHubBackButton
import app.myfinhub.android.designsystem.LocalRecurringServiceAssets
import app.myfinhub.android.designsystem.MyFinHubCertifiedRecurringServiceMark
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubScreenHeader
import app.myfinhub.android.designsystem.MyFinHubSelectorButton
import app.myfinhub.android.designsystem.MyFinHubIcons
import app.myfinhub.android.designsystem.MyFinHubSectionCard
import app.myfinhub.android.designsystem.MyFinHubSpacing
import app.myfinhub.android.feature.utilities.rememberAmountVisibilityPreference
import java.text.NumberFormat
import java.util.Locale
import java.time.LocalDate
import kotlin.math.abs

/** Read-only money text never emits non-finite historical imports as NaN or infinity. */
internal fun recurringManagementMoney(amount: Double, visible: Boolean): String = when {
    !visible -> "•••• €"
    !amount.isFinite() -> "Μη έγκυρο ποσό"
    else -> NumberFormat.getCurrencyInstance(Locale.forLanguageTag("el-GR")).format(amount)
}

/** Native real-state management for Web recurringOverrides/custom lifecycle. */
@Composable
fun CanonicalRecurringManagementScreen(
    state: PlanUiState,
    onBack: () -> Unit,
    onStatusChanged: (String, String) -> Unit,
    onCreate: (RecurringCreateRequest) -> Unit = {},
    onEdit: (String, RecurringCreateRequest) -> Unit = { _, _ -> },
    onRecordPayment: (RecurringManageItem) -> Unit = {},
    mutationBlocked: Boolean = false,
    paymentAccountAvailable: Boolean = true,
    /** Null preserves older previews. Production supplies current eligible payer IDs. */
    paymentAccountIds: Set<String>? = null,
    canOpenPayment: (String, RecurringActualPaymentRow) -> Boolean = { _, _ -> false },
    onOpenPayment: (String, RecurringActualPaymentRow) -> Unit = { _, _ -> },
    onEditPrice: ((RecurringPriceEditRequest) -> Unit)? = null,
    onEditDefinition: ((RecurringDefinitionEditRequest) -> Unit)? = null,
) {
    val showAmounts = rememberAmountVisibilityPreference()
    val selectableAccounts = remember(state.scheduledAccounts) {
        selectablePlanPaymentAccounts(state.scheduledAccounts)
    }
    val serviceAssetCatalog = LocalRecurringServiceAssets.current
    var creating by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var stopCandidate by remember { mutableStateOf<RecurringManageItem?>(null) }
    var priceCandidate by remember { mutableStateOf<RecurringManageItem?>(null) }
    var definitionCandidate by remember { mutableStateOf<RecurringManageItem?>(null) }
    var reviewedEditorInvalidated by remember { mutableStateOf(false) }
    fun protected(item: RecurringManageItem) = item.explicitCyclePayment || item.hasDatedPriceHistory
    fun canEdit(item: RecurringManageItem) = !protected(item) ||
        (onEditDefinition != null && item.priceEditSource != null)
    fun statusAction(item: RecurringManageItem, status: String) {
        if (protected(item)) {
            item.priceEditSource?.let { source ->
                onEditDefinition?.invoke(RecurringDefinitionEditRequest(item.id,source,RecurringDefinitionChange.Status(status)))
            }
        } else onStatusChanged(item.id,status)
    }
    Scaffold(topBar = {
        MyFinHubScreenHeader(
            title = "Πάγια & συνδρομές",
            navigation = { MyFinHubBackButton(onBack) },
        )
    }) { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("recurring_management_root"),
            contentPadding = PaddingValues(
                start = MyFinHubDesignMetrics.screenHorizontalPadding,
                end = MyFinHubDesignMetrics.screenHorizontalPadding,
                top = insets.calculateTopPadding() + MyFinHubSpacing.sm,
                bottom = MyFinHubDesignMetrics.navigationContentBottomClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
        ) {
            item("new-recurring") {
                FilledTonalButton(
                    enabled = !mutationBlocked && selectableAccounts.isNotEmpty(),
                    onClick = { creating = true },
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                        .testTag("recurring_create_open"),
                ) { Text("Νέο πάγιο / συνδρομή") }
            }

            // Duplicate historical IDs remain independent display rows. Index
            // contributes to stable Compose identity; finance actions are gated.
            itemsIndexed(state.recurringManageItems, key = { index, item ->
                item.id + "#row#" + index
            }) { index, item ->
                val uniqueId = state.recurringManageItems.count { it.id == item.id } == 1
                val visibleActualRows = rememberSaveable { mutableIntStateOf(3) }
                MyFinHubSectionCard(modifier = Modifier.fillMaxWidth()
                    .testTag("recurring_manage_item_" + item.id +
                        (if (uniqueId) "" else "_" + index))) {
                    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // The asset is a verified session-only reference to the exact
                            // recurring ID. Duplicate historical IDs remain text-only.
                            val asset = serviceAssetCatalog.firstOrNull {
                                it.recurringId == item.id &&
                                    (item.logoAssetKey.isNullOrBlank() ||
                                        it.assetKey == item.logoAssetKey)
                            }.takeIf { uniqueId }
                            if (asset != null) {
                                MyFinHubCertifiedRecurringServiceMark(
                                    asset = asset,
                                    fallbackLabel = item.title,
                                    modifier = Modifier.size(36.dp).testTag(
                                        "recurring_service_mark_" + item.id,
                                    ),
                                    contentDescription = null,
                                )
                            }
                            Text(
                                item.title,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            when (item.status) {
                                "active" -> "Ενεργό"
                                "paused" -> "Σε παύση"
                                else -> "Διακομμένο"
                            } + item.cadenceLabel.takeIf(String::isNotBlank)
                                ?.let { " · " + it }.orEmpty() +
                                (item.overdueDueDateIso?.takeIf { item.status == "active" }
                                    ?.let { " · Ληξιπρόθεσμο: " + it }.orEmpty()) +
                                (if (item.status == "active" && item.nextDueDateIso.isNotBlank() &&
                                    item.nextDueDateIso != item.overdueDueDateIso)
                                    " · Επόμενο: " + item.nextDueDateIso else ""),

                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            if (item.amountValidationError != null && showAmounts)
                                "Μη έγκυρη εκτίμηση"
                            else recurringManagementMoney(item.amount, showAmounts),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        // Variable Web amountMode is an estimate, never a recorded payment.
                        Text(
                            when {
                                item.amountValidationError != null -> "Μη έγκυρη εκτίμηση · απαιτείται διόρθωση"
                                item.amountMode == "variable" -> "Εκτίμηση · όχι πραγματική πληρωμή"
                                else -> "Σταθερό ποσό"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (item.amountValidationError != null) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("recurring_amount_mode_" + item.id),
                        )
                        item.amountValidationError?.let { reason ->
                            Text(
                                reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("recurring_amount_invalid_" + item.id),
                            )
                        }
                        if (item.amountValidationError == null && item.amountMode == "variable" &&
                            (item.estimateMin != null || item.estimateMax != null)) {
                            Text(
                                "Εύρος εκτίμησης: " +
                                    (item.estimateMin?.let {
                                        recurringManagementMoney(it, showAmounts)
                                    } ?: "—") +
                                    " – " +
                                    (item.estimateMax?.let {
                                        recurringManagementMoney(it, showAmounts)
                                    } ?: "—"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("recurring_estimate_range_" + item.id),
                            )
                        }
                        if (item.hasDatedPriceHistory) {
                            RecurringDatedPriceHistory(item, showAmounts)
                            if (onEditPrice == null) Text("Η επεξεργασία χρονολογημένων τιμών δεν είναι ακόμη διαθέσιμη στο Android.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (protected(item) && !canEdit(item)) {
                            Text("Οι αλλαγές κατάστασης και βασικών στοιχείων απαιτούν συμβατή επεξεργασία.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (onEditPrice != null && item.priceEditSource != null && uniqueId) {
                            TextButton(
                                enabled = !mutationBlocked,
                                modifier = Modifier.fillMaxWidth()
                                    .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                                    .testTag("recurring_price_edit_" + item.id),
                                onClick = { priceCandidate = item },
                            ) { Text("Αλλαγή τιμής από ημερομηνία") }
                        }
                        // Read-only Web actual linked expense amounts, never the estimate.
                        if (uniqueId && item.lastActualPaymentAmount != null) {
                            Text(
                                "Τελευταία πραγματική πληρωμή: " +
                                    recurringManagementMoney(item.lastActualPaymentAmount, showAmounts) +
                                    (item.lastActualPaymentDateIso?.let { " · $it" }.orEmpty()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("recurring_last_actual_" + item.id),
                            )
                        }
                        if (uniqueId && item.actualPaidThisMonth != null &&
                            item.actualPaymentsThisMonth > 0) {
                            Text(
                                "Καταχωρισμένο έως σήμερα στον μήνα: " +
                                    recurringManagementMoney(item.actualPaidThisMonth, showAmounts) +
                                    " · " + item.actualPaymentsThisMonth + " πληρωμές",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("recurring_actual_paid_month_" + item.id),
                            )
                        }
                        // Canonical recorded expenses are never projected estimates.
                        // Privacy masking applies per row, including Compose semantics.
                        if (uniqueId && item.actualPaymentHistory.isNotEmpty()) {
                            Text(
                                "Πραγματικές πληρωμές (" + item.actualPaymentHistory.size + ")",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            item.actualPaymentHistory.take(visibleActualRows.intValue)
                                .forEachIndexed { paymentIndex, payment ->
                                    val canOpen = canOpenPayment(item.id, payment)
                                    if (canOpen || payment.cycleDueDateIso != null) {
                                        RecurringLinkedPaymentRow(payment, showAmounts,
                                            "recurring_actual_history_" + item.id + "_" + paymentIndex,
                                            onOpen = if (canOpen) ({ onOpenPayment(item.id, payment) }) else null)
                                    } else Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            payment.dateIso + if (payment.legacyTransactionId != null) " · Ιστορική κατανομή" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            recurringManagementMoney(payment.amount, showAmounts),
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.testTag(
                                                "recurring_actual_history_" + item.id + "_" + paymentIndex,
                                            ),
                                        )
                                    }
                                }
                            if (item.actualPaymentHistory.size > visibleActualRows.intValue) {
                                val remaining = item.actualPaymentHistory.size - visibleActualRows.intValue
                                TextButton(
                                    onClick = { visibleActualRows.intValue += 10 },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                        .testTag("recurring_more_actual_" + item.id),
                                ) { Text("Περισσότερες πληρωμές ($remaining)") }
                            }
                        }
                        if (item.paymentCount > 0) {
                            Text(
                                "Καταγεγραμμένες πληρωμές: " + item.paymentCount +
                                    (item.lastPaymentDateIso?.let { " · Τελευταία: " + it }.orEmpty()) +
                                    (item.typicalPaymentDay?.let { " · Συνήθης ημέρα: " + it }.orEmpty()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!item.endDateIso.isNullOrBlank()) {
                            Text(
                                "Λήξη/ανανέωση: " + item.endDateIso,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (uniqueId && item.status == "active" && paymentAccountIds != null &&
                            item.accountId !in paymentAccountIds) {
                            Text(
                                "Ο λογαριασμός πληρωμής δεν είναι διαθέσιμος. " +
                                    "Επίλεξε ενεργό λογαριασμό από την επεξεργασία παγίου.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("recurring_invalid_payment_account_" + item.id),
                            )
                        }
                        if (!uniqueId) {
                            Text(
                                "Ιστορικό διπλό ID · Μόνο προβολή, χωρίς αλλαγές ή πληρωμή",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        // Keep the everyday payment and edit operations visible.
                        // Less frequent lifecycle actions belong to one contextual menu.
                        var moreActionsOpen by rememberSaveable(item.id, index) { mutableStateOf(false) }
                        val paymentAction: @Composable (Modifier) -> Unit = { modifier ->
                            FilledTonalButton(
                                enabled = !mutationBlocked && uniqueId &&
                                    item.status == "active" && paymentAccountAvailable &&
                                    (paymentAccountIds == null || item.accountId in paymentAccountIds),
                                onClick = { onRecordPayment(item) },
                                modifier = modifier
                                    .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                                    .testTag("recurring_record_payment_" + item.id),
                            ) { Text("Καταχώριση πληρωμής") }
                        }
                        val editAction: @Composable (Modifier) -> Unit = { modifier ->
                            TextButton(
                                enabled = !mutationBlocked && uniqueId && canEdit(item),
                                onClick = {
                                    if (protected(item)) definitionCandidate = item else editingId = item.id
                                },
                                modifier = modifier
                                    .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                                    .testTag("recurring_edit_" + item.id),
                            ) { Text("Επεξεργασία") }
                        }
                        if (LocalDensity.current.fontScale >= 1.3f) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
                            ) {
                                paymentAction(Modifier.fillMaxWidth())
                                editAction(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                paymentAction(Modifier.weight(1f))
                                editAction(Modifier.weight(1f))
                            }
                        }
                        if (uniqueId) {
                            Box {
                                TextButton(
                                    onClick = { moreActionsOpen = true },
                                    enabled = !mutationBlocked && canEdit(item),
                                    modifier = Modifier.heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                                        .testTag("recurring_more_actions_" + item.id),
                                ) { Text("Περισσότερες ενέργειες") }
                                DropdownMenu(
                                    expanded = moreActionsOpen && !mutationBlocked && canEdit(item),
                                    onDismissRequest = { moreActionsOpen = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(if (item.status == "active") "Παύση" else "Επανενεργοποίηση") },
                                        enabled = !mutationBlocked,
                                        onClick = {
                                            moreActionsOpen = false
                                            statusAction(item, if (item.status == "active") "paused" else "active")
                                        },
                                        modifier = Modifier.testTag("recurring_toggle_" + item.id),
                                    )
                                    if (item.status != "stopped") {
                                        DropdownMenuItem(
                                            text = { Text("Διακοπή παγίου") },
                                            enabled = !mutationBlocked,
                                            onClick = {
                                                moreActionsOpen = false
                                                stopCandidate = item
                                            },
                                            modifier = Modifier.testTag("recurring_stop_" + item.id),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (state.recurringManageItems.isEmpty()) {
                item("empty") { Text("Δεν υπάρχουν καταγεγραμμένα πάγια ή συνδρομές.") }
            }
        }
    }
    stopCandidate?.let { candidate ->
        val current = state.recurringManageItems.singleOrNull {
            it.id == candidate.id && canEdit(it) &&
                it.status == candidate.status &&
                (!protected(it) || (protected(candidate) && it.priceEditSource == candidate.priceEditSource))
        }
        AlertDialog(
            onDismissRequest = { if (!mutationBlocked) stopCandidate = null },
            title = { Text("Διακοπή παγίου;") },
            text = {
                Text("Το πάγιο «" + candidate.title +
                    "» δεν θα υπολογίζεται πλέον στις επόμενες υποχρεώσεις. " +
                    "Οι ήδη καταχωρισμένες πληρωμές παραμένουν ανέπαφες.")
            },
            confirmButton = {
                TextButton(
                    enabled = !mutationBlocked && current != null && current.status != "stopped",
                    modifier = Modifier.testTag("recurring_stop_confirm"),
                    onClick = {
                        current?.let { statusAction(it, "stopped") }
                        stopCandidate = null
                    },
                ) { Text("Διακοπή παγίου") }
            },
            dismissButton = {
                TextButton(onClick = { stopCandidate = null }, enabled = !mutationBlocked) {
                    Text("Ακύρωση")
                }
            },
        )
    }
    priceCandidate?.let { candidate ->
        val current = state.recurringManageItems.singleOrNull { it.id == candidate.id }
        val callback = onEditPrice
        if (callback == null || mutationBlocked || current == null ||
            current.priceEditSource != candidate.priceEditSource || current.priceReviewAsOf != candidate.priceReviewAsOf) {
            LaunchedEffect(candidate) {
                priceCandidate = null
                reviewedEditorInvalidated = true
            }
        } else {
            RecurringPriceEditorDialog(candidate, showAmounts,
                onDismiss = { priceCandidate = null },
                onSave = { request -> callback(request); priceCandidate = null })
        }
    }
    definitionCandidate?.let { candidate ->
        val current = state.recurringManageItems.singleOrNull { it.id == candidate.id }
        val callback = onEditDefinition
        val source = candidate.priceEditSource
        if (callback == null || source == null || current == null || !protected(current) ||
            current.priceEditSource != source || mutationBlocked) {
            LaunchedEffect(candidate) {
                definitionCandidate = null
                reviewedEditorInvalidated = true
            }
        } else {
            CanonicalRecurringCreateDialog(
                accounts = selectableAccounts, initial = candidate, mutationBlocked = mutationBlocked,
                metadataOnly = true,
                onDismiss = { definitionCandidate = null },
                onSave = { request ->
                    callback(RecurringDefinitionEditRequest(candidate.id,source,RecurringDefinitionChange.Metadata(
                        request.name,request.accountId,request.category,request.subcategory,
                        request.recurrenceUnit,request.recurrenceInterval,request.day,
                        request.firstExpectedDate,request.endDate,
                    )))
                    definitionCandidate = null
                },
            )
        }
    }
    if (reviewedEditorInvalidated) UnavailableEditorTargetDialog { reviewedEditorInvalidated = false }
    val activeEdit = editingId?.let { id ->
        state.recurringManageItems.singleOrNull { it.id == id && !it.explicitCyclePayment && !it.hasDatedPriceHistory }
    }
    if (editingId != null && activeEdit == null && !mutationBlocked) {
        UnavailableEditorTargetDialog { editingId = null; creating = false }
    } else if (creating || activeEdit != null) {
        CanonicalRecurringCreateDialog(
            accounts = selectableAccounts,
            initial = activeEdit,
            mutationBlocked = mutationBlocked,
            onDismiss = { creating = false; editingId = null },
            onSave = { request ->
                if (activeEdit != null) onEdit(activeEdit.id, request) else onCreate(request)
                creating = false; editingId = null
            },
        )
    }
}


/** Web recurring editor subset: canonical amount type, cadence, account and dates.
 * The optional Web logo upload intentionally remains a separate service workflow.
 */
@Composable
internal fun CanonicalRecurringCreateDialog(
    accounts: List<ScheduledAccountOption>,
    initial: RecurringManageItem? = null,
    mutationBlocked: Boolean,
    onDismiss: () -> Unit,
    onSave: (RecurringCreateRequest) -> Unit,
    metadataOnly: Boolean = false,
) {
    var name by rememberSaveable(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
    var amountText by rememberSaveable(initial?.id) {
        mutableStateOf(initial?.amount?.toString().orEmpty())
    }
    var category by rememberSaveable(initial?.id) { mutableStateOf(initial?.category ?: "Πάγια") }
    var subcategory by rememberSaveable(initial?.id) { mutableStateOf(initial?.subcategory.orEmpty()) }
    var accountId by rememberSaveable(initial?.id) {
        // Existing orphaned payer stays unresolved until explicitly replaced.
        mutableStateOf(initial?.accountId.orEmpty())
    }
    var accountMenu by remember { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
    var unitMenu by remember { mutableStateOf(false) }
    var mode by rememberSaveable(initial?.id) {
        // The record stays lossless on read, but repair starts from a valid choice.
        mutableStateOf(initial?.amountMode?.takeIf { it in setOf("fixed", "variable") } ?: "fixed")
    }
    var estimateMin by rememberSaveable(initial?.id) { mutableStateOf(initial?.estimateMin?.toString().orEmpty()) }
    var estimateMax by rememberSaveable(initial?.id) { mutableStateOf(initial?.estimateMax?.toString().orEmpty()) }
    var unit by rememberSaveable(initial?.id) { mutableStateOf(initial?.recurrenceUnit ?: "month") }
    var intervalText by rememberSaveable(initial?.id) {
        mutableStateOf(initial?.recurrenceInterval?.toString() ?: "1")
    }
    var dayText by rememberSaveable(initial?.id) { mutableStateOf(initial?.day?.toString().orEmpty()) }
    var firstDate by rememberSaveable(initial?.id) {
        // Editing a legacy monthly bill must not invent a missing cadence anchor.
        mutableStateOf(initial?.firstExpectedDateIso
            ?: if (initial == null) LocalDate.now().toString() else "")
    }
    var endDate by rememberSaveable(initial?.id) { mutableStateOf(initial?.endDateIso.orEmpty()) }
    fun parseMoney(raw: String) = raw.replace(',', '.').toDoubleOrNull()
    fun validMoney(value: Double?) = value != null && value.isFinite() && value > 0.0 &&
        abs(value * 100.0 - kotlin.math.round(value * 100.0)) < 0.000001
    fun validDate(raw: String) = raw.isBlank() || runCatching {
        LocalDate.parse(raw).toString() == raw
    }.getOrDefault(false)
    val amount = if (metadataOnly) 1.0 else parseMoney(amountText)
    val lower = parseMoney(estimateMin)
    val upper = parseMoney(estimateMax)
    val interval = intervalText.toIntOrNull()
    val day = dayText.toIntOrNull()
    val variable = !metadataOnly && mode == "variable"
    val modeLabel = if (variable) "Μεταβλητή εκτίμηση" else "Σταθερό ποσό"
    val payerLabel = accounts.firstOrNull { it.id == accountId }?.label
        ?: if (initial == null) "Επιλογή λογαριασμού" else "Μη διαθέσιμος — επίλεξε λογαριασμό"
    val unitLabel = when (unit) {
        "month" -> "Μήνες"
        "year" -> "Χρόνια"
        else -> "Επιλογή μονάδας"
    }
    val boundsValid = if (!variable) true
        else if (estimateMin.isBlank() && estimateMax.isBlank()) true
        else validMoney(lower) && validMoney(upper) && lower!! <= amount.orZero() &&
            amount.orZero() <= upper!!
    val valid = name.trim().isNotEmpty() && name.trim().length <= 500 &&
        validMoney(amount) && boundsValid && accountId in accounts.map { it.id } &&
        unit in setOf("month", "year") && interval != null && interval in 1..120 &&
        (dayText.isBlank() || day in 1..31) && validDate(firstDate) &&
        validDate(endDate) && (initial?.status?.let { it != "active" } == true ||
            firstDate.isNotBlank() || (unit == "month" && interval == 1))
    AlertDialog(
        onDismissRequest = { if (!mutationBlocked) onDismiss() },
        title = { Text(if (initial == null) "Νέο πάγιο / συνδρομή" else "Επεξεργασία παγίου") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
            ) {
                Text(if (metadataOnly) "Οι τιμές και οι πληρωμές διατηρούνται. Η τιμή αλλάζει ξεχωριστά."
                    else "Η εκτίμηση δεν καταχωρίζει πραγματική πληρωμή.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = name, onValueChange = { name = it },
                    label = { Text("Όνομα") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("recurring_create_name"))
                if (!metadataOnly) {
                Box {
                    MyFinHubSelectorButton(
                        label = "Τύπος ποσού",
                        onClick = { modeMenu = true },
                        modifier = Modifier.testTag("recurring_create_mode")
                            .semantics { contentDescription = "Τύπος ποσού: $modeLabel" },
                    ) {
                        Text(modeLabel, Modifier.weight(1f))
                        Icon(MyFinHubIcons.ChevronDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                        listOf("fixed" to "Σταθερό ποσό", "variable" to "Μεταβλητή εκτίμηση").forEach { (value, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = {
                                if (mode != value) {
                                    mode = value
                                    estimateMin = ""; estimateMax = ""
                                }
                                modeMenu = false
                            })
                        }
                    }
                }
                OutlinedTextField(value = amountText, onValueChange = { amountText = it },
                    label = { Text(if (variable) "Εκτιμώμενο ποσό" else "Ποσό") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("recurring_create_amount"))
                if (variable) {
                    OutlinedTextField(value = estimateMin, onValueChange = { estimateMin = it },
                        label = { Text("Κατώτερη εκτίμηση (€)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                            .testTag("recurring_create_min"))
                    OutlinedTextField(value = estimateMax, onValueChange = { estimateMax = it },
                        label = { Text("Ανώτερη εκτίμηση (€)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                            .testTag("recurring_create_max"))
                }
                }
                OutlinedTextField(value = category, onValueChange = { category = it },
                    label = { Text("Κατηγορία") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("recurring_create_category"))
                OutlinedTextField(value = subcategory, onValueChange = { subcategory = it },
                    label = { Text("Υποκατηγορία (προαιρετικά)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("recurring_create_subcategory"))
                Box {
                    MyFinHubSelectorButton(
                        label = "Λογαριασμός πληρωμής",
                        onClick = { accountMenu = true },
                        modifier = Modifier.testTag("recurring_create_account")
                            .semantics { contentDescription = "Λογαριασμός πληρωμής: $payerLabel" },
                    ) {
                        Text(payerLabel, modifier = Modifier.weight(1f))
                        Icon(MyFinHubIcons.ChevronDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = accountMenu, onDismissRequest = { accountMenu = false }) {
                        accounts.forEach { account ->
                            DropdownMenuItem(text = { Text(account.label) }, onClick = {
                                accountId = account.id; accountMenu = false
                            })
                        }
                    }
                }
                Box {
                    MyFinHubSelectorButton(
                        label = "Μονάδα επανάληψης",
                        onClick = { unitMenu = true },
                        modifier = Modifier.testTag("recurring_create_unit")
                            .semantics { contentDescription = "Μονάδα επανάληψης: $unitLabel" },
                    ) {
                        Text(unitLabel, modifier = Modifier.weight(1f))
                        Icon(MyFinHubIcons.ChevronDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = unitMenu, onDismissRequest = { unitMenu = false }) {
                        listOf("month" to "Μήνες", "year" to "Χρόνια").forEach { (value, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = {
                                unit = value
                                unitMenu = false
                            })
                        }
                    }
                }
                OutlinedTextField(value = intervalText, onValueChange = { intervalText = it },
                    label = { Text("Κάθε (1–120)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("recurring_create_interval"))
                OutlinedTextField(value = dayText, onValueChange = { dayText = it },
                    label = { Text("Ημέρα μήνα (προαιρετικά)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("recurring_create_day"))
                OutlinedTextField(value = firstDate, onValueChange = { firstDate = it },
                    label = { Text("Πρώτη ημερομηνία (ΕΕΕΕ-ΜΜ-ΗΗ)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("recurring_create_first_date"))
                OutlinedTextField(value = endDate, onValueChange = { endDate = it },
                    label = { Text("Λήξη / ανανέωση (προαιρετικά)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("recurring_create_end_date"))
            }
        },
        confirmButton = {
            TextButton(enabled = valid && !mutationBlocked,
                modifier = Modifier.testTag("recurring_create_save"),
                onClick = {
                    if (valid && amount != null && interval != null) onSave(
                        RecurringCreateRequest(
                            name = name.trim(), amount = amount, accountId = accountId,
                            category = category.trim(),
                            subcategory = subcategory.trim().ifBlank { null }, amountMode = if (metadataOnly) "fixed" else mode,
                            estimateMin = if (variable) lower else null,
                            estimateMax = if (variable) upper else null,
                            recurrenceUnit = unit, recurrenceInterval = interval,
                            day = day, firstExpectedDate = firstDate.ifBlank { null },
                            endDate = endDate.ifBlank { null },
                        ),
                    )
                },
            ) { Text(if (initial == null) "Αποθήκευση παγίου" else "Αποθήκευση αλλαγών") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !mutationBlocked) { Text("Ακύρωση") }
        },
    )
}

private fun Double?.orZero(): Double = this ?: 0.0
