package app.myfinhub.android.feature.money

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.myfinhub.android.app.*
import app.myfinhub.android.core.data.*
import app.myfinhub.android.designsystem.MyFinHubTheme
import app.myfinhub.android.feature.quickentry.QuickEntryCategoryOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExplicitLoanLiabilityDialogComposeTest {
    @get:Rule val rule = createComposeRule()
    private val now = "2026-12-08T12:00:00Z"
    private val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
      {"seed":{"accounts":[{"id":"bank","kind":"bank"}],"loans":[{"id":"loan","name":"Δάνειο",
       "accountingMode":"liability-repayment","total":100,"installment":25,"installments":4,
       "principalBaseline":{"date":"2026-12-01","principal":80}}]},"state":{"settings":{"expenseCategories":["Δάνεια"]},"events":[]}}
    """).jsonObject)
    private val accounts = listOf(MoneyAccount("bank","Τράπεζα",100.0,"Τράπεζα",canonicalKind="bank"))
    private val categories = listOf(QuickEntryCategoryOption("Δάνεια"))
    private val loan = LoanItem("loan","Δάνειο","",100.0,25.0,"",100.0,
        remainingInstallments=4,totalInstallments=4,liabilityRepayment=true,
        defaultAccountId="bank",expenseCategory="Δάνεια",hasProtectedLiabilityEvidence=true)
    private val fields = LoanLiabilityEditorFields("2026-12-08","bank","25.37","20.10","4.27","1","0","Δάνεια")

    private fun saved(id: String) = prepareLoanLiabilityEditorCandidate(base,
        captureLoanLiabilityEditorReview(base,"loan",id), LoanLiabilityEditorAction.Confirm(fields), now)
        .applyCandidate(base)

    @Test fun contextualEntryRequiresExplicitComponentsAndZeroCountIsValid() {
        val actions = mutableListOf<Pair<LoanLiabilityEditorReview,LoanLiabilityEditorAction>>()
        rule.setContent { MyFinHubTheme {
            CanonicalLoansScreen(MoneyUiState(accounts=accounts,loans=listOf(loan)),
                onBack={}, liabilityDocument=base, liabilityCategories=categories,
                onManageLiability={ review, action -> actions += review to action })
        } }
        rule.onNodeWithTag("loans_list").performScrollToNode(hasTestTag("loan_explicit_payment_loan"))
        rule.onNodeWithTag("loan_explicit_payment_loan").performClick()
        rule.onNodeWithTag("liability_confirm").assertIsNotEnabled()
        for ((tag,value) in listOf("liability_date" to fields.date, "liability_gross" to "25,37",
            "liability_principal" to "20,10", "liability_interest" to "4,27","liability_fee" to "1,01")) {
            rule.onNodeWithTag(tag).performScrollTo().performTextReplacement(value)
        }
        rule.onNodeWithTag("liability_confirm").assertIsNotEnabled()
        rule.onNodeWithTag("liability_fee").performScrollTo().performTextReplacement("1,00")
        rule.runOnIdle { assertTrue(actions.isEmpty()) }
        rule.onNodeWithTag("liability_confirm").assertIsEnabled().performClick()
        rule.runOnIdle {
            val (review,action) = actions.single()
            assertNull(review.previous)
            assertEquals("0",(action as LoanLiabilityEditorAction.Confirm).fields.completedInstallments)
            val candidate = prepareLoanLiabilityEditorCandidate(base,review,action,now).applyCandidate(base)
            assertEquals(4,candidate.canonicalLoanBalanceRows().single().remainingInstallments)
        }
    }

    @Test fun completedScheduleRetainsReviewedCorrectionAndRealMutationBlock() {
        val fullFields = fields.copy(gross="100",principal="80",interest="20",fee="0",completedInstallments="4")
        val created = createLoanLiabilityEditorMutation(base,captureLoanLiabilityEditorReview(base,"loan","payment"),
            LoanLiabilityEditorAction.Confirm(fullFields),now).apply(base)
        val product = projectCanonicalProduct(created,java.time.LocalDate.parse("2026-12-09"))
        assertEquals(0,product.moneyState.loans.single().remainingInstallments)
        assertEquals(0.0,(product.moneyState.loans.single().principal as CanonicalLoanPrincipalProjection.Known).principal,0.001)
        val blocked = mutableStateOf(false)
        val actions = mutableListOf<Pair<LoanLiabilityEditorReview,LoanLiabilityEditorAction>>()
        rule.setContent { MyFinHubTheme {
            CanonicalLoansScreen(product.moneyState,onBack={},liabilityDocument=created,
                liabilityCategories=categories,mutationBlocked=blocked.value,
                onManageLiability={ review, action -> actions += review to action })
        } }
        rule.onNodeWithTag("loans_list").performScrollToNode(hasTestTag("loan_history_toggle_loan"))
        rule.onNodeWithTag("loan_history_toggle_loan").performClick()
        rule.onNodeWithTag("loans_list").performScrollToNode(hasTestTag("loan_explicit_edit_payment"))
        rule.onNodeWithTag("loan_explicit_edit_payment").assertIsEnabled()
        rule.runOnIdle { blocked.value = true }
        rule.onNodeWithTag("loan_explicit_edit_payment").assertIsNotEnabled()
        rule.runOnIdle { blocked.value = false }
        rule.onNodeWithTag("loan_explicit_edit_payment").assertIsEnabled().performClick()
        rule.onNodeWithTag("liability_remove").performScrollTo().assertIsEnabled().performClick()
        rule.runOnIdle { assertTrue(actions.isEmpty()) }
        rule.onNodeWithTag("liability_confirm_remove").assertIsEnabled().performClick()
        rule.runOnIdle {
            val (review,action) = actions.single()
            assertEquals("payment",review.eventId)
            assertEquals(LoanLiabilityEditorAction.Remove,action)
            val removed = createLoanLiabilityEditorMutation(created,review,action,"2026-12-09T12:00:00Z").apply(created)
            // Principal evidence is intentionally as-of only; the undated
            // schedule projection never represents a verified principal.
            val restored = removed.canonicalLoanBalanceRows("2026-12-09").single()
            assertEquals(4,restored.remainingInstallments)
            val principal = restored.principal
            assertTrue("Expected evidenced principal after removal: $principal",principal is CanonicalLoanPrincipalProjection.Known)
            assertEquals(80.0,(principal as CanonicalLoanPrincipalProjection.Known).principal,0.001)
        }
    }

    @Test fun completedInstallmentCountWithOutstandingPrincipalKeepsActualPaymentReachable() {
        val payment = fields.copy(gross="100",principal="60",interest="40",fee="0",completedInstallments="4")
        val created = createLoanLiabilityEditorMutation(base,captureLoanLiabilityEditorReview(base,"loan","payment"),
            LoanLiabilityEditorAction.Confirm(payment),now).apply(base)
        val product = projectCanonicalProduct(created,java.time.LocalDate.parse("2026-12-09"))
        val item = product.moneyState.loans.single()
        assertEquals(0,item.remainingInstallments)
        assertEquals(20.0,(item.principal as CanonicalLoanPrincipalProjection.Known).principal,0.001)
        rule.setContent { MyFinHubTheme {
            CanonicalLoansScreen(product.moneyState,onBack={},liabilityDocument=created,liabilityCategories=categories,
                onManageLiability={ _, _ -> error("Opening payment must not write") })
        } }
        rule.onNodeWithTag("loans_list").performScrollToNode(hasTestTag("loan_explicit_payment_loan"))
        rule.onNodeWithTag("loan_explicit_payment_loan").assertIsEnabled().performClick()
        rule.onNodeWithTag("liability_confirm").assertIsNotEnabled()
    }

    @Test fun editRemovalRequiresSecondConfirmationAndStaleClosureDisablesBoth() {
        val stored = saved("payment")
        val current = mutableStateOf(stored)
        val review = captureLoanLiabilityEditorReview(stored,"loan","payment")
        val actions = mutableListOf<LoanLiabilityEditorAction>()
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                MyFinHubTheme(darkTheme = true) {
                    ExplicitLoanLiabilityDialog(current.value,loan,review,accounts,categories,
                        amountsVisible=true,mutationBlocked=false,onDismiss={},onAction={actions+=it},today="2026-12-08")
                }
            }
        }
        rule.onNodeWithTag("liability_confirm").assertIsEnabled()
        rule.onNodeWithTag("liability_count").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Πλήθος ολοκληρωμένων δόσεων · 0 αν δεν ολοκληρώθηκε δόση.", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("liability_remove").performScrollTo().assertIsEnabled().performClick()
        rule.runOnIdle { assertTrue(actions.isEmpty()) }
        rule.onNodeWithTag("liability_confirm_remove").assertIsEnabled()
        rule.runOnIdle { current.value = saved("other") }
        rule.onNodeWithTag("liability_confirm_remove").assertIsNotEnabled()
        rule.runOnIdle { assertTrue(actions.isEmpty()); current.value = stored }
        rule.onNodeWithTag("liability_confirm_remove").assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(listOf(LoanLiabilityEditorAction.Remove),actions) }
    }
}
