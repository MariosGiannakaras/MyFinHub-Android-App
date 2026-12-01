package app.myfinhub.android.designsystem

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

/** Never silently turn a restored edit into a new record when its source is absent or ambiguous. */
@Composable
internal fun UnavailableEditorTargetDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Η εγγραφή δεν είναι πλέον διαθέσιμη") },
        text = { Text("Η εγγραφή άλλαξε ή δεν έχει μοναδική ταυτότητα. Έλεγξε τη λίστα και άνοιξε ξανά την ενέργεια.") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Εντάξει") } },
    )
}
