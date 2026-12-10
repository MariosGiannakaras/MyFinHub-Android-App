package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ReviewedRecurringDefinitionEditTest {
    private val now = "2026-12-09T10:00:00Z"
    private val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"},{"id":"bank","kind":"bank","name":"Bank"}],
         "recurring":[{"id":"rent","name":"Rent","active":true,"amount":20,"amountMode":"fixed",
           "accountId":"cash","category":"Home","day":30,"firstExpectedDate":"2026-11-30","logoAssetKey":"keep",
           "priceHistory":[{"effectiveDate":"2026-11-01","amount":12,"amountMode":"fixed"},
           {"effectiveDate":"2027-01-01","amount":20,"amountMode":"fixed"}]}]},
         "state":{"events":[{"id":"old","kind":"expense","recurringId":"rent","date":"2026-12-02",
           "amount":4,"category":"Home","accountId":"cash","legs":[{"accountId":"cash","amount":-4}],
           "recurringCycle":{"dueDate":"2026-11-30","settled":false}}]}}
    """.trimIndent()).jsonObject)
    private fun source(d: CanonicalFinanceDocument) = requireNotNull(d.canonicalRecurringEditSource("rent"))
    private fun recipe(d: CanonicalFinanceDocument, change: RecurringDefinitionChange) =
        ReviewedRecurringDefinitionEdit.prepare(d,"rent",source(d),change,now)
    private val metadata = RecurringDefinitionChange.Metadata("Rent updated","bank","Home",null,"month",2,30,"2026-11-30",null)

    @Test fun metadataAndLifecyclePreserveExactPriceEvidenceAndAllCashEvents() {
        val changed = recipe(doc,metadata).applyCandidate(doc)
        val row = source(changed).row
        assertEquals("Rent updated",row.string("name"))
        assertEquals("bank",row.string("accountId"))
        assertEquals(2.0,row.number("recurrenceInterval")!!,0.001)
        assertEquals("keep",row.string("logoAssetKey"))
        assertEquals(source(doc).row["priceHistory"],row["priceHistory"])
        assertEquals(source(doc).row["amount"],row["amount"])
        var current = changed
        for (status in listOf("paused","stopped","active")) {
            current = recipe(current,RecurringDefinitionChange.Status(status)).applyCandidate(current)
            assertEquals(status,current.allCanonicalRecurringItems().single().effectiveStatus)
            assertEquals(row["priceHistory"],source(current).row["priceHistory"])
            assertEquals(doc.state.array("events"),current.state.array("events"))
            assertEquals(doc.seed,current.seed)
        }
        assertEquals(doc.monthlyFlow("2026-12").expense,current.monthlyFlow("2026-12").expense,0.001)
    }

    @Test fun durableDefinitionReviewReplaysAndRejectsPiggybackOrStaleSource() {
        val original = recipe(doc,metadata)
        val intent = PendingCanonicalMutationIntent.fromMutation(original,"definition")
        assertEquals(PendingMutationKind.RECURRING_DEFINITION_EDIT,intent.kind)
        val restored = intent.copy(payload=Json.parseToJsonElement(intent.payload.toString()).jsonObject)
        val replay = restored.asMutation() as ReviewedRecurringDefinitionEdit
        val candidate = replay.applyCandidate(doc)
        assertEquals(original.applyCandidate(doc),candidate)
        assertTrue(replay.candidateSatisfiedBy(candidate))
        assertTrue(restored.isSatisfiedBy(candidate))
        assertFalse(restored.isSatisfiedBy(doc))
        assertTrue(reconcileSatisfiedPendingMutations(candidate,listOf(restored)).isEmpty())
        assertEquals(listOf(restored),nextPendingReplayBatch(listOf(restored,restored.copy(intentId="later")),false))
        assertEquals(candidate,replay.apply(doc))
        val optimistic = projectPendingMutationPrefix(doc,listOf(restored))
        assertEquals(candidate,optimistic.document)
        assertEquals(1,optimistic.appliedCount)
        assertNull(optimistic.blockedIntentId)
        requireExactReviewedAtomicSave(doc,candidate,replay)
        val piggyback = candidate.copy(raw=candidate.raw.updated("state",candidate.state.updated("events",JsonArray(emptyList()))))
        assertThrows(IllegalArgumentException::class.java) { requireExactReviewedAtomicSave(doc,piggyback,replay) }
        val changed = doc.copy(raw=doc.raw.updated("state",doc.state.updated("recurringOverrides",
            JsonObject(mapOf("rent" to source(doc).row.updated("name",JsonPrimitive("Changed")))))))
        assertThrows(IllegalArgumentException::class.java) { replay.apply(changed) }
        val blocked = projectPendingMutationPrefix(changed,listOf(restored))
        assertEquals(changed,blocked.document)
        assertEquals(0,blocked.appliedCount)
        assertEquals(restored.intentId,blocked.blockedIntentId)
        assertFalse(restored.isSatisfiedBy(changed))
        val tampered = restored.payload.updated("edited",source(candidate).row.updated("amount",JsonPrimitive(99)))
        assertThrows(IllegalArgumentException::class.java) { restored.copy(payload=tampered).asMutation() }
    }

    @Test fun missingPayerInvalidDateAndDuplicateSourceFailClosed() {
        assertThrows(IllegalArgumentException::class.java) { recipe(doc,metadata.copy(accountId="missing")) }
        assertThrows(IllegalArgumentException::class.java) { recipe(doc,metadata.copy(firstExpectedDate="2026-02-30")) }
        val duplicate = doc.copy(raw=doc.raw.updated("state",doc.state.updated("recurringCustom",JsonArray(listOf(source(doc).row)))))
        assertNull(duplicate.canonicalRecurringEditSource("rent"))
        assertThrows(IllegalArgumentException::class.java) { recipe(doc,metadata).applyCandidate(duplicate) }
    }
}
