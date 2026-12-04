package app.myfinhub.android.feature.money

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalLendingPlanReview
import app.myfinhub.android.core.data.reviewLendingPlan
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import androidx.compose.ui.platform.testTag
import app.myfinhub.android.core.data.canonicalLendingSettlementProposal
import app.myfinhub.android.designsystem.MyFinHubSpacing
import app.myfinhub.android.feature.utilities.amountVisibilityText

private fun lendingProposalEuro(value: Double): String = safeHistoricalMoneyLabel(value)

/**
 * Drafts are advisory; only an explicit reviewed confirmation persists a plan.
 * Neither a draft nor a confirmed plan books a repayment or notification.
 */
@Composable
internal fun CanonicalLendingSettlementPanel(
    person: String,
    outstanding: Double,
    asOf: String,
    amountsVisible: Boolean,
    document: CanonicalFinanceDocument? = null,
    onConfirm: ((CanonicalLendingPlanReview) -> Unit)? = null,
    mutationBlocked: Boolean = false,
) {
    var amount by rememberSaveable(person) { mutableStateOf("") }
    var firstDate by rememberSaveable(person) { mutableStateOf(asOf) }
    var count by rememberSaveable(person) { mutableStateOf("3") }
    var cadence by rememberSaveable(person) { mutableStateOf("1") }
    val reviewResult = if (document != null && onConfirm != null && amount.isNotBlank()) runCatching {
        document.reviewLendingPlan(person, asOf, firstDate, requireNotNull(amount.toCurrencyCentsOrNull()),
            count.toIntOrNull() ?: 0, cadence.toIntOrNull() ?: 0)
    } else null
    val review = reviewResult?.getOrNull()
    var acknowledged by remember(review, amount, firstDate, count, cadence) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().testTag("lending_settlement_panel"),
        verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
        Text("Εκτίμηση προγράμματος επιστροφής", style = MaterialTheme.typography.titleSmall)
        Text("Μόνο υπόθεση · καμία είσπραξη, αυτόματη αποταμίευση ή υπενθύμιση δεν καταχωρίζεται.",
            style = MaterialTheme.typography.bodySmall)
        Text("Καταγεγραμμένη απαίτηση: " +
            amountVisibilityText(lendingProposalEuro(outstanding), amountsVisible),
            style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = amount, onValueChange = { amount = it },
            label = { Text("Προτεινόμενο συνολικό ποσό (€)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("lending_settlement_amount"),
        )
        OutlinedTextField(
            value = firstDate, onValueChange = { firstDate = it },
            label = { Text("Πρώτη επιστροφή YYYY-MM-DD") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("lending_settlement_due"),
        )
        OutlinedTextField(
            value = count, onValueChange = { count = it },
            label = { Text("Αριθμός δόσεων (1–60)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("lending_settlement_installments"),
        )
        OutlinedTextField(
            value = cadence, onValueChange = { cadence = it },
            label = { Text("Κάθε πόσους μήνες (1–24)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("lending_settlement_every_months"),
        )
        if (amount.isNotBlank()) {
            val result = runCatching {
                canonicalLendingSettlementProposal(
                    person = person, outstanding = outstanding, asOf = asOf,
                    firstDueDate = firstDate,
                    amount = amount.toCurrencyCentsOrNull()?.div(100.0) ?: Double.NaN,
                    installments = count.toIntOrNull() ?: 0,
                    everyMonths = cadence.toIntOrNull() ?: 0,
                )
            }
            result.getOrNull()?.let { proposal ->
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("lending_settlement_schedule"),
                    verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
                ) {
                    Text("Υποθετικό πρόγραμμα · ${proposal.schedule.size} δόσεις",
                        style = MaterialTheme.typography.labelLarge)
                    // Mirror Web's bounded six-row preview: do not build an
                    // inaccessible 60-row card inside the parent LazyColumn.
                    proposal.schedule.take(6).forEachIndexed { index, row ->
                        Text("${index + 1}. ${row.dueDate} · " +
                            amountVisibilityText(lendingProposalEuro(row.amount), amountsVisible),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("lending_settlement_installment_${index + 1}"))
                    }
                    if (proposal.schedule.size > 6) {
                        Text("Και ${proposal.schedule.size - 6} ακόμη προτεινόμενες δόσεις.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("lending_settlement_more_installments"))
                    }
                    Text(proposal.note, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (review != null && onConfirm != null && result.isSuccess) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = acknowledged, onCheckedChange = { acknowledged = it },
                        enabled = !mutationBlocked,
                        modifier = Modifier.testTag("lending_plan_acknowledge"),
                    )
                    Text("Επιβεβαιώνω μόνο το πρόγραμμα, χωρίς καταχώριση είσπραξης.")
                }
                Button(
                    onClick = { acknowledged = false; onConfirm(review) },
                    enabled = acknowledged && !mutationBlocked,
                    modifier = Modifier.fillMaxWidth().testTag("lending_plan_confirm"),
                ) { Text(if (review.previous == null) "Επιβεβαίωση προγράμματος" else "Αντικατάσταση προγράμματος") }
            } else if (result.isSuccess && reviewResult?.isFailure == true) {
                Text(reviewResult.exceptionOrNull()?.message ?: "Το πρόγραμμα χρειάζεται έλεγχο.",
                    color = MaterialTheme.colorScheme.error)
            }
            result.exceptionOrNull()?.let { error ->
                Text(error.message ?: "Μη έγκυρο υποθετικό πρόγραμμα.",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("lending_settlement_error"))
            }
        }
    }
}
