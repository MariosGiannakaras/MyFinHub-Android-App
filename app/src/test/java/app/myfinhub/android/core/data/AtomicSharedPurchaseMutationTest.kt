package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class AtomicSharedPurchaseMutationTest {
    private val t1 = "2026-12-01T10:00:00Z"
    private val t2 = "2026-12-02T10:00:00Z"
    private val t3 = "2026-12-03T10:00:00Z"
    private val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"bank","kind":"bank"}],
        "snapshots":[{"date":"2026-11-30","balances":{"cash":100,"bank":100}}]},
        "state":{"settings":{"expenseCategoryTree":[{"name":"Food","subcategories":["Market"]}]},
        "events":[]},"futureRoot":{"keep":true}}
    """.trimIndent()).jsonObject)
    private val advance = SharedPurchaseDraft(SharedPurchaseMode.ADVANCE, "2026-12-01", 25.0, 20.0,
        "cash", person = "Alex", category = "Food", subcategory = "Market")
    private val create get() = AtomicSharedPurchaseMutation.replace(base,advance,"root","own",t1)
    private fun CanonicalFinanceDocument.withRows(rows: JsonArray) =
        copy(raw = raw.updated("state",state.updated("events",rows)))
    private fun roundTrip(mutation: AtomicSharedPurchaseMutation): AtomicSharedPurchaseMutation {
        val intent = PendingCanonicalMutationIntent.fromMutation(mutation,"intent")
        assertEquals(PendingMutationKind.SHARED_PURCHASE,intent.kind)
        val restored = intent.copy(payload = Json.parseToJsonElement(intent.payload.toString()).jsonObject)
        return restored.asMutation() as AtomicSharedPurchaseMutation
    }

    @Test fun atomicRecipeRoundTripsWithoutDroppingUnrelatedDataAndRequiresCompleteReceipt() {
        val recipe = roundTrip(create)
        val saved = recipe.applyCandidate(base)
        assertTrue(recipe.isNewPurchase)
        assertEquals(setOf("root","own"),recipe.affectedIds)
        assertEquals(emptySet<String>(),recipe.deletedIds)
        assertEquals(saved,recipe.applyCandidate(base))
        assertEquals(saved,recipe.applyCandidate(saved))
        assertEquals(base.raw["futureRoot"],saved.raw["futureRoot"])
        assertTrue(recipe.candidateSatisfiedBy(saved))
        val rows = saved.state.array("events")
        assertFalse(recipe.candidateSatisfiedBy(saved.withRows(JsonArray(rows.take(1)))))
        assertFalse(recipe.candidateSatisfiedBy(saved.withRows(JsonArray(rows + rows.first()))))
        val unrelated = JsonObject(mapOf("id" to JsonPrimitive("unrelated"),"opaque" to JsonPrimitive(42)))
        val latest = base.withRows(JsonArray(listOf(unrelated)))
        val replay = recipe.applyCandidate(latest)
        assertTrue(unrelated in replay.state.array("events"))
        assertTrue(recipe.candidateSatisfiedBy(replay))
    }

    @Test fun deployedContractAllowsExactApplyAcknowledgementAndOptimisticProjection() {
        val intent = PendingCanonicalMutationIntent.fromMutation(create,"intent")
        assertTrue(SHARED_PURCHASE_WRITES_ENABLED)
        val saved = create.applyCandidate(base)
        assertTrue(intent.isSatisfiedBy(saved))
        assertFalse(intent.isSatisfiedBy(saved.withRows(JsonArray(saved.state.array("events").take(1)))))
        assertEquals(saved,intent.asMutation().apply(base))
        val projection = projectPendingMutationPrefix(base,listOf(intent))
        assertEquals(saved,projection.document)
        assertEquals(1,projection.appliedCount)
        assertNull(projection.blockedIntentId)
        val remove = PendingCanonicalMutationIntent.fromMutation(DeleteCanonicalActivity("own",t2),"delete")
        assertEquals(listOf(intent,remove),compactPendingMutationIntents(listOf(intent),remove))
    }

    @Test fun completeEditClosesRemovedMemberAndRejectsStaleSource() {
        val initial = create.applyCandidate(base)
        val snap = initial.requireSharedPurchaseSnapshot("root")
        val edit = roundTrip(AtomicSharedPurchaseMutation.replace(initial,advance.copy(grossAmount = 20.0),
            "root",null,t2,snap))
        val edited = edit.applyCandidate(initial)
        assertEquals(setOf("own"),edit.deletedIds)
        assertTrue(edit.candidateSatisfiedBy(edited))
        assertFalse(edit.candidateSatisfiedBy(edited.withRows(JsonArray(edited.state.array("events") + requireNotNull(snap.own)))))
        val stale = initial.withRows(JsonArray(initial.state.array("events").map {
            val row=it.jsonObject
            if (row.string("id")=="own") row.updated("note",JsonPrimitive("Concurrent edit")) else row
        }))
        assertTrue(runCatching { edit.applyCandidate(stale) }.isFailure)
        val remove = roundTrip(AtomicSharedPurchaseMutation.remove(edited,edited.requireSharedPurchaseSnapshot("root"),t3))
        val gone = remove.applyCandidate(edited)
        assertTrue(remove.candidateSatisfiedBy(gone))
        assertFalse(remove.candidateSatisfiedBy(edited))
        assertFalse(remove.candidateSatisfiedBy(gone.copy(raw = gone.raw.updated("state",gone.state.updated("events",JsonPrimitive(false))))))
    }

    @Test fun repaymentAndRemovalHaveIndependentStableReceiptsAndProtectGroup() {
        val initial = create.applyCandidate(base)
        val repay = roundTrip(AtomicSharedPurchaseMutation.repay(initial,initial.requireSharedPurchaseSnapshot("root"),
            "repay","2026-12-02",7.0,"bank","Alex","",t2))
        val partial = repay.applyCandidate(initial)
        val snap = partial.requireSharedPurchaseSnapshot("root")
        assertEquals(1300L,snap.linkedOutstandingCents)
        assertEquals(setOf("root","own","repay"),repay.affectedIds)
        assertTrue(repay.candidateSatisfiedBy(partial))
        assertTrue(runCatching { AtomicSharedPurchaseMutation.remove(partial,snap,t3) }.isFailure)
        val undo = roundTrip(AtomicSharedPurchaseMutation.removeRepayment(partial,snap,snap.repayments.single(),t3))
        assertEquals(setOf("repay"),undo.deletedIds)
        val undone = undo.applyCandidate(partial)
        assertTrue(undo.candidateSatisfiedBy(undone))
        assertEquals(2000L,undone.requireSharedPurchaseSnapshot("root").linkedOutstandingCents)
        assertFalse(undo.candidateSatisfiedBy(partial))
    }

    @Test fun malformedWireFailsClosed() {
        val intent = PendingCanonicalMutationIntent.fromMutation(create,"intent")
        val malformed = intent.copy(payload = intent.payload.updated("after",JsonPrimitive(false)))
        assertTrue(runCatching { malformed.asMutation() }.isFailure)
        assertFalse(malformed.isSatisfiedBy(create.applyCandidate(base)))
    }
    @Test fun groupPrepareAndReconnectReplayShareHistoricalAllocationBoundary() {
        val legacy = Json.parseToJsonElement("""{"id":"legacy","date":"2026-12-01","type":"expense","accountId":"cash","amount":10,"recurringId":"unknown"}""").jsonObject
        val stale = base.copy(raw = base.raw.updated("seed", base.seed.updated("transactions", JsonArray(listOf(legacy)))))
        assertThrows(IllegalArgumentException::class.java) {
            AtomicSharedPurchaseMutation.replace(stale, advance, "root", "own", t1)
        }
        val restored = roundTrip(create)
        assertThrows(IllegalArgumentException::class.java) { restored.applyCandidate(stale) }
        assertFalse(restored.candidateSatisfiedBy(stale))
        assertEquals(base.state, stale.state)
    }

    @Test fun oneGroupPerReplayBatchPreservesExactReceiptsAcrossCausalLifecycle() {
        val creation = roundTrip(create)
        val created = creation.applyCandidate(base)
        val edit = roundTrip(AtomicSharedPurchaseMutation.replace(created, advance.copy(grossAmount = 20.0),
            "root", null, t2, created.requireSharedPurchaseSnapshot("root")))
        val edited = edit.applyCandidate(created)
        val repay = roundTrip(AtomicSharedPurchaseMutation.repay(edited, edited.requireSharedPurchaseSnapshot("root"),
            "repay", "2026-12-03", 7.0, "bank", "Alex", "", t3))
        val repaid = repay.applyCandidate(edited)
        val paidSnapshot = repaid.requireSharedPurchaseSnapshot("root")
        val undoRepayment = roundTrip(AtomicSharedPurchaseMutation.removeRepayment(repaid, paidSnapshot,
            paidSnapshot.repayments.single(), "2026-12-04T10:00:00Z"))
        val reverted = undoRepayment.applyCandidate(repaid)
        val removal = roundTrip(AtomicSharedPurchaseMutation.remove(reverted,
            reverted.requireSharedPurchaseSnapshot("root"), "2026-12-05T10:00:00Z"))
        val removed = removal.applyCandidate(reverted)
        assertTrue(creation.candidateSatisfiedBy(created))
        assertFalse(creation.candidateSatisfiedBy(edited))
        assertTrue(edit.candidateSatisfiedBy(edited))
        assertFalse(edit.candidateSatisfiedBy(repaid))
        assertTrue(repay.candidateSatisfiedBy(repaid))
        assertFalse(repay.candidateSatisfiedBy(reverted))
        assertTrue(undoRepayment.candidateSatisfiedBy(reverted))
        assertFalse(undoRepayment.candidateSatisfiedBy(removed))
        assertTrue(removal.candidateSatisfiedBy(removed))
        assertEquals(base.state, removed.state)
        val groupIntents = listOf(creation, edit, repay, undoRepayment, removal).mapIndexed { index, mutation ->
            PendingCanonicalMutationIntent.fromMutation(mutation, "group-$index")
        }
        fun ordinary(id: String) = PendingCanonicalMutationIntent.fromMutation(
            UpsertOverallBudget("2026-12", 120.0, 75, id, t1), id)
        val prefix = listOf(ordinary("ordinary-1"), ordinary("ordinary-2"))
        val tail = ordinary("tail")
        val queue = prefix + groupIntents + tail
        assertEquals(prefix, nextPendingReplayBatch(queue, false))
        groupIntents.forEachIndexed { index, group ->
            assertEquals(listOf(group), nextPendingReplayBatch(queue.drop(2 + index), false))
        }
        assertEquals(listOf(tail), nextPendingReplayBatch(queue.drop(2 + groupIntents.size), false))
        val ambiguous = groupIntents[0].copy(syncState = PendingMutationSyncState.NEEDS_REVIEW)
        assertTrue(nextPendingReplayBatch(listOf(ambiguous) + groupIntents.drop(1), false).isEmpty())
        assertEquals(listOf(ambiguous), nextPendingReplayBatch(listOf(ambiguous) + groupIntents.drop(1), true))
        // A confirmed exact receipt drops only its own intent, never the later operation.
        assertEquals(created,applyValidatedPendingMutations(base, groupIntents.take(1)))
        assertEquals(groupIntents.drop(1), reconcileSatisfiedPendingMutations(created, groupIntents))
    }

}
