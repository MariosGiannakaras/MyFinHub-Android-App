package app.myfinhub.android.feature.money

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.myfinhub.android.designsystem.MyFinHubTheme
import com.android.tools.screenshot.PreviewTest
import kotlinx.serialization.json.jsonObject

private val canonicalMoneyPreviewCard = MoneyCard(
    id = "card-credit",
    nickname = "Κύρια πιστωτική",
    last4 = "1881",
    kind = "Πιστωτική",
    currentBalance = 420.0,
    limit = 2_000.0,
    vaultState = VaultState.AVAILABLE,
    network = "VISA",
    bankId = "piraeus",
    canonicalKind = "credit",
)

private fun canonicalMoneyScreenshotState() = MoneyUiState(
    accounts = listOf(
        MoneyAccount("piraeus-payroll", "Πειραιώς Μισθοδοσίας", 1_155.0, "Τράπεζα", "Τράπεζα Πειραιώς"),
        MoneyAccount("piraeus-savings", "Πειραιώς Αποταμίευση", 540.0, "Αποταμίευση", "Τράπεζα Πειραιώς"),
    ),
    cards = listOf(canonicalMoneyPreviewCard),
    savingsCurrent = 540.0,
    loanOutstanding = 4_240.0,
    lendingReceivable = 310.0,
)

@PreviewTest
@Preview(
    name = "canonical_money_compact_light",
    widthDp = 412,
    heightDp = 915,
    showBackground = true,
)
@Composable
fun CanonicalMoneyCompactLightScreenshot() {
    CanonicalMoneyScreenshotFixture(darkTheme = false)
}

@PreviewTest
@Preview(
    name = "canonical_money_compact_dark",
    widthDp = 412,
    heightDp = 915,
    showBackground = true,
)
@Composable
fun CanonicalMoneyCompactDarkScreenshot() {
    CanonicalMoneyScreenshotFixture(darkTheme = true)
}

