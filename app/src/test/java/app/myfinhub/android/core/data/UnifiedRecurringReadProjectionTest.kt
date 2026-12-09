package app.myfinhub.android.core.data

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

/** Deployed v1.7.6 recurring.ts, forecast.ts and budgets.ts evidence-bounded
 * arrears apply to legacy definitions too; no new ledger events are posted. */
class UnifiedRecurringReadProjectionTest {
    private val today = LocalDate.parse("2026-12-20")
    private fun document(recurring: String, events: String = "") = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","name":"Cash","kind":"cash"}],
          "snapshots":[{"date":"2026-12-01","balances":{"cash":1000}}],
          "recurring":[$recurring]},
         "state":{"events":[$events],"settings":{}}}
    """.trimIndent()).jsonObject)
    private val rent = """{"id":"rent","name":"Rent","active":true,"amount":40,
        "accountId":"cash","category":"Home","day":10}"""
    private fun linked(id: String, date: String, amount: Int = 40) =
        """{"id":"$id","kind":"expense","recurringId":"rent","date":"$date",
          "amount":$amount,"category":"Home","accountId":"cash","legs":[{"accountId":"cash","amount":-$amount}]}"""

    @Test fun previousMonthRequiresEvidenceAndOlderMissingMonthsNeverAccumulate() {
        val noHistory = document(rent)
        val item = noHistory.allCanonicalRecurringItems().single()
        assertEquals(listOf(LocalDate.parse("2026-12-10")),noHistory.expandedRecurringCycles(item,today).overdue)
        val earlier = document(rent,linked("old","2026-09-10"))
        val cycles = earlier.expandedRecurringCycles(earlier.allCanonicalRecurringItems().single(),today)
        assertEquals(listOf(LocalDate.parse("2026-11-10"),LocalDate.parse("2026-12-10")),cycles.overdue)
        assertEquals(LocalDate.parse("2027-01-10"),cycles.next)
        val before = earlier.raw
        val forecast = earlier.cashFlowForecast(today,30).movements.filter { it.source=="recurring" }
        assertEquals(setOf("2026-11-10","2026-12-10"),forecast.mapNotNull { it.originalDueDate?.toString() }.toSet())
        assertEquals(3,forecast.size)
        assertEquals(-120.0,forecast.sumOf { it.portfolioDelta },0.001)
        val commitments = earlier.canonicalBudgetProjectedCommitments("2026-12",today.toString())
        assertEquals(80.0,commitments.sumOf { it.amount },0.001)
        assertTrue(commitments.all { it.date==today.toString() && it.originalDueDate!=null })
        assertTrue(earlier.canonicalBudgetProjectedCommitments("2026-11",today.toString()).isEmpty())
        assertEquals(before,earlier.raw)
    }

    @Test fun futureBookedLegacyPaymentSettlesOneCycleAndDoesNotForecastTwice() {
        val data = document(rent,linked("future","2027-01-10"))
        val forecast = data.cashFlowForecast(today,30)
        assertEquals(1,forecast.movements.count { it.source=="recurring" })
        assertEquals(LocalDate.parse("2026-12-10"),forecast.movements.single { it.source=="recurring" }.originalDueDate)
        assertEquals(1,forecast.movements.count { it.source=="dated_event" })
        assertTrue(data.canonicalBudgetProjectedCommitments("2027-01",today.toString()).isEmpty())
        assertEquals(0.0,data.recurringCycleRemaining(data.allCanonicalRecurringItems().single(),
            LocalDate.parse("2027-01-10"),LocalDate.parse("2027-01-20"))!!,0.001)
    }

    @Test fun nonmonthlyLinkedChargeUsesOnlyOneDisjointCycleWindow() {
        val quarterly = """{"id":"rent","name":"Rent","active":true,"amount":40,
          "accountId":"cash","category":"Home","firstExpectedDate":"2026-07-10",
          "recurrenceUnit":"month","recurrenceInterval":3}"""
        val data = document(quarterly,linked("late","2026-11-10"))
        val item = data.allCanonicalRecurringItems().single()
        assertTrue(data.expandedRecurringCycles(item,today).overdue.isEmpty())
        assertEquals(LocalDate.parse("2027-01-10"),data.nextCanonicalRecurringDate(item,today))
        assertEquals(0.0,data.recurringCycleRemaining(item,LocalDate.parse("2026-10-10"),today)!!,0.001)
        assertEquals(40.0,data.recurringCycleRemaining(item,LocalDate.parse("2027-01-10"),today)!!,0.001)
    }

    @Test fun malformedDatedRangeDoesNotInheritUndatedForecastCompatibility() {
        val malformed = """{"id":"rent","name":"Rent","active":true,"amount":25,
          "amountMode":"variable","estimateMax":40,"accountId":"cash",
          "firstExpectedDate":"2026-12-25",
          "priceHistory":[{"effectiveDate":"2026-12-01","amount":25,
          "amountMode":"variable","estimateMax":40}]}"""
        val data = document(malformed)
        val before = data.raw
        val result = data.cashFlowForecast(today,30)
        assertTrue(result.movements.none { it.source == "recurring" })
        assertTrue(result.omitted.contains("Άγνωστο υπολειπόμενο ποσό: Rent · 2026-12-25"))
        assertEquals(1000.0,result.projectedPortfolio,0.001)
        assertEquals(before,data.raw)
    }

    @Test fun reportCutoffUsesDatedPresetAndUnknownPreEvidenceIsNotLatestPrice() {
        val dated = """{"id":"dated","name":"Dated","active":true,"amount":30,"amountMode":"fixed",
          "accountId":"cash","category":"Home","day":15,
          "priceHistory":[{"effectiveDate":"2026-11-01","amount":10,"amountMode":"fixed"},
          {"effectiveDate":"2026-12-15","amount":20,"amountMode":"fixed"},
          {"effectiveDate":"2027-01-01","amount":30,"amountMode":"fixed"}]}"""
        val data = document("$rent,$dated")
        val before = data.raw
        assertEquals(40.0,data.recurringMonthlyEstimateAt(LocalDate.parse("2026-10-31")).knownTotal,0.001)
        assertEquals(1,data.recurringMonthlyEstimateAt(LocalDate.parse("2026-10-31")).unknownDatedCount)
        assertEquals(50.0,data.canonicalOperationalReportSnapshot("2026-11").recurring,0.001)
        assertEquals(50.0,data.canonicalOperationalReportSnapshot("2026-12","2026-12-10").recurring,0.001)
        assertEquals(60.0,data.canonicalReportInsightSignals("2026-12","2026-12-20").recurringMonthlyTotal,0.001)
        val earlier = data.canonicalReportInsightSignals("2026-10")
        assertEquals(40.0,earlier.recurringMonthlyTotal,0.001)
        assertEquals(1,earlier.recurringUnknownDatedCount)
        assertNull(earlier.recurringBurden)
        assertEquals(before,data.raw)
    }
}
