package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class WebManualReconciliationParityTest {
    private val now = "2026-09-12T10:00:00Z"
    private val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"bank","kind":"bank"},{"id":"cash","kind":"cash"}],
          "snapshots":[{"date":"2026-09-01","balances":{"bank":1000,"cash":100}}],
          "transactions":[{"id":"legacy","date":"2026-09-09","type":"expense","amount":12.34,"accountId":"bank","note":"Legacy"}]},
         "state":{"events":[
           {"id":"old","date":"2026-09-04","kind":"expense","amount":10,"accountId":"bank","legs":[{"accountId":"bank","amount":-10}]},
           {"id":"match","date":"2026-09-05","kind":"expense","amount":12.34,"accountId":"bank","legs":[{"accountId":"bank","amount":-12.34}]},
           {"id":"new","date":"2026-09-10","kind":"income","amount":20,"accountId":"bank","legs":[{"accountId":"bank","amount":20}]},
           {"id":"future","date":"2026-09-13","kind":"income","amount":100,"accountId":"bank","legs":[{"accountId":"bank","amount":100}]}
         ],"settings":{}}}
    """).jsonObject)
    private fun preview(doc: CanonicalFinanceDocument = this.doc, actual: Long = 98000) =
        doc.manualReconciliationPreview("bank", "2026-09-12", actual, 1234)
    private fun mutation(doc: CanonicalFinanceDocument = this.doc,
        reviewed: CanonicalReconciliationPreview? = preview(doc), id: String = "adjust") =
        createCanonicalTransactionEntryMutation(doc, CanonicalTransactionEntryDraft(
            kind = "reconciliation", date = "2026-09-12", accountId = "bank",
            actualBalance = 980.0, reconciliationReview = reviewed), id, now) as AppendCanonicalEvent

    @Test fun datedCandidatesAreSignedAndExactAmountIsPrioritized() {
        val preview = preview()
        // Seeded legacy transactions are already included in the opening balance.
        assertEquals(99766L, preview.expectedBalanceCents)
        assertEquals(-1766L, preview.differenceCents)
        assertEquals(2, preview.matchingCandidates)
        assertEquals(listOf("legacy", "match", "new"), preview.candidates.map { it.id })
        assertEquals(listOf(-1234L, -1234L, 2000L), preview.candidates.map { it.amountCents })
        assertNotNull(preview.problem(false))
        assertNull(preview.problem(true))
    }

    @Test fun confirmedDeltaReplayUsesExactReceiptAndRejectsLateOrUnreviewedWrites() {
        val action = mutation()
        val intent = PendingCanonicalMutationIntent.fromMutation(action, "reviewed-adjustment")
        val applied = intent.asMutation().apply(doc)
        assertTrue(intent.isSatisfiedBy(applied))
        assertEquals(applied.raw, action.apply(applied).raw)
        assertEquals(980.0, applied.accountBalances("2026-09-12")["bank"]!!, 0.001)
        assertEquals(doc.monthlyFlow("2026-09"), applied.monthlyFlow("2026-09"))
        assertTrue(preview(applied).duplicateOnDate)
        assertEquals(preview(), applied.manualReconciliationPreview("bank", "2026-09-12", 98000, 1234, "adjust"))
        assertTrue(runCatching { mutation(applied, id = "second") }.isFailure)
        assertTrue(runCatching { mutation(reviewed = null) }.isFailure)
        assertTrue(runCatching { mutation(reviewed = preview(actual = 99766)) }.isFailure)
        assertTrue(runCatching { AppendCanonicalEvent(action.event, now).apply(doc) }.isFailure)
        assertEquals(applied.raw, AppendCanonicalEvent(action.event, now).apply(applied).raw)
        val changed = doc.withMutableState(doc.state.updated("events",
            JsonArray(doc.state.array("events") + Json.parseToJsonElement("""
                {"id":"late","kind":"expense","date":"2026-09-11","amount":1,"accountId":"bank",
                 "legs":[{"accountId":"bank","amount":-1}]}
            """))), now)
        assertFalse(intent.isSatisfiedBy(changed))
        assertTrue(runCatching { intent.asMutation().apply(changed) }.isFailure)
        val wrongReceipt = applied.withMutableState(applied.state.updated("events",
            JsonArray(applied.state.array("events").map {
                if ((it as? JsonObject)?.string("id") == "adjust") (it as JsonObject).updated("note", JsonPrimitive("Changed")) else it
            })), now)
        assertFalse(intent.isSatisfiedBy(wrongReceipt))
        assertTrue(runCatching { action.apply(wrongReceipt) }.isFailure)
        assertTrue(runCatching { EditCanonicalActivity("adjust", "Note", "", now,
            date = "2026-09-11").apply(applied) }.isFailure)
    }

    private fun correctedAction(source: CanonicalFinanceDocument, account: String = "bank",
        date: String = "2026-09-12", actual: Long = 101532, movement: Long? = 1234): EditCanonicalActivity {
        val expected = requireNotNull(source.uniqueCorrectableEvent("adjust"))
        val reviewed = source.manualReconciliationPreview(account, date, actual, movement, "adjust")
        return EditCanonicalActivity("adjust", "Reviewed correction", "", "2026-09-14T10:00:00Z",
            date = date, subcategory = "", eventCorrection = CanonicalEventCorrection(expected,
                CanonicalEventCorrectionFields(centsToMoney(kotlin.math.abs(requireNotNull(reviewed.differenceCents))),
                    accountId = account), reconciliationReview = reviewed.toJson()))
    }

    private fun CanonicalFinanceDocument.withEvent(row: JsonObject) = withMutableState(
        state.updated("events", JsonArray(state.array("events") + row)), now)

    @Test fun correctionExcludesEntireOriginalAndPreservesIdentityAndNonSpendingSemantics() {
        val original = mutation().apply(doc)
        val old = requireNotNull(original.uniqueCorrectableEvent("adjust"))
        assertEquals(-1766L, reconciliationCorrectionDelta(old))
        val correction = correctedAction(original)
        val reviewed = requireNotNull(correction.eventCorrection?.reconciliationReview)
        assertEquals(JsonPrimitive(99766L), reviewed["expectedBalanceCents"])
        val intent = PendingCanonicalMutationIntent.fromMutation(correction, "reviewed-edit")
        assertFalse(intent.isSatisfiedBy(original))
        val corrected = intent.asMutation().apply(original)
        val replacement = requireNotNull(corrected.uniqueCorrectableEvent("adjust"))
        assertEquals(1766L, reconciliationCorrectionDelta(replacement)) // same magnitude, opposite sign
        for (key in listOf("id", "kind", "createdAt", "source")) assertEquals(old[key], replacement[key])
        assertEquals(1015.32, corrected.accountBalances("2026-09-12")["bank"]!!, 0.001)
        assertEquals(original.monthlyFlow("2026-09"), corrected.monthlyFlow("2026-09"))
        assertEquals(original.state.array("creditStatements"), corrected.state.array("creditStatements"))
        assertEquals(original.state.array("events").size, corrected.state.array("events").size)
        assertTrue(intent.isSatisfiedBy(corrected))
        assertEquals(corrected.raw, intent.asMutation().apply(corrected).raw)

        // Moving the correction restores the old account and adjusts only the new account/day.
        val moved = correctedAction(corrected, "cash", "2026-09-11", 9850, null).apply(corrected)
        val movedEvent = requireNotNull(moved.uniqueCorrectableEvent("adjust"))
        assertEquals(-150L, reconciliationCorrectionDelta(movedEvent))
        assertEquals("cash", movedEvent.string("accountId"))
        assertEquals("2026-09-11", movedEvent.string("date"))
        assertEquals(doc.accountBalances("2026-09-12")["bank"], moved.accountBalances("2026-09-12")["bank"])
        assertEquals(98.50, moved.accountBalances("2026-09-11")["cash"]!!, 0.001)
        assertEquals(original.monthlyFlow("2026-09"), moved.monthlyFlow("2026-09"))
    }

    @Test fun correctionRejectsStaleDuplicateZeroAndMalformedReviewsButRecognizesExactCommittedReceipt() {
        val original = mutation().apply(doc)
        val action = correctedAction(original)
        val intent = PendingCanonicalMutationIntent.fromMutation(action, "reviewed-edit")
        val late = Json.parseToJsonElement("""
            {"id":"late","kind":"expense","date":"2026-09-11","amount":1,"accountId":"bank",
             "legs":[{"accountId":"bank","amount":-1}]}
        """).jsonObject
        val changed = original.withEvent(late)
        assertFalse(intent.isSatisfiedBy(changed))
        assertTrue(runCatching { intent.asMutation().apply(changed) }.isFailure)
        val committedAndChanged = action.apply(original).withEvent(late)
        assertTrue(intent.isSatisfiedBy(committedAndChanged))
        assertEquals(committedAndChanged.raw, intent.asMutation().apply(committedAndChanged).raw)

        val expected = requireNotNull(action.eventCorrection)
        val review = requireNotNull(expected.reconciliationReview)
        // A same-magnitude no-review edit is metadata-only and cannot flip the sign.
        val metadataOnly = action.copy(eventCorrection = expected.copy(reconciliationReview = null)).apply(original)
        assertEquals(-1766L, reconciliationCorrectionDelta(requireNotNull(metadataOnly.uniqueCorrectableEvent("adjust"))))
        assertFalse(intent.isSatisfiedBy(metadataOnly))
        val unreviewedRoute = action.copy(date = "2026-09-11",
            eventCorrection = expected.copy(reconciliationReview = null))
        assertTrue(runCatching { unreviewedRoute.apply(original) }.isFailure)
        val staleOriginal = EditCanonicalActivity("adjust", "Metadata", "", "2026-09-13T10:00:00Z").apply(original)
        assertTrue(runCatching { action.apply(staleOriginal) }.isFailure)
        val duplicate = original.withEvent(expected.expected.updated("id", JsonPrimitive("other")))
        assertTrue(runCatching { correctedAction(duplicate).apply(duplicate) }.isFailure)
        assertTrue(runCatching { correctedAction(original, actual = 99766).apply(original) }.isFailure)
        val forged = action.copy(eventCorrection = expected.copy(reconciliationReview =
            review.updated("differenceCents", JsonPrimitive(-1766))))
        assertTrue(runCatching { forged.apply(original) }.isFailure)
        assertFalse(PendingCanonicalMutationIntent.fromMutation(forged, "forged").isSatisfiedBy(action.apply(original)))
        val malformed = expected.expected.updated("creditDelta", JsonPrimitive(1))
        val invalid = original.withMutableState(original.state.updated("events", JsonArray(original.state.array("events").map {
            if ((it as? JsonObject)?.string("id") == "adjust") malformed else it
        })), now)
        assertNull(invalid.uniqueCorrectableEvent("adjust"))
        assertTrue(runCatching { action.apply(invalid) }.isFailure)
        assertNull(original.withEvent(expected.expected).uniqueCorrectableEvent("adjust"))
    }
}
