package app.myfinhub.android.feature.money

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.myfinhub.android.app.LoanLiabilityEditorAction
import app.myfinhub.android.app.LoanLiabilityEditorFields
import app.myfinhub.android.app.LoanLiabilityEditorReview
import app.myfinhub.android.app.prepareLoanLiabilityEditorCandidate
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.canonicalLoanAllocation
import app.myfinhub.android.core.data.number
import app.myfinhub.android.core.data.string
import app.myfinhub.android.feature.quickentry.QuickEntryCategoryOption
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate

/** No contractual amount, paid count, or allocation is inferred from a loan balance. */
internal fun initialExplicitLoanFields(
    loan: LoanItem,
    review: LoanLiabilityEditorReview,
    accounts: List<MoneyAccount>,
    categories: List<QuickEntryCategoryOption>,
    today: String,
): LoanLiabilityEditorFields {
    val old = review.previous
    fun amount(value: Double?) = value?.takeIf(Double::isFinite)
        ?.let { runCatching { BigDecimal.valueOf(it).setScale(2,RoundingMode.UNNECESSARY)
            .toPlainString().replace('.', ',') }.getOrNull() }.orEmpty()
    val allocation = old?.canonicalLoanAllocation()
    val category = if (old != null) old.string("category").orEmpty() else loan.expenseCategory.takeIf {
        label -> categories.any { it.name == label }
    }.orEmpty()
    val subcategory = if (old != null) old.string("subcategory").orEmpty() else loan.expenseSubcategory.takeIf { label ->
        categories.singleOrNull { it.name == category }?.subcategories?.contains(label) == true
    }.orEmpty()
    return LoanLiabilityEditorFields(
        date = old?.string("date") ?: today,
        accountId = (old?.string("accountId") ?: loan.defaultAccountId).takeIf { id ->
            eligibleCanonicalLoanPayers(accounts).count { it.id == id } == 1
        }.orEmpty(),
        gross = amount(old?.number("amount")),
        principal = amount(allocation?.principal), interest = amount(allocation?.interest),
        fee = amount(allocation?.fee),
        completedInstallments = old?.number("installmentCount")?.toInt()?.toString() ?: "0",
        category = category, subcategory = subcategory, note = old?.string("note").orEmpty(),
    )
}

internal fun explicitLoanCategoryAllowed(
    fields: LoanLiabilityEditorFields,
    original: LoanLiabilityEditorFields,
    editing: Boolean,
    categories: List<QuickEntryCategoryOption>,
): Boolean {
    if (editing && fields.category == original.category && fields.subcategory == original.subcategory) return true
    if (fields.category.isBlank()) return fields.subcategory.isBlank()
    val option = categories.singleOrNull { it.name == fields.category } ?: return false
    return fields.subcategory.isBlank() || fields.subcategory in option.subcategories
}

