package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CanonicalFinancialPositionTest {
    private val date = "2026-12-01"
    private fun document(loans: String = "", events: String = "", cards: String = "", deleted: String = "") =
        CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"bank","kind":"bank"},{"id":"savings","kind":"savings"},
          {"id":"overdraft","kind":"bank"}],"snapshots":[{"date":"2026-11-30",
          "balances":{"bank":4300,"savings":1000,"overdraft":-100}}],"loans":[$loans]},
         "state":{"settings":{"excludedFromAvailable":["savings"]},"events":[$events],
          "cards":[$cards],"deletedCards":[$deleted]}}
        """.trimIndent()).jsonObject)

    @Test fun evidencedPrincipalAndReceivablesUseCutoffWithoutChangingLedger() {
        val loan = """{"id":"external","name":"External","kind":"loan","accountingMode":"liability-repayment",
          "total":2500,"installment":250,"installments":10,"principalBaseline":{"date":"2026-11-30","principal":2000}}"""
        val data = document(loans=loan,events="""{"id":"advance","kind":"lending","date":"2026-12-01",
          "amount":300,"receivableDelta":300,"legs":[{"accountId":"bank","amount":-300}]},
          {"id":"future","kind":"expense","date":"2026-12-02","amount":40,
          "legs":[{"accountId":"bank","amount":-40}]}""")
        val before = data.raw
        val position = data.canonicalFinancialPosition(date)
        val amounts = position.amounts!!
        assertTrue(position.complete)
        assertEquals(3900.0,amounts.available,0.001)
        assertEquals(5000.0,amounts.cashAssets,0.001)
        assertEquals(300.0,amounts.receivables,0.001)
        assertEquals(5300.0,amounts.assets,0.001)
        assertEquals(100.0,amounts.negativeBalances,0.001)
        assertEquals(2000.0,amounts.externalPrincipal,0.001)
        assertEquals(2100.0,amounts.knownLiabilities,0.001)
        assertEquals(3200.0,position.netWorth!!,0.001)
        assertEquals(3200.0,data.canonicalFinancialPosition("2026-11-30").netWorth!!,0.001)
        assertEquals(before,data.raw)
    }

    @Test fun grossScheduleAndLaterPrincipalEvidenceAreNotNetWorth() {
        val data = document(loans="""{"id":"legacy","name":"Legacy","total":600,"installment":100,
          "installments":6,"paidCount":2},{"id":"later","name":"Later","kind":"loan",
          "accountingMode":"liability-repayment","total":500,"installment":50,"installments":10,
          "principalBaseline":{"date":"2026-12-02","principal":400}},
          {"id":"self","name":"Self","kind":"self-loan","total":500,"installment":50,"installments":10}""")
        val position = data.canonicalFinancialPosition(date)
        assertFalse(position.complete)
        assertNull(position.netWorth)
        assertEquals(listOf("legacy","later"),position.unknownLoanIds)
        assertEquals(5200.0,position.amounts!!.knownSubtotal,0.001)
        assertEquals(0.0,position.amounts!!.externalPrincipal,0.001)
    }

    @Test fun positiveCardBalanceDoesNotCancelOtherDebtAndDeletedOwnershipIsRetained() {
        val data = document(cards="""{"id":"first","kind":"credit","createdAt":"2026-01-01"},
          {"id":"second","kind":"credit","active":false,"createdAt":"2026-02-01"}""",
          deleted="""{"id":"old","kind":"credit","createdAt":"2025-01-01"}""",
          events="""{"id":"legacy-purchase","kind":"card_purchase","date":"2026-12-01","amount":60,
            "legs":[{"accountId":"credit-card","amount":-60}]},
            {"id":"purchase","kind":"card_purchase","cardId":"first","date":"2026-12-01","amount":20,
            "legs":[{"accountId":"credit-card","amount":-20}]},
            {"id":"payment","kind":"card_payment","cardId":"first","date":"2026-12-01","amount":30,
            "legs":[{"accountId":"bank","amount":-30},{"accountId":"credit-card","amount":30}]},
            {"id":"archived-purchase","kind":"card_purchase","cardId":"second","date":"2026-12-01","amount":15,
            "legs":[{"accountId":"credit-card","amount":-15}]}""")
        val position = data.canonicalFinancialPosition(date)
        assertTrue(position.uncertainCredit)
        assertFalse(position.complete)
        assertNull(position.netWorth)
        assertEquals(75.0,position.amounts!!.creditDebt,0.001)
        assertEquals(175.0,position.amounts!!.knownLiabilities,0.001)
        assertEquals(5095.0,position.amounts!!.knownSubtotal,0.001)
    }

    @Test fun unassignedSyntheticCreditAndInvalidBalancesNeverDisappear() {
        val data = document(events="""{"id":"purchase","kind":"card_purchase","date":"2026-12-01",
          "amount":60,"legs":[{"accountId":"credit-card","amount":-60}]}""")
        val position = data.canonicalFinancialPosition(date)
        assertTrue(position.complete)
        assertEquals(60.0,position.amounts!!.creditDebt,0.001)
        assertEquals(5140.0,position.netWorth!!,0.001)
        val invalid = data.canonicalFinancialPosition(date,mapOf("bank" to Double.POSITIVE_INFINITY))
        assertFalse(invalid.complete)
        assertNull(invalid.amounts)
        assertNull(invalid.netWorth)
    }
}
