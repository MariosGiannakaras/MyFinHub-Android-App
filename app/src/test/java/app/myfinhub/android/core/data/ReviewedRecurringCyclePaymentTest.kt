package app.myfinhub.android.core.data

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ReviewedRecurringCyclePaymentTest {
    private val now = "2026-12-09T10:00:00Z"
    private val today = LocalDate.parse("2026-12-09")
    private val due = LocalDate.parse("2026-11-30")
    private val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"}],
         "snapshots":[{"date":"2026-11-29","balances":{"cash":100}}],
         "recurring":[{"id":"rent","name":"Rent","active":true,"amount":20,"amountMode":"fixed",
           "accountId":"cash","category":"Home","day":30,"firstExpectedDate":"2026-11-30",
           "priceHistory":[{"effectiveDate":"2026-11-01","amount":10,"amountMode":"fixed"},
             {"effectiveDate":"2026-12-01","amount":20,"amountMode":"fixed"}]}]},
         "state":{"events":[{"id":"partial","kind":"expense","recurringId":"rent","date":"2026-12-02",
           "amount":4,"category":"Home","accountId":"cash","legs":[{"accountId":"cash","amount":-4}],
           "recurringCycle":{"dueDate":"2026-11-30","settled":false}}]}}
    """.trimIndent()).jsonObject)
    private val draft = RecurringCyclePaymentDraft("rent","2026-12-09","2026-11-30",false,"cash",2.0)
    private fun item(data: CanonicalFinanceDocument) = data.allCanonicalRecurringItems().single()
    private fun prepare(data: CanonicalFinanceDocument = doc, fields: RecurringCyclePaymentDraft = draft,
                        id: String = "new") = ReviewedRecurringCyclePayment.prepare(data,fields,id,now)
    private fun rawAppend(data: CanonicalFinanceDocument, row: JsonObject) =
        data.copy(raw = data.raw.updated("state",
            data.state.updated("events", JsonArray(data.state.array("events") + row))))
    private fun rejected(block: () -> Unit) = assertTrue(runCatching(block).isFailure)

    @Test fun latePartialAndFinalSettlementRetainCashDateAndHistoricalCycle() {
        val recipe = prepare()
        val partial = recipe.applyCandidate(doc)
        assertEquals(4.0,partial.recurringCycleRemaining(item(partial),due,today)!!,0.001)
        assertEquals("2026-12-09",recipe.event.string("date"))
        assertEquals("2026-11-30",recipe.event.obj("recurringCycle").string("dueDate"))
        assertEquals(94.0,partial.accountBalances(today.toString()).getValue("cash"),0.001)
        assertEquals(6.0,partial.monthlyFlow("2026-12").expense,0.001)
        assertEquals(partial.raw,recipe.applyCandidate(partial).raw)
        // Actual final settlement is explicit, not inferred from amount equality.
        val final = prepare(partial,draft.copy(settled=true,amount=3.0),"final").applyCandidate(partial)
        assertEquals(0.0,final.recurringCycleRemaining(item(final),due,today)!!,0.001)
        assertEquals(20.0,final.recurringCycleRemaining(item(final),LocalDate.parse("2026-12-30"),today)!!,0.001)
        assertEquals(9.0,final.monthlyFlow("2026-12").expense,0.001)
        assertEquals(doc.seed,final.seed)
        assertEquals(doc.state.array("events").first(),final.state.array("events").first())
        // Neither the old ordinary append nor raw mutable state may activate this.
        rejected { AppendCanonicalEvent(recipe.event,now).apply(doc) }
        rejected { doc.withMutableState(partial.state,now) }
    }

    @Test fun duplicateConfirmationIsRequiredForSettledCycleOrSamePostingAmount() {
        rejected { prepare(fields=draft.copy(postingDate="2026-12-02",amount=4.0)) }
        val reviewed = prepare(fields=draft.copy(postingDate="2026-12-02",amount=4.0,duplicateConfirmed=true))
        assertTrue(reviewed.candidateSatisfiedBy(reviewed.applyCandidate(doc)))
        val settled = prepare(fields=draft.copy(settled=true)).applyCandidate(doc)
        rejected { prepare(settled,draft.copy(amount=1.0),"next") }
        val explicit = prepare(settled,draft.copy(amount=1.0,duplicateConfirmed=true),"next")
        assertTrue(explicit.candidateSatisfiedBy(explicit.applyCandidate(settled)))
    }

    @Test fun staleReviewWrongCycleUnknownAccountAndTamperedReceiptFailClosed() {
        val recipe = prepare()
        val concurrent = prepare(fields=draft.copy(amount=1.0),id="other").applyCandidate(doc)
        rejected { recipe.applyCandidate(concurrent) }
        val changedSource = doc.copy(raw = doc.raw.updated("seed",doc.seed.updated("recurring",
            JsonArray(listOf(doc.seed.array("recurring").single().jsonObject.updated("name",JsonPrimitive("Changed")))))))
        rejected { recipe.applyCandidate(changedSource) }
        rejected { prepare(fields=draft.copy(dueDate="2026-10-30")) }
        rejected { prepare(fields=draft.copy(dueDate="2026-02-30")) }
        rejected { prepare(fields=draft.copy(amount=2.001)) }
        rejected { prepare(fields=draft.copy(accountId="missing")) }
        val tampered = rawAppend(doc,recipe.event.updated("recurringCycle",JsonObject(mapOf(
            "dueDate" to JsonPrimitive("2026-12-30"),"settled" to JsonPrimitive(true)))))
        assertFalse(recipe.candidateSatisfiedBy(tampered))
        rejected { recipe.applyCandidate(tampered) }
        assertFalse(recipe.candidateSatisfiedBy(rawAppend(recipe.applyCandidate(doc),recipe.event)))
    }

    @Test fun reviewedRecipeSurvivesDurableQueueAndRequiresExactDedicatedReceipt() {
        val recipe = prepare()
        val candidate = recipe.applyCandidate(doc)
        val pending = PendingCanonicalMutationIntent.fromMutation(recipe,"cycle-intent")
        assertEquals(PendingMutationKind.RECURRING_CYCLE_PAYMENT,pending.kind)
        assertEquals(setOf("new"),pending.affectedTransactionIds)
        val wire = Json.parseToJsonElement(pending.payload.toString()).jsonObject
        val restored = pending.copy(payload=wire)
        val decoded = restored.asMutation() as ReviewedRecurringCyclePayment
        assertEquals(candidate,decoded.applyCandidate(doc))
        assertTrue(decoded.candidateSatisfiedBy(candidate))
        assertTrue(restored.isSatisfiedBy(candidate))
        assertFalse(restored.isSatisfiedBy(doc))
        assertTrue(reconcileSatisfiedPendingMutations(candidate,listOf(restored)).isEmpty())
        assertTrue(RECURRING_CYCLE_WRITES_ENABLED)
        assertEquals(candidate,decoded.apply(doc))
        val replay = projectPendingMutationPrefix(doc,listOf(restored))
        assertEquals(1,replay.appliedCount)
        assertNull(replay.blockedIntentId)
        assertEquals(candidate,replay.document)
        val ordinary = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("new",now),"ordinary")
        assertEquals(listOf(restored),nextPendingReplayBatch(listOf(restored,ordinary),false))
        assertEquals(listOf(ordinary),nextPendingReplayBatch(listOf(ordinary,restored),false))
        assertEquals(listOf(restored,ordinary),compactPendingMutationIntents(listOf(restored),ordinary))
        assertSame(recipe,recipe.reviewedAtomicSaveRecipeOrNull())
        requireExactReviewedAtomicSave(doc,candidate,decoded)
        val piggyback = candidate.copy(raw=candidate.raw.updated("state",
            candidate.state.updated("futureState",JsonPrimitive(true))))
        rejected { requireExactReviewedAtomicSave(doc,piggyback,decoded) }
        val tampered = wire.updated("event",recipe.event.updated("recurringCycle",
            recipe.event.obj("recurringCycle").updated("settled",JsonPrimitive(true))))
        rejected { restored.copy(payload=tampered).asMutation() }
        val staleRaw = doc.copy(raw=doc.raw.updated("state",doc.state.updated("events",
            JsonArray(listOf(doc.state.array("events").single().jsonObject.updated("note",JsonPrimitive("Changed")))))))
        rejected { decoded.apply(staleRaw) }
        val blocked = projectPendingMutationPrefix(staleRaw,listOf(restored))
        assertEquals(0,blocked.appliedCount)
        assertEquals(restored.intentId,blocked.blockedIntentId)
        assertEquals(staleRaw,blocked.document)
        assertFalse(restored.isSatisfiedBy(staleRaw))
    }

    @Test fun correctionPreservesIdentityAndMetadataAndRemovalReopensCycle() {
        val added = prepare(fields=draft.copy(settled=true)).applyCandidate(doc)
        val original = added.state.array("events").last().jsonObject
        val withMetadata = original.updated("futureField",JsonObject(mapOf("keep" to JsonPrimitive(true))))
        val source = added.copy(raw=added.raw.updated("state",added.state.updated("events",
            JsonArray(added.state.array("events").dropLast(1)+withMetadata))))
        val correctionTime = "2026-12-09T11:00:00Z"
        val correction = ReviewedRecurringCyclePayment.correct(source,withMetadata,
            draft.copy(amount=3.0,settled=false,note="Corrected"),correctionTime)
        val corrected = correction.applyCandidate(source)
        val row = corrected.state.array("events").last().jsonObject
        assertEquals("new",row.string("id"))
        assertEquals(original["createdAt"],row["createdAt"])
        assertEquals(withMetadata["futureField"],row["futureField"])
        assertEquals(correctionTime,row.string("updatedAt"))
        assertEquals(3.0,corrected.recurringCycleRemaining(item(corrected),due,today)!!,0.001)
        assertEquals(7.0,corrected.monthlyFlow("2026-12").expense,0.001)
        assertEquals(source.state.array("events").first(),corrected.state.array("events").first())
        val wire = Json.parseToJsonElement(correction.payload.toString()).jsonObject
        assertEquals(corrected,ReviewedRecurringCyclePayment.fromPayload(wire).applyCandidate(source))
        requireExactReviewedAtomicSave(source,corrected,correction)
        rejected { source.withMutableState(corrected.state,correctionTime) }
        val remove = ReviewedRecurringCyclePayment.remove(corrected,row,"2026-12-09T12:00:00Z")
        val removed = remove.applyCandidate(corrected)
        assertEquals(doc.state.array("events"),removed.state.array("events"))
        assertEquals(6.0,removed.recurringCycleRemaining(item(removed),due,today)!!,0.001)
        assertTrue(remove.candidateSatisfiedBy(removed))
        assertEquals(removed,remove.applyCandidate(removed))
        requireExactReviewedAtomicSave(corrected,removed,remove)
        val intent = PendingCanonicalMutationIntent.fromMutation(remove,"remove-cycle")
        assertEquals(setOf("new"),intent.deletedTransactionIds)
        assertTrue(intent.isSatisfiedBy(removed))
        assertFalse(intent.isSatisfiedBy(corrected))
        rejected { corrected.withMutableState(removed.state,"2026-12-09T12:00:00Z") }
        rejected { ReviewedRecurringCyclePayment.remove(corrected,withMetadata,"2026-12-09T12:00:00Z") }
        rejected { correction.applyCandidate(removed) }
    }

    @Test fun correctionWarnsAboutOtherPaymentsButNotItselfAndRemovalNeedsExactHistory() {
        val added = prepare().applyCandidate(doc)
        val row = added.state.array("events").last().jsonObject
        val corrected = ReviewedRecurringCyclePayment.correct(added,row,draft.copy(note="same cash amount"),
            "2026-12-09T11:00:00Z").applyCandidate(added)
        val updated = corrected.state.array("events").last().jsonObject
        rejected { ReviewedRecurringCyclePayment.correct(corrected,updated,
            draft.copy(postingDate="2026-12-02",amount=4.0),"2026-12-09T12:00:00Z") }
        val remove = ReviewedRecurringCyclePayment.remove(corrected,updated,"2026-12-09T12:00:00Z")
        val absentButChanged = doc.copy(raw=doc.raw.updated("state",doc.state.updated("events",
            JsonArray(listOf(doc.state.array("events").single().jsonObject.updated("note",JsonPrimitive("Changed")))))))
        assertFalse(remove.candidateSatisfiedBy(absentButChanged))
        rejected { remove.applyCandidate(absentButChanged) }
        val referenced = rawAppend(corrected,JsonObject(mapOf(
            "id" to JsonPrimitive("fee"),"kind" to JsonPrimitive("expense"),
            "date" to JsonPrimitive("2026-12-09"),"amount" to JsonPrimitive(1),
            "feeForEventId" to JsonPrimitive("new"),
        )))
        rejected { ReviewedRecurringCyclePayment.remove(referenced,updated,"2026-12-09T12:00:00Z") }
    }
}
