package app.myfinhub.android.feature.money

import app.myfinhub.android.core.data.UNSUPPORTED_GENERIC_LOAN_SETTLEMENT_MESSAGE
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import app.myfinhub.android.core.data.MAX_SAFE_CANONICAL_CENTS
import app.myfinhub.android.core.data.moneyToCents
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import app.myfinhub.android.core.data.centsToMoney
import app.myfinhub.android.feature.utilities.amountVisibilityText
import app.myfinhub.android.feature.utilities.rememberAmountVisibilityPreference
import kotlin.math.abs
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.math.BigDecimal
import kotlin.math.min

private fun loanMoneyLabel(amount: Double): String = safeHistoricalMoneyLabel(amount)

/** Reject rounded-up or sub-cent input in the read-only payment preview. */
private fun exactLoanPreviewCents(amount: Double): Long? {
    if (!amount.isFinite() || amount <= 0.0) return null
    val cents = runCatching { moneyToCents(amount) }.getOrNull() ?: return null
    if (cents <= 0L || cents > MAX_SAFE_CANONICAL_CENTS ||
        abs(amount * 100.0 - cents.toDouble()) > 1e-6) return null
    return cents
}

/**
 * Payment sources are physical canonical identities, not first-match UI rows.
 * Duplicate IDs (even when one is marked credit), blank/padded IDs and
 * credit-only accounts must never become an implicit money route.
 */
internal fun eligibleCanonicalLoanPayers(accounts: List<MoneyAccount>): List<MoneyAccount> {
    val counts = accounts.groupingBy { it.id }.eachCount()
    return accounts.filter {
        it.id.isNotBlank() && it.id == it.id.trim() &&
            counts[it.id] == 1 && it.canonicalKind in setOf("cash", "bank", "savings")
    }
}

data class CanonicalLoanPaymentPreview(
    val date: String,
    val sourceAccountId: String,
    val count: Int,
    val amount: Double?,
    val savingsAccountId: String?,
    val shownAmount: Double,
)

/** UI review only; strict loan outstanding/ledger validation stays in the canonical entry boundary. */
fun canonicalLoanPaymentPreview(
    loan: LoanItem,
    accounts: List<MoneyAccount>,
    date: String,
    source: String,
    countText: String,
    amountText: String,
    savings: String,
): CanonicalLoanPaymentPreview? {
    if (loan.liabilityRepayment && !loan.isSelfLoan) return null
    val outstandingCents = exactLoanPreviewCents(loan.remaining) ?: return null
    if (runCatching { LocalDate.parse(date) }.isFailure) return null
    val usable = eligibleCanonicalLoanPayers(accounts)
    if (usable.count { it.id == source } != 1) return null
    val amountCents = amountText.toCurrencyCentsOrNull()
        ?.takeIf { it in 1L..MAX_SAFE_CANONICAL_CENTS && it <= outstandingCents } ?: return null
    val exactAmount = centsToMoney(amountCents)
    if (loan.isSelfLoan) {
        val target = usable.singleOrNull { it.id == savings &&
            (it.canonicalKind == "savings" ||
                (it.canonicalKind == "bank" && it.bankAccountCategory == "savings")) }
            ?: return null
        if (target.id == source) return null
        return CanonicalLoanPaymentPreview(date, source, 1, exactAmount, target.id, exactAmount)
    }
    val count = countText.toIntOrNull() ?: return null
    if (count !in 1..loan.remainingInstallments) return null
    return CanonicalLoanPaymentPreview(date, source, count, exactAmount, null, exactAmount)
}

/** The contractual amount is a prefill only; a real positive payment may differ. */
internal fun suggestedLoanPaymentCents(loan: LoanItem, countText: String): Long? {
    val outstanding = exactLoanPreviewCents(loan.remaining) ?: return null
    val count = if (loan.isSelfLoan) 1 else countText.toIntOrNull()
        ?.takeIf { it in 1..loan.remainingInstallments } ?: return null
    val nominal = exactLoanPreviewCents(loan.monthlyPayment) ?: return null
    val total = runCatching { Math.multiplyExact(nominal, count.toLong()) }.getOrNull()
        ?: return null
    return min(outstanding, total).takeIf { it > 0L }
}

private fun loanSuggestionText(loan: LoanItem, count: String): String =
    suggestedLoanPaymentCents(loan, count)?.let { BigDecimal.valueOf(it, 2).toPlainString() }.orEmpty()

