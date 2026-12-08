package app.myfinhub.android.app

import app.myfinhub.android.core.data.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class LoanLiabilityMutationAdapterTest {
    private val now = "2026-12-08T12:00:00Z"
    private val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
      {"seed":{"accounts":[{"id":"bank","kind":"bank"}],"loans":[{"id":"loan","name":"Δάνειο",
       "accountingMode":"liability-repayment","total":100,"installment":25,"installments":4,
       "principalBaseline":{"date":"2026-12-01","principal":80}}]},"state":{"settings":{},"events":[]}}
    """).jsonObject)
    private val fields = LoanLiabilityEditorFields("2026-12-08", "bank", "25,37", "20,10", "4,27", "1,00", "1", "Δάνεια")
    private val review get() = captureLoanLiabilityEditorReview(base, "loan", "new")
    private fun confirmed(fields: LoanLiabilityEditorFields) = LoanLiabilityEditorAction.Confirm(fields)

    @Test fun explicitGreekDecimalFieldsProduceOneGrossLegAndSeparateCosts() {
        val recipe = prepareLoanLiabilityEditorCandidate(base, review, confirmed(fields), now)
        val saved = recipe.applyCandidate(base)
        val event = saved.state.array("events").single() as JsonObject
        assertEquals(25.37, event.number("amount")!!, .00001)
        assertEquals(5.27, event.canonicalLoanAllocation()!!.spending, .00001)
        assertEquals(-25.37, (event.array("legs").single() as JsonObject).number("amount")!!, .00001)
        assertFalse(recipe.satisfiedBy(saved))
        val opened = captureLoanLiabilityEditorReview(saved, "loan", "new")
        val feeOnly = fields.copy(gross = "1", principal = "0", interest = "0", fee = "1", completedInstallments = "0")
        val corrected = prepareLoanLiabilityEditorCandidate(saved, opened, confirmed(feeOnly), "2026-12-08T12:01:00Z").applyCandidate(saved)
        assertEquals(4, corrected.canonicalLoanBalanceRows().single().remainingInstallments)
        assertThrows(IllegalArgumentException::class.java) {
            prepareLoanLiabilityEditorCandidate(corrected, opened, LoanLiabilityEditorAction.Remove, now)
        }
        val fresh = captureLoanLiabilityEditorReview(corrected, "loan", "new")
        assertEquals(base.state, prepareLoanLiabilityEditorCandidate(corrected, fresh, LoanLiabilityEditorAction.Remove, now).applyCandidate(corrected).state)
    }

    @Test fun rejectsBlankRoundedNegativeMismatchedAndNonIntegralValuesAndGateRemainsClosed() {
        for (invalid in listOf(fields.copy(fee = ""), fields.copy(principal = "20.101"),
            fields.copy(interest = "-4.27"), fields.copy(gross = "25.38"), fields.copy(completedInstallments = "1.5"),
            fields.copy(completedInstallments = "-1"), fields.copy(category = ""))) {
            assertThrows(IllegalArgumentException::class.java) { prepareLoanLiabilityEditorCandidate(base, review, confirmed(invalid), now) }
        }
        assertEquals(LOAN_LIABILITY_DEPLOYMENT_PENDING,
            runCatching { createLoanLiabilityEditorMutation(base, review, confirmed(fields), now) }.exceptionOrNull()?.message)
    }
}
