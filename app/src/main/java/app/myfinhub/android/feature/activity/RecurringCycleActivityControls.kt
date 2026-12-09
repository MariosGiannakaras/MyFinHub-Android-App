package app.myfinhub.android.feature.activity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.myfinhub.android.core.data.CREDIT_ACCOUNT_ID
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.exactCanonicalMoneyCentsOrNull
import app.myfinhub.android.core.data.number
import app.myfinhub.android.core.data.obj
import app.myfinhub.android.core.data.strictRecurringDate
import app.myfinhub.android.core.data.string
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubOutlinedField
import app.myfinhub.android.feature.quickentry.DateEntryField
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import kotlinx.serialization.json.JsonObject
import java.time.YearMonth
import java.util.Locale

data class RecurringCycleActivityFields(
    val postingDate: String,
    val dueDate: String,
    val settled: Boolean,
    val account: String,
    val amount: String,
    val note: String,
    val duplicateConfirmed: Boolean = false,
)

internal fun JsonObject.initialRecurringCycleFields(): RecurringCycleActivityFields {
    val event = get("selectedEvent") as JsonObject
    val cycle = event.obj("recurringCycle")
    val cents = requireNotNull(event.number("amount")?.let(::exactCanonicalMoneyCentsOrNull))
    return RecurringCycleActivityFields(
        requireNotNull(event.string("date")), requireNotNull(cycle.string("dueDate")),
        cycle["settled"].toString() == "true", requireNotNull(event.string("accountId")),
        String.format(Locale.forLanguageTag("el-GR"),"%.2f",cents / 100.0), event.string("note").orEmpty(),
    )
}

/** Same due-month and fallback window as the domain duplicate check.
 * The durable adapter rechecks the fresh canonical data before any save. */
internal fun JsonObject.hasRecurringCycleCorrectionDuplicate(fields: RecurringCycleActivityFields): Boolean {
    val due = strictRecurringDate(fields.dueDate) ?: return false
    val posting = strictRecurringDate(fields.postingDate) ?: return false
    val cents = fields.amount.toCurrencyCentsOrNull() ?: return false
    val source = obj("source")
    val interval = source.number("recurrenceInterval")?.takeIf { it in 1.0..120.0 && it % 1.0 == 0.0 }?.toInt() ?: 1
    val months = interval * if (source.string("recurrenceUnit") == "year") 12 else 1
    val selectedId = obj("selectedEvent").string("id")
    return array("payments").filterIsInstance<JsonObject>().any { payment ->
        if (payment.string("id") == selectedId) return@any false
        val explicit = payment["hasCycleMetadata"].toString() == "true"
        val effective = payment.string(if (explicit) "cycleDueDate" else "date")?.let(::strictRecurringDate)
        val distance = effective?.let { (it.year-due.year)*12 + it.monthValue-due.monthValue }
        val settled = !explicit || payment["cycleSettled"].toString() == "true"
        val sameCycle = distance != null && if (explicit) distance == 0 else distance in 0 until months
        (settled && sameCycle) || (payment.string("date") == posting.toString() &&
            payment.number("amount")?.let(::exactCanonicalMoneyCentsOrNull) == cents)
    }
}

