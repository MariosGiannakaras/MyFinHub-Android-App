package app.myfinhub.android.feature.insights

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.myfinhub.android.core.data.CanonicalExpenseAnalysis
import app.myfinhub.android.core.data.CanonicalExpenseClass
import app.myfinhub.android.core.data.CanonicalExpenseCategoryChoice
import app.myfinhub.android.core.data.CanonicalClassifiedAllocation
import app.myfinhub.android.core.data.ExpenseAnalysisEditRequest
import app.myfinhub.android.designsystem.MyFinHubSectionCard
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubSpacing
import app.myfinhub.android.feature.money.financialPositionAmount
import java.text.NumberFormat
import java.util.Locale

private fun CanonicalExpenseClass.label() = when (this) {
    CanonicalExpenseClass.NEEDS -> "Ανάγκες"
    CanonicalExpenseClass.WANTS -> "Επιθυμίες"
    CanonicalExpenseClass.UNCLASSIFIED -> "Χωρίς ταξινόμηση"
}

@Composable
internal fun ExpenseAnalysisCard(
    analysis: CanonicalExpenseAnalysis?,
    amountsVisible: Boolean,
    onEdit: ((ExpenseAnalysisEditRequest) -> Unit)? = null,
    mutationBlocked: Boolean = false,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var limit by rememberSaveable { mutableStateOf(12) }
    fun amount(value: Double) = financialPositionAmount(value, amountsVisible)
    fun ratio(value: Double?): String = when {
        !amountsVisible -> "•••%"
        value == null -> "Χωρίς θετικά έσοδα"
        else -> NumberFormat.getPercentInstance(Locale.forLanguageTag("el-GR")).apply {
            maximumFractionDigits = 1
        }.format(value) + " των εσόδων"
    }
    MyFinHubSectionCard(modifier = Modifier.fillMaxWidth().testTag("expense_analysis")) {
        Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm)) {
            Text("Ανάγκες και επιθυμίες", style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold)
            Text("Πραγματικά έξοδα της περιόδου μετά τις επιστροφές, χωρίς προβλέψεις ή υποχρεωτικούς στόχους.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (analysis == null) {
                Text("Η ανάλυση δεν είναι διαθέσιμη για τα τρέχοντα στοιχεία.")
            } else {
                analysis.rows.forEach { row ->
                    Column(modifier = Modifier.fillMaxWidth().testTag("expense_class_" + row.classification.wire)) {
                        Text(row.classification.label(), style = MaterialTheme.typography.bodyMedium)
                        Text(amount(row.amount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(ratio(row.incomeRatio), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text("Αποταμίευση · χωριστή ροή", style = MaterialTheme.typography.bodyMedium)
                Text(amount(analysis.saving), style = MaterialTheme.typography.titleMedium)
                Text(ratio(analysis.savingRatio), style = MaterialTheme.typography.bodySmall)
                Text("Καθαρές δαπάνες: " + amount(analysis.netExpense), style = MaterialTheme.typography.bodyMedium)
                Text("Οι επιστροφές χωρίς ρητή ταξινόμηση παραμένουν στο μη ταξινομημένο μέρος, ακόμη και αν γίνει αρνητικό.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (amountsVisible) {
                    val editor = onEdit.takeIf { analysis.editingSupported }
                    if (editor != null) {
                        ExpenseCategoryDefaults(analysis.categoryChoices, mutationBlocked, editor)
                    }
                    TextButton(onClick = { expanded = !expanded; if (!expanded) limit = 12 },
                        modifier = Modifier.testTag("expense_analysis_details")) {
                        Text(if (expanded) "Απόκρυψη κινήσεων" else "Προβολή ταξινομημένων κινήσεων")
                    }
                    if (expanded) {
                        val rows = analysis.allocations.sortedWith(compareByDescending<app.myfinhub.android.core.data.CanonicalClassifiedAllocation> { it.date }
                            .thenBy { it.sourceId }.thenBy { it.partId.orEmpty() })
                        for (row in rows.take(limit)) {
                            Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
                                Text(listOfNotNull(row.category, row.subcategory).joinToString(" › "),
                                    fontWeight = FontWeight.SemiBold)
                                Text(row.date + " · " + amount(row.amount) + " · " + row.classification.label(),
                                    style = MaterialTheme.typography.bodySmall)
                                val note = listOfNotNull(row.partLabel?.takeIf(String::isNotBlank),
                                    row.note.takeIf(String::isNotBlank)).joinToString(" · ")
                                if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall)
                                if (editor != null) AllocationClassificationEditor(
                                    row, analysis.month, analysis.asOf, mutationBlocked, editor,
                                )
                            }
                        }
                        if (rows.size > limit) TextButton(onClick = { limit += 12 }) { Text("Περισσότερες κινήσεις") }
                        if (rows.isEmpty()) Text("Δεν υπάρχουν πραγματικές δαπάνες στην περίοδο.")
                    }
                } else Text("Τα στοιχεία κινήσεων αποκρύπτονται μαζί με τα ποσά.",
                    style = MaterialTheme.typography.bodySmall)
                if (onEdit == null || !analysis.editingSupported) {
                    Text("Η ταξινόμηση εμφανίζεται μόνο για ανάγνωση στο Android.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (mutationBlocked) {
                    Text("Ολοκλήρωσε τον συγχρονισμό ή τον έλεγχο της εκκρεμούς αλλαγής πριν επεξεργαστείς την ταξινόμηση.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun CanonicalExpenseClass?.explicitLabel() = this?.label() ?: "Αυτόματη ταξινόμηση"

/** Draft is local to the visible privacy scope. It is not saved in a Bundle,
 * retained after hiding amounts, or automatically submitted on recomposition. */
@Composable
private fun ExpenseCategoryDefaults(
    categories: List<CanonicalExpenseCategoryChoice>,
    blocked: Boolean,
    onEdit: (ExpenseAnalysisEditRequest) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var limit by remember(query) { mutableStateOf(12) }
    var selected by remember { mutableStateOf<CanonicalExpenseCategoryChoice?>(null) }
    var invalidated by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded; selected = null; query = "" },
        modifier = Modifier.testTag("expense_category_defaults")) {
        Text(if (expanded) "Απόκρυψη προεπιλογών" else "Προεπιλογές κατηγοριών")
    }
    if (expanded) {
        Text("Οι προεπιλογές επηρεάζουν μόνο την ανάλυση πραγματικών εξόδων.")
        OutlinedTextField(value = query, onValueChange = { query = it.take(120) },
            label = { Text("Αναζήτηση κατηγορίας") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("expense_category_search"))
        val matches = remember(categories,query) {
            categories.filter { it.label.contains(query.trim(),ignoreCase = true) }
        }
        matches.take(limit).forEach { category ->
            TextButton(onClick = { selected = category }, enabled = !blocked,
                modifier = Modifier.fillMaxWidth().testTag("expense_category_" + category.identityId)) {
                Column(Modifier.fillMaxWidth()) {
                    Text(category.label)
                    Text(category.explicit?.label() ?: "Χωρίς προεπιλογή", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (matches.isEmpty()) Text("Δεν βρέθηκαν κατηγορίες με σταθερή ταυτότητα.")
        if (matches.size > limit) TextButton(onClick = { limit += 12 }) { Text("Περισσότερες κατηγορίες") }
    }
    selected?.let { captured ->
        val current = categories.singleOrNull { it.identityId == captured.identityId }
        if (current == captured && !blocked) {
            ClassificationChoiceDialog(captured.label, captured.explicit, "Χωρίς προεπιλογή",
                "Η αλλαγή ισχύει μόνο στην αναλυτική προβολή.", { selected = null }) { choice ->
                selected = null
                onEdit(ExpenseAnalysisEditRequest.Category(captured,choice))
            }
        } else {
            // Once the captured source becomes unavailable, recovering the old
            // values or reconnecting must never resurrect the previous draft.
            LaunchedEffect(captured) {
                selected = null
                invalidated = true
            }
        }
    }
    if (invalidated) AlertDialog(onDismissRequest = { invalidated = false },
        title = { Text("Η ταξινόμηση άλλαξε") },
        text = { Text("Άνοιξε ξανά την κατηγορία για να επιβεβαιώσεις την αλλαγή.") },
        confirmButton = { TextButton(onClick = { invalidated = false }) { Text("Κλείσιμο") } })
}

@Composable
private fun AllocationClassificationEditor(
    row: CanonicalClassifiedAllocation,
    month: String,
    asOf: String,
    blocked: Boolean,
    onEdit: (ExpenseAnalysisEditRequest) -> Unit,
) {
    var captured by remember(row.sourceId,row.partId,month,asOf) { mutableStateOf<CanonicalClassifiedAllocation?>(null) }
    var invalidated by remember(row.sourceId,row.partId,month,asOf) { mutableStateOf(false) }
    TextButton(onClick = { captured = row }, enabled = row.editable && !blocked,
        modifier = Modifier.testTag("expense_allocation_edit")) {
        Text(if (row.editable) "Ταξινόμηση: " + row.explicit.explicitLabel()
            else "Μη διαθέσιμη επεξεργασία")
    }
    captured?.let { reviewed ->
        if (reviewed == row && !blocked && row.editable) {
            ClassificationChoiceDialog(
                listOfNotNull(row.category,row.subcategory).joinToString(" › "),
                reviewed.explicit,
                if (row.amount < 0) "Χωρίς ρητή ταξινόμηση" else "Αυτόματη (μόνο προεπιλογή)",
                if (row.amount < 0) "Χωρίς ρητή επιλογή, η επιστροφή παραμένει μη ταξινομημένη. Επίλεξε τάξη μόνο εάν γνωρίζεις την αρχική δαπάνη."
                else "Η αλλαγή αφορά μόνο αυτή την κίνηση ή το επιλεγμένο μέρος.",
                { captured = null },
            ) { choice ->
                captured = null
                onEdit(ExpenseAnalysisEditRequest.Allocation(month,asOf,reviewed,choice))
            }
        } else {
            LaunchedEffect(reviewed) {
                captured = null
                invalidated = true
            }
        }
    }
    if (invalidated) AlertDialog(onDismissRequest = { invalidated = false },
        title = { Text("Η κίνηση άλλαξε") },
        text = { Text("Άνοιξε ξανά την κίνηση για να επιβεβαιώσεις την ταξινόμηση.") },
        confirmButton = { TextButton(onClick = { invalidated = false }) { Text("Κλείσιμο") } })
}

/** Shared actual editor, including official synthetic screenshot fixtures. */
@Composable
internal fun ClassificationChoiceDialog(
    title: String,
    previous: CanonicalExpenseClass?,
    clearLabel: String,
    explanation: String,
    onDismiss: () -> Unit,
    onSave: (CanonicalExpenseClass?) -> Unit,
) {
    var choice by remember(previous) { mutableStateOf(previous) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
                Text(explanation)
                (listOf<CanonicalExpenseClass?>(null) + CanonicalExpenseClass.entries).forEach { option ->
                    androidx.compose.material3.FilterChip(
                        selected = choice == option,
                        onClick = { choice = option },
                        label = { Text(option?.label() ?: clearLabel) },
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                            .testTag("expense_choice_" + (option?.wire ?: "inherit")),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(choice) }, enabled = choice != previous,
                modifier = Modifier.testTag("expense_choice_confirm")) { Text("Αποθήκευση") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Ακύρωση") } },
    )
}
