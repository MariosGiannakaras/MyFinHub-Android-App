package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Golden integration: production Money account/loan/receivable sources are as-of, not mock rows. */
class WebLoanLendingSavingsMoneyProjectionTest {
    @Test fun realLoanLendingAndPayAndSaveRecordsReachMoneyDetailWithoutFutureDebtRewrite() {
        val document=CanonicalFinanceDocument(Json.parseToJsonElement("""
          {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
             "snapshots":[{"date":"2026-10-01","balances":{"cash":200}}],
             "transactions":[{"id":"old-saving","type":"expense","date":"2026-10-04",
                 "amount":11,"note":"Pay & Save","category":"Pay & Save","accountId":"cash"}],
             "loans":[{"id":"bank-loan","name":"Στεγαστικό","provider":"Τράπεζα",
                 "total":200,"installment":100,"installments":2,"day":"20"}],
             "lending":[{"person":"Άννα","outstanding":60,"entries":[]}]},
           "state":{"settings":{},"events":[
             {"id":"loan-past","kind":"loan_payment","date":"2026-10-10",
                 "loanId":"bank-loan","amount":100},
             {"id":"loan-future","kind":"loan_payment","date":"2026-10-25",
                 "loanId":"bank-loan","amount":100},
             {"id":"lending-past","kind":"repayment","date":"2026-10-11",
                 "person":"Άννα","amount":20,"receivableDelta":-20},
             {"id":"saving-transfer","kind":"saving_cash_offset","date":"2026-10-12",
                 "amount":23,"savingAmount":13,"savingSource":"manual_transfer"}
           ]}}
        """.trimIndent()).jsonObject)
        val product=projectCanonicalProduct(document,LocalDate.parse("2026-10-15"))
        assertEquals(100.0,product.moneyState.loanOutstanding,0.001)
        assertEquals("Στεγαστικό",product.moneyState.loans.single().name)
        assertEquals(100.0,product.moneyState.loans.single().remaining,0.001)
        assertEquals("Συνήθης ημέρα πληρωμής: 10",product.moneyState.loans.single().nextPaymentLabel)
        assertEquals(40.0,product.moneyState.lendingReceivable,0.001)
        assertEquals("Άννα",product.moneyState.lendingItems.single().personLabel)
        assertEquals(40.0,product.moneyState.lendingItems.single().amount,0.001)
        assertEquals(11.0,product.moneyState.savingsSources["pay_and_save"]!!,0.001)
        assertEquals(13.0,product.moneyState.savingsSources["manual_transfer"]!!,0.001)
        assertTrue(product.moneyState.savingsSources.values.sum() > 0.0)
        assertEquals(listOf("saving-transfer","old-saving"), product.moneyState.savingsHistory.map { it.id })
        assertEquals(listOf("Μεταφορά στην αποταμίευση","Pay & Save"),
            product.moneyState.savingsHistory.map { it.primary })
        assertTrue(product.moneyState.savingsHistory.none { it.hasUserNote })
        assertEquals(13.0,product.moneyState.savingsHistory.first().amount,0.001)
    }

    @Test fun explicitLiabilityActivityShowsGrossOutflowButOnlyAllocatedSpendingAndIsReadOnly() {
        val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
          {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"}],
            "snapshots":[{"date":"2026-12-01","balances":{"cash":200}}],
            "loans":[{"id":"loan","name":"Δάνειο","total":100,"installment":25,"installments":4,
              "accountingMode":"liability-repayment","principalBaseline":{"date":"2026-12-01","principal":80}}]},
           "state":{"settings":{},"events":[{"id":"loan-event","kind":"loan_payment","loanId":"loan",
             "date":"2026-12-05","amount":25.37,"accountId":"cash","category":"Δάνεια","installmentCount":1,
             "legs":[{"accountId":"cash","amount":-25.37}],"loanAllocation":{"principal":20.1,"interest":4.27,"fee":1}}]}}
        """.trimIndent()).jsonObject)
        val product = projectCanonicalProduct(document, LocalDate.parse("2026-12-08"))
        val item = product.activityState.items.single()
        assertEquals(-25.37, item.amount, .00001)
        assertEquals("Πληρωμή δανείου", item.typeLabel)
        assertEquals(5.27, item.financeExpenseContribution!!, .00001)
        assertEquals(5.27, requireNotNull(item.categoryContributions).getValue("Δάνεια"), .00001)
        assertTrue(item.isUnsupportedCanonicalEvent)
        val loan = product.moneyState.loans.single()
        assertTrue(loan.hasProtectedLiabilityEvidence)
        assertEquals(app.myfinhub.android.core.data.CanonicalLoanPrincipalProjection.Known(59.90, "2026-12-01"), loan.principal)
        assertEquals(5.27, product.moneyState.loanPaymentsById.getValue("loan").single().loanAllocation!!.spending, .00001)
    }

}
