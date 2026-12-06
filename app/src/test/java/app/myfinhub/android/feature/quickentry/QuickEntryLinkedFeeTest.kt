package app.myfinhub.android.feature.quickentry

import org.junit.Assert.*
import org.junit.Test

class QuickEntryLinkedFeeTest {
    @Test fun feeRequiresPositiveExactAmountAndExplicitCategoryAndClearsOnKindChange() {
        var state = QuickEntryUiState(kind = QuickEntryKind.TRANSFER, amountText = "20")
        state = reduceQuickEntry(state, QuickEntryAction.SetLinkedFee(true))
        assertNotNull(state.linkedFeeProblem())
        state = reduceQuickEntry(state, QuickEntryAction.FeeCategoryChanged("Άλλο"))
        state = reduceQuickEntry(state, QuickEntryAction.FeeAmountChanged("2,351"))
        assertNotNull(state.linkedFeeProblem())
        state = reduceQuickEntry(state, QuickEntryAction.FeeAmountChanged("2,35"))
        assertNull(state.linkedFeeProblem())
        assertEquals(2.35, state.canonicalLinkedFeeDraft()!!.amount, 0.001)
        assertEquals("20", state.amountText)
        state = reduceQuickEntry(state, QuickEntryAction.SelectKind(QuickEntryKind.EXPENSE))
        assertFalse(state.feeEnabled)
        assertNull(state.canonicalLinkedFeeDraft())
        assertFalse(reduceQuickEntry(state, QuickEntryAction.SetLinkedFee(true)).feeEnabled)
    }
}
