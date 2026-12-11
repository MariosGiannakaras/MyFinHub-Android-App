package app.myfinhub.android.core.data

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Accepted #704 gross/principal/spending vectors and future-booking forecast. */
class WebLoanLiabilityReadParityTest {
    private val now = "2026-12-08T12:00:00Z"
    private val baseline = "2026-12-01"
    private val day = "2026-12-08"
    private fun row(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun payment(id: String, date: String, amount: Double, count: Int,
                        principal: Double, interest: Double, fee: Double) = row("""
      {"id":"$id","kind":"loan_payment","loanId":"loan","date":"$date","amount":$amount,
       "loanAllocation":{"principal":$principal,"interest":$interest,"fee":$fee},
       "installmentCount":$count,"accountId":"bank","category":"Δάνεια","subcategory":"Τόκοι",
       "legs":[{"accountId":"bank","amount":${-amount}}]}
    """)
    private val first = payment("p1", "2026-12-05", 25.37, 1, 20.10, 4.27, 1.0)
    private val fee = payment("fee", day, 2.0, 0, 0.0, 0.0, 2.0)
    private fun document(vararg events: JsonObject, loan: JsonObject = row("""
      {"id":"loan","name":"Δάνειο","accountingMode":"liability-repayment","total":100,
       "installment":25,"installments":4,"day":"15","defaultAccountId":"bank",
       "principalBaseline":{"date":"$baseline","principal":80}}
    """)): CanonicalFinanceDocument = CanonicalFinanceDocument(row("""
      {"seed":{"accounts":[{"id":"bank","kind":"bank","name":"Τράπεζα"}],
       "snapshots":[{"date":"2026-12-01","balances":{"bank":200}}],"loans":[$loan]},
       "state":{"settings":{},"events":${JsonArray(events.toList())}}}
    """))

    @Test fun grossLegSpendingAndPrincipalRemainIndependentIncludingFeeOnly() {
        val doc = document(first, fee)
        assertEquals(172.63, doc.accountBalances(day).getValue("bank"), .00001)
        assertEquals(7.27, doc.monthlyFlow("2026-12", day).expense, .00001)
        assertEquals(7.27, doc.categoryTotals("2026-12", day).getValue("Δάνεια"), .00001)
        val loan = doc.canonicalLoanBalanceRows(day).single()
        assertEquals(72.63, loan.remaining, .00001)
        assertEquals(3, loan.remainingInstallments)
        assertEquals(5, loan.typicalPaymentDay)
        assertEquals(CanonicalLoanPrincipalProjection.Known(59.90, baseline), loan.principal)
        val history = doc.canonicalLoanPaymentHistory(day).getValue("loan")
        assertEquals(listOf(0, 1), history.map { it.installmentCount })
        assertEquals(20.10, history.last().loanAllocation!!.principal, .00001)
        assertEquals(5.27, history.last().loanAllocation!!.spending, .00001)
        assertEquals(2.0, history.first().loanAllocation!!.fee, .00001)
    }

    @Test fun baselineEndOfDayBeforeAndUnallocatedAfterRemainDistinct() {
        val sameDay = payment("anchored", baseline, 10.0, 1, 10.0, 0.0, 0.0)
        val old = row("""{"id":"legacy","kind":"expense","loanId":"loan","date":"2026-12-06","amount":10}""")
        val doc = document(sameDay, first, old)
        fun principal(asOf: String) = doc.canonicalLoanBalanceRows(asOf).single().principal
        assertEquals(CanonicalLoanPrincipalProjection.Unknown("before-baseline"), principal("2026-11-30"))
        assertEquals(CanonicalLoanPrincipalProjection.Known(80.0, baseline), principal(baseline))
        assertEquals(CanonicalLoanPrincipalProjection.Known(59.90, baseline), principal("2026-12-05"))
        assertEquals(CanonicalLoanPrincipalProjection.Unknown("unallocated-payment"), principal(day))
        val excessive = payment("big", day, 81.0, 1, 81.0, 0.0, 0.0)
        assertEquals(CanonicalLoanPrincipalProjection.Invalid("excess-principal"),
            document(excessive).canonicalLoanBalanceRows(day).single().principal)
        assertEquals(CanonicalLoanPrincipalProjection.Invalid("duplicate-payment"),
            document(first, first).canonicalLoanBalanceRows(day).single().principal)
    }

    @Test fun malformedComponentDoesNotBecomeGrossExpenseOrVerifiedPrincipal() {
        val malformed = first.updated("loanAllocation", row("""{"principal":20.101,"interest":4.27,"fee":1}"""))
        val strings = first.updated("loanAllocation", row("""{"principal":"20.1","interest":4.27,"fee":1}"""))
        val missing = first.updated("loanAllocation", null)
        for (event in listOf(malformed, strings, missing)) {
            assertNull(event.canonicalLoanAllocation())
            assertEquals(0.0, document(event).monthlyFlow("2026-12", day).expense, .00001)
        }
        assertEquals(CanonicalLoanPrincipalProjection.Invalid("invalid-payment"),
            document(malformed).canonicalLoanBalanceRows(day).single().principal)
        assertEquals(CanonicalLoanPrincipalProjection.Unknown("unallocated-payment"),
            document(missing).canonicalLoanBalanceRows(day).single().principal)
    }

    @Test fun futureBookedCashIsReservedAndZeroInstallmentFeeDoesNotSkipACycle() {
        val booked = payment("future", "2027-01-15", 25.0, 1, 20.0, 5.0, 0.0)
        val doc = document(first, fee, booked)
        val forecast = doc.cashFlowForecast(LocalDate.parse(day), 90)
        // Dec settled, Jan already booked; Feb/Mar estimates are capped by gross.
        val future = forecast.movements.filter { it.source == "loan" }
        assertEquals(listOf("2027-02-05", "2027-03-05"), future.map { it.date.toString() })
        assertEquals(listOf(-25.0, -22.63), future.map { it.portfolioDelta })
        assertEquals(1, forecast.sourceCounts["dated_event"])
        assertEquals(100.0, forecast.projectedPortfolio, .00001)
        val onlyFee = document(fee).cashFlowForecast(LocalDate.parse(day), 30)
        assertEquals("2026-12-15", onlyFee.movements.single { it.source == "loan" }.date.toString())
    }

    @Test fun mutableSaveCannotCreateRetypeDeleteOrRewriteEvidenceAndUnrelatedSaveRoundTrips() {
        val doc = document(first)
        val original = doc.state.array("events")
        val unrelated = doc.withMutableState(doc.state.updated("unrelated", JsonPrimitive(true)), now)
        assertEquals(original, unrelated.state.array("events"))
        assertThrows(IllegalArgumentException::class.java) {
            doc.withMutableState(doc.state.updated("events", JsonArray(emptyList())), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            doc.withMutableState(doc.state.updated("events", JsonArray(listOf(first.updated("kind", JsonPrimitive("expense"))))), now)
        }
        val before = document()
        assertThrows(IllegalArgumentException::class.java) {
            before.withMutableState(before.state.updated("events", JsonArray(listOf(first))), now)
        }
        val loan = doc.seed.array("loans").single() as JsonObject
        assertThrows(IllegalArgumentException::class.java) {
            doc.withMutableState(doc.state.updated("loanOverrides", JsonObject(mapOf("loan" to loan.updated("principalBaseline", null)))), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            doc.withMutableState(doc.state.updated("loanExtra", row("""{"loan":1}""")), now)
        }
        assertTrue(isUnsupportedCanonicalEventKind("loan_payment"))
    }

    @Test fun isolatedCandidateCreatesCorrectsAndDeletesOneExplicitPostingWithoutEnablingWrites() {
        val doc = document()
        val draft = ExplicitLoanPaymentDraft("new", "loan", day, "bank", 25.37, 20.10, 4.27, 1.0, 1, "Δάνεια")
        val proposed = doc.previewExplicitLoanPayment(draft, now)
        val event = proposed.state.array("events").single() as JsonObject
        assertEquals("loan_payment", event.string("kind"))
        assertEquals(174.63, proposed.accountBalances(day).getValue("bank"), .00001)
        assertEquals(5.27, proposed.monthlyFlow("2026-12", day).expense, .00001)
        assertThrows(IllegalArgumentException::class.java) {
            doc.withMutableState(proposed.state, now)
        }
        val edited = proposed.previewExplicitLoanPayment(draft.copy(gross = 30.0, principal = 24.0, interest = 5.0),
            "2026-12-08T12:01:00Z", event)
        val changed = edited.state.array("events").single() as JsonObject
        assertEquals(event.string("createdAt"), changed.string("createdAt"))
        assertEquals(170.0, edited.accountBalances(day).getValue("bank"), .00001)
        assertEquals(6.0, edited.monthlyFlow("2026-12", day).expense, .00001)
        assertThrows(IllegalArgumentException::class.java) { edited.previewExplicitLoanPayment(draft, now, event) }
        assertThrows(IllegalArgumentException::class.java) { edited.previewRemoveExplicitLoanPayment(event) }
        assertEquals(doc.state, edited.previewRemoveExplicitLoanPayment(changed).state)
        assertEquals(0, doc.state.array("events").size)
    }

    @Test fun isolatedCandidateRejectsInvalidAllocationAnchorAccountsAndCounts() {
        val doc = document()
        val draft = ExplicitLoanPaymentDraft("new", "loan", day, "bank", 25.37, 20.10, 4.27, 1.0, 1, "Δάνεια")
        for (invalid in listOf(draft.copy(principal = 20.11), draft.copy(date = baseline),
            draft.copy(accountId = "missing"), draft.copy(completedInstallments = 5),
            draft.copy(category = ""), draft.copy(gross = 81.0, principal = 81.0, interest = 0.0, fee = 0.0))) {
            assertThrows(IllegalArgumentException::class.java) { doc.previewExplicitLoanPayment(invalid, now) }
        }
        val feeOnly = doc.previewExplicitLoanPayment(draft.copy(gross = 2.0, principal = 0.0, interest = 0.0,
            fee = 2.0, completedInstallments = 0), now)
        assertEquals(4, feeOnly.canonicalLoanBalanceRows(day).single().remainingInstallments)
        val overGross = doc.previewExplicitLoanPayment(draft.copy(gross = 101.0, principal = 0.0, interest = 101.0,
            fee = 0.0, completedInstallments = 1), now)
        assertEquals(0.0, overGross.canonicalLoanBalanceRows(day).single().remaining, .00001)
    }

}
