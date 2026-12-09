package app.myfinhub.android.feature.insights

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import app.myfinhub.android.core.data.CanonicalExpenseAnalysis
import app.myfinhub.android.core.data.CanonicalExpenseClass
import app.myfinhub.android.designsystem.MyFinHubSectionCard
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
internal fun ExpenseAnalysisCard(analysis: CanonicalExpenseAnalysis?, amountsVisible: Boolean) {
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
                            }
                        }
                        if (rows.size > limit) TextButton(onClick = { limit += 12 }) { Text("Περισσότερες κινήσεις") }
                        if (rows.isEmpty()) Text("Δεν υπάρχουν πραγματικές δαπάνες στην περίοδο.")
                    }
                } else Text("Τα στοιχεία κινήσεων αποκρύπτονται μαζί με τα ποσά.",
                    style = MaterialTheme.typography.bodySmall)
                Text("Η ταξινόμηση εμφανίζεται μόνο για ανάγνωση στο Android.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
