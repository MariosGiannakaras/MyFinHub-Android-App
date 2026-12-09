package app.myfinhub.android.feature.money

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import app.myfinhub.android.core.data.CanonicalFinancialPosition
import app.myfinhub.android.designsystem.MyFinHubSectionCard
import app.myfinhub.android.designsystem.MyFinHubSpacing
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun financialPositionAmount(value: Double?, visible: Boolean): String =
    if (!visible) "•••••• €" else if (value == null || !value.isFinite()) "Μη διαθέσιμο"
    else NumberFormat.getCurrencyInstance(Locale.forLanguageTag("el-GR")).format(value)

internal fun financialPositionHeadline(position: CanonicalFinancialPosition): String = when {
    position.amounts == null -> "Καθαρή περιουσία · μη διαθέσιμη"
    position.complete -> "Καθαρή περιουσία"
    else -> "Καθαρή περιουσία · γνωστό μέρος"
}

/** Shared native presentation; each consumer supplies its own canonical date. */
@Composable
internal fun FinancialPositionCard(position: CanonicalFinancialPosition, amountsVisible: Boolean) {
    val totals = position.amounts
    MyFinHubSectionCard(modifier = Modifier.fillMaxWidth().testTag("financial_position")) {
        Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm)) {
            Text("Περιουσία και ρευστότητα", style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold)
            val date = runCatching { LocalDate.parse(position.asOf).format(
                DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("el-GR")))
            }.getOrDefault("Μη διαθέσιμη ημερομηνία")
            Text(date, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            FinancialPositionValue(financialPositionHeadline(position), totals?.knownSubtotal,
                amountsVisible, "net_worth")
            if (totals != null) {
                FinancialPositionValue("Διαθέσιμα χρήματα", totals.available, amountsVisible, "available")
                FinancialPositionValue("Περιουσιακά στοιχεία", totals.assets, amountsVisible, "assets")
                FinancialPositionValue("Θετικά υπόλοιπα λογαριασμών", totals.cashAssets, amountsVisible, "cash_assets")
                FinancialPositionValue("Απαιτήσεις", totals.receivables, amountsVisible, "receivables")
                FinancialPositionValue(if (position.complete) "Υποχρεώσεις" else "Γνωστές υποχρεώσεις",
                    totals.knownLiabilities, amountsVisible, "liabilities")
                FinancialPositionValue("Πιστωτικό χρέος", totals.creditDebt, amountsVisible, "credit")
                FinancialPositionValue("Αρνητικά υπόλοιπα", totals.negativeBalances, amountsVisible, "negative")
                FinancialPositionValue("Τεκμηριωμένο κεφάλαιο δανείων", totals.externalPrincipal,
                    amountsVisible, "principal")
            }
            if (!position.complete) {
                Text(
                    when {
                        totals == null -> "Τα διαθέσιμα στοιχεία δεν επιτρέπουν έγκυρο υπολογισμό."
                        else -> "Δεν αποτελεί πλήρη αποτίμηση. " +
                            (if (position.unknownLoanIds.isNotEmpty()) "Υπάρχουν δάνεια χωρίς τεκμηριωμένο υπόλοιπο κεφαλαίου. " else "") +
                            (if (position.uncertainCredit) "Χρειάζεται επιβεβαίωση πιστωτικών υπολοίπων ή ταυτότητας. " else "")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("financial_position_incomplete"),
                )
            }
            Text("Τα μελλοντικά έξοδα τόκων και τα εσωτερικά δάνεια δεν προστίθενται στο χρέος.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FinancialPositionValue(title: String, value: Double?, visible: Boolean, tag: String) {
    Column(modifier = Modifier.fillMaxWidth().testTag("financial_position_" + tag),
        verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs)) {
        Text(title, style = MaterialTheme.typography.bodyMedium)
        Text(financialPositionAmount(value, visible), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
    }
}
