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
}