/** Explicit review/confirm before any loan-payment mutation is created. */
@Composable
fun CanonicalLoanPaymentDialog(
    loan: LoanItem,
    accounts: List<MoneyAccount>,
    onDismiss: () -> Unit,
    onConfirm: (String, String, Int, Double?, String?) -> Unit,
    amountsVisible: Boolean? = null,
    mutationBlocked: Boolean = false,
    initialDate: String = LocalDate.now().toString(),
) {
    val revealAmounts = amountsVisible ?: rememberAmountVisibilityPreference()
    val usable = remember(accounts) { eligibleCanonicalLoanPayers(accounts) }
    val savings = usable.filter { it.canonicalKind == "savings" ||
        (it.canonicalKind == "bank" && it.bankAccountCategory == "savings") }
    var date by rememberSaveable(loan.id) { mutableStateOf(initialDate) }
    var count by rememberSaveable(loan.id) { mutableStateOf("1") }
    var amount by rememberSaveable(loan.id) { mutableStateOf(loanSuggestionText(loan, "1")) }
    var source by rememberSaveable(loan.id) {
        // Respect a valid explicitly configured payer only; never silently
        // redirect an orphaned or missing default to the first other account.
        mutableStateOf(loan.defaultAccountId.takeIf { id ->
            usable.count { it.id == id } == 1
        }.orEmpty())
    }
    // Internal transfers always need an explicit savings destination choice.
    var saving by rememberSaveable(loan.id) { mutableStateOf("") }
    val review = canonicalLoanPaymentPreview(loan,accounts,date,source,count,amount,saving)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (loan.isSelfLoan) "Επιστροφή ΒΟΗΘΕΙΑΣ" else "Πληρωμή δόσεων") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(loan.name, style = MaterialTheme.typography.titleMedium)
                if (loan.liabilityRepayment && !loan.isSelfLoan) {
                    Text(UNSUPPORTED_GENERIC_LOAN_SETTLEMENT_MESSAGE, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "Υπόλοιπο: " + amountVisibilityText(
                        loanMoneyLabel(loan.remaining), revealAmounts),
                    modifier = Modifier.testTag("loan_payment_remaining"),
                )
                OutlinedTextField(
                    value = date, onValueChange = { date = it },
                    label = { Text("Ημερομηνία YYYY-MM-DD") },
                    modifier = Modifier.fillMaxWidth().testTag("loan_payment_date"),
                    singleLine = true,
                )
                if (!loan.isSelfLoan) {
                    OutlinedTextField(
                        value = count, onValueChange = { next ->
                            count = next
                            if (next.toIntOrNull()?.let { it in 1..loan.remainingInstallments } == true) {
                                amount = loanSuggestionText(loan, next)
                            }
                        },
                        label = { Text("Πλήθος δόσεων (έως ${loan.remainingInstallments})") },
                        modifier = Modifier.fillMaxWidth().testTag("loan_payment_count"),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                    suggestedLoanPaymentCents(loan, count)?.let { cents ->
                        Text("Προτεινόμενο ποσό: " + amountVisibilityText(
                            loanMoneyLabel(centsToMoney(cents)), revealAmounts),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("loan_payment_suggestion"))
                    }
                }
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it },
                    label = { Text(if (loan.isSelfLoan) "Ποσό επιστροφής" else "Πραγματικό ποσό πληρωμής") },
                    modifier = Modifier.fillMaxWidth().testTag("loan_payment_amount"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    visualTransformation = if (revealAmounts) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                )
                if (!loan.isSelfLoan && !loan.liabilityRepayment) {
                    val purpose = loan.expenseCategory.trim().ifBlank { "Άλλο" }
                    val sub = loan.expenseSubcategory.trim()
                    Text("Κατηγορία: " + if (sub.isBlank()) purpose else "$purpose / $sub",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("loan_payment_purpose"))
                }
                Text("Λογαριασμός πληρωμής", style = MaterialTheme.typography.labelLarge)
                if (usable.none { it.id == source }) {
                    Text(
                        if (usable.isEmpty())
                            "Δεν υπάρχει διαθέσιμος μοναδικός λογαριασμός πληρωμής."
                        else "Επίλεξε ρητά διαθέσιμο λογαριασμό πληρωμής.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("loan_payment_payer_required"),
                    )
                }
                usable.forEach { acc ->
                    LoanAccountChoiceRow(
                        name = acc.name,
                        selected = source == acc.id,
                        testTag = "loan_payment_source_" + acc.id,
                        onClick = {
                            source = acc.id
                            // Source and savings destination may not be identical.
                            if (loan.isSelfLoan && saving == source) saving = ""
                        },
                    )
                }
                if (loan.isSelfLoan) {
                    Text("Λογαριασμός αποταμίευσης",style=MaterialTheme.typography.labelLarge)
                    if (savings.none { it.id == saving && it.id != source }) {
                        Text(
                            if (savings.none { it.id != source })
                                "Δεν υπάρχει διαθέσιμος αποταμιευτικός λογαριασμός διαφορετικός από την πηγή."
                            else "Επίλεξε ρητά διαφορετικό αποταμιευτικό λογαριασμό.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("loan_payment_savings_required"),
                        )
                    }
                    savings.forEach { acc ->
                        val distinctFromPayer = acc.id != source
                        LoanAccountChoiceRow(
                            name = if (distinctFromPayer) acc.name
                                else acc.name + " · Ίδιος με λογαριασμό πληρωμής",
                            selected = saving == acc.id && distinctFromPayer,
                            enabled = distinctFromPayer,
                            testTag = "loan_payment_savings_" + acc.id,
                            onClick = { saving = acc.id },
                        )
                    }
                }
                Text(
                    if (review == null) "Έλεγξε τα στοιχεία πριν από την καταχώριση."
                    else "Προς καταχώριση: " + amountVisibilityText(
                        loanMoneyLabel(review.shownAmount), revealAmounts),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("loan_payment_review_amount"),
                )
                Text(
                    "Η κίνηση δημιουργείται μόνο μετά την επιβεβαίωση.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !mutationBlocked && review != null,
                modifier = Modifier.heightIn(min = 48.dp).testTag("loan_payment_confirm"),
                onClick = {
                    if (mutationBlocked) return@TextButton
                    // Re-read the current source/target and debt on tap, not
                    // merely the previous preview captured by composition.
                    canonicalLoanPaymentPreview(
                        loan, accounts, date, source, count, amount, saving,
                    )?.let {
                        onConfirm(it.date,it.sourceAccountId,it.count,it.amount,it.savingsAccountId)
                    }
                },
            ) { Text("Καταχώριση") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Ακύρωση") }
        },
    )
}

/** Full-row single-tap selection with a visible and announced selected state. */
@Composable
internal fun LoanAccountChoiceRow(
    name: String,
    selected: Boolean,
    testTag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .testTag(testTag)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, enabled = enabled, onClick = null)
        Text(
            name,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
