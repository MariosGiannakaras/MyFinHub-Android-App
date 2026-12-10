package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ReviewedExpenseAnalysisEditTest {
    private val now = "2026-12-09T12:00:00Z"
    private val month = "2026-12"
    private val asOf = "2026-12-09"
    private val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash"}]},
         "state":{"settings":{"categoryIdentities":{
           "food":{"id":"food","kind":"expense","label":"Food","aliases":["Old food"]}},
           "expenseAnalysis":{"categoryDefaults":{"food":"needs"},"overrides":[
             {"sourceId":"event:expense","direction":"refund","classification":"wants"},
             {"sourceId":"event:deleted","direction":"expense","classification":"needs"}
           ],"future":{"retain":true}},"unrelated":true},
           "events":[{"id":"expense","kind":"expense","date":"2026-12-01","amount":7.01,"category":"Food",
           "legs":[{"accountId":"cash","amount":-7.01}],"note":"Coffee"}]},
         "futureRoot":42}
    """.trimIndent()).jsonObject)

    private fun CanonicalFinanceDocument.prefs() = settingsObject().obj("expenseAnalysis")
    private fun CanonicalFinanceDocument.allocation() =
        requireNotNull(canonicalExpenseAnalysis(month,asOf)).allocations.single()
    private fun CanonicalFinanceDocument.withSettings(settings: JsonObject) =
        copy(raw = raw.updated("state",state.updated("settings",settings)))
    private fun CanonicalFinanceDocument.withEvents(events: JsonArray) =
        copy(raw = raw.updated("state",state.updated("events",events)))
    private fun assertOnlyMetadataChanged(before: CanonicalFinanceDocument, after: CanonicalFinanceDocument) {
        assertEquals(before.seed,after.seed)
        assertEquals(before.raw - "state" - "updatedAt", after.raw - "state" - "updatedAt")
        assertEquals(before.state - "settings",after.state - "settings")
        assertEquals(before.settingsObject() - "expenseAnalysis",after.settingsObject() - "expenseAnalysis")
        assertEquals(before.accountBalances(asOf),after.accountBalances(asOf))
        assertEquals(before.monthlyFlow(month,asOf),after.monthlyFlow(month,asOf))
    }

    @Test fun reviewedExpenseOverrideRoundTripsAndPreservesRefundHistoryAndUnknownFields() {
        val review = ReviewedExpenseAnalysisEdit.allocation(base,month,asOf,base.allocation(),
            CanonicalExpenseClass.UNCLASSIFIED,now)
        val restored = ReviewedExpenseAnalysisEdit.fromPayload(Json.parseToJsonElement(review.payload.toString()).jsonObject)
        val result = restored.applyCandidate(base)
        assertOnlyMetadataChanged(base,result)
        assertEquals(CanonicalExpenseClass.UNCLASSIFIED,result.allocation().classification)
        assertEquals(CanonicalExpenseClass.UNCLASSIFIED,result.allocation().explicit)
        assertEquals(base.prefs()["future"],result.prefs()["future"])
        assertEquals(base.prefs().array("overrides"),JsonArray(result.prefs().array("overrides").take(2)))
        assertTrue(restored.candidateSatisfiedBy(result))
        assertEquals(result.raw,restored.applyCandidate(result).raw)
        // The ordinary metadata guard still rejects direct protected saves.
        assertThrows(IllegalArgumentException::class.java) {
            result.requireUnchangedExpandedFinanceMetadata(base)
        }
        val cleared = ReviewedExpenseAnalysisEdit.allocation(result,month,asOf,result.allocation(),null,now)
            .applyCandidate(result)
        assertEquals(CanonicalExpenseClass.NEEDS,cleared.allocation().classification)
        assertNull(cleared.allocation().explicit)
        assertEquals(base.prefs(),cleared.prefs())
    }

    @Test fun clearCategoryRetainsEmptyPreferencesAndNoopDoesNotCreateObject() {
        val identity = base.settingsObject().obj("categoryIdentities").obj("food")
        val emptied = base.withSettings(base.settingsObject().updated("expenseAnalysis",
            JsonObject(mapOf("categoryDefaults" to base.prefs().obj("categoryDefaults"),
                "overrides" to JsonArray(emptyList())))))
        val result = ReviewedExpenseAnalysisEdit.category(emptied,"food",identity,
            CanonicalExpenseClass.NEEDS,null,now).applyCandidate(emptied)
        assertTrue(result.prefs().obj("categoryDefaults").isEmpty())
        assertTrue(result.prefs().array("overrides").isEmpty())
        assertTrue("expenseAnalysis" in result.settingsObject())
        assertOnlyMetadataChanged(emptied,result)
        val absent = base.withSettings(JsonObject(base.settingsObject() - "expenseAnalysis"))
        val noop = ReviewedExpenseAnalysisEdit.category(absent,"food",identity,null,null,now).applyCandidate(absent)
        assertEquals(absent.raw,noop.raw)
        assertFalse("expenseAnalysis" in noop.settingsObject())
    }

    @Test fun staleSourceOrConcurrentPreferenceAndRenamedIdentityNeverSilentlyReclassify() {
        val review = ReviewedExpenseAnalysisEdit.allocation(base,month,asOf,base.allocation(),
            CanonicalExpenseClass.WANTS,now)
        val original = base.state.array("events").single().jsonObject
        val changed = base.withEvents(JsonArray(listOf(original.updated("note",JsonPrimitive("New")))))
        assertThrows(IllegalArgumentException::class.java) { review.applyCandidate(changed) }
        val refunded = base.withEvents(JsonArray(listOf(original.updated("kind",JsonPrimitive("refund")))))
        assertThrows(IllegalArgumentException::class.java) { review.applyCandidate(refunded) }
        val identity = base.settingsObject().obj("categoryIdentities").obj("food")
        val category = ReviewedExpenseAnalysisEdit.category(base,"food",identity,
            CanonicalExpenseClass.NEEDS,CanonicalExpenseClass.UNCLASSIFIED,now)
        val concurrentlyEdited = category.applyCandidate(base)
        assertThrows(IllegalArgumentException::class.java) { review.applyCandidate(concurrentlyEdited) }
        val renamed = base.withSettings(base.settingsObject().updated("categoryIdentities",JsonObject(
            mapOf("food" to identity.updated("label",JsonPrimitive("New food"))))))
        assertThrows(IllegalArgumentException::class.java) { category.applyCandidate(renamed) }
        assertFalse(review.candidateSatisfiedBy(refunded))
    }

    @Test fun enabledAnalyticalIntentReplaysExactlyAndRetainsConflicts() {
        assertTrue(EXPENSE_ANALYSIS_WRITES_ENABLED)
        val recipe = ReviewedExpenseAnalysisEdit.allocation(base,month,asOf,base.allocation(),
            CanonicalExpenseClass.WANTS,now)
        val queued = PendingCanonicalMutationIntent.fromMutation(recipe,"analysis-1")
        assertEquals(PendingMutationKind.EXPENSE_ANALYSIS_EDIT,queued.kind)
        val restored = queued.asMutation() as ReviewedExpenseAnalysisEdit
        val candidate = restored.applyCandidate(base)
        requireExactReviewedAtomicSave(base,candidate,restored)
        assertSame(restored,restored.reviewedAtomicSaveRecipeOrNull())
        assertThrows(IllegalArgumentException::class.java) {
            requireExactReviewedAtomicSave(base,candidate.withSettings(
                candidate.settingsObject().updated("unrelated",JsonPrimitive(false))),restored)
        }
        assertEquals(candidate,restored.apply(base))
        assertOnlyMetadataChanged(base,candidate)
        assertTrue(restored.candidateSatisfiedBy(candidate))
        assertTrue(queued.isSatisfiedBy(candidate))
        assertFalse(queued.isSatisfiedBy(base))
        val uncertain = queued.copy(syncState = PendingMutationSyncState.NEEDS_REVIEW)
        // A missing target is already an exact deletion receipt, so use a
        // still-existing target when checking retention of an unsatisfied tail.
        val ordinary = PendingCanonicalMutationIntent.fromMutation(DeleteCanonicalActivity("expense",now),"ordinary")
        val alreadyAbsent = PendingCanonicalMutationIntent.fromMutation(DeleteCanonicalActivity("ordinary",now),"absent")
        assertEquals(listOf(ordinary),nextPendingReplayBatch(listOf(ordinary,queued),false))
        assertEquals(listOf(queued),nextPendingReplayBatch(listOf(queued,ordinary),false))
        assertTrue(nextPendingReplayBatch(listOf(uncertain,ordinary),false).isEmpty())
        assertEquals(listOf(uncertain),nextPendingReplayBatch(listOf(uncertain,ordinary),true))
        assertTrue(reconcileSatisfiedPendingMutations(candidate,listOf(uncertain)).isEmpty())
        assertFalse(ordinary.isSatisfiedBy(candidate))
        assertTrue(alreadyAbsent.isSatisfiedBy(candidate))
        assertEquals(listOf(ordinary),reconcileSatisfiedPendingMutations(candidate,listOf(uncertain,ordinary)))
        assertTrue(reconcileSatisfiedPendingMutations(candidate,listOf(uncertain,alreadyAbsent)).isEmpty())
        assertEquals(listOf(ordinary),reconcileSatisfiedPendingMutations(candidate,listOf(uncertain,alreadyAbsent,ordinary)))
        requireReconstructablePendingQueue(base,listOf(queued,ordinary))
        val projection = projectPendingMutationPrefix(base,listOf(queued))
        assertEquals(1,projection.appliedCount)
        assertNull(projection.blockedIntentId)
        assertEquals(candidate,projection.document)
        val changed = base.withEvents(JsonArray(listOf(base.state.array("events").single().jsonObject
            .updated("note",JsonPrimitive("Changed independently")))))
        assertFalse(queued.isSatisfiedBy(changed))
        assertThrows(IllegalArgumentException::class.java) { restored.apply(changed) }
        val blocked = projectPendingMutationPrefix(changed,listOf(queued,ordinary))
        assertEquals(0,blocked.appliedCount)
        assertEquals("analysis-1",blocked.blockedIntentId)
        assertEquals(changed,blocked.document)
        assertEquals(listOf(uncertain,ordinary),reconcileSatisfiedPendingMutations(changed,listOf(uncertain,ordinary)))
    }

    @Test fun ambiguousSourcesAndMalformedPreferencesAreRejectedRatherThanRepaired() {
        val event = base.state.array("events").single()
        val duplicate = base.withEvents(JsonArray(listOf(event,event)))
        assertThrows(IllegalArgumentException::class.java) {
            ReviewedExpenseAnalysisEdit.allocation(duplicate,month,asOf,base.allocation(),
                CanonicalExpenseClass.WANTS,now)
        }
        val existing = base.prefs().array("overrides")
        val malformed = base.withSettings(base.settingsObject().updated("expenseAnalysis",
            base.prefs().updated("overrides",JsonArray(existing + existing.first()))))
        assertThrows(IllegalArgumentException::class.java) {
            ReviewedExpenseAnalysisEdit.allocation(malformed,month,asOf,malformed.allocation(),
                CanonicalExpenseClass.WANTS,now)
        }
    }
}
