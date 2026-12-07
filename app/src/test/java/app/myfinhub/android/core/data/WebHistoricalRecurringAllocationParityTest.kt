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

    // The read fixture deliberately includes an invalid active credit link. For
    // write tests, keep a valid baseline and independently cover that rejection.
    private fun validWriteDocument(partAmount: String = "10"): CanonicalFinanceDocument {
        val d = doc(partAmount = partAmount)
        val seed = d.seed.updated("transactions", JsonArray(d.seed.array("transactions")
            .filterIsInstance<JsonObject>().filter { it.string("id") != "credit" }))
        return d.copy(raw = d.raw.updated("seed", seed))
    }

    @Test fun changedConfirmedParentMustRemainBalancedAndKeepAccountIdentity() {
        val d = validWriteDocument()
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
        val malformed = validWriteDocument(partAmount = "9")
        val decision = requireNotNull(malformed.reviewDecision("split"))
        val unlinked = decision.updated("parts", JsonArray(decision.array("parts")
            .filterIsInstance<JsonObject>().map { it.updated("recurringId", null) }))
        val irregular = malformed.copy(raw = malformed.raw.updated("state", malformed.state.updated(
            "reviewDecisions", malformed.state.obj("reviewDecisions").updated("split", unlinked))))
        val unrelated = irregular.state.updated("settings", JsonObject(emptyMap()))
        assertEquals(unrelated, irregular.withMutableState(unrelated, "2026-10-11T00:00:00Z").state)
        assertEquals(d.state, d.withMutableState(d.state, "2026-10-11T00:00:00Z").state)
    }

    @Test fun modernSplitCannotIntroduceHistoricalRecurringAttribution() {
        val d = validWriteDocument()
        val event = Json.parseToJsonElement("""{"id":"invalid","kind":"split","parts":[{"id":"p","recurringId":"plan"}]}""").jsonObject
        val next = d.state.updated("events", JsonArray(d.state.array("events") + event))
        assertThrows(IllegalArgumentException::class.java) {
            d.withMutableState(next, "2026-10-11T00:00:00Z")
        }
    }
    @Test fun unrelatedWritesRejectEveryInvalidActiveHistoricalLinkWithoutRewritingReads() {
        val badCredit = doc()
        val badSplit = validWriteDocument(partAmount = "9")
        val d = validWriteDocument()
        val direct = d.seed.array("transactions").filterIsInstance<JsonObject>().single { it.string("id") == "direct" }
        val invalidReferences = listOf(JsonPrimitive("missing"), JsonPrimitive(123), JsonObject(emptyMap()))
            .map { link -> d.copy(raw = d.raw.updated("state", d.state.updated("overrides",
                JsonObject(mapOf("direct" to direct.updated("recurringId", link)))))) }
        for (invalid in listOf(badCredit, badSplit) + invalidReferences) {
            val before = invalid.raw
            assertThrows(IllegalArgumentException::class.java) {
                invalid.withMutableState(invalid.state.updated("settings", JsonObject(emptyMap())),
                    "2026-10-11T00:00:00Z")
            }
            assertEquals(before, invalid.raw)
        }
    }

    @Test fun dependentAccountRecurringAndIdentityChangesRevalidateUntouchedParents() {
        val d = validWriteDocument()
        val now = "2026-10-11T00:00:00Z"
        val recurring = d.seed.array("recurring").single().jsonObject
        val accountChange = JsonObject(mapOf("accountOverrides" to JsonObject(mapOf("cash" to
            JsonObject(mapOf("kind" to JsonPrimitive("credit")))))))
        val duplicateRecurring = d.state.updated("recurringCustom", JsonArray(listOf(recurring)))
        val split = d.seed.array("transactions").filterIsInstance<JsonObject>().single { it.string("id") == "split" }
        val changedIdentity = d.state.updated("overrides", JsonObject(mapOf("split" to
            split.updated("id", JsonPrimitive("renamed")))))
        listOf(d.state.updated("settings", accountChange), duplicateRecurring, changedIdentity).forEach { state ->
            assertThrows(IllegalArgumentException::class.java) { d.withMutableState(state, now) }
        }
        // Archiving a recurring definition preserves its historical identity.
        val archived = d.state.updated("recurringOverrides", JsonObject(mapOf("plan" to
            recurring.updated("active", JsonPrimitive(false)))))
        assertEquals(archived, d.withMutableState(archived, now).state)
    }

    @Test fun tombstonedSeedEvidenceIsNotAnActiveLinkButReactivationIsValidated() {
        val d = doc()
        val now = "2026-10-11T00:00:00Z"
        val tombstone = d.state.updated("deleted", JsonArray(listOf(JsonPrimitive("credit"))))
        val deleted = d.withMutableState(tombstone, now)
        assertEquals(tombstone, deleted.state)
        assertEquals(d.seed, deleted.seed)
        assertThrows(IllegalArgumentException::class.java) { deleted.withMutableState(d.state, now) }
    }

    @Test fun unchangedModernNestedRecurringIdBlocksSaveButRemovingItIsAllowed() {
        val d = validWriteDocument()
        val event = Json.parseToJsonElement("""{"id":"invalid","kind":"split","parts":[{"id":"p","recurringId":"plan"}]}""").jsonObject
        val imported = d.copy(raw = d.raw.updated("state", d.state.updated("events", JsonArray(d.state.array("events") + event))))
        assertThrows(IllegalArgumentException::class.java) {
            imported.withMutableState(imported.state.updated("settings", JsonObject(emptyMap())), "2026-10-11T00:00:00Z")
        }
        assertEquals(d.state, imported.withMutableState(d.state, "2026-10-11T00:00:00Z").state)
    }

}
