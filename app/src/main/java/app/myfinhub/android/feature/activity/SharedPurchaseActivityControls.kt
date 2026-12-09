package app.myfinhub.android.feature.activity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.myfinhub.android.core.data.CanonicalCounterpartyRow
import app.myfinhub.android.core.data.CREDIT_ACCOUNT_ID
import app.myfinhub.android.core.data.lendingActionDate
import app.myfinhub.android.core.data.sharedPurchaseReviewSnapshot
import app.myfinhub.android.core.data.number
import app.myfinhub.android.core.data.string
import app.myfinhub.android.designsystem.MyFinHubOutlinedField
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import java.time.LocalDate

private enum class GroupDialog { EDIT_GROUP, DELETE_GROUP, ADD_REPAYMENT, EDIT_REPAYMENT, DELETE_REPAYMENT }

/** The only detail-screen mutation controls for a verified group/linked repayment.
 * Production supplies the callback only after the backend compatibility gate. */
@Composable
internal fun SharedPurchaseActivityControls(
    item: ActivityItem,
    accounts: List<ActivityAccountOption>,
    categories: List<ActivityCategoryOption>,
    counterparties: List<CanonicalCounterpartyRow>,
    amountsVisible: Boolean,
    blocked: Boolean,
    onAction: (ActivityAction.ManageSharedPurchase) -> Unit,
) {
    val review = item.sharedPurchaseReview ?: return
    val snapshot = remember(review) { runCatching { review.sharedPurchaseReviewSnapshot() }.getOrNull() } ?: return
    val root = item.id == snapshot.rootId
    val repay = snapshot.repayments.singleOrNull { it.string("id") == item.id }
    if (!root && repay == null) return
    val immediate = snapshot.root.string("kind") == "transfer"
    var dialog by remember(review,item.id) { mutableStateOf<GroupDialog?>(null) }
    val distinctOwnNote = remember(review) { review.hasDistinctOwnNote() }
    val accountChoices = selectableLegacyActivityAccounts(accounts).filter { it.id != CREDIT_ACCOUNT_ID }.map { it.id to it.label }
    val merchants = counterparties.filter { row -> row.kind == "merchant" && counterparties.count { it.id == row.id } == 1 }
        .map { it.id to it.displayName }
    val enabled = !blocked && !item.pendingSync
    fun submit(operation: SharedPurchaseActivityOperation) {
        if (enabled) onAction(ActivityAction.ManageSharedPurchase(item.id,review,operation))
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (root) {
            Button(onClick = { dialog = GroupDialog.EDIT_GROUP }, enabled = enabled && !distinctOwnNote,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("shared_edit_group")) {
                Text("Επεξεργασία ομάδας")
            }
            if (distinctOwnNote) Text("Οι διαφορετικές ιστορικές σημειώσεις δεν μπορούν να αντικατασταθούν από μία κοινή.",
                style = MaterialTheme.typography.bodySmall)
            if (!immediate && snapshot.linkedOutstandingCents > 0) {
                OutlinedButton(onClick = { dialog = GroupDialog.ADD_REPAYMENT }, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("shared_add_repayment")) {
                    Text("Σύνδεση νέας επιστροφής")
                }
            }
            OutlinedButton(onClick = { dialog = GroupDialog.DELETE_GROUP },
                enabled = enabled && snapshot.repayments.isEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("shared_delete_group")) {
                Text("Διαγραφή ολόκληρης ομάδας")
            }
            if (snapshot.repayments.isNotEmpty()) Text("Η ομάδα δεν διαγράφεται όσο υπάρχουν συνδεδεμένες επιστροφές.",
                style = MaterialTheme.typography.bodySmall)
        } else {
            Button(onClick = { dialog = GroupDialog.EDIT_REPAYMENT }, enabled = enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("shared_edit_repayment")) {
                Text("Επεξεργασία επιστροφής")
            }
            OutlinedButton(onClick = { dialog = GroupDialog.DELETE_REPAYMENT }, enabled = enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("shared_delete_repayment")) {
                Text("Διαγραφή επιστροφής")
            }
        }
    }

    when (dialog) {
        GroupDialog.EDIT_GROUP -> {
            var fields by remember(review,item.id,dialog) { mutableStateOf(review.initialGroupFields()) }
            val personal = fields.personalCents
            val original = remember(review) { review.initialGroupFields() }
            val category = categories.singleOrNull { it.name == fields.category }
            val subcategories = category?.subcategories.orEmpty()
            val validCategory = fields.personalParts?.all { part ->
                val previous = original.personalParts?.singleOrNull { it.id == part.id }
                val option = categories.singleOrNull { it.name == part.category }
                (previous != null && previous.category == part.category && previous.subcategory == part.subcategory) ||
                    (option != null && (part.subcategory.isBlank() || part.subcategory in option.subcategories))
            } ?: (personal == 0L ||
                (fields.category == original.category && fields.subcategory == original.subcategory) ||
                (category != null && (fields.subcategory.isBlank() || fields.subcategory in subcategories)))
            val valid = runCatching { fields.draft(immediate) }.isSuccess && validCategory &&
                accountChoices.count { it.first == fields.paymentAccount } == 1 &&
                (!immediate || accountChoices.count { it.first == fields.reimbursementAccount } == 1) &&
                (fields.merchant.isBlank() || merchants.count { it.first == fields.merchant } == 1)
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Επεξεργασία ολόκληρης ομάδας") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (immediate) "Άμεση εξυπηρέτηση" else "Προκαταβολή")
                        SharedTextField(fields.date,{ fields = fields.copy(date = it) },"Ημερομηνία (YYYY-MM-DD)",enabled)
                        SharedMoneyField(fields.gross,{ fields = fields.copy(gross = it) },"Συνολικό ποσό",amountsVisible,enabled)
                        SharedMoneyField(fields.thirdParty,{ fields = fields.copy(thirdParty = it) },"Ποσό τρίτου",amountsVisible,enabled)
                        Text("Προσωπικό: " + (personal?.let {
                            if (amountsVisible) formatActivityPartEuro(it / 100.0) else "•••• €"
                        } ?: "—"))
                        S3ChoiceField("Λογαριασμός πληρωμής",fields.paymentAccount,accountChoices,enabled = enabled,
                            onSelected = { fields = fields.copy(paymentAccount = it) })
                        if (immediate) S3ChoiceField("Λογαριασμός άμεσης επιστροφής",fields.reimbursementAccount,
                            accountChoices,enabled = enabled,onSelected = { fields = fields.copy(reimbursementAccount = it) })
                        SharedTextField(fields.person,{ fields = fields.copy(person = it) },
                            if (immediate) "Πρόσωπο (προαιρετικό)" else "Πρόσωπο προκαταβολής",enabled)
                        val parts = fields.personalParts
                        if (parts != null) {
                            Text("Κατανομή προσωπικών εξόδων", style = MaterialTheme.typography.titleSmall)
                            parts.forEachIndexed { index, part -> key(part.id) {
                                fun change(next: SharedPurchasePersonalPartFields) {
                                    fields = fields.copy(personalParts = fields.personalParts?.map {
                                        if (it.id == next.id) next else it
                                    })
                                }
                                Text("Μέρος ${index + 1}", style = MaterialTheme.typography.labelLarge)
                                SharedTextField(part.label, { change(part.copy(label = it)) }, "Περιγραφή", enabled)
                                SharedMoneyField(part.amount, { change(part.copy(amount = it)) },
                                    "Ποσό μέρους ${index + 1}", amountsVisible, enabled)
                                val partCategories = (categories.map { it.name } + part.category)
                                    .filter(String::isNotBlank).distinct().map { it to it }
                                S3ChoiceField("Κατηγορία μέρους", part.category, partCategories, enabled = enabled,
                                    onSelected = { change(part.copy(category = it, subcategory = "")) })
                                val partSubs = (categories.singleOrNull { it.name == part.category }?.subcategories.orEmpty() +
                                    part.subcategory).filter(String::isNotBlank).distinct()
                                if (partSubs.isNotEmpty()) S3ChoiceField("Υποκατηγορία μέρους", part.subcategory,
                                    listOf("" to "Χωρίς υποκατηγορία") + partSubs.map { it to it }, enabled = enabled,
                                    onSelected = { change(part.copy(subcategory = it)) })
                                if (parts.size > 2) TextButton(enabled = enabled, onClick = {
                                    fields = fields.copy(personalParts = fields.personalParts?.filterNot { it.id == part.id })
                                }) { Text("Αφαίρεση μέρους ${index + 1}") }
                            } }
                            TextButton(enabled = enabled, onClick = {
                                fields = fields.copy(personalParts = fields.personalParts.orEmpty() +
                                    SharedPurchasePersonalPartFields(java.util.UUID.randomUUID().toString()))
                            }) { Text("Προσθήκη μέρους") }
                            // Only a newly selected split can be cancelled back to a scalar.
                            if (original.personalParts == null) TextButton(enabled = enabled, onClick = {
                                fields = fields.copy(personalParts = null)
                            }) { Text("Χωρίς κατανομή") }
                        } else if (personal != 0L) {
                            val choices = (categories.map { it.name } + fields.category.takeIf(String::isNotBlank).orEmpty())
                                .filter(String::isNotBlank).distinct().map { it to it }
                            S3ChoiceField("Κατηγορία προσωπικού εξόδου",fields.category,choices,enabled = enabled,
                                onSelected = { fields = fields.copy(category = it,subcategory = "") })
                            if (subcategories.isNotEmpty() || fields.subcategory.isNotBlank()) {
                                S3ChoiceField("Υποκατηγορία",fields.subcategory,
                                    listOf("" to "Χωρίς υποκατηγορία") +
                                        (subcategories + fields.subcategory).filter(String::isNotBlank).distinct().map { it to it },
                                    enabled = enabled,onSelected = { fields = fields.copy(subcategory = it) })
                            }
                        }
                        if (parts == null && personal != null && personal > 0L) {
                            TextButton(enabled = enabled, onClick = {
                                fields = fields.copy(personalParts = List(2) {
                                    SharedPurchasePersonalPartFields(java.util.UUID.randomUUID().toString(),
                                        category = fields.category, subcategory = fields.subcategory)
                                })
                            }) { Text("Κατανομή σε κατηγορίες") }
                        }
                        if (personal != 0L || fields.merchant.isNotBlank()) {
                            S3ChoiceField("Έμπορος",fields.merchant,listOf("" to "Χωρίς σύνδεση") + merchants,
                                enabled = enabled,onSelected = { fields = fields.copy(merchant = it) })
                        }
                        SharedTextField(fields.note,{ fields = fields.copy(note = it) },"Σημείωση",enabled, singleLine = false)
                        if (!valid) Text("Έλεγξε τα ποσά και τις διαθέσιμες επιλογές.", color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = { TextButton(enabled = enabled && valid,onClick = {
                    submit(SharedPurchaseActivityOperation.Edit(fields))
                }) { Text("Αποθήκευση ομάδας") } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Ακύρωση") } },
            )
        }
        GroupDialog.ADD_REPAYMENT, GroupDialog.EDIT_REPAYMENT -> {
            val edit = dialog == GroupDialog.EDIT_REPAYMENT
            var fields by remember(review,item.id,dialog) { mutableStateOf(review.initialRepaymentFields(item.id,LocalDate.now())) }
            val cents = fields.amount.toCurrencyCentsOrNull()
            val oldCents = if (edit) repay?.number("amount")?.let {
                app.myfinhub.android.core.data.exactCanonicalMoneyCentsOrNull(it)
            } ?: 0L else 0L
            val limit = snapshot.linkedOutstandingCents + oldCents
            val valid = cents != null && cents in 1..limit &&
                runCatching { lendingActionDate(fields.date) >= lendingActionDate(snapshot.root.string("date").orEmpty()) }.getOrDefault(false) &&
                accountChoices.count { it.first == fields.account } == 1
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(if (edit) "Επεξεργασία επιστροφής" else "Νέα συνδεδεμένη επιστροφή") },
                text = { Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Πρόσωπο: " + snapshot.root.string("person").orEmpty())
                    Text("Διαθέσιμο προς επιστροφή: " + if (amountsVisible)
                        formatActivityPartEuro(limit / 100.0) else "•••• €")
                    SharedTextField(fields.date,{ fields = fields.copy(date = it) },"Ημερομηνία (YYYY-MM-DD)",enabled)
                    SharedMoneyField(fields.amount,{ fields = fields.copy(amount = it) },"Ποσό επιστροφής",amountsVisible,enabled)
                    S3ChoiceField("Λογαριασμός επιστροφής",fields.account,accountChoices,enabled = enabled,
                        onSelected = { fields = fields.copy(account = it) })
                    SharedTextField(fields.note,{ fields = fields.copy(note = it) },"Σημείωση",enabled, singleLine = false)
                    if (!valid) Text("Έλεγξε ημερομηνία, λογαριασμό και διαθέσιμο ποσό επιστροφής.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                } },
                confirmButton = { TextButton(enabled = enabled && valid,onClick = {
                    submit(SharedPurchaseActivityOperation.Repay(fields,edit))
                }) { Text("Αποθήκευση επιστροφής") } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Ακύρωση") } },
            )
        }
        GroupDialog.DELETE_GROUP, GroupDialog.DELETE_REPAYMENT -> {
            val group = dialog == GroupDialog.DELETE_GROUP
            AlertDialog(onDismissRequest = { dialog = null },
                title = { Text(if (group) "Διαγραφή ολόκληρης ομάδας;" else "Διαγραφή επιστροφής;") },
                text = { Text(if (group) "Θα αφαιρεθούν μαζί οι εγγραφές πληρωμής και προσωπικού εξόδου. Δεν ακυρώνεται τραπεζική συναλλαγή."
                    else "Θα αφαιρεθεί μόνο η συγκεκριμένη επιστροφή και θα επανυπολογιστεί το υπόλοιπο της προκαταβολής.") },
                confirmButton = { TextButton(enabled = enabled && (!group || snapshot.repayments.isEmpty()),
                    onClick = { submit(if (group) SharedPurchaseActivityOperation.DeleteGroup else SharedPurchaseActivityOperation.DeleteRepayment) }) {
                    Text("Διαγραφή")
                } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Ακύρωση") } },
            )
        }
        null -> Unit
    }
}

@Composable
private fun SharedTextField(value: String, onChange: (String) -> Unit, label: String, enabled: Boolean, singleLine: Boolean = true) {
    MyFinHubOutlinedField(value = value,onValueChange = onChange,label = label,enabled = enabled,singleLine = singleLine)
}

@Composable
private fun SharedMoneyField(value: String, onChange: (String) -> Unit, label: String, visible: Boolean, enabled: Boolean) {
    MyFinHubOutlinedField(value = value,onValueChange = onChange,label = label,enabled = enabled,
        suffix = { Text("€") },keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation())
}