@Composable
internal fun ExplicitLoanLiabilityDialog(
    document: CanonicalFinanceDocument,
    loan: LoanItem,
    review: LoanLiabilityEditorReview,
    accounts: List<MoneyAccount>,
    categories: List<QuickEntryCategoryOption>,
    amountsVisible: Boolean,
    mutationBlocked: Boolean,
    onDismiss: () -> Unit,
    onAction: (LoanLiabilityEditorAction) -> Unit,
    today: String = LocalDate.now().toString(),
) {
    // Deliberately do not persist a captured financial closure in saved instance state.
    val original = remember(review) { initialExplicitLoanFields(loan, review, accounts, categories, today) }
    var fields by remember(review) { mutableStateOf(original) }
    var removing by remember(review) { mutableStateOf(false) }
    val now = remember(review) { Instant.now().toString() }
    val usable = remember(accounts) { eligibleCanonicalLoanPayers(accounts) }
    val editing = review.previous != null
    val action = LoanLiabilityEditorAction.Confirm(fields)
    val canConfirm = remember(document, review, fields, accounts, categories) {
        usable.count { it.id == fields.accountId } == 1 &&
            explicitLoanCategoryAllowed(fields, original, editing, categories) &&
            runCatching { prepareLoanLiabilityEditorCandidate(document, review, action, now) }.isSuccess
    }
    val canRemove = remember(document, review) {
        editing && runCatching {
            prepareLoanLiabilityEditorCandidate(document, review, LoanLiabilityEditorAction.Remove, now)
        }.isSuccess
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (removing) "Διαγραφή πληρωμής;" else if (editing) "Διόρθωση πληρωμής δανείου" else "Πληρωμή δανείου") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(loan.name, style = MaterialTheme.typography.titleMedium)
                if (removing) {
                    Text("Θα αφαιρεθεί ολόκληρη η συνδεδεμένη πληρωμή, μαζί με την κατανομή και την κίνηση του λογαριασμού.")
                } else {
                    Text("Μία χρέωση λογαριασμού. Μόνο οι τόκοι και οι προμήθειες αποτελούν έξοδο.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(fields.date, { fields = fields.copy(date = it) },
                        label = { Text("Ημερομηνία YYYY-MM-DD") },
                        modifier = Modifier.fillMaxWidth().testTag("liability_date"), singleLine = true)
                    Text("Λογαριασμός πληρωμής", style = MaterialTheme.typography.labelLarge)
                    usable.forEach { account ->
                        LoanAccountChoiceRow(account.name, fields.accountId == account.id,
                            "liability_account_" + account.id, enabled = !mutationBlocked,
                            onClick = { fields = fields.copy(accountId = account.id) })
                    }
                    LiabilityAmountField("Συνολικό ποσό", "liability_gross", fields.gross, amountsVisible) {
                        fields = fields.copy(gross = it)
                    }
                    LiabilityAmountField("Κεφάλαιο", "liability_principal", fields.principal, amountsVisible) {
                        fields = fields.copy(principal = it)
                    }
                    LiabilityAmountField("Τόκοι", "liability_interest", fields.interest, amountsVisible) {
                        fields = fields.copy(interest = it)
                    }
                    LiabilityAmountField("Προμήθειες", "liability_fee", fields.fee, amountsVisible) {
                        fields = fields.copy(fee = it)
                    }
                    OutlinedTextField(fields.completedInstallments, { fields = fields.copy(completedInstallments = it) },
                        // Short floating label; the explanation wraps in its
                        // own measured supporting-text area at large fonts.
                        label = { Text("Δόσεις") },
                        supportingText = { Text("Πλήθος ολοκληρωμένων δόσεων · 0 αν δεν ολοκληρώθηκε δόση.") },
                        modifier = Modifier.fillMaxWidth().testTag("liability_count"),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    LiabilityCategoryChoice("Κατηγορία εξόδων", "liability_category", fields.category,
                        categories.map { it.name }.distinct()) {
                        fields = fields.copy(category = it, subcategory = "")
                    }
                    if (fields.category.isNotBlank()) {
                        LiabilityCategoryChoice("Υποκατηγορία", "liability_subcategory", fields.subcategory,
                            categories.singleOrNull { it.name == fields.category }?.subcategories.orEmpty()) {
                            fields = fields.copy(subcategory = it)
                        }
                    }
                    OutlinedTextField(fields.note, { fields = fields.copy(note = it) },
                        label = { Text("Σημείωση (προαιρετική)") },
                        modifier = Modifier.fillMaxWidth().testTag("liability_note"))
                    Text(if (canConfirm) "Η κατανομή συμφωνεί με τη χρέωση."
                        else "Έλεγξε τον λογαριασμό, την ημερομηνία, τις δόσεις, την κατηγορία και τα ποσά. Κεφάλαιο + τόκοι + προμήθειες = συνολικό ποσό. Αν άλλαξε το δάνειο, άνοιξε ξανά την πληρωμή.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("liability_review"))
                    if (editing) TextButton(
                        enabled = canRemove && !mutationBlocked,
                        onClick = { removing = true },
                        modifier = Modifier.fillMaxWidth().testTag("liability_remove"),
                    ) { Text("Διαγραφή πληρωμής…") }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !mutationBlocked && if (removing) canRemove else canConfirm,
                modifier = Modifier.testTag(if (removing) "liability_confirm_remove" else "liability_confirm"),
                onClick = {
                    if (!mutationBlocked) {
                        if (removing && canRemove) onAction(LoanLiabilityEditorAction.Remove)
                        else if (!removing && canConfirm) onAction(action)
                    }
                },
            ) { Text(if (removing) "Διαγραφή" else "Επιβεβαίωση") }
        },
        dismissButton = {
            TextButton(onClick = { if (removing) removing = false else onDismiss() }) { Text("Ακύρωση") }
        },
    )
}

@Composable
private fun LiabilityAmountField(label: String, tag: String, value: String, visible: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) },
        modifier = Modifier.fillMaxWidth().testTag(tag),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation())
}

@Composable
private fun LiabilityCategoryChoice(label: String, tag: String, selected: String, options: List<String>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        TextButton(onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)) {
            Text("$label: ${selected.ifBlank { "Χωρίς επιλογή" }}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            (listOf("") + options.filter(String::isNotBlank).distinct()).forEach { option ->
                DropdownMenuItem(text = { Text(option.ifBlank { "Χωρίς επιλογή" }) },
                    onClick = { onSelect(option); expanded = false })
            }
        }
    }
}
