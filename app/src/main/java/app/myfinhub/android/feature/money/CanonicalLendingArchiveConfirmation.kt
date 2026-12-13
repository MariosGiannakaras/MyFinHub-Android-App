package app.myfinhub.android.feature.money

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.myfinhub.android.designsystem.MyFinHubDesignMetrics
import app.myfinhub.android.designsystem.MyFinHubSpacing

/** In-place review: works in the compact list and remains readable at large font sizes. */
@Composable
internal fun CanonicalLendingArchiveConfirmation(
    person: String,
    archiving: Boolean,
    enabled: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("lending_archive_review"),
        verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xs),
    ) {
        Text(
            if (archiving) "Αρχειοθέτηση: $person" else "Επαναφορά: $person",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            if (archiving) "Το πρόσωπο θα εμφανίζεται στο αρχείο. Οι απαιτήσεις, τα προγράμματα και το ιστορικό παραμένουν."
            else "Το πρόσωπο θα εμφανίζεται ξανά στην ενεργή λίστα. Τα οικονομικά στοιχεία δεν αλλάζουν.",
            style = MaterialTheme.typography.bodyMedium,
        )
        FilledTonalButton(
            onClick = onConfirm,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                .testTag("lending_archive_confirm"),
        ) { Text(if (archiving) "Αρχειοθέτηση" else "Επαναφορά") }
        TextButton(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth().heightIn(min = MyFinHubDesignMetrics.minimumTouchTarget)
                .testTag("lending_archive_cancel"),
        ) { Text("Ακύρωση") }
    }
}
