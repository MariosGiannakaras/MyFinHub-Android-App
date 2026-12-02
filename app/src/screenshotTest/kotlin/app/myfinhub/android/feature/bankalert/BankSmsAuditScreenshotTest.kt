package app.myfinhub.android.feature.bankalert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.receipt.ReceiptReviewConfirmationRow
import com.android.tools.screenshot.PreviewTest

/**
 * Render real inbox/review components at a constrained dialog-content width.
 * These are synthetic component fixtures, not a capture of any SecureOn window.
 */
@PreviewTest
@Preview(name = "bank_sms_permission_controls_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun BankSmsPermissionControlsLightScreenshot() {
    BankSmsAuditFixture(darkTheme = false) {
        Text("Εισερχόμενα τραπεζικά SMS", style = MaterialTheme.typography.headlineSmall)
        val state = bankSmsPermissionUi(true, true, true, false, true, false)
        BankSmsCapturePermissionControls(state, true, true, {}, {}, {})
        Text("Η άδεια ανάγνωσης δεν έχει δοθεί. Η αυτόματη λήψη είναι ανεξάρτητη.")
        BankSmsReadPermissionSettings(state, true, {})
    }
}

@PreviewTest
@Preview(name = "bank_sms_pending_rows_dark_large_font", widthDp = 412, heightDp = 915,
    fontScale = 1.5f, showBackground = true)
@Composable
fun BankSmsPendingRowsDarkLargeFontScreenshot() {
    BankSmsAuditFixture(darkTheme = true) {
        Text("Εισερχόμενα τραπεζικά SMS", style = MaterialTheme.typography.headlineSmall)
        val pending = PendingBankSms("00000000-0000-0000-0000-000000000001", "CREDIT_PURCHASE",
            1743, "2026-11-26", "14:35", "SYNTHETIC STORE", "9012", "GR")
        BankSmsInboxPendingRow(pending, "Συνθετικό κατάστημα", false, false, false, true, {}, {})
        BankSmsInboxPendingRow(pending.copy(id = "00000000-0000-0000-0000-000000000002"),
            "Δεύτερη δοκιμαστική κίνηση", false, false, true, false, {}, {})
        BankSmsInboxPendingRow(pending.copy(id = "00000000-0000-0000-0000-000000000003"),
            "Τρίτη δοκιμαστική κίνηση", false, true, false, false, {}, {})
    }
}

@PreviewTest
@Preview(name = "receipt_confirmation_rows_large_font", widthDp = 412, heightDp = 915,
    fontScale = 1.5f, showBackground = true)
@Composable
fun ReceiptConfirmationRowsLargeFontScreenshot() {
    BankSmsAuditFixture(darkTheme = false) {
        Text("Έλεγχος τραπεζικής ειδοποίησης", style = MaterialTheme.typography.headlineSmall)
        ReceiptReviewConfirmationRow("Επιβεβαιώνω ότι ολοκληρώθηκε με πιστωτική κάρτα", false, {})
        ReceiptReviewConfirmationRow("Επιβεβαιώνω ότι πρόκειται για νέα κίνηση", true, {})
        ReceiptReviewConfirmationRow("Το ποσό που εισάγω είναι σε ευρώ", false, {})
        ReceiptReviewConfirmationRow("Πρόταση από προηγούμενες κινήσεις: Μετακίνηση / Καύσιμα", true, {})
    }
}

@Composable
private fun BankSmsAuditFixture(darkTheme: Boolean, content: @Composable () -> Unit) {
    MyFinHubTheme(darkTheme = darkTheme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(contentAlignment = Alignment.Center) {
                Surface(
                    modifier = Modifier.width(328.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                        Column(
                            modifier = Modifier.padding(24.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) { content() }
                    }
                }
            }
        }
    }
}

/** The actual secure inbox shell content, rendered with synthetic records only. */
@PreviewTest
@Preview(name = "bank_sms_inbox_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun BankSmsInboxLightScreenshot() = BankSmsInboxScreenshotFixture(false)

@PreviewTest
@Preview(name = "bank_sms_inbox_dark_large_font", widthDp = 412, heightDp = 915,
    fontScale = 1.5f, showBackground = true)
@Composable
fun BankSmsInboxDarkLargeFontScreenshot() = BankSmsInboxScreenshotFixture(true)

@Composable
private fun BankSmsInboxScreenshotFixture(darkTheme: Boolean) {
    MyFinHubTheme(darkTheme = darkTheme) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            BankSmsInboxFrame(2, true, {}, {}, true) {
                Text("Η αυτόματη λήψη και οι ειδοποιήσεις είναι ενεργές.")
                val pending = PendingBankSms("00000000-0000-0000-0000-000000000001", "CREDIT_PURCHASE",
                    1743, "2026-11-26", "14:35", "SYNTHETIC STORE", "9012", "GR")
                BankSmsInboxPendingRow(pending, "Συνθετικό κατάστημα", true, false, false, true, {}, {})
                BankSmsInboxPendingRow(pending.copy(id = "00000000-0000-0000-0000-000000000002"),
                    "Δεύτερη κίνηση", true, false, true, false, {}, {})
            }
        }
    }
}
