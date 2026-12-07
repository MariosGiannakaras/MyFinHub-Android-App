package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.DeleteCanonicalActivity
import app.myfinhub.android.core.data.EditCanonicalActivity
import app.myfinhub.android.core.data.PendingCanonicalMutationIntent
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.updated
import app.myfinhub.android.core.data.withMutableState
import app.myfinhub.android.feature.activity.ActivityAction
import app.myfinhub.android.feature.activity.reduceActivity
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CanonicalFutureEventCompatibilityTest {
    private val now = "2026-12-07T10:00:00Z"
    private val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"}]},
         "state":{"events":[
          {"id":"future","kind":"future_posting","date":"2026-12-01","amount":4,"note":"Keep",
           "category":"Food","legs":[{"accountId":"cash","amount":-4}],"newField":{"amounts":[1,3]}},
          {"id":"ordinary","kind":"income","date":"2026-12-02","amount":5,"note":"Ordinary",
           "category":"Salary","legs":[{"accountId":"cash","amount":5}]}]}}
    """.trimIndent()).jsonObject)
    private val future = document.state.array("events").first() as JsonObject
    private val ordinary = document.state.array("events").last() as JsonObject

    @Test fun projectedUnknownRowIsReadableButNeverAGenericMutationTarget() {
        val state = projectCanonicalProduct(document, LocalDate.parse("2026-12-07")).activityState
        assertTrue(state.readItem("future")!!.isUnsupportedCanonicalEvent)
        assertFalse(state.canMutateCurrentActivity("future", false))
        assertTrue(state.canMutateCurrentActivity("ordinary", false))
        assertEquals(state, reduceActivity(state, ActivityAction.SaveEdit("future", "Changed", "Other")))
        assertEquals(state, reduceActivity(state, ActivityAction.Delete("future")))
    }

    @Test fun oldPendingEditMatchingNewRowRemainsUnresolvedAndCannotReplayOrDelete() {
        val edit = EditCanonicalActivity("future", "Keep", "Food", now)
        val intent = PendingCanonicalMutationIntent.fromMutation(edit, "intent")
        // Metadata happens to match, but it does not prove a supported edit receipt.
        assertFalse(intent.isSatisfiedBy(document))
        assertThrows(IllegalArgumentException::class.java) { intent.asMutation().apply(document) }
        val delete = DeleteCanonicalActivity("future", now)
        assertThrows(IllegalArgumentException::class.java) { delete.apply(document) }
        assertThrows(IllegalArgumentException::class.java) {
            PendingCanonicalMutationIntent.fromMutation(delete, "delete").asMutation().apply(document)
        }
        val unrelated = DeleteCanonicalActivity("ordinary", now).apply(document)
        assertEquals(listOf(future), unrelated.state.array("events").toList())
    }

    @Test fun rawCandidatesCannotDropRetypeEditCreateOrDuplicateAnUnknownRow() {
        val changed = future.updated("newField", JsonPrimitive("stripped"))
        val retyped = future.updated("kind", JsonPrimitive("expense"))
        val newUnknown = future.updated("id", JsonPrimitive("new"))
        val colliding = ordinary.updated("id", JsonPrimitive("future"))
        for (events in listOf(listOf(ordinary), listOf(changed, ordinary), listOf(retyped, ordinary),
            listOf(future, ordinary, newUnknown), listOf(future, ordinary, future),
            listOf(future, ordinary, colliding))) {
            assertThrows(IllegalArgumentException::class.java) {
                document.withMutableState(document.state.updated("events", JsonArray(events)), now)
            }
        }
        val unrelated = ordinary.updated("note", JsonPrimitive("Updated"))
        val saved = document.withMutableState(document.state.updated("events", JsonArray(listOf(future, unrelated))), now)
        assertEquals(future, saved.state.array("events").first())
    }
}
