package app.myfinhub.android.feature.receipt

import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.activity.ActivityKind
import app.myfinhub.android.feature.bankalert.BankAlertParser
import org.junit.Assert.*
import org.junit.Test

class ReceiptInboxModelsTest {
    private val draft = ReceiptInboxDraft.fromReviewed(ReceiptPrefill("17,43", "2026-12-01", "TEST STORE"))
    private fun purchase(id: String = "purchase", kind: String = "expense", amount: Double = -17.43,
        date: String = "2026-12-01") = ActivityItem(
        id = id, dateLabel = date, kind = ActivityKind.EXPENSE, title = "Synthetic purchase",
        subtitle = "", amount = amount, accountLabel = "Test account", category = "Food",
        rawDate = date, canonicalKind = kind, financeExpenseContribution = 17.43,
    )

    @Test fun reviewedMetadataIsExactBoundedAndNotBankSms() {
        assertTrue(draft.valid())
        assertEquals(1743L, draft.cents)
        assertFalse(draft.copy(date = "2026-02-30").valid())
        assertFalse(draft.copy(cents = 0).valid())
        assertFalse(draft.copy(lines = listOf(ReceiptInboxLine("A", 500), ReceiptInboxLine("B", 600))).valid())
        assertTrue(runCatching { ReceiptInboxDraft.fromReviewed(
            ReceiptPrefill("17.431", "2026-12-01", "Test"),
        ) }.isFailure)
        assertTrue(runCatching { ReceiptInboxDraft.fromReviewed(
            ReceiptPrefill("17.43", "2026-12-01", "Test", bankAlertKind = BankAlertParser.Kind.PURCHASE),
        ) }.isFailure)
    }

    @Test fun candidateSelectionRejectsPendingAmbiguousNonPurchaseAndSubcentRows() {
        val existing = purchase()
        val rows = listOf(existing, purchase("card", "card_purchase", date = "2026-12-03"),
            purchase("split", "split", date = "2026-11-29"),
            purchase("future", date = "2026-12-05"),
            purchase("pending").copy(pendingSync = true),
            purchase("pending-label").copy(pendingLabel = "pending"),
            purchase("transfer", "transfer"), purchase("refund", "refund"),
            purchase("subcent", amount = -17.431), purchase("loan").copy(linkedLoanPayment = true),
            purchase("duplicate"), purchase("duplicate").copy(isLegacyTransaction = true))
        assertEquals(listOf("purchase", "card", "split"), receiptAssociationCandidates(draft, rows).map { it.first.sourceId })
        val anchor = requireNotNull(receiptPurchaseAnchor(rows, "purchase"))
        assertTrue(receiptAssociationMatches(anchor, rows))
        assertFalse(receiptAssociationMatches(anchor, listOf(existing.copy(amount = -18.0))))
        assertFalse(receiptAssociationMatches(anchor, listOf(existing.copy(rawDate = "2026-12-02"))))
        assertFalse(receiptAssociationMatches(anchor, listOf(existing, existing)))
        assertFalse(receiptAssociationMatches(anchor, emptyList()))
        assertFalse(receiptAssociationMatches(anchor, listOf(existing.copy(isLegacyTransaction = true))))
    }
}
