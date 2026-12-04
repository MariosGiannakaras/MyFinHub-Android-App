package app.myfinhub.android.feature.receipt

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.utilities.amountVisibilityText
import app.myfinhub.android.feature.utilities.rememberAmountVisibilityPreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ReceiptInboxDialog(
    owner: String,
    store: ReceiptInboxStore,
    activityItems: List<ActivityItem>,
    mayEdit: () -> Boolean,
    mayAssociate: (ReceiptPurchaseAnchor) -> Boolean,
    onDismiss: () -> Unit,
) {
    val amountsVisible = rememberAmountVisibilityPreference()
    val scope = rememberCoroutineScope()
    val liveMayEdit by rememberUpdatedState(mayEdit)
    val liveMayAssociate by rememberUpdatedState(mayAssociate)
    var rows by remember(owner) { mutableStateOf<List<ReceiptInboxDraft>?>(null) }
    var selectedId by remember(owner) { mutableStateOf<String?>(null) }
    var busy by remember(owner) { mutableStateOf(false) }
    var error by remember(owner) { mutableStateOf(false) }
    var reload by remember(owner) { mutableStateOf(0) }
    LaunchedEffect(owner, reload) {
        try {
            val result = withContext(Dispatchers.IO) { store.list(owner) }
            if (liveMayEdit()) rows = result
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { rows = null; error = true }
    }
    val selected = rows?.singleOrNull { it.id == selectedId }
    val candidates = remember(selected, activityItems) {
        selected?.takeIf { it.association == null }?.let { receiptAssociationCandidates(it, activityItems) }.orEmpty()
    }
    var candidate by remember(selected, candidates) { mutableStateOf<ReceiptPurchaseAnchor?>(null) }
    var candidateLimit by remember(selected, candidates) { mutableStateOf(24) }
    var discardConfirmed by remember(selected) { mutableStateOf(false) }
    fun mutate(operation: () -> Boolean) {
        if (busy || !liveMayEdit()) return
        busy = true
        error = false
        scope.launch {
            try {
                val ok = withContext(Dispatchers.IO) { operation() }
                if (liveMayEdit()) {
                    error = !ok
                    candidate = null
                    discardConfirmed = false
                    rows = null
                    reload++
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (liveMayEdit()) error = true }
            finally { busy = false }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Τοπικές αποδείξεις") },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("receipt_inbox"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Μόνο στη συσκευή · χωρίς φωτογραφίες ή αρχικό κείμενο. Η σύνδεση δεν δημιουργεί οικονομική κίνηση.")
                if (error) {
                    Text("Δεν ολοκληρώθηκε η τοπική ενέργεια. Έλεγξε ξανά τα στοιχεία.",
                        color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("receipt_inbox_error"))
                    TextButton(onClick = { error = false; reload++ }, enabled = !busy) { Text("Ανανέωση") }
                }
                if (rows == null && !error) Text("Φόρτωση…")
                if (rows?.isEmpty() == true) Text("Δεν υπάρχουν αποθηκευμένες αποδείξεις.")
                if (selected == null) {
                    rows.orEmpty().forEach { draft ->
                        TextButton(onClick = { selectedId = draft.id }, enabled = !busy,
                            modifier = Modifier.fillMaxWidth().testTag("receipt_inbox_draft")) {
                            Text("${draft.date} · ${draft.merchant.ifBlank { "Χωρίς περιγραφή" }} · " +
                                amountVisibilityText(receiptAmountText(draft.cents) + " €", amountsVisible) +
                                if (draft.association != null) " · συνδεδεμένη" else " · εκκρεμεί σύνδεση")
                        }
                    }
                } else {
                    TextButton(onClick = { selectedId = null }, enabled = !busy) { Text("Πίσω στις αποδείξεις") }
                    Text("${selected.date} · ${selected.merchant.ifBlank { "Χωρίς περιγραφή" }}")
                    Text(amountVisibilityText(receiptAmountText(selected.cents) + " €", amountsVisible))
                    selected.lines.forEach { line ->
                        Text(line.label + " · " + amountVisibilityText(receiptAmountText(line.cents) + " €", amountsVisible))
                    }
                    HorizontalDivider()
                    val linked = selected.association
                    if (linked != null) {
                        val current = activityItems.singleOrNull { it.id == linked.sourceId }
                        if (current != null && receiptAssociationMatches(linked, activityItems)) {
                            Text("Συνδεδεμένη κίνηση: ${current.rawDate} · ${current.title}",
                                modifier = Modifier.testTag("receipt_inbox_linked"))
                        } else Text("Η συνδεδεμένη κίνηση άλλαξε ή δεν είναι διαθέσιμη. Έλεγξε τη σύνδεση.",
                            color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("receipt_inbox_stale"))
                        TextButton(enabled = !busy, onClick = {
                            mutate { store.unlink(owner, selected, liveMayEdit) }
                        }) { Text("Κατάργηση τοπικής σύνδεσης") }
                    } else {
                        Text("Επίλεξε ήδη καταχωρισμένη αγορά (ίδιο ποσό, ημερομηνία ±3 ημέρες).")
                        if (candidates.isEmpty()) Text("Δεν βρέθηκε μοναδικά αναγνωρίσιμη αγορά. Η απόδειξη παραμένει στα εισερχόμενα.")
                        candidates.take(candidateLimit).forEach { (anchor, item) ->
                            TextButton(
                                enabled = !busy, onClick = { candidate = anchor },
                                modifier = Modifier.fillMaxWidth().testTag("receipt_inbox_candidate"),
                            ) {
                                Text((if (candidate == anchor) "Επιλεγμένη · " else "") +
                                    "${item.rawDate} · ${item.title} · ${item.accountLabel} · ${item.typeLabel}")
                            }
                        }
                        if (candidates.size > candidateLimit) TextButton(
                            enabled = !busy, onClick = { candidateLimit += 24 },
                        ) { Text("Περισσότερες αγορές") }
                        TextButton(
                            enabled = !busy && candidate != null && candidates.any { it.first == candidate },
                            onClick = {
                                val anchor = candidate ?: return@TextButton
                                mutate { store.associate(owner, selected, anchor) {
                                    liveMayEdit() && liveMayAssociate(anchor)
                                } }
                            },
                            modifier = Modifier.testTag("receipt_inbox_link"),
                        ) { Text("Επιβεβαίωση σύνδεσης χωρίς νέα κίνηση") }
                    }
                    ReceiptReviewConfirmationRow(
                        label = "Διαγραφή μόνο της τοπικής απόδειξης",
                        checked = discardConfirmed, onCheckedChange = { discardConfirmed = it },
                        enabled = !busy,
                        modifier = Modifier.testTag("receipt_inbox_discard_review"),
                    )
                    TextButton(
                        enabled = !busy && discardConfirmed,
                        onClick = { mutate { store.discard(owner, selected, liveMayEdit) } },
                        modifier = Modifier.testTag("receipt_inbox_discard"),
                    ) { Text("Διαγραφή από τη συσκευή") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Κλείσιμο") } },
    )
}
