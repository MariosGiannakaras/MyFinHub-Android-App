package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ExpandedFinanceMetadataProtectionTest {
    private val now = "2026-12-09T10:00:00Z"
    private val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash"}],
          "recurring":[{"id":"seed-price","name":"Seed","amount":20,"active":true,
            "priceHistory":[{"effectiveDate":"2026-12-01","amount":20,"amountMode":"fixed"}]}]},
         "state":{"events":[
          {"id":"partial","kind":"expense","recurringId":"cycle","date":"2026-12-02","amount":8,
           "category":"Food","note":"partial","accountId":"cash","legs":[{"accountId":"cash","amount":-8}],
           "recurringCycle":{"dueDate":"2026-11-30","settled":false}},
          {"id":"ordinary","kind":"expense","date":"2026-12-02","amount":5,"category":"Food",
           "note":"ordinary","accountId":"cash","legs":[{"accountId":"cash","amount":-5}]}
         ],"recurringCustom":[
          {"id":"cycle","name":"Cycle","amount":10,"active":true},
          {"id":"priced","name":"Priced","amount":30,"active":true,
           "priceHistory":[{"effectiveDate":"2026-12-01","amount":30,"amountMode":"fixed"}]},
          {"id":"ordinary-recurring","name":"Ordinary","amount":15,"active":true}],
         "settings":{"expenseAnalysis":{"categoryDefaults":{"food":"needs"},
          "overrides":[{"sourceId":"event:ordinary","direction":"expense","classification":"wants"}],
          "futureField":{"keep":true}}}}}
    """.trimIndent()).jsonObject)

    private fun editState(state: JsonObject): CanonicalFinanceDocument =
        doc.withMutableState(state, now)

    private fun rawCandidate(state: JsonObject): CanonicalFinanceDocument =
        doc.copy(raw = doc.raw.updated("state", state))

    @Test fun explicitCycleCannotBeStrippedRetypedDeletedDuplicatedOrAcknowledged() {
        val events = doc.state.array("events")
        val partial = events[0] as JsonObject
        val ordinary = events[1] as JsonObject
        assertTrue("partial" in doc.unsupportedCanonicalEventIds())
        assertFalse("ordinary" in doc.unsupportedCanonicalEventIds())
        for (replacement in listOf(
            JsonArray(listOf(JsonObject(partial - "recurringCycle"), ordinary)),
            JsonArray(listOf(partial.updated("kind", JsonPrimitive("refund")), ordinary)),
            JsonArray(listOf(ordinary)),
            JsonArray(events + partial),
            JsonArray(events + ordinary.updated("id", JsonPrimitive("partial"))),
            JsonArray(events + ordinary.updated("id", JsonPrimitive("new-cycle"))
                .updated("recurringCycle", partial["recurringCycle"])),
        )) {
            val state = doc.state.updated("events", replacement)
            assertThrows(IllegalArgumentException::class.java) { editState(state) }
            assertThrows(IllegalArgumentException::class.java) {
                rawCandidate(state).requireUnchangedExpandedFinanceMetadata(doc)
            }
        }
        val stale = EditCanonicalActivity("partial", "partial", "Food", now)
        assertThrows(IllegalArgumentException::class.java) { stale.apply(doc) }
        assertThrows(IllegalArgumentException::class.java) { DeleteCanonicalActivity("partial", now).apply(doc) }
        val queued = PendingCanonicalMutationIntent.fromMutation(stale, "old-cycle-edit")
        assertFalse(queued.isSatisfiedBy(doc))
        assertEquals(0, projectPendingMutationPrefix(doc, listOf(queued)).appliedCount)
        val changed = EditCanonicalActivity("ordinary", "edited", "Food", now).apply(doc)
        assertEquals(partial, changed.state.array("events")[0])
        assertEquals(doc.state.obj("settings")["expenseAnalysis"], changed.state.obj("settings")["expenseAnalysis"])
    }

    @Test fun datedPriceAndExplicitCycleDefinitionsAreProtectedAcrossStorageSlots() {
        assertEquals(setOf("seed-price", "cycle", "priced"), doc.expandedRecurringProtectedIds())
        val rows = doc.state.array("recurringCustom")
        val cycle = rows[0] as JsonObject
        val priced = rows[1] as JsonObject
        val ordinary = rows[2] as JsonObject
        for (replacement in listOf(
            JsonArray(listOf(cycle.updated("amount", JsonPrimitive(11)), priced, ordinary)),
            JsonArray(listOf(cycle, JsonObject(priced - "priceHistory"), ordinary)),
            JsonArray(listOf(cycle, ordinary)),
            JsonArray(rows + priced),
            JsonArray(rows + ordinary.updated("id", JsonPrimitive("seed-price"))),
        )) assertThrows(IllegalArgumentException::class.java) {
            editState(doc.state.updated("recurringCustom", replacement))
        }
        val seeded = doc.seed.array("recurring")[0] as JsonObject
        assertThrows(IllegalArgumentException::class.java) {
            editState(doc.state.updated("recurringOverrides",
                JsonObject(mapOf("seed-price" to JsonObject(seeded - "priceHistory")))))
        }
        val changed = editState(doc.state.updated("recurringCustom",
            JsonArray(listOf(cycle, priced, ordinary.updated("amount", JsonPrimitive(16))))))
        assertEquals(rows.take(2), changed.state.array("recurringCustom").take(2))
    }

    @Test fun expensePreferencesCannotBeOmittedClearedOrRebuiltByAnOrdinarySave() {
        val settings = doc.state.obj("settings")
        val analysis = settings.obj("expenseAnalysis")
        for (replacement in listOf(
            JsonObject(settings - "expenseAnalysis"),
            settings.updated("expenseAnalysis", JsonObject(emptyMap())),
            settings.updated("expenseAnalysis", JsonObject(analysis - "futureField")),
        )) assertThrows(IllegalArgumentException::class.java) {
            editState(doc.state.updated("settings", replacement))
        }
        val changed = editState(doc.state.updated("settings",
            settings.updated("unrelated", JsonPrimitive(true))))
        assertEquals(analysis, changed.state.obj("settings")["expenseAnalysis"])
    }
}
