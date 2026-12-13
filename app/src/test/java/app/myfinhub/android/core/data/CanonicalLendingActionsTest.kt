package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CanonicalLendingActionsTest {
    private val today = "2026-08-17"
    private val now = "2026-08-17T10:00:00Z"
    private fun finance(events: String = "[]", plans: String = "[]") = CanonicalFinanceDocument(
        Json.parseToJsonElement("""
            {"seed":{"lending":[{"person":"Alex","outstanding":100,"entries":[{"date":"2026-01-01","lent":100}]}]},
             "state":{"events":$events,"lendingPlans":$plans}}
        """.trimIndent()).jsonObject,
    )
    private fun reduction(id: String, date: String, amount: Int, kind: String = "repayment") =
        """{"id":"$id","kind":"$kind","person":"Alex","date":"$date","amount":$amount,"receivableDelta":-${amount},"legs":[]}"""
    private fun plan(doc: CanonicalFinanceDocument, cents: Long = 9000L) =
        doc.reviewLendingPlan("Alex", today, "2026-10-31", cents, 3, 1)
    private fun writeOff(doc: CanonicalFinanceDocument, cents: Long = 3000L) =
        doc.createLendingWriteOff(doc.reviewLendingWriteOff("Alex", today, today, cents),
            "Reviewed", "evt-writeoff", now)

    @Test fun writeoffChangesOnlyReceivableAndAcknowledgesExactEvent() {
        val doc = finance()
        val mutation = writeOff(doc)
        val intent = PendingCanonicalMutationIntent.fromMutation(mutation, "intent")
        val applied = intent.asMutation().apply(doc)
        assertEquals(70.0, applied.lendingOutstandingForPerson("Alex", today), 0.001)
        assertEquals(doc.accountBalances(today), applied.accountBalances(today))
        assertEquals(doc.monthlyFlow("2026-08"), applied.monthlyFlow("2026-08"))
        assertEquals(doc.seed, applied.seed)
        val raw = applied.state.array("events").single().jsonObject
        assertEquals("lending_writeoff", raw.string("kind"))
        assertTrue(raw.array("legs").isEmpty())
        assertFalse(raw.containsKey("accountId"))
        assertEquals(-30.0, raw.number("receivableDelta")!!, 0.0)
        assertTrue(intent.isSatisfiedBy(applied))
        assertEquals(applied.raw, intent.asMutation().apply(applied).raw)
        val modified = raw.updated("note", JsonPrimitive("Unrelated"))
        val collision = applied.withMutableState(applied.state.updated("events", JsonArray(listOf(modified))), now)
        assertFalse(intent.isSatisfiedBy(collision))
        assertTrue(runCatching { intent.asMutation().apply(collision) }.isFailure)
        val duplicate = applied.withMutableState(applied.state.updated("events", JsonArray(listOf(raw,raw))), now)
        assertFalse(intent.isSatisfiedBy(duplicate))
    }

    @Test fun writeoffRejectsStaleAndFutureReductionEvenAfterLaterLending() {
        val doc = finance()
        val queued = writeOff(doc, 5000)
        val changed = finance("[${reduction("repaid","2026-08-16",20)}]")
        assertTrue(runCatching { queued.apply(changed) }.isFailure)
        val future = finance("""[${reduction("future", "2026-09-01", 80)},
            {"id":"later","kind":"lending","person":"Alex","date":"2026-10-01","amount":100,"receivableDelta":100}]""")
        assertTrue(runCatching { writeOff(future, 2001) }.isFailure)
        assertEquals(8000L, future.reviewLendingWriteOff("Alex", today, today,2000).outstandingCents - 2000L)
        assertTrue(runCatching { doc.reviewLendingWriteOff("Alex", "2026-08-18", today, 1000) }.isFailure)
        assertTrue(runCatching { doc.reviewLendingWriteOff("Alex", today, today, 0) }.isFailure)
        assertTrue(runCatching { doc.reviewLendingWriteOff("Alex", today, today, 10001) }.isFailure)
        val applied = writeOff(doc, 8000).apply(doc)
        val repay = Json.parseToJsonElement(reduction("old-repay","2026-08-01",30)).jsonObject
        assertTrue(runCatching { AppendCanonicalEvent(repay,now).apply(applied) }.isFailure)
    }

    @Test fun confirmationAndReplacementPreserveIdentityAndNeverPostCash() {
        val doc = finance()
        val review = plan(doc)
        val confirm = ConfirmCanonicalLendingPlan(review,"plan-1",now)
        val intent = PendingCanonicalMutationIntent.fromMutation(confirm,"intent-plan")
        val applied = intent.asMutation().apply(doc)
        assertTrue(intent.isSatisfiedBy(applied))
        assertEquals(applied.raw, intent.asMutation().apply(applied).raw)
        assertEquals(doc.state.array("events"), applied.state.array("events"))
        assertEquals(doc.accountBalances(today), applied.accountBalances(today))
        assertEquals(doc.lendingOutstandingForPerson("Alex",today), applied.lendingOutstandingForPerson("Alex",today),0.0)
        assertEquals("plan-1", applied.canonicalConfirmedLendingPlanRows().single().id)
        val replacement = ConfirmCanonicalLendingPlan(plan(applied,6000),"plan-1","2026-08-17T11:00:00Z")
        val replaced = replacement.apply(applied)
        val row = replaced.canonicalConfirmedLendingPlanRows().single()
        assertEquals("plan-1", row.id)
        assertEquals(60.0,row.total!!,0.0)
        assertEquals("2026-08-17T11:00:00Z",row.confirmedAt)
        assertFalse(intent.isSatisfiedBy(replaced))
        assertTrue(runCatching { confirm.apply(replaced) }.isFailure)
        assertEquals(doc.state.array("events"), replaced.state.array("events"))
        assertEquals(doc.seed, replaced.seed)
    }

    @Test fun confirmationRejectsStaleDebtDuplicatePlanAndIdentityCollision() {
        val doc = finance()
        val mutation = ConfirmCanonicalLendingPlan(plan(doc), "plan-1", now)
        assertTrue(runCatching { mutation.apply(finance("[${reduction("repayment","2026-08-16",20)}]")) }.isFailure)
        val confirmed = mutation.apply(doc)
        val raw = confirmed.state.array("lendingPlans").single().jsonObject
        val duplicate = confirmed.withMutableState(confirmed.state.updated("lendingPlans",JsonArray(listOf(raw,raw))),now)
        assertTrue(runCatching { plan(duplicate) }.isFailure)
        val collision = finance(plans = "[${raw.updated("person", JsonPrimitive("Bob"))}]")
        assertTrue(runCatching { mutation.apply(collision) }.isFailure)
        assertFalse(PendingCanonicalMutationIntent.fromMutation(mutation,"intent").isSatisfiedBy(duplicate))
        assertTrue(runCatching { doc.reviewLendingPlan("Alex",today,"2026-08-16",1000,3,1) }.isFailure)
        assertTrue(runCatching { doc.reviewLendingPlan("Alex",today,today,2,3,1) }.isFailure)
    }

    @Test fun archiveAndRestoreAreNonPostingExactAndDurablyReplayable() {
        val doc = finance()
        val reviewed = SetCanonicalLendingArchive(doc.reviewLendingArchive("Alex", true), now)
        val intent = PendingCanonicalMutationIntent.fromMutation(reviewed, "archive")
        val saved = applyValidatedPendingMutations(doc, listOf(intent))
        assertEquals(JsonArray(listOf(JsonPrimitive("Alex"))), saved.settingsObject()["archivedLendingPeople"])
        assertEquals(doc.seed, saved.seed)
        assertEquals(doc.state, saved.state.updated("settings", doc.state["settings"]))
        assertEquals(doc.canonicalLendingPersonRows(), saved.canonicalLendingPersonRows())
        assertEquals(doc.canonicalLendingHistoryRows(today), saved.canonicalLendingHistoryRows(today))
        assertEquals(doc.accountBalances(today), saved.accountBalances(today))
        assertEquals(doc.monthlyFlow("2026-08"), saved.monthlyFlow("2026-08"))
        assertTrue(intent.isSatisfiedBy(saved))
        assertEquals(saved, intent.asMutation().apply(saved))
        val restore = PendingCanonicalMutationIntent.fromMutation(
            SetCanonicalLendingArchive(saved.reviewLendingArchive("Alex", false), now), "restore")
        val queue = compactPendingMutationIntents(listOf(intent), restore)
        assertEquals(listOf(intent, restore), queue)
        assertEquals(listOf(intent), nextPendingReplayBatch(queue, false))
        assertEquals(listOf(restore), reconcileSatisfiedPendingMutations(saved, queue))
        assertEquals(listOf(intent), undoLatestNeverSentPendingMutation(queue))
        val restored = restore.asMutation().apply(saved)
        assertEquals(JsonArray(emptyList()), restored.settingsObject()["archivedLendingPeople"])
        assertTrue(restore.isSatisfiedBy(restored))
        assertFalse(intent.isSatisfiedBy(restored))
        assertEquals(doc.canonicalLendingPersonRows(), restored.canonicalLendingPersonRows())
    }

    @Test fun archiveRejectsStaleMalformedOrUnknownTargetAndPreservesConcurrentUnrelatedSettings() {
        val doc = finance()
        val mutation = SetCanonicalLendingArchive(doc.reviewLendingArchive("Alex", true), now)
        fun withArchive(value: kotlinx.serialization.json.JsonElement) =
            doc.withMutableState(doc.state.updated("settings",
                doc.settingsObject().updated("archivedLendingPeople", value)), now)
        assertTrue(runCatching { doc.reviewLendingArchive("alex", true) }.isFailure)
        assertTrue(runCatching { doc.reviewLendingArchive("Ghost", true) }.isFailure)
        assertTrue(runCatching { doc.reviewLendingArchive("Alex", false) }.isFailure)
        val conflict = withArchive(JsonArray(listOf(JsonPrimitive("Another"))))
        assertTrue(runCatching { mutation.apply(conflict) }.isFailure)
        assertFalse(mutation.satisfiedBy(conflict))
        val malformed = withArchive(JsonArray(listOf(JsonPrimitive(7))))
        assertTrue(runCatching { malformed.reviewLendingArchive("Alex", true) }.isFailure)
        assertTrue(runCatching { mutation.apply(malformed) }.isFailure)
        val unrelated = doc.withMutableState(doc.state.updated("settings",
            doc.settingsObject().updated("monthlyBudget", JsonPrimitive(987))), now)
        assertEquals(987.0, mutation.apply(unrelated).settingsObject().number("monthlyBudget")!!, 0.0)
        val missing = CanonicalFinanceDocument(Json.parseToJsonElement(
            """{"seed":{},"state":{"events":[]}}"""
        ).jsonObject)
        assertTrue(runCatching { mutation.apply(missing) }.isFailure)
    }

}
