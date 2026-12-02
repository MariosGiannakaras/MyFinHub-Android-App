package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Web src/lib/loans.ts / ContextualQuickAdd.tsx: loanId and installmentCount
 * decorate existing expense, transfer, card_payment events, not a new EventKind.
 */
class WebLinkedLoanPaymentMutationParityTest {
    private val now = "2026-10-17T10:00:00Z"
    private val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
      {"seed":{"accounts":[
        {"id":"salary","kind":"bank","bankAccountCategory":"payroll","providerId":"piraeus"},
        {"id":"savings","kind":"bank","bankAccountCategory":"savings"}
       ],"snapshots":[{"date":"2026-10-01",
          "balances":{"salary":900,"savings":200}}],
       "loans":[
         {"id":"regular","name":"Laptop","total":300,"installment":100,
          "installments":3,"paidCount":1,"legacyPaidAmount":100,"kind":"installment",
          "expenseCategory":" Τεχνολογία ","expenseSubcategory":" Υπολογιστές "},
         {"id":"legacy","name":"Legacy","total":25,"installment":25,"installments":2},
         {"id":"liability","name":"Υποχρέωση","total":240,"installment":80,
          "installments":3,"accountingMode":"liability-repayment"},
         {"id":"help","name":"ΒΟΗΘΕΙΑ","total":200,"installment":200,
          "installments":1,"kind":"self-loan","source":"self-loan",
          "forgivenAmount":50}
       ],"transactions":[]},"state":{"events":[],"settings":{}}}
    """.trimIndent()).jsonObject)

    private fun raw(doc: CanonicalFinanceDocument): JsonObject =
        doc.state.array("events").single() as JsonObject

    @Test fun regularLoanSuggestionClampsButConfirmedCountAndActualAmountAreExplicit() {
        val plan = document.canonicalLoanInstallmentPaymentPlan("regular",99,"2026-10-17")!!
        assertEquals(2,plan.count)
        assertEquals(2,plan.firstInstallment)
        assertEquals(3,plan.lastInstallment)
        assertEquals(200.0,plan.amount,0.001)
        val mutation = createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
            "salary","loan-regular-1",now,requestedInstallments=2,actualAmount=200.0)
        val paid = mutation.apply(document)
        val event = paid.canonicalEvents().single()
        assertEquals("expense",event.kind)
        assertEquals("regular",event.loanId)
        assertEquals(2.0,raw(paid).number("installmentCount")!!,0.001)
        assertEquals("Τεχνολογία",event.category)
        assertEquals("Υπολογιστές",raw(paid).string("subcategory"))
        assertEquals(-200.0,event.legs.single().amount,0.001)
        assertEquals(0.0,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="regular" }.remaining,0.001)
        assertEquals(0,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="regular" }.remainingInstallments)
        assertEquals(700.0,paid.accountBalances("2026-10-17")["salary"]!!,0.001)
        assertEquals(paid.raw,mutation.apply(paid).raw)
    }

    @Test fun normalInstallmentLeavesBalanceAndDoesNotBackdateIntoEarlierSnapshot() {
        val paid = createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
            "salary","loan-single",now,actualAmount=83.47).apply(document)
        assertEquals(116.53,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="regular" }.remaining,0.001)
        assertEquals(1,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="regular" }.remainingInstallments)
        assertEquals(200.0,document.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="regular" }.remaining,0.001)
        assertEquals(200.0,paid.canonicalLoanBalanceRows("2026-10-16")
            .first { it.id=="regular" }.remaining,0.001)
        assertEquals(83.47,paid.monthlyFlow("2026-10").expense,0.001)
        assertEquals(816.53,paid.accountBalances("2026-10-17")["salary"]!!,0.001)
        assertEquals("regular",paid.canonicalEvents().single().loanId)
    }

    @Test fun liabilityModeIsCardPaymentLinkedToLoanButNotToUnrelatedCard() {
        val mutation = createCanonicalLoanPaymentMutation(document,"liability","2026-10-17",
            "salary","loan-liability",now,actualAmount=71.25)
        val paid = mutation.apply(document)
        val event = paid.canonicalEvents().single()
        assertEquals("card_payment",event.kind)
        assertEquals("liability",event.loanId)
        assertNull(event.cardId)
        assertEquals(1.0,raw(paid).number("installmentCount")!!,0.001)
        assertEquals(-71.25,event.legs.first().amount,0.001)
        assertEquals(71.25,event.legs.last().amount,0.001)
        assertEquals(71.25,event.creditDelta,0.001)
        assertEquals(168.75,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="liability" }.remaining,0.001)
        assertEquals(0.0,paid.monthlyFlow("2026-10").expense,0.001)
        assertEquals(paid.raw,mutation.apply(paid).raw)
    }

    @Test fun selfLoanReturnsMoneyToSavingsAndCountsOnlyRecognizableTransfer() {
        val paid = createCanonicalLoanPaymentMutation(document,"help","2026-10-17",
            "salary","help-return",now,actualAmount=60.0).apply(document)
        val event = paid.canonicalEvents().single()
        assertEquals("transfer",event.kind)
        assertEquals("help",event.loanId)
        assertTrue(event.note.startsWith("ΕΠΙΣΤΡΟΦΗ:"))
        assertEquals(2,event.legs.size)
        assertEquals(-60.0,event.legs.first().amount,0.001)
        assertEquals(60.0,event.legs.last().amount,0.001)
        assertEquals(840.0,paid.accountBalances("2026-10-17")["salary"]!!,0.001)
        assertEquals(260.0,paid.accountBalances("2026-10-17")["savings"]!!,0.001)
        assertEquals(90.0,paid.canonicalLoanBalanceRows("2026-10-17")
            .first { it.id=="help" }.remaining,0.001)
        assertEquals(0.0,paid.monthlyFlow("2026-10").expense,0.001)
    }

    @Test fun fallbackPurposeAndZeroPresetUseActualPositiveAmount() {
        val mutation = createCanonicalLoanPaymentMutation(document,"legacy","2026-10-17",
            "salary","partial",now,actualAmount=12.34)
        val paid = mutation.apply(document)
        assertEquals("Άλλο",paid.canonicalEvents().single().category)
        assertNull(raw(paid).string("subcategory"))
        assertEquals(12.66,paid.canonicalLoanBalanceRows("2026-10-17").single { it.id=="legacy" }.remaining,0.001)
        val row = requireNotNull(document.canonicalLoanDefinition("legacy")).updated("installment",JsonPrimitive(0))
        val zero = document.copy(raw = document.raw.updated("state",
            document.state.updated("loanOverrides",JsonObject(mapOf("legacy" to row)))))
        assertEquals(0.0,zero.canonicalLoanInstallmentPaymentPlan("legacy",1,"2026-10-17")!!.amount,0.001)
        assertEquals(12.34,mutation.apply(zero).canonicalEvents().single().amount,0.001)
    }

    @Test fun pendingReplayRejectsDifferentReceiptAndChangedOutstandingOrInstallmentCount() {
        val first = createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
            "salary","first",now,actualAmount=83.47)
        val stale = createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
            "salary","stale",now,requestedInstallments=2,actualAmount=150.0)
        val pending = PendingCanonicalMutationIntent.fromMutation(first,"loan-intent")
        val paid = pending.asMutation().apply(document)
        assertTrue(pending.isSatisfiedBy(paid))
        assertEquals(paid.raw,pending.asMutation().apply(paid).raw)
        assertThrows(IllegalArgumentException::class.java) { stale.apply(paid) }
        val forged = paid.copy(raw = paid.raw.updated("state", paid.state.updated("events",
            JsonArray(listOf(raw(paid).updated("amount",JsonPrimitive(83.48)))))))
        assertTrue(!pending.isSatisfiedBy(forged))
        assertThrows(IllegalArgumentException::class.java) { pending.asMutation().apply(forged) }
        val duplicate = paid.copy(raw = paid.raw.updated("state",paid.state.updated("events",
            JsonArray(listOf(raw(paid),raw(paid))))))
        assertTrue(!pending.isSatisfiedBy(duplicate))
        assertThrows(IllegalArgumentException::class.java) { pending.asMutation().apply(duplicate) }
    }

    @Test fun exactConfirmedAmountAndCountAreRequiredWithoutRoundingOrSilentClamping() {
        for (invalid in listOf(null,0.0,-1.0,12.345,200.01,Double.NaN,Double.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) {
                createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
                    "salary","invalid",now,actualAmount=invalid)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            createCanonicalLoanPaymentMutation(document,"regular","2026-10-17",
                "salary","invalid-count",now,requestedInstallments=3,actualAmount=100.0)
        }
    }

    @Test fun rejectsForgeryOverpaymentWrongAccountAndUnlinkedInstallmentCount() {
        fun bad(draft: CanonicalTransactionEntryDraft) = assertThrows(
            IllegalArgumentException::class.java
        ) { createCanonicalTransactionEntryMutation(document,draft,"invalid",now) }
        bad(CanonicalTransactionEntryDraft(kind="expense",date="2026-10-17",
            amount=100.0,accountId="salary",loanId="unknown",installmentCount=1))
        bad(CanonicalTransactionEntryDraft(kind="expense",date="2026-10-17",
            amount=200.01,accountId="salary",loanId="regular",installmentCount=1))
        bad(CanonicalTransactionEntryDraft(kind="expense",date="2026-10-17",
            amount=100.0,accountId="salary",installmentCount=1))
        bad(CanonicalTransactionEntryDraft(kind="transfer",date="2026-10-17",
            amount=60.0,fromAccountId="salary",toAccountId="salary",loanId="help",
            note="ΕΠΙΣΤΡΟΦΗ: ΒΟΗΘΕΙΑ"))
        bad(CanonicalTransactionEntryDraft(kind="card_payment",date="2026-10-17",
            amount=80.0,fromAccountId="salary",loanId="liability",
            cardId="unrelated-card",installmentCount=1))
        assertThrows(IllegalArgumentException::class.java) {
            createCanonicalLoanPaymentMutation(document,"help","2026-10-17",
                "salary","over-help",now,actualAmount=151.0)
        }
    }
}
