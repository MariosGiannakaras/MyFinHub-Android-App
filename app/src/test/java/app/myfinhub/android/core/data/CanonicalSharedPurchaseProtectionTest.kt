package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CanonicalSharedPurchaseProtectionTest {
    private val now = "2026-12-07T10:00:00Z"
    private val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"payroll","kind":"bank"}]},
         "state":{"events":[
          {"id":"root","kind":"transfer","sharedPurchaseGroupId":"root","amount":2.5,"date":"2026-12-01",
           "fromAccountId":"cash","toAccountId":"cash","updatedAt":"2026-12-01T10:00:00Z",
           "legs":[{"accountId":"cash","amount":-2.5},{"accountId":"cash","amount":2.5}]},
          {"id":"own","kind":"expense","sharedPurchaseGroupId":"root","accountId":"cash","amount":2.5,
           "category":"Food","note":"own","date":"2026-12-01","updatedAt":"2026-12-01T10:00:00Z",
           "legs":[{"accountId":"cash","amount":-2.5}],"futureMetadata":{"unknown":[1,2]}},
          {"id":"advance","kind":"lending","sharedPurchaseGroupId":"advance","accountId":"cash","amount":20,"person":"A",
           "date":"2026-12-02","updatedAt":"2026-12-02T10:00:00Z","receivableDelta":20,
           "legs":[{"accountId":"cash","amount":-20}]},
          {"id":"repay","kind":"repayment","repaymentForEventId":"advance","accountId":"payroll","amount":7,
           "person":"A","date":"2026-12-04","receivableDelta":-7,"legs":[{"accountId":"payroll","amount":7}]},
          {"id":"broken","kind":"expense","sharedPurchaseGroupId":null,"amount":5},
          {"id":"orphan","kind":"expense","sharedPurchaseGroupId":"missing-root","amount":5},
          {"id":"missing-root","kind":"transfer","amount":5},
          {"id":"ordinary","kind":"expense","accountId":"cash","amount":8,"date":"2026-12-04",
           "note":"ordinary","category":"Food","legs":[{"accountId":"cash","amount":-8}]}
         ]}}
    """.trimIndent()).jsonObject)

    private fun row(id: String) = doc.state.array("events").filterIsInstance<JsonObject>()
        .single { it.string("id") == id }
    private fun edit(id: String, note: String = "edited") = EditCanonicalActivity(id, note, "Food", now)

    @Test fun genericEditsDeletesAndCounterpartyChangesCannotTouchGroupedOrReferencedRows() {
        val protected = setOf("root","own","advance","repay","broken","orphan","missing-root")
        assertEquals(protected, doc.sharedPurchaseProtectedEventIds())
        for (id in protected) {
            assertThrows(IllegalArgumentException::class.java) { edit(id).apply(doc) }
            assertThrows(IllegalArgumentException::class.java) { DeleteCanonicalActivity(id, now).apply(doc) }
            assertThrows(IllegalArgumentException::class.java) {
                LinkCanonicalEventCounterparty(id,null,row(id),now).apply(doc)
            }
        }
        assertFalse("own" in doc.correctableExpenseSnapshots())
        assertFalse("repay" in doc.correctableEventSnapshots())
        assertTrue("ordinary" in doc.correctableExpenseSnapshots())
        val changed = edit("ordinary").apply(doc)
        assertEquals("edited",changed.state.array("events").filterIsInstance<JsonObject>()
            .single { it.string("id") == "ordinary" }.string("note"))
        assertEquals(doc.state.array("events").dropLast(1), changed.state.array("events").dropLast(1))
    }

    @Test fun rawBoundaryRejectsStrippedMembershipNewMarkersDuplicatesAndPartialDeletes() {
        val before = doc.state.array("events")
        fun reject(rows: List<kotlinx.serialization.json.JsonElement>) {
            assertThrows(IllegalArgumentException::class.java) {
                doc.withMutableState(doc.state.updated("events", JsonArray(rows)),now)
            }
        }
        reject(before.map { if(it == row("own")) JsonObject(row("own") - "sharedPurchaseGroupId") else it })
        reject(before.filterNot { it == row("own") })
        reject(before + row("own"))
        reject(before + row("ordinary").updated("sharedPurchaseGroupId", JsonPrimitive("new")))
        reject(before + row("ordinary").updated("feeForEventId", JsonPrimitive("root")))
        reject(before.map { if(it == row("own")) row("own").updated("futureMetadata",null) else it })
        // No new writes, even through the generic append/replay entrypoint.
        assertThrows(IllegalArgumentException::class.java) {
            AppendCanonicalEvent(row("root").updated("id", JsonPrimitive("other")),now).apply(doc)
        }
    }

    @Test fun oldPendingIntentsCannotAcknowledgeOrSkipProtectedChangesAfterRefresh() {
        val queued = PendingCanonicalMutationIntent.fromMutation(edit("own","own"),"old-edit")
        val later = PendingCanonicalMutationIntent.fromMutation(edit("ordinary"),"later-edit")
        val deleteOrphanRoot = PendingCanonicalMutationIntent.fromMutation(
            DeleteCanonicalActivity("missing-root",now),"old-delete")
        val absentRoot = doc.copy(raw = doc.raw.updated("state",
            doc.state.updated("events",JsonArray(doc.state.array("events").filterNot { it == row("missing-root") }))))
        assertFalse(deleteOrphanRoot.isSatisfiedBy(absentRoot))
        assertFalse(queued.isSatisfiedBy(doc)) // same note/category is not proof of a safe acknowledged edit
        assertEquals(listOf(queued,later),reconcileSatisfiedPendingMutations(doc,listOf(queued,later)))
        val projected = projectPendingMutationPrefix(doc,listOf(queued,later))
        assertEquals("old-edit",projected.blockedIntentId)
        assertEquals(0,projected.appliedCount)
        assertEquals(doc.raw,projected.document.raw)
        val validPrefix = projectPendingMutationPrefix(doc,listOf(later,queued))
        assertEquals(1,validPrefix.appliedCount)
        assertEquals("old-edit",validPrefix.blockedIntentId)
        assertEquals(doc.state.array("events").dropLast(1),validPrefix.document.state.array("events").dropLast(1))
    }

    @Test fun protectedAppendCannotBeAcknowledgedAsAnOrdinaryReplay() {
        val queued = PendingCanonicalMutationIntent.fromMutation(AppendCanonicalEvent(row("repay"),now),"new-repay")
        assertFalse(queued.isSatisfiedBy(doc))
        assertThrows(IllegalArgumentException::class.java) { queued.asMutation().apply(doc) }
    }
}
