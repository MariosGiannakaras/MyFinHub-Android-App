package app.myfinhub.android.feature.plan

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubSpacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private fun historyDateLabel(value: String): String =
    runCatching { LocalDate.parse(value).format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) }
        .getOrDefault(value)

/** One payment, independent cash and due dates, privacy-safe amount. The
 * entire row opens the existing native Activity detail; no write on tap. */
@Composable
internal fun RecurringLinkedPaymentRow(
    payment: RecurringActualPaymentRow,
    amountsVisible: Boolean,
    tag: String,
    onOpen: (() -> Unit)?,
) {
    val actionModifier = if (onOpen == null) Modifier else Modifier.clickable(
        role = Role.Button, onClickLabel = "Λεπτομέρειες κίνησης", onClick = onOpen,
    )
    Column(
        modifier = Modifier.fillMaxWidth().then(actionModifier)
            .heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
            .padding(vertical = MyFinHubSpacing.xs).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Πληρωμή: " + historyDateLabel(payment.dateIso),
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(recurringManagementMoney(payment.amount, amountsVisible),
                style = MaterialTheme.typography.bodyMedium)
        }
        payment.cycleDueDateIso?.let { due ->
            val settlement = when (payment.cycleSettled) {
                true -> "Εξόφληση"
                false -> "Μερική πληρωμή"
                null -> "Άγνωστη εξόφληση"
            }
            Text("Κύκλος: " + historyDateLabel(due) + " · " + settlement,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (payment.legacyTransactionId != null) {
            Text("Ιστορική κατανομή", style = MaterialTheme.typography.bodySmall)
        }
        if (onOpen != null) Text("Λεπτομέρειες κίνησης ›",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}

/** Dated estimates are not cash events. Show only a completely validated
 * schedule, including future prices, with bounded expansion and amount privacy. */
@Composable
internal fun RecurringDatedPriceHistory(item: RecurringManageItem, amountsVisible: Boolean) {
    if (!item.hasDatedPriceHistory) return
    var count by rememberSaveable(item.id) { mutableIntStateOf(3) }
    Column(verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs)) {
        Text("Ιστορικό τιμών", style = MaterialTheme.typography.titleSmall)
        if (item.datedPricePoints.isEmpty()) {
            Text("Μη έγκυρο ιστορικό τιμών · απαιτείται έλεγχος.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        } else {
            Text("Από ημερομηνία ισχύος · όχι πραγματική χρέωση",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            item.datedPricePoints.takeLast(count).asReversed().forEach { point ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Από " + historyDateLabel(point.effectiveDateIso) + " · " +
                        recurringManagementMoney(point.amount, amountsVisible),
                        style = MaterialTheme.typography.bodyMedium)
                    Text(if (point.estimated) "Εκτίμηση" else "Σταθερό ποσό",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (point.estimateMin != null && point.estimateMax != null) {
                        Text(recurringManagementMoney(point.estimateMin, amountsVisible) + " – " +
                            recurringManagementMoney(point.estimateMax, amountsVisible),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (count < item.datedPricePoints.size) TextButton(
                onClick = { count += 10 },
                modifier = Modifier.fillMaxWidth().heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget),
            ) { Text("Παλαιότερες τιμές (" + (item.datedPricePoints.size - count) + ")") }
        }
    }
}
