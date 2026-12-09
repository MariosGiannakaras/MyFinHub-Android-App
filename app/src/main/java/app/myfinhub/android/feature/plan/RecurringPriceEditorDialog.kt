package app.myfinhub.android.feature.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import app.myfinhub.android.core.data.RecurringPriceChangeDraft
import app.myfinhub.android.core.data.canonicalRecurringPriceAt
import app.myfinhub.android.core.data.recordCanonicalRecurringPrice
import app.myfinhub.android.core.data.sameExpenseSnapshot
import app.myfinhub.android.core.data.strictRecurringDate
import app.myfinhub.android.core.data.toCanonicalRecurring
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubOutlinedField
import app.myfinhub.android.designsystem.MyFinHubSpacing
import app.myfinhub.android.feature.quickentry.DateEntryField
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import java.util.Locale

private fun priceFieldText(amount: Double?): String =
    amount?.takeIf { it.isFinite() && it > 0.0 }
        ?.let { String.format(Locale.forLanguageTag("el-GR"), "%.2f", it) }.orEmpty()

/** Review a single effective-date observation. Changing the selected date
 * deliberately loads that date's expected price, not the latest future one. */
@Composable
internal fun RecurringPriceEditorDialog(
    item: RecurringManageItem,
    amountsVisible: Boolean,
    onDismiss: () -> Unit,
    onSave: (RecurringPriceEditRequest) -> Unit,
) {
    val source = item.priceEditSource ?: return
    val canonical = remember(source) { source.row.toCanonicalRecurring() } ?: return
    val asOf = item.priceReviewAsOf
    val initial = remember(source, asOf) {
        strictRecurringDate(asOf)?.let { canonical.canonicalRecurringPriceAt(it) }
    }
    var effectiveDate by remember(source, asOf) { mutableStateOf(asOf) }
    var amountText by remember(source, asOf) { mutableStateOf(priceFieldText(initial?.amount)) }
    var mode by remember(source, asOf) {
        mutableStateOf(if (initial?.confidence == "estimated") "variable" else "fixed")
    }
    var minText by remember(source, asOf) { mutableStateOf(priceFieldText(initial?.min)) }
    var maxText by remember(source, asOf) { mutableStateOf(priceFieldText(initial?.max)) }
    fun selectDate(value: String) {
        if (value == effectiveDate) return
        val price = strictRecurringDate(value)?.let { canonical.canonicalRecurringPriceAt(it) }
        effectiveDate = value
        amountText = priceFieldText(price?.amount)
        mode = if (price?.confidence == "estimated") "variable" else "fixed"
        minText = priceFieldText(price?.min)
        maxText = priceFieldText(price?.max)
    }
    val amount = amountText.toCurrencyCentsOrNull()?.takeIf { it in 1L..100_000_000_000L }
    val low = minText.toCurrencyCentsOrNull()?.takeIf { it in 1L..100_000_000_000L }
    val high = maxText.toCurrencyCentsOrNull()?.takeIf { it in 1L..100_000_000_000L }
    val rangeValid = mode != "variable" || (minText.isBlank() && maxText.isBlank()) ||
        (low != null && high != null && amount != null && low <= amount && amount <= high)
    val draft = if (amount != null && rangeValid && strictRecurringDate(effectiveDate) != null)
        RecurringPriceChangeDraft(effectiveDate, asOf, amount / 100.0, mode,
            if (mode == "variable") low?.div(100.0) else null,
            if (mode == "variable") high?.div(100.0) else null) else null
    val result = draft?.let { runCatching { recordCanonicalRecurringPrice(source.row,it) }.getOrNull() }
    val changed = result != null && !sameExpenseSnapshot(source.row,result)
    val correction = item.datedPricePoints.any { it.effectiveDateIso == effectiveDate }
    val mask = if (amountsVisible) VisualTransformation.None else PasswordVisualTransformation()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Αλλαγή τιμής παγίου") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.sm),
            ) {
                Text(item.title, style = MaterialTheme.typography.titleSmall)
                Text("Η τιμή αφορά τις υποχρεώσεις από την επιλεγμένη ημερομηνία. Δεν καταχωρίζεται πληρωμή.",
                    style = MaterialTheme.typography.bodySmall)
                DateEntryField(effectiveDate, ::selectDate, "Ημερομηνία ισχύος",
                    errorMessage = if (strictRecurringDate(effectiveDate) == null) "Επίλεξε έγκυρη ημερομηνία." else null,
                    modifier = Modifier.testTag("recurring_price_date"))
                Text(if (correction) "Διόρθωση της καταγεγραμμένης τιμής για αυτή την ημερομηνία."
                    else "Νέα παρατήρηση τιμής. Οι υπόλοιπες καταγεγραμμένες τιμές διατηρούνται.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilterChip(selected = mode == "fixed", onClick = {
                    mode = "fixed"; minText = ""; maxText = ""
                }, label = { Text("Σταθερό ποσό") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget))
                FilterChip(selected = mode == "variable", onClick = { mode = "variable" },
                    label = { Text("Μεταβλητή εκτίμηση") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                        .testTag("recurring_price_variable"))
                MyFinHubOutlinedField(amountText, { amountText = it },
                    label = if (mode == "variable") "Εκτιμώμενο ποσό" else "Ποσό",
                    errorMessage = if (amount == null) "Συμπλήρωσε θετικό ποσό με έως δύο δεκαδικά." else null,
                    suffix = { Text("€") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    visualTransformation = mask, modifier = Modifier.testTag("recurring_price_amount"))
                if (mode == "variable") {
                    MyFinHubOutlinedField(minText, { minText = it }, label = "Ελάχιστο (προαιρετικό)",
                        suffix = { Text("€") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        visualTransformation = mask, modifier = Modifier.testTag("recurring_price_min"))
                    MyFinHubOutlinedField(maxText, { maxText = it }, label = "Μέγιστο (προαιρετικό)",
                        suffix = { Text("€") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        visualTransformation = mask, modifier = Modifier.testTag("recurring_price_max"))
                    if (!rangeValid) Text("Συμπλήρωσε και τα δύο όρια με την εκτίμηση ανάμεσά τους.",
                        color = MaterialTheme.colorScheme.error)
                }
                if (draft != null && result == null) Text("Η τιμή δεν μπορεί να ενσωματωθεί με ασφάλεια στο ιστορικό.",
                    color = MaterialTheme.colorScheme.error)
                else if (draft != null && !changed) Text("Δεν υπάρχει αλλαγή τιμής.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = changed && draft != null, onClick = {
                if (changed && draft != null) onSave(RecurringPriceEditRequest(item.id,source,draft))
            }, modifier = Modifier.testTag("recurring_price_save")
                .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)) { Text("Αποθήκευση τιμής") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Ακύρωση") } },
    )
}
