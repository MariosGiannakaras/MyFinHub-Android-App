package app.myfinhub.android.feature.quickentry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickEntryFundingTest {
    private fun validDraft(): QuickEntryUiState {
        val base = QuickEntryUiState(amountText = "20")
        val enabled = reduceQuickEntry(base, QuickEntryAction.SetMultiFunding(true))
        val first = reduceQuickEntry(enabled, QuickEntryAction.FundingSourceChanged("funding-1", "account:acc-cash"))
        val second = reduceQuickEntry(first, QuickEntryAction.FundingSourceChanged("funding-2", "credit:card-credit"))
        return reduceQuickEntry(
            reduceQuickEntry(second, QuickEntryAction.FundingAmountChanged("funding-1", "12,35")),
            QuickEntryAction.FundingAmountChanged("funding-2", "7.65"),
        )
    }

    @Test fun exactFundingRequiresExplicitDistinctSourcesAndCorrectTotal() {
        val state = validDraft()
        assertEquals(2000L, state.fundingAllocatedCents())
        assertTrue(state.canSubmitDraft())
        assertEquals(listOf(12.35, 7.65), state.canonicalFundingDrafts().map { it.amount })
        assertFalse(state.copy(amountText = "20.01").canSubmitDraft())
        assertFalse(state.copy(creditCards = emptyList()).canSubmitDraft())
        assertFalse(state.copy(accounts = state.accounts + state.accounts.last()).canSubmitDraft())
        assertFalse(reduceQuickEntry(state,
            QuickEntryAction.FundingSourceChanged("funding-2", "account:acc-cash")).canSubmitDraft())
        assertFalse(reduceQuickEntry(state,
            QuickEntryAction.FundingAmountChanged("funding-2", "7.650")).canSubmitDraft())
        assertFalse(state.copy(recurringId = "rec").canSubmitDraft())
        assertFalse(state.copy(bankAlertDraft = true).canSubmitDraft())
    }

    @Test fun modeAndRowsAreClearedOnlyByExplicitModeChangeOrReset() {
        val state = validDraft()
        assertEquals(state.fundingRows, reduceQuickEntry(state, QuickEntryAction.NoteChanged("test")).fundingRows)
        assertFalse(reduceQuickEntry(state, QuickEntryAction.Reset).multiFunding)
        assertFalse(reduceQuickEntry(state, QuickEntryAction.SelectKind(QuickEntryKind.CARD_PURCHASE)).multiFunding)
        assertFalse(reduceQuickEntry(state, QuickEntryAction.SetMultiFunding(false)).multiFunding)
        assertFalse(reduceQuickEntry(QuickEntryUiState(bankAlertDraft = true),
            QuickEntryAction.SetMultiFunding(true)).multiFunding)
        assertEquals(2, reduceQuickEntry(state, QuickEntryAction.RemoveFundingRow("funding-1")).fundingRows.size)
        val many = (1..15).fold(state) { current, _ -> reduceQuickEntry(current, QuickEntryAction.AddFundingRow) }
        assertEquals(12, many.fundingRows.size)
        assertEquals(12, many.fundingRows.map { it.id }.distinct().size)
    }
}
