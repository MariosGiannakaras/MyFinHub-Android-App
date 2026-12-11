package app.myfinhub.android.core.data

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ExpandedRecurringCyclesTest {
    private val today = LocalDate.parse("2026-12-09")
    private val november = LocalDate.parse("2026-11-30")
    private val december = LocalDate.parse("2026-12-30")
    private val january = LocalDate.parse("2027-01-30")
    private val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash","openingBalance":100}],
          "recurring":[{"id":"rent","name":"Rent","active":true,"amount":30,"amountMode":"fixed",
           "accountId":"cash","category":"Home","day":30,"firstExpectedDate":"2026-11-30",
           "priceHistory":[{"effectiveDate":"2026-11-01","amount":10,"amountMode":"fixed"},
             {"effectiveDate":"2026-12-01","amount":20,"amountMode":"fixed"},
             {"effectiveDate":"2027-01-01","amount":30,"amountMode":"fixed"}]}]},
         "state":{"events":[
          {"id":"partial","kind":"expense","recurringId":"rent","date":"2026-12-02",
           "createdAt":"2026-12-02T10:00:00Z","amount":4,"category":"Home","note":"partial",
           "accountId":"cash","legs":[{"accountId":"cash","amount":-4}],
           "recurringCycle":{"dueDate":"2026-11-30","settled":false}}]}}
    """.trimIndent()).jsonObject)
    private fun item(data: CanonicalFinanceDocument = doc) = data.allCanonicalRecurringItems().single()
    private fun add(data: CanonicalFinanceDocument, id: String, posting: String, due: String, amount: Double,
                    settled: Boolean): CanonicalFinanceDocument {
        val row = (doc.state.array("events").single() as JsonObject)
            .updated("id", JsonPrimitive(id)).updated("date", JsonPrimitive(posting))
            .updated("amount", JsonPrimitive(amount))
            .updated("legs", JsonArray(listOf(JsonObject(mapOf(
                "accountId" to JsonPrimitive("cash"), "amount" to JsonPrimitive(-amount))))))
            .updated("recurringCycle", JsonObject(mapOf(
                "dueDate" to JsonPrimitive(due), "settled" to JsonPrimitive(settled))))
        return data.copy(raw = data.raw.updated("state",
            data.state.updated("events", JsonArray(data.state.array("events") + row))))
    }

    @Test fun pricePointsAndLatePartialPaymentUseDueDateWithoutChangingActualCashMonth() {
        val recurring = item()
        assertNull(recurring.canonicalRecurringPriceAt(LocalDate.parse("2026-10-31")))
        assertEquals(10.0, recurring.canonicalRecurringPriceAt(november)!!.amount, 0.001)
        assertEquals(20.0, recurring.canonicalRecurringPriceAt(december)!!.amount, 0.001)
        assertEquals(30.0, recurring.canonicalRecurringPriceAt(january)!!.amount, 0.001)
        assertEquals(6.0, doc.recurringCycleRemaining(recurring, november, today)!!, 0.001)
        assertEquals(20.0, doc.recurringCycleRemaining(recurring, december, today)!!, 0.001)
        assertEquals(december, doc.nextCanonicalRecurringDate(recurring, today))
        assertEquals(listOf(november), doc.expandedRecurringCycles(recurring, today).overdue)
        val actual = doc.canonicalRecurringActualPayments("rent", "2026-12-01", today.toString())
        assertEquals(4.0, actual.totalAmount, 0.001)
        assertEquals("2026-12-02", actual.records.single().dateIso)
        assertEquals(november.toString(), actual.records.single().cycleDueDateIso)
        assertEquals(false, actual.records.single().cycleSettled)
    }

    @Test fun forecastAndCurrentBudgetIncludeOnlyUnpaidRemainderAndDatedFuturePrice() {
        val forecast = doc.cashFlowForecast(today, 60).movements.filter { it.source == "recurring" }
        assertEquals(listOf(today, december, january), forecast.map { it.date })
        assertEquals(listOf(-6.0, -20.0, -30.0), forecast.map { it.portfolioDelta })
        assertEquals(november, forecast.first().originalDueDate)
        assertEquals(2, doc.canonicalBudgetProjectedCommitments("2026-12", today.toString()).size)
        assertEquals(26.0, doc.canonicalBudgetProjectedCommitments("2026-12", today.toString())
            .sumOf { it.amount }, 0.001)
        assertEquals(30.0, doc.canonicalBudgetProjectedCommitments("2027-01", today.toString())
            .sumOf { it.amount }, 0.001)
        assertTrue(doc.canonicalBudgetProjectedCommitments("2026-11", today.toString()).isEmpty())
    }

    @Test fun prepaymentClosesItsOwnFutureCycleAndExplicitFinalSettlementClosesArrears() {
        val paid = add(add(doc, "final", "2026-12-04", november.toString(), 1.0, true),
            "prepaid", "2026-12-05", january.toString(), 1.0, true)
        assertEquals(0.0, paid.recurringCycleRemaining(item(paid), november, today)!!, 0.001)
        assertEquals(0.0, paid.recurringCycleRemaining(item(paid), january, today)!!, 0.001)
        assertEquals(december, paid.nextCanonicalRecurringDate(item(paid), today))
        assertTrue(paid.expandedRecurringCycles(item(paid), today).overdue.isEmpty())
        assertEquals(listOf(december), paid.cashFlowForecast(today, 60).movements
            .filter { it.source == "recurring" }.map { it.date })
    }

    @Test fun nonFinalExhaustedEstimateAndConflictingCycleDatesStayUnknown() {
        val exhausted = add(doc, "more", "2026-12-03", november.toString(), 6.0, false)
        assertNull(exhausted.recurringCycleRemaining(item(exhausted), november, today))
        val conflicting = add(doc, "conflict", "2026-12-03", "2026-11-29", 1.0, false)
        assertNull(conflicting.recurringCycleRemaining(item(conflicting), november, today))
        val invalidPrice = item().copy(amount = 99.0)
        assertNull(invalidPrice.canonicalRecurringPriceAt(january))
        assertThrows(IllegalArgumentException::class.java) {
            createCanonicalRecurringPaymentMutation(doc, "rent", today.toString(), "cash", "unsafe",
                "2026-12-09T10:00:00Z")
        }
        // Old generic linked expense drafts must not silently settle the new contract.
        val ordinary = JsonObject((doc.state.array("events").single() as JsonObject) - "recurringCycle")
            .updated("id", JsonPrimitive("old-draft"))
        assertThrows(IllegalArgumentException::class.java) {
            doc.withMutableState(doc.state.updated("events", JsonArray(doc.state.array("events") + ordinary)),
                "2026-12-09T10:00:00Z")
        }
    }

    @Test fun nonmonthlyMonthEndAnchorDoesNotDriftAfterFebruary() {
        val yearly = item().copy(firstExpectedDate = "2024-02-29", recurrenceUnit = "year",
            recurrenceInterval = 1, priceHistory = null)
        val noPayments = doc.copy(raw = doc.raw.updated("state", doc.state.updated("events", JsonArray(emptyList()))))
        assertEquals(LocalDate.parse("2028-02-29"),
            noPayments.expandedRecurringCycles(yearly, LocalDate.parse("2027-03-01")).next)
    }
}
