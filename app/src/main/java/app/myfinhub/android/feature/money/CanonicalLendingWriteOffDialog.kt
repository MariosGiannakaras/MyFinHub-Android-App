package app.myfinhub.android.feature.money

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalLendingWriteOffReview
import app.myfinhub.android.core.data.reviewLendingWriteOff
import app.myfinhub.android.designsystem.MyFinHubSpacing
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import app.myfinhub.android.feature.utilities.amountVisibilityText

@Composable
internal fun CanonicalLendingWriteOffDialog(
    document: CanonicalFinanceDocument,
    person: String,
    asOf: String,
    amountsVisible: Boolean,
    mutationBlocked: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (CanonicalLendingWriteOffReview, String) -> Unit,
) {
    var date by rememberSaveable(person, asOf) { mutableStateOf(asOf) }
    var amount by rememberSaveable(person) { mutableStateOf("") }
    var note by rememberSaveable(person) { mutableStateOf("") }
    val result = if (amount.isBlank()) null else runCatching {
        document.reviewLendingWriteOff(person, date, asOf, requireNotNull(amount.toCurrencyCentsOrNull()) {
            "Χρειάζεται έγκυρο ποσό σε λεπτά ευρώ."
        })
    }
    val review = result?.getOrNull()
    var acknowledged by remember(review, date, amount, note) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Διαγραφή απαίτησης: $person") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
            ) {
                Text("Μειώνει μόνο την απαίτηση. Δεν καταχωρίζεται είσπραξη ή κίνηση λογαριασμού.")
                OutlinedTextField(
                    value = date, onValueChange = { date = it },
                    label = { Text("Ημερομηνία YYYY-MM-DD") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("lending_writeoff_date"),
                )
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it },
                    label = { Text("Ποσό διαγραφής (€)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("lending_writeoff_amount"),
                )
                OutlinedTextField(
                    value = note, onValueChange = { note = it },
                    label = { Text("Σημείωση (προαιρετική)") },
                    modifier = Modifier.fillMaxWidth().testTag("lending_writeoff_note"),
                )
                if (review != null) {
                    Text("Απαίτηση στην ημερομηνία: " +
                        amountVisibilityText(safeHistoricalMoneyLabel(review.outstandingCents / 100.0), amountsVisible))
                    Text("Μετά τη διαγραφή: " +
                        amountVisibilityText(safeHistoricalMoneyLabel((review.outstandingCents - review.amountCents) / 100.0), amountsVisible))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = acknowledged, onCheckedChange = { acknowledged = it },
                            enabled = !mutationBlocked,
                            modifier = Modifier.testTag("lending_writeoff_acknowledge"),
                        )
                        Text("Επιβεβαιώνω τη διαγραφή χωρίς είσπραξη.")
                    }
                }
                result?.exceptionOrNull()?.let {
                    Text(it.message ?: "Η διαγραφή χρειάζεται έλεγχο.",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("lending_writeoff_error"))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = review != null && acknowledged && !mutationBlocked,
                onClick = {
                    if (review != null && acknowledged) {
                        acknowledged = false
                        onConfirm(review, note)
                    }
                },
                modifier = Modifier.testTag("lending_writeoff_confirm"),
            ) { Text("Διαγραφή") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Ακύρωση") } },
    )
}