@PreviewTest
@Preview(
    name = "canonical_money_compact_large_font",
    widthDp = 412,
    heightDp = 915,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
fun CanonicalMoneyCompactLargeFontScreenshot() {
    CanonicalMoneyScreenshotFixture(darkTheme = false)
}

@PreviewTest
@Preview(
    name = "canonical_loans_compact_light",
    widthDp = 412,
    heightDp = 915,
    showBackground = true,
)
@Composable
fun CanonicalLoansCompactLightScreenshot() {
    MyFinHubTheme(darkTheme = false) {
        CanonicalLoansScreen(
            state = canonicalMoneyScreenshotState(),
            onBack = {},
        )
    }
}

@PreviewTest
@Preview(
    name = "canonical_savings_large_font",
    widthDp = 412,
    heightDp = 915,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
fun CanonicalSavingsLargeFontScreenshot() {
    MyFinHubTheme(darkTheme = false) {
        CanonicalSavingsScreen(
            state = canonicalMoneyScreenshotState(),
            onBack = {},
        )
    }
}

@PreviewTest
@Preview(
    name = "canonical_card_delete_dialog_light",
    widthDp = 412,
    heightDp = 915,
    showBackground = true,
)
@Composable
fun CanonicalCardDeleteDialogLightScreenshot() {
    MyFinHubTheme(darkTheme = false) {
        CanonicalCardDeleteDialog(
            card = canonicalMoneyPreviewCard,
            onConfirm = {},
            onDismiss = {},
        )
    }
}

@Composable
private fun CanonicalMoneyScreenshotFixture(darkTheme: Boolean) {
    MyFinHubTheme(darkTheme = darkTheme) {
        CanonicalMoneyScreen(
            state = canonicalMoneyScreenshotState(),
            onOpenCard = {},
            onOpenSavings = {},
            onOpenLoans = {},
            onOpenLending = {},
        )
    }
}


@PreviewTest
@Preview(name = "canonical_loan_actual_payment_light", widthDp = 412, heightDp = 915,
    showBackground = true)
@Composable
fun CanonicalLoanActualPaymentLightScreenshot() = LoanActualPaymentFixture(false)

@PreviewTest
@Preview(name = "canonical_loan_actual_payment_dark_large_font", widthDp = 412, heightDp = 915,
    fontScale = 1.5f, showBackground = true)
@Composable
fun CanonicalLoanActualPaymentDarkLargeFontScreenshot() = LoanActualPaymentFixture(true)

@Composable
private fun LoanActualPaymentFixture(darkTheme: Boolean) {
    MyFinHubTheme(darkTheme = darkTheme) {
        CanonicalLoanPaymentDialog(
            loan = LoanItem("demo-loan","Ενδεικτική αγορά","",180.0,100.0,"",300.0,
                remainingInstallments = 2, totalInstallments = 3, defaultAccountId = "demo-source",
                expenseCategory = "Τεχνολογία", expenseSubcategory = "Υπολογιστές"),
            accounts = listOf(
                MoneyAccount("demo-source","Κύριος λογαριασμός",900.0,"Τράπεζα",canonicalKind="bank"),
                MoneyAccount("demo-cash","Μετρητά",100.0,"Μετρητά",canonicalKind="cash"),
            ),
            onDismiss = {}, onConfirm = { _,_,_,_,_ -> }, amountsVisible = true,
            initialDate = "2026-09-04",
        )
    }
}

@PreviewTest
@Preview(name = "explicit_loan_liability_light", widthDp = 412, heightDp = 915,
    showBackground = true)
@Composable
fun ExplicitLoanLiabilityLightScreenshot() = ExplicitLiabilityFixture(false)

@PreviewTest
@Preview(name = "explicit_loan_liability_dark_large_font", widthDp = 412, heightDp = 915,
    fontScale = 1.5f, showBackground = true)
@Composable
fun ExplicitLoanLiabilityDarkLargeFontScreenshot() = ExplicitLiabilityFixture(true)

@Composable
private fun ExplicitLiabilityFixture(darkTheme: Boolean) {
    val document = app.myfinhub.android.core.data.CanonicalFinanceDocument(
        kotlinx.serialization.json.Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"demo-source","kind":"bank"}],"loans":[{"id":"demo-liability","name":"Ενδεικτικό δάνειο","total":120,"installment":30,"installments":4,"accountingMode":"liability-repayment","principalBaseline":{"date":"2026-10-27","principal":100}}]},
         "state":{"settings":{"expenseCategories":["Δάνεια"]},"events":[{"id":"demo-payment","loanId":"demo-liability","kind":"loan_payment","date":"2026-10-28","accountId":"demo-source","amount":25.37,"loanAllocation":{"principal":20.1,"interest":4.27,"fee":1},"installmentCount":0,"category":"Δάνεια","note":"Ενδεικτική πληρωμή","legs":[{"accountId":"demo-source","amount":-25.37}],"source":"user","createdAt":"2026-10-28T12:00:00Z","updatedAt":"2026-10-28T12:00:00Z"}]}}
        """).jsonObject
    )
    MyFinHubTheme(darkTheme = darkTheme) {
        ExplicitLoanLiabilityDialog(
            document = document,
            loan = LoanItem("demo-liability","Ενδεικτικό δάνειο","",94.63,30.0,"",120.0,
                remainingInstallments=4,totalInstallments=4,liabilityRepayment=true,
                defaultAccountId="demo-source",expenseCategory="Δάνεια",hasProtectedLiabilityEvidence=true),
            review = app.myfinhub.android.app.captureLoanLiabilityEditorReview(document,"demo-liability","demo-payment"),
            accounts = listOf(MoneyAccount("demo-source","Κύριος λογαριασμός",900.0,"Τράπεζα",canonicalKind="bank")),
            categories = listOf(app.myfinhub.android.feature.quickentry.QuickEntryCategoryOption("Δάνεια")),
            amountsVisible = true,mutationBlocked = false,onDismiss = {},onAction = {},today = "2026-10-28",
        )
    }
}
