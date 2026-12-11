package app.myfinhub.android.core.data

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ReviewedRecurringPriceEditTest {
    private val now = "2026-12-09T10:00:00Z"
    private val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"}],
         "recurring":[{"id":"rent","name":"Rent","active":true,"amount":12,"accountId":"cash",
           "category":"Home","day":30,"firstExpectedDate":"2026-11-30","logoAssetKey":"keep"}]},
         "state":{"events":[{"id":"old","kind":"expense","recurringId":"rent","date":"2026-12-02",
           "amount":4,"category":"Home","accountId":"cash","legs":[{"accountId":"cash","amount":-4}],
           "recurringCycle":{"dueDate":"2026-11-30","settled":false}}]}}
    """.trimIndent()).jsonObject)
    private fun source(d: CanonicalFinanceDocument) = requireNotNull(d.canonicalRecurringEditSource("rent"))
    private fun recipe(d: CanonicalFinanceDocument, draft: RecurringPriceChangeDraft) =
        ReviewedRecurringPriceEdit.prepare(d,"rent",source(d),draft,now)
    private fun item(d: CanonicalFinanceDocument) = d.allCanonicalRecurringItems().single()
    private fun price(d: CanonicalFinanceDocument, date: String) =
        item(d).canonicalRecurringPriceAt(LocalDate.parse(date))?.amount

    @Test fun futureChangeAnchorsOnlyTodayAndSameDateCorrectionKeepsFutureAndActuals() {
        val changed = recipe(doc,RecurringPriceChangeDraft("2027-01-01","2026-12-09",20.0))
            .applyCandidate(doc)
        assertNull(price(changed,"2026-12-08"))
        assertEquals(12.0,price(changed,"2026-12-09")!!,0.001)
        assertEquals(20.0,price(changed,"2027-01-01")!!,0.001)
        assertEquals(doc.seed,changed.seed)
        assertEquals(doc.state.array("events"),changed.state.array("events"))
        assertEquals("keep",source(changed).row.string("logoAssetKey"))
        val corrected = recipe(changed,RecurringPriceChangeDraft("2026-12-09","2026-12-09",13.0,
            "variable",10.0,14.0)).applyCandidate(changed)
        assertEquals(2,item(corrected).canonicalDatedPricePoints()!!.size)
        assertEquals(13.0,price(corrected,"2026-12-09")!!,0.001)
        assertEquals(20.0,item(corrected).amount,0.001)
        assertEquals("fixed",item(corrected).amountMode)
        assertEquals(doc.state.array("events"),corrected.state.array("events"))
        assertEquals(doc.monthlyFlow("2026-12").expense,corrected.monthlyFlow("2026-12").expense,0.001)
    }

    @Test fun noOpUndatedSameDayDoesNotInventObservationAndInvalidInputFailsClosed() {
        val row = source(doc).row
        assertEquals(row,recordCanonicalRecurringPrice(row,RecurringPriceChangeDraft("2026-12-09","2026-12-09",12.0)))
        val bad = listOf(
            RecurringPriceChangeDraft("2026-02-30","2026-12-09",12.0),
            RecurringPriceChangeDraft("2026-12-09","2026-12-09",1.001),
            RecurringPriceChangeDraft("2026-12-09","2026-12-09",0.0),
            RecurringPriceChangeDraft("2026-12-09","2026-12-09",12.0,"variable",13.0,14.0),
        )
        bad.forEach { assertThrows(IllegalArgumentException::class.java) { recordCanonicalRecurringPrice(row,it) } }
        assertThrows(IllegalArgumentException::class.java) {
            recordCanonicalRecurringPrice(row.updated("priceHistory",JsonArray(emptyList())),
                RecurringPriceChangeDraft("2027-01-01","2026-12-09",20.0))
        }
    }

    @Test fun durablePriceReviewReplaysAndAcknowledgesOnlyExactSourceReceipt() {
        val original = recipe(doc,RecurringPriceChangeDraft("2026-12-09","2026-12-09",15.0))
        val pending = PendingCanonicalMutationIntent.fromMutation(original,"price-edit")
        assertEquals(PendingMutationKind.RECURRING_PRICE_EDIT,pending.kind)
        val restored = pending.copy(payload=Json.parseToJsonElement(pending.payload.toString()).jsonObject)
        val replay = restored.asMutation() as ReviewedRecurringPriceEdit
        val candidate = replay.applyCandidate(doc)
        assertEquals(candidate,original.applyCandidate(doc))
        assertTrue(replay.candidateSatisfiedBy(candidate))
        assertTrue(restored.isSatisfiedBy(candidate))
        assertFalse(restored.isSatisfiedBy(doc))
        assertTrue(reconcileSatisfiedPendingMutations(candidate,listOf(restored)).isEmpty())
        assertEquals(candidate,replay.applyCandidate(candidate))
        assertEquals(listOf(restored),nextPendingReplayBatch(listOf(restored,restored.copy(intentId="later")),false))
        assertEquals(candidate,replay.apply(doc))
        val optimistic = projectPendingMutationPrefix(doc,listOf(restored))
        assertEquals(candidate,optimistic.document)
        assertEquals(1,optimistic.appliedCount)
        assertNull(optimistic.blockedIntentId)
        requireExactReviewedAtomicSave(doc,candidate,replay)
        val piggyback = candidate.copy(raw=candidate.raw.updated("state",candidate.state.updated("unrelated",JsonPrimitive(true))))
        assertThrows(IllegalArgumentException::class.java) { requireExactReviewedAtomicSave(doc,piggyback,replay) }
        val changed = doc.copy(raw=doc.raw.updated("state",doc.state.updated("recurringOverrides",
            JsonObject(mapOf("rent" to source(doc).row.updated("name",JsonPrimitive("Changed")))))))
        assertThrows(IllegalArgumentException::class.java) { replay.apply(changed) }
        val blocked = projectPendingMutationPrefix(changed,listOf(restored))
        assertEquals(changed,blocked.document)
        assertEquals(0,blocked.appliedCount)
        assertEquals(restored.intentId,blocked.blockedIntentId)
        assertFalse(restored.isSatisfiedBy(changed))
        val duplicate = doc.copy(raw=doc.raw.updated("state",doc.state.updated("recurringCustom",JsonArray(listOf(source(doc).row)))))
        assertFalse(replay.candidateSatisfiedBy(duplicate))
        assertThrows(IllegalArgumentException::class.java) { replay.applyCandidate(duplicate) }
        assertThrows(IllegalArgumentException::class.java) {
            restored.copy(payload=restored.payload.updated("edited",source(doc).row)).asMutation()
        }
    }
}
