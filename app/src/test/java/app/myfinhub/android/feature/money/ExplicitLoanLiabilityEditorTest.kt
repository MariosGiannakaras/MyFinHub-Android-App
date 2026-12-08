package app.myfinhub.android.feature.money

import app.myfinhub.android.app.*
import app.myfinhub.android.core.data.*
import app.myfinhub.android.feature.quickentry.QuickEntryCategoryOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ExplicitLoanLiabilityEditorTest {
    private val now = "2026-12-08T12:00:00Z"
    private val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
      {"seed":{"accounts":[{"id":"bank","kind":"bank"}],"loans":[{"id":"loan","name":"Δάνειο",
       "accountingMode":"liability-repayment","total":100,"installment":25,"installments":4,
       "principalBaseline":{"date":"2026-12-01","principal":80}}]},"state":{"settings":{"expenseCategories":["Δάνεια"]},"events":[]}}
    """).jsonObject)
    private val loan = LoanItem("loan","Δάνειο","",100.0,25.0,"",100.0,
        remainingInstallments=4, totalInstallments=4, liabilityRepayment=true,
        defaultAccountId="bank", expenseCategory="Δάνεια")
    private val accounts = listOf(MoneyAccount("bank","Τράπεζα",100.0,"Τράπεζα", canonicalKind="bank"))
    private val categories = listOf(QuickEntryCategoryOption("Δάνεια"))
    private val review get() = captureLoanLiabilityEditorReview(document, "loan", "payment")
    private val fields = LoanLiabilityEditorFields("2026-12-08","bank","25.37","20.10","4.27","1","0","Δάνεια")

    @Test fun newPaymentNeverInfersComponentsOrCountFromNominalInstallment() {
        val initial = initialExplicitLoanFields(loan, review, accounts, categories, "2026-12-08")
        assertEquals(listOf("", "", "", "", "0"), listOf(initial.gross, initial.principal, initial.interest,
            initial.fee, initial.completedInstallments))
        assertEquals("bank", initial.accountId)
        assertEquals("", initialExplicitLoanFields(loan, review, accounts + accounts, categories, "2026-12-08").accountId)
        assertThrows(IllegalArgumentException::class.java) {
            prepareLoanLiabilityEditorCandidate(document, review, LoanLiabilityEditorAction.Confirm(initial), now)
        }
    }

    @Test fun correctionPreservesExactOriginalFieldsAndUnknownLegMetadata() {
        val event = prepareLoanLiabilityEditorCandidate(document, review, LoanLiabilityEditorAction.Confirm(fields), now)
            .applyCandidate(document).state.array("events").single() as JsonObject
        val leg = event.array("legs").single() as JsonObject
        val enriched = event.updated("legs", JsonArray(listOf(leg.updated("unowned", JsonPrimitive("keep")))))
        val saved = document.copy(raw = document.raw.updated("state",
            document.state.updated("events", kotlinx.serialization.json.JsonArray(listOf(enriched)))))
        val opened = captureLoanLiabilityEditorReview(saved,"loan","payment")
        val initial = initialExplicitLoanFields(loan, opened, accounts, categories, "2026-12-09")
        assertEquals("25,37", initial.gross)
        assertEquals("20,10", initial.principal)
        assertEquals("4,27", initial.interest)
        assertEquals("1,00", initial.fee)
        assertEquals("0", initial.completedInstallments)
        assertEquals("2026-12-08", initial.date)
        val edited = prepareLoanLiabilityEditorCandidate(saved, opened,
            LoanLiabilityEditorAction.Confirm(initial.copy(note="διορθωμένη")), "2026-12-08T12:01:00Z")
            .applyCandidate(saved)
        val editedLeg = (edited.state.array("events").single() as JsonObject).array("legs").single() as JsonObject
        assertEquals(JsonPrimitive("keep"), editedLeg["unowned"])
        assertThrows(IllegalArgumentException::class.java) {
            prepareLoanLiabilityEditorCandidate(saved, opened,
                LoanLiabilityEditorAction.Confirm(initial.copy(gross="26.37",fee="2")), now)
        }
    }

    @Test fun changedCategoryMustExistInCurrentDocumentAndCannotOrphanSubcategory() {
        for (invalid in listOf(fields.copy(category="Άγνωστη"), fields.copy(subcategory="Άγνωστη"),
            fields.copy(category="",subcategory="Άγνωστη"))) {
            assertFalse(explicitLoanCategoryAllowed(invalid,fields,false,categories))
            assertThrows(IllegalArgumentException::class.java) {
                prepareLoanLiabilityEditorCandidate(document,review,LoanLiabilityEditorAction.Confirm(invalid),now)
            }
        }
        assertTrue(explicitLoanCategoryAllowed(fields,fields,true,emptyList()))
    }
}
