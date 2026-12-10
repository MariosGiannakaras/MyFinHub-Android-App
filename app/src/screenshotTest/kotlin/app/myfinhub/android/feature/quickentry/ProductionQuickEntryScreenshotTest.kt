package app.myfinhub.android.feature.quickentry

import app.myfinhub.android.core.data.CanonicalReconciliationPreview
import app.myfinhub.android.core.data.CanonicalReconciliationCandidate

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.myfinhub.android.designsystem.MyFinHubTheme
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "production_quick_entry_compact_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionQuickEntryCompactLightScreenshot() {
    ProductionQuickEntryFixture(darkTheme = false)
}

@PreviewTest
@Preview(name = "production_quick_entry_compact_dark", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionQuickEntryCompactDarkScreenshot() {
    ProductionQuickEntryFixture(darkTheme = true)
}

@PreviewTest
@Preview(
    name = "production_quick_entry_compact_large_font",
    widthDp = 412,
    heightDp = 915,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
fun ProductionQuickEntryCompactLargeFontScreenshot() {
    ProductionQuickEntryFixture(darkTheme = false)
}


@PreviewTest
@Preview(name = "production_quick_entry_split_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionQuickEntrySplitLightScreenshot() {
    ProductionQuickEntryFixture(darkTheme = false, kind = QuickEntryKind.SPLIT)
}

@PreviewTest
@Preview(name = "production_quick_entry_split_dark", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionQuickEntrySplitDarkScreenshot() {
    ProductionQuickEntryFixture(darkTheme = true, kind = QuickEntryKind.SPLIT)
}

@PreviewTest
@Preview(
    name = "production_quick_entry_split_large_font",
    widthDp = 412,
    heightDp = 915,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
fun ProductionQuickEntrySplitLargeFontScreenshot() {
    ProductionQuickEntryFixture(darkTheme = false, kind = QuickEntryKind.SPLIT)
}

@PreviewTest
@Preview(name = "production_quick_entry_card_payment", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionQuickEntryCardPaymentScreenshot() {
    ProductionQuickEntryFixture(darkTheme = false, kind = QuickEntryKind.CARD_PAYMENT)
}

@PreviewTest
@Preview(
    name = "production_quick_entry_reconciliation_large_font",
    widthDp = 412,
    heightDp = 915,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
fun ProductionQuickEntryReconciliationLargeFontScreenshot() {
    ProductionQuickEntryFixture(darkTheme = false, kind = QuickEntryKind.RECONCILIATION)
}

@PreviewTest
@Preview(name = "production_quick_entry_reconciliation_dark", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionQuickEntryReconciliationDarkScreenshot() {
    ProductionQuickEntryFixture(darkTheme = true, kind = QuickEntryKind.RECONCILIATION)
}

@PreviewTest
@Preview(
    name = "production_quick_entry_missing_amount_large_font",
    widthDp = 412,
    heightDp = 915,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
fun ProductionQuickEntryMissingAmountLargeFontScreenshot() {
    ProductionQuickEntryFixture(darkTheme = false, missingAmount = true)
}

@PreviewTest
@Preview(name = "production_quick_entry_funding_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionQuickEntryFundingLightScreenshot() {
    ProductionQuickEntryFixture(darkTheme = false, multiFunding = true)
}

@PreviewTest
@Preview(name = "production_quick_entry_funding_dark_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionQuickEntryFundingDarkLargeFontScreenshot() {
    ProductionQuickEntryFixture(darkTheme = true, multiFunding = true)
}

@PreviewTest
@Preview(name = "production_quick_entry_linked_fee_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun ProductionQuickEntryLinkedFeeLightScreenshot() {
    ProductionQuickEntryFixture(darkTheme = false, kind = QuickEntryKind.TRANSFER, linkedFee = true)
}

@PreviewTest
@Preview(name = "production_quick_entry_linked_fee_dark_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionQuickEntryLinkedFeeDarkLargeFontScreenshot() {
    ProductionQuickEntryFixture(darkTheme = true, kind = QuickEntryKind.TRANSFER, linkedFee = true)
}

@Composable
private fun ProductionQuickEntryFixture(
    darkTheme: Boolean,
    kind: QuickEntryKind = QuickEntryKind.EXPENSE,
    missingAmount: Boolean = false,
    multiFunding: Boolean = false,
    linkedFee: Boolean = false,
) {
    MyFinHubTheme(darkTheme = darkTheme) {
        ProductionQuickEntryScreen(
            state = QuickEntryUiState(
                kind = kind,
                amountText = if (missingAmount || kind in setOf(QuickEntryKind.RECONCILIATION, QuickEntryKind.SPLIT)) "" else "42.60",
                actualBalanceText = if (kind == QuickEntryKind.RECONCILIATION) "1240.50" else "",
                reconciliationPreview = if (kind == QuickEntryKind.RECONCILIATION) CanonicalReconciliationPreview(
                    "acc-main", "2026-09-04", 125000, 124050, differenceCents = -950,
                    candidates = listOf(CanonicalReconciliationCandidate("synthetic", "2026-09-02", "Πληρωμή", -950,
                        "event", false)),
                ) else null,
                splitParts = if (kind == QuickEntryKind.SPLIT) {
                    listOf(
                        QuickEntrySplitPartDraft("part-1", category = "Τρόφιμα", amountText = "30.10"),
                        QuickEntrySplitPartDraft("part-2", category = "Μετακίνηση", amountText = "12.50"),
                    )
                } else {
                    QuickEntryUiState().splitParts
                },
                fundingRows = if (multiFunding) listOf(
                    QuickEntryFundingRow("funding-1", "account:acc-cash", "30.10"),
                    QuickEntryFundingRow("funding-2", "credit:card-credit", "12.50"),
                ) else emptyList(),
                feeEnabled = linkedFee,
                feeAmountText = if (linkedFee) "2.35" else "",
                feeCategory = if (linkedFee) "Άλλο" else "",
                dateText = "2026-09-04",
                dirty = true,
            ),
            onAction = {},
            onBack = {},
        )
    }
}

@PreviewTest
@Preview(name = "grouped_immediate_quick_entry_light", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
fun GroupedImmediateQuickEntryLightScreenshot() {
    GroupedQuickEntryFixture(darkTheme = false, immediate = true)
}

@PreviewTest
@Preview(name = "grouped_advance_quick_entry_dark_large_font", widthDp = 412, heightDp = 915, fontScale = 1.5f, showBackground = true)
@Composable
fun GroupedAdvanceQuickEntryDarkLargeFontScreenshot() {
    GroupedQuickEntryFixture(darkTheme = true, immediate = false)
}

/** Synthetic reviewed candidate only; the production compatibility gate is unchanged. */
@Composable
private fun GroupedQuickEntryFixture(darkTheme: Boolean, immediate: Boolean) {
    MyFinHubTheme(darkTheme = darkTheme) {
        ProductionQuickEntryScreen(
            state = QuickEntryUiState(
                amountText = if (immediate) "5.00" else "25.00",
                thirdPartyAmountText = if (immediate) "2.50" else "20.00",
                sharedPurchaseAvailable = true,
                expenseShareMode = if (immediate) QuickEntryExpenseShareMode.IMMEDIATE else QuickEntryExpenseShareMode.ADVANCE,
                accountId = "cash",
                reimbursementAccountId = if (immediate) "bank" else "",
                accounts = listOf(
                    QuickEntryAccountOption("cash", "Μετρητά", "cash"),
                    QuickEntryAccountOption("bank", "Λογαριασμός μισθοδοσίας και καθημερινών πληρωμών", "bank"),
                ),
                person = if (immediate) "" else "Αλέξης",
                dateText = "2026-12-01",
                category = "Τρόφιμα",
                dirty = true,
            ),
            onAction = {},
            onBack = {},
        )
    }
}

// Compact-height and wide phone fixtures use the same production editor.
@PreviewTest
@Preview(name = "production_quick_entry_landscape", widthDp = 915, heightDp = 412, showBackground = true)
@Composable
fun ProductionQuickEntryLandscapeScreenshot() {
    ProductionQuickEntryFixture(darkTheme = false)
}

@PreviewTest
@Preview(name = "production_quick_entry_short_large_font", widthDp = 412, heightDp = 360,
    fontScale = 1.5f, showBackground = true)
@Composable
fun ProductionQuickEntryShortLargeFontScreenshot() {
    ProductionQuickEntryFixture(darkTheme = true)
}
