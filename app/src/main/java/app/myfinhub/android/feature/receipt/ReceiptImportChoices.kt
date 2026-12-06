package app.myfinhub.android.feature.receipt

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.myfinhub.android.designsystem.MyFinHubIcons
import app.myfinhub.android.designsystem.MyFinHubSettingsLinkRow
import app.myfinhub.android.designsystem.MyFinHubSpacing

/** Actual chooser content, shared by the production dialog and synthetic previews. */
@Composable
internal fun ReceiptImportChoices(
    onScanQr: () -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onBankInbox: () -> Unit,
    onAliases: () -> Unit,
    onReceiptInbox: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(MyFinHubSpacing.xxs),
    ) {
        Text(
            "Η αναγνώριση γίνεται στη συσκευή. Ελέγχεις τα στοιχεία πριν τα καταχωρίσεις.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text("Απόδειξη", style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() })
        MyFinHubSettingsLinkRow(
            label = "Σάρωση QR Code",
            leadingIcon = MyFinHubIcons.QrCode,
            supporting = "Κωδικός QR της απόδειξης",
            onClick = onScanQr,
            modifier = Modifier.testTag("receipt_scan_qr"),
        )
        MyFinHubSettingsLinkRow(
            label = "Φωτογράφιση απόδειξης",
            leadingIcon = MyFinHubIcons.Camera,
            supporting = "Κατάστημα και είδη με την κάμερα",
            onClick = onCamera,
            modifier = Modifier.testTag("receipt_camera"),
        )
        MyFinHubSettingsLinkRow(
            label = "Επιλογή φωτογραφίας",
            leadingIcon = MyFinHubIcons.Photo,
            supporting = "Από τις φωτογραφίες της συσκευής",
            onClick = onGallery,
            modifier = Modifier.testTag("receipt_gallery"),
        )
        if (onReceiptInbox != null) MyFinHubSettingsLinkRow(
            label = "Τοπικές αποδείξεις",
            leadingIcon = MyFinHubIcons.Photo,
            supporting = "Αποθηκευμένες αποδείξεις και σύνδεση με υπάρχουσα αγορά",
            onClick = onReceiptInbox,
            modifier = Modifier.testTag("receipt_open_inbox"),
        )
        HorizontalDivider()
        Text("Τραπεζικά SMS", style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() })
        MyFinHubSettingsLinkRow(
            label = "Εισερχόμενα τραπεζικά SMS",
            leadingIcon = MyFinHubIcons.Message,
            supporting = "Έλεγχος ή εισαγωγή τραπεζικής ειδοποίησης",
            onClick = onBankInbox,
            modifier = Modifier.testTag("bank_sms_inbox"),
        )
        MyFinHubSettingsLinkRow(
            label = "Τοπικά ονόματα εμπόρων",
            leadingIcon = MyFinHubIcons.Tag,
            supporting = "Διαχείριση ονομασιών στις ειδοποιήσεις",
            onClick = onAliases,
            modifier = Modifier.testTag("bank_alert_aliases"),
        )
    }
}
