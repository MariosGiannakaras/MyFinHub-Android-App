package app.myfinhub.android.feature.money

import androidx.compose.ui.test.performTextReplacement
import app.myfinhub.android.app.rememberOwnerProductStateHolder
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.mutableStateOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.myfinhub.android.designsystem.MyFinHubTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A screen interaction never records money before explicit user confirmation. */
@RunWith(AndroidJUnit4::class)
class CanonicalLoanPaymentDialogComposeTest {
    @get:Rule val rule = createComposeRule()
    private val accounts = listOf(
        MoneyAccount("salary","Μισθοδοσία",900.0,"Τράπεζα",
            canonicalKind="bank",bankAccountCategory="payroll"),
        MoneyAccount("savings","Αποταμίευση",200.0,"Ταμιευτήριο",
            canonicalKind="bank",bankAccountCategory="savings"),
    )

    @Test fun loanPaymentRequiresReviewAndConfirm() {
        val calls=mutableListOf<List<Any?>>()
        val state=MoneyUiState(accounts=accounts,loanOutstanding=180.0,
            loans=listOf(LoanItem("loan","Laptop","Τράπεζα",180.0,100.0,"",300.0,
                remainingInstallments=2,defaultAccountId="salary")))
        rule.setContent { MyFinHubTheme {
            CanonicalLoansScreen(state,onBack={},onRecordPayment={
                id,acc,date,count,amount,target -> calls += listOf(id,acc,date,count,amount,target)
            })
        } }
        rule.onNodeWithTag("loan_record_payment_loan").performClick()
        rule.runOnIdle { assertEquals(0,calls.size) }
        rule.onNodeWithTag("loan_payment_confirm").performClick()
        rule.runOnIdle {
            assertEquals(1,calls.size)
            assertEquals("loan",calls.single()[0])
            assertEquals("salary",calls.single()[1])
            assertEquals(1,calls.single()[3])
        }
    }


