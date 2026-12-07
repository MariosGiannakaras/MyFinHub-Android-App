package app.myfinhub.android.core.data

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class WebHistoricalRecurringAllocationParityTest {
    private fun date(value: String) = LocalDate.parse(value)
    private fun doc(status: String = "confirmed", partAmount: String = "10", duplicate: Boolean = false) =
        CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"credit-card","kind":"credit"}],
          "recurring":[{"id":"plan","amount":30,"day":15,"active":true,"accountId":"cash","category":"Home",
            "firstExpectedDate":"2026-10-25"}],
          "transactions":[
            {"id":"direct","date":"2026-10-10","type":"expense","amount":30,"accountId":"cash","recurringId":"plan"},
            {"id":"split","date":"2026-10-10","type":"expense","amount":20,"accountId":"cash"},
            {"id":"credit","date":"2026-10-03","type":"expense","amount":30,"accountId":"credit-card","recurringId":"plan"},
            {"id":"unlinked","date":"2026-10-04","type":"expense","amount":30,"accountId":"cash"}
          ]},"state":{"events":[
            {"id":"refund","date":"2026-10-02","kind":"refund","amount":30,"recurringId":"plan"},
            {"id":"future","date":"2026-10-30","kind":"expense","amount":30,"recurringId":"plan"}
          ],"reviewDecisions":{"split":{"status":"$status","semanticKind":"split","parts":[
            {"id":"p1","amount":$partAmount,"kind":"expense","recurringId":"plan"},
            {"id":"${if (duplicate) "p1" else "p2"}","amount":10,"kind":"expense"}
          ]}}}}
        """.trimIndent()).jsonObject)

    @Test fun confirmedAllocationIsOneReadOnlyPaymentAndNeverCreatesLedgerEntries() {
        val d = doc()
        val before = d.raw
        val item = d.allCanonicalRecurringItems().single()
        val asOf = date("2026-10-11")
        assertEquals(2, d.canonicalRecurringPaymentHistory("plan", asOf).paymentCount)
        assertEquals(0, d.canonicalRecurringPaymentHistory("plan", date("2026-10-09")).paymentCount)
        assertEquals(10, d.canonicalTypicalRecurringPaymentDay(item, asOf))
        assertEquals(date("2026-11-10"), d.nextCanonicalRecurringDate(item, asOf))
        val actual = d.canonicalRecurringActualPayments("plan", "2026-10-01", "2026-10-11")
        assertEquals(2, actual.count)
        assertEquals(40.0, actual.totalAmount, 0.001)
        assertEquals(setOf("direct", "split"), actual.records.map { it.legacyTransactionId }.toSet())
        assertEquals(10.0, actual.records.single { it.legacyTransactionId == "split" }.amount, 0.001)
        assertTrue(d.canonicalBudgetProjectedCommitments("2026-10", "2026-10-11").isEmpty())
        assertEquals(before, d.raw)
    }

    @Test fun snoozedInvalidAndDuplicatePartsCannotAttributeOrRoundPayments() {
        listOf(doc(status = "snoozed"), doc(partAmount = "9.999"), doc(duplicate = true),
            doc(partAmount = "\"10\""), doc(partAmount = "9")).forEach { d ->
            val payments = d.canonicalRecurringActualPayments("plan", "2026-10-01", "2026-10-11")
            assertEquals(1, payments.count)
            assertEquals(30.0, payments.totalAmount, 0.001)
        }
    }

    @Test fun futureExpenseAndNonExpenseLinkDoNotTrainTypicalDateOrSettleEarly() {
        val d = doc()
        val item = d.allCanonicalRecurringItems().single().copy(firstExpectedDate = null)
        assertEquals(15, d.canonicalTypicalRecurringPaymentDay(item, date("2026-10-05")))
        assertEquals(date("2026-10-15"), d.nextCanonicalRecurringDate(item, date("2026-10-05")))
        assertEquals(10, d.canonicalTypicalRecurringPaymentDay(item, date("2026-10-11")))
        val quarterly = item.copy(firstExpectedDate = "2026-10-25", recurrenceInterval = 3)
        assertEquals(date("2027-01-25"), d.nextCanonicalRecurringDate(quarterly, date("2026-10-11")))
        assertEquals(date("2026-10-25"), d.nextCanonicalRecurringDate(quarterly, date("2026-10-05")))
        assertEquals(date("2027-01-25"), d.nextCanonicalRecurringDate(quarterly, date("2026-10-25")))
        val unpaid = quarterly.copy(id = "unknown")
        assertEquals(date("2026-10-25"), d.nextCanonicalRecurringDate(unpaid, date("2026-10-25")))
        val laterAnchor = item.copy(firstExpectedDate = "2026-12-25")
        assertEquals(date("2026-12-25"), d.nextCanonicalRecurringDate(laterAnchor, date("2026-10-11")))
    }

    @Test fun budgetCommitmentsUseOnlyExplicitExpenseLinks() {
        val d = doc()
        val withoutFuture = d.state.updated("events", JsonArray(d.state.array("events")
            .filterIsInstance<JsonObject>().filter { it.string("kind") == "refund" }))
        val historicalOnly = CanonicalFinanceDocument(d.raw.updated("state", withoutFuture))
        assertTrue(historicalOnly.canonicalBudgetProjectedCommitments("2026-10", "2026-10-11").isEmpty())
        val deleted = withoutFuture.updated("deleted", JsonArray(listOf(JsonPrimitive("direct"), JsonPrimitive("split"))))
        val noHistory = CanonicalFinanceDocument(d.raw.updated("state", deleted))
        assertEquals(listOf("plan"), noHistory.canonicalBudgetProjectedCommitments("2026-10", "2026-10-11").map { it.id })
    }

    @Test fun changedConfirmedParentMustRemainBalancedAndKeepAccountIdentity() {
        val d = doc()
        val parent = d.seed.array("transactions").filterIsInstance<JsonObject>().single { it.string("id") == "split" }
        fun candidate(row: JsonObject) = d.state.updated("overrides", JsonObject(mapOf("split" to row)))
        val valid = candidate(parent.updated("note", JsonPrimitive("new note")))
        assertEquals(valid, d.withMutableState(valid, "2026-10-11T00:00:00Z").state)
        listOf(parent.updated("amount", JsonPrimitive(21)),
            parent.updated("amount", JsonPrimitive("20")),
            parent.updated("accountId", JsonPrimitive("credit-card")),
            parent.updated("accountId", JsonPrimitive("missing"))).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                d.withMutableState(candidate(invalid), "2026-10-11T00:00:00Z")
            }
        }
        // Unchanged malformed historical review is not rewritten on an unrelated mutation.
        val irregular = doc(partAmount = "9")
        val unrelated = irregular.state.updated("settings", JsonObject(emptyMap()))
        assertEquals(unrelated, irregular.withMutableState(unrelated, "2026-10-11T00:00:00Z").state)
        assertEquals(d.state, d.withMutableState(d.state, "2026-10-11T00:00:00Z").state)
    }

    @Test fun modernSplitCannotIntroduceHistoricalRecurringAttribution() {
        val d = doc()
        val event = Json.parseToJsonElement("""{"id":"invalid","kind":"split","parts":[{"id":"p","recurringId":"plan"}]}""").jsonObject
        val next = d.state.updated("events", JsonArray(d.state.array("events") + event))
        assertThrows(IllegalArgumentException::class.java) {
            d.withMutableState(next, "2026-10-11T00:00:00Z")
        }
    }
}