@Composable
internal fun RecurringCycleActivityControls(
    item: ActivityItem,
    accounts: List<ActivityAccountOption>,
    amountsVisible: Boolean,
    blocked: Boolean,
    onAction: ((ActivityAction.ManageRecurringCycle) -> Unit)?,
) {
    val review = item.recurringCycleReview
    var dialog by remember(review,item.id,blocked,onAction != null,item.pendingSync) { mutableStateOf<String?>(null) }
    val enabled = review != null && onAction != null && !blocked && !item.pendingSync
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Κύκλος παγίου",style=MaterialTheme.typography.titleSmall)
        Text("Ημερομηνία υποχρέωσης: " + (item.recurringCycleDueDate ?: "Άγνωστη"))
        Text(when(item.recurringCycleSettled) {
            true -> "Εξόφληση κύκλου"
            false -> "Μερική πληρωμή"
            null -> "Άγνωστη κατάσταση εξόφλησης"
        })
        if (review == null || onAction == null) {
            Text("Η πληρωμή είναι μόνο για προβολή έως την επιβεβαίωση συμβατής επεξεργασίας.",
                style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Button(onClick={dialog="correct"},enabled=enabled,
                modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("cycle_edit_payment")) {
                Text("Διόρθωση πληρωμής")
            }
            OutlinedButton(onClick={dialog="remove"},enabled=enabled,
                modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("cycle_delete_payment")) {
                Text("Διαγραφή πληρωμής")
            }
        }
    }
    if (!enabled || review == null || onAction == null) return
    when(dialog) {
        "correct" -> {
            val original = remember(review) { review.initialRecurringCycleFields() }
            var fields by remember(review,dialog) { mutableStateOf(original) }
            fun change(next: RecurringCycleActivityFields) { fields=next.copy(duplicateConfirmed=false) }
            val choices = (selectableLegacyActivityAccounts(accounts).filter { it.id != CREDIT_ACCOUNT_ID }
                .map { it.id to it.label } + (original.account to (accounts.singleOrNull { it.id==original.account }?.label ?: original.account)))
                .distinctBy { it.first }
            val duplicate = review.hasRecurringCycleCorrectionDuplicate(fields)
            val amountValid = (fields.amount.toCurrencyCentsOrNull() ?: 0L) > 0L
            val valid = strictRecurringDate(fields.postingDate)!=null && strictRecurringDate(fields.dueDate)!=null &&
                amountValid && choices.count { it.first==fields.account }==1 &&
                (!duplicate || fields.duplicateConfirmed)
            AlertDialog(onDismissRequest={dialog=null}, title={Text("Διόρθωση πληρωμής παγίου")},
                text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Η πραγματική πληρωμή μπορεί να γίνει σε διαφορετική ημερομηνία από την υποχρέωση.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DateEntryField(
                        value = fields.postingDate,
                        onValueChange = { change(fields.copy(postingDate = it)) },
                        label = "Ημερομηνία πληρωμής",
                        errorMessage = if (strictRecurringDate(fields.postingDate) == null) "Επίλεξε έγκυρη ημερομηνία." else null,
                        modifier = Modifier.testTag("cycle_posting_date"),
                    )
                    DateEntryField(
                        value = fields.dueDate,
                        onValueChange = { change(fields.copy(dueDate = it)) },
                        label = "Ημερομηνία κύκλου",
                        errorMessage = if (strictRecurringDate(fields.dueDate) == null) "Επίλεξε έγκυρη ημερομηνία." else null,
                        modifier = Modifier.testTag("cycle_due_date"),
                    )
                    MyFinHubOutlinedField(
                        value = fields.amount,
                        onValueChange = { change(fields.copy(amount = it)) },
                        label = "Ποσό πληρωμής",
                        suffix = { Text("€") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        visualTransformation = if (amountsVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        errorMessage = if (!amountValid) "Συμπλήρωσε θετικό ποσό." else null,
                        modifier = Modifier.testTag("cycle_payment_amount"),
                    )
                    S3ChoiceField("Λογαριασμός πληρωμής",fields.account,choices,enabled=enabled,
                        onSelected={change(fields.copy(account=it))})
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                            .testTag("cycle_settled")
                            .toggleable(value = fields.settled, role = Role.Checkbox,
                                onValueChange = { change(fields.copy(settled = it)) }),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked = fields.settled, onCheckedChange = null)
                        Text("Οριστική εξόφληση κύκλου", modifier = Modifier.weight(1f))
                    }
                    MyFinHubOutlinedField(value=fields.note,onValueChange={change(fields.copy(note=it))},
                        label="Σημείωση",singleLine=false)
                    if(duplicate) {
                        Text("Εντοπίστηκε πιθανή διπλοπληρωμή.",color=MaterialTheme.colorScheme.error)
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                                .testTag("cycle_duplicate_confirm")
                                .toggleable(value = fields.duplicateConfirmed, role = Role.Checkbox,
                                    onValueChange = { fields = fields.copy(duplicateConfirmed = it) }),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(checked = fields.duplicateConfirmed, onCheckedChange = null)
                            Text("Επιβεβαιώνω τη συγκεκριμένη πληρωμή", modifier = Modifier.weight(1f))
                        }
                    }
                }},
                confirmButton={TextButton(enabled=valid,onClick={
                    onAction(ActivityAction.ManageRecurringCycle(item.id,review,fields));dialog=null
                }){Text("Αποθήκευση διόρθωσης")}},
                dismissButton={TextButton(onClick={dialog=null}){Text("Ακύρωση")}})
        }
        "remove" -> AlertDialog(onDismissRequest={dialog=null},title={Text("Διαγραφή πληρωμής παγίου;")},
            text={Text("Θα αφαιρεθεί μόνο αυτή η καταχώριση και θα επανυπολογιστεί το υπόλοιπο του κύκλου. Δεν ακυρώνεται τραπεζική συναλλαγή.")},
            confirmButton={TextButton(onClick={
                onAction(ActivityAction.ManageRecurringCycle(item.id,review,null));dialog=null
            }){Text("Διαγραφή")}},
            dismissButton={TextButton(onClick={dialog=null}){Text("Ακύρωση")}})
    }
}