    @Test fun unsupportedLiabilityPaymentShowsReasonAndNoPaymentAction() {
        var posts = 0
        val state = MoneyUiState(accounts = accounts, loanOutstanding = 180.0,
            loans = listOf(LoanItem("liability", "Υποχρέωση", "", 180.0, 60.0, "", 240.0,
                remainingInstallments = 3, totalInstallments = 4, liabilityRepayment = true)))
        rule.setContent { MyFinHubTheme {
            CanonicalLoansScreen(state, onBack = {}, onRecordPayment = { _, _, _, _, _, _ -> posts++ })
        } }
        rule.onNodeWithTag("loan_payment_unsupported_liability").assertExists()
        rule.onNodeWithTag("loan_record_payment_liability").assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, posts) }
    }

    @Test fun loanSegmentsPresentHonestPaidCountWithNoExtraMoneyMutation() {
        val state=MoneyUiState(accounts=accounts,loanOutstanding=200.0,
            loans=listOf(LoanItem("progress","Laptop","",200.0,50.0,"",300.0,
                remainingInstallments=4,totalInstallments=6)))
        rule.setContent { MyFinHubTheme {
            CanonicalLoansScreen(state, onBack = {})
        } }
        rule.onNodeWithTag("loan_paid_installment_count_progress").assertIsDisplayed()
        rule.onNodeWithText("2 / 6 πληρωμένες δόσεις").assertIsDisplayed()
        rule.onNodeWithTag("loan_installment_segments_progress").assertIsDisplayed()
    }

    @Test fun hiddenPrivacyMasksOutstandingAndReviewAmountInActualDialog() {
        val loan=LoanItem("loan","Laptop","",180.0,100.0,"",300.0,
            remainingInstallments=2,totalInstallments=3,defaultAccountId="salary")
        var posts=0
        rule.setContent { MyFinHubTheme {
            CanonicalLoanPaymentDialog(
                loan,accounts,onDismiss={},onConfirm={_,_,_,_,_->posts++},
                amountsVisible=false)
        } }
        rule.onNodeWithTag("loan_payment_remaining").assertIsDisplayed()
        rule.onNodeWithTag("loan_payment_review_amount").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("180,00",substring=true).assertDoesNotExist()
        rule.onNodeWithText("100,00",substring=true).assertDoesNotExist()
        rule.runOnIdle { assertEquals(0,posts) }
    }

    @Test fun visibleReviewShowsTheCentExactRealAmountWithNoImplicitPosting() {
        val loan=LoanItem("loan","Laptop","",180.0,100.0,"",300.0,
            remainingInstallments=2,totalInstallments=3,defaultAccountId="salary")
        var posts=0
        rule.setContent { MyFinHubTheme {
            CanonicalLoanPaymentDialog(
                loan,accounts,onDismiss={},onConfirm={_,_,_,_,_->posts++},
                amountsVisible=true)
        } }
        rule.onNodeWithText("180,00",substring=true).assertIsDisplayed()
        rule.onNodeWithTag("loan_payment_review_amount").performScrollTo().assertTextContains("100,00",substring=true)
        rule.runOnIdle { assertEquals(0,posts) }
    }

    @Test fun actualAmountIsIndependentOfSuggestedCountAndStrictlyValidatedBeforeConfirm() {
        val loan=LoanItem("loan","Laptop","",180.0,100.0,"",300.0,
            remainingInstallments=2,totalInstallments=3,defaultAccountId="salary",
            expenseCategory="Τεχνολογία",expenseSubcategory="Υπολογιστές")
        val payments=mutableListOf<Pair<Int,Double?>>()
        rule.setContent { MyFinHubTheme {
            CanonicalLoanPaymentDialog(loan,accounts,onDismiss={},
                onConfirm={ _,_,count,amount,_ -> payments+=count to amount },amountsVisible=true)
        } }
        rule.onNodeWithTag("loan_payment_count").performTextReplacement("2")
        rule.onNodeWithTag("loan_payment_suggestion").performScrollTo()
            .assertTextContains("180,00",substring=true)
        val amount = rule.onNodeWithTag("loan_payment_amount")
        for (invalid in listOf("0","180.01","12.345","1e2")) {
            amount.performScrollTo().performTextReplacement(invalid)
            rule.onNodeWithTag("loan_payment_confirm").assertIsNotEnabled()
        }
        amount.performScrollTo().performTextReplacement("123,45")
        rule.onNodeWithTag("loan_payment_purpose").performScrollTo()
            .assertTextContains("Τεχνολογία / Υπολογιστές",substring=true)
        rule.onNodeWithTag("loan_payment_review_amount").performScrollTo()
            .assertTextContains("123,45",substring=true)
        rule.runOnIdle { assertEquals(0,payments.size) }
        rule.onNodeWithTag("loan_payment_confirm").assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(listOf(2 to 123.45),payments) }
    }

    @Test fun blockedMoneyWritesLeaveAllLoanPaymentButtonsDisabled() {
        val state=MoneyUiState(accounts=accounts,loans=listOf(
            LoanItem("loan","Laptop","",100.0,50.0,"",200.0,remainingInstallments=2)))
        rule.setContent { MyFinHubTheme {
            CanonicalLoansScreen(state,onBack={},onRecordPayment={
                _,_,_,_,_,_->error("Blocked mutation")
            },mutationBlocked=true)
        } }
        rule.onNodeWithTag("loan_record_payment_loan").assertIsNotEnabled()
    }
    @Test fun importedNonfiniteLoanIsNotPresentedAsAValidBalanceOrPayableDebt() {
        val invalid = LoanItem("bad","Ιστορικό","",Double.NaN,100.0,"",300.0,
            remainingInstallments=2, totalInstallments=3, defaultAccountId="salary")
        var posts = 0
        rule.setContent { MyFinHubTheme {
            CanonicalLoanPaymentDialog(
                invalid, accounts, onDismiss = {},
                onConfirm = { _,_,_,_,_->posts++ }, amountsVisible = true,
            )
        } }
        rule.onNodeWithTag("loan_payment_remaining").assertIsDisplayed()
        rule.onNodeWithText("Μη έγκυρο ποσό", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("loan_payment_confirm").assertIsNotEnabled()
        rule.onNodeWithText("NaN", substring = true).assertDoesNotExist()
        rule.onNodeWithText("∞", substring = true).assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, posts) }
    }

    @Test fun deletedDefaultPayerRequiresOwnerSelectionBeforeActualPayment() {
        val loan = LoanItem("loan","Προσωπικό","Τράπεζα",180.0,100.0,"",300.0,
            remainingInstallments=2,defaultAccountId="deleted-bank")
        val payments=mutableListOf<String>()
        rule.setContent { MyFinHubTheme {
            CanonicalLoanPaymentDialog(loan,accounts,onDismiss={},
                onConfirm={ _,src,_,_,_ -> payments+=src },amountsVisible=true)
        } }
        rule.onNodeWithTag("loan_payment_payer_required").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("loan_payment_confirm").assertIsNotEnabled()
        rule.runOnIdle { assertEquals(0,payments.size) }
        rule.onNodeWithTag("loan_payment_source_salary").performScrollTo().performClick()
        rule.onNodeWithTag("loan_payment_confirm").assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(listOf("salary"),payments) }
    }

    @Test fun selfLoanRequiresManualSavingsTargetAndNeverSilentlyTransfers() {
        val loan=LoanItem("help","ΒΟΗΘΕΙΑ","",150.0,50.0,"",200.0,
            remainingInstallments=1,isSelfLoan=true,defaultAccountId="salary")
        val pairs=mutableListOf<Pair<String,String?>>()
        rule.setContent { MyFinHubTheme {
            CanonicalLoanPaymentDialog(loan,accounts,onDismiss={},
                onConfirm={ _,src,_,_,target -> pairs+=src to target },amountsVisible=true)
        } }
        rule.onNodeWithTag("loan_payment_savings_required").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("loan_payment_confirm").assertIsNotEnabled()
        rule.runOnIdle { assertEquals(0,pairs.size) }
        rule.onNodeWithTag("loan_payment_savings_savings").performScrollTo().performClick()
        rule.onNodeWithTag("loan_payment_confirm").assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(listOf("salary" to "savings"),pairs) }
    }

    @Test fun duplicatePayerIdentityCannotBeConfirmedFromTheNativeDialog() {
        val loan=LoanItem("loan","Ιστορικό","",120.0,60.0,"",300.0,
            remainingInstallments=2,defaultAccountId="salary")
        val duplicates=accounts+accounts.first().copy(name="Same ID another row")
        var calls=0
        rule.setContent { MyFinHubTheme {
            CanonicalLoanPaymentDialog(loan,duplicates,onDismiss={},
                onConfirm={ _,_,_,_,_->calls++ },amountsVisible=true)
        } }
        rule.onNodeWithTag("loan_payment_source_salary").assertDoesNotExist()
        rule.onNodeWithTag("loan_payment_confirm").assertIsNotEnabled()
        rule.runOnIdle { assertEquals(0,calls) }
    }


    @Test fun accountRefreshInvalidatesAnAlreadySelectedPayerWithoutPosting() {
        val loan=LoanItem("loan","Προσωπικό","",180.0,100.0,"",300.0,
            remainingInstallments=2,defaultAccountId="salary")
        val live=mutableStateOf(accounts)
        var payments=0
        rule.setContent { MyFinHubTheme {
            CanonicalLoanPaymentDialog(loan, live.value, onDismiss={},
                onConfirm={ _,_,_,_,_->payments++ }, amountsVisible=true)
        } }
        rule.onNodeWithTag("loan_payment_confirm").assertIsEnabled()
        rule.runOnIdle { live.value=accounts.filterNot { it.id == "salary" } }
        rule.onNodeWithTag("loan_payment_payer_required").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("loan_payment_confirm").assertIsNotEnabled()
        rule.runOnIdle { assertEquals(0,payments) }
    }


    @Test fun restoredLoanReviewWaitsForAuthorityWithoutLosingEnteredPayment() {
        val unlocked = mutableStateOf(true)
        val blocked = mutableStateOf(false)
        val calls = mutableListOf<List<Any?>>()
        val state = MoneyUiState(accounts = accounts, loanOutstanding = 180.0,
            loans = listOf(LoanItem("loan", "Laptop", "Τράπεζα", 180.0, 100.0, "", 300.0,
                remainingInstallments = 2, defaultAccountId = "salary")))
        rule.setContent { MyFinHubTheme {
            val holder = rememberOwnerProductStateHolder("owner")
            if (unlocked.value) holder.SaveableStateProvider("product") {
                CanonicalLoansScreen(state, onBack = {}, mutationBlocked = blocked.value,
                    onRecordPayment = { id, acc, date, count, amount, target ->
                        calls += listOf(id, acc, date, count, amount, target)
                    })
            }
        } }
        rule.onNodeWithTag("loan_record_payment_loan").performClick()
        rule.onNodeWithTag("loan_payment_date").performTextReplacement("2026-10-15")
        rule.onNodeWithTag("loan_payment_count").performTextReplacement("2")
        rule.onNodeWithTag("loan_payment_amount").performScrollTo().performTextReplacement("147.25")
        rule.runOnIdle { unlocked.value = false }
        rule.onNodeWithTag("loan_payment_confirm").assertDoesNotExist()
        rule.runOnIdle { blocked.value = true; unlocked.value = true }
        rule.onNodeWithTag("loan_payment_confirm").assertIsNotEnabled()
        rule.runOnIdle { blocked.value = false }
        rule.onNodeWithTag("loan_payment_confirm").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(1, calls.size)
            assertEquals("2026-10-15", calls.single()[2])
            assertEquals(2, calls.single()[3])
            assertEquals(147.25, calls.single()[4])
        }
    }

}
