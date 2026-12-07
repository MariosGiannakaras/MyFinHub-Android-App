package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.SHARED_PURCHASE_DEPLOYMENT_PENDING
import app.myfinhub.android.core.data.SharedPurchaseDraft
import app.myfinhub.android.core.data.SharedPurchaseMode
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.previewSharedPurchase
import app.myfinhub.android.core.data.requireSharedPurchaseSnapshot
import app.myfinhub.android.core.data.string
import app.myfinhub.android.core.data.toSharedPurchaseReview
import app.myfinhub.android.core.data.updated
import app.myfinhub.android.feature.activity.ActivityAction
import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.activity.ActivityKind
import app.myfinhub.android.feature.activity.ActivityUiState
import app.myfinhub.android.feature.activity.SharedPurchaseActivityOperation
import app.myfinhub.android.feature.activity.SharedPurchaseRepaymentFields
import app.myfinhub.android.feature.activity.initialGroupFields
import app.myfinhub.android.feature.activity.initialRepaymentFields
import app.myfinhub.android.feature.activity.reduceActivity
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class SharedPurchaseActivityMutationAdapterTest {
    private val t1 = "2026-12-01T10:00:00Z"
    private val t2 = "2026-12-02T10:00:00Z"
    private val t3 = "2026-12-03T10:00:00Z"
    private val t4 = "2026-12-04T10:00:00Z"
    private val today = LocalDate.parse("2026-12-07")
    private val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"bank","kind":"bank"}],
        "snapshots":[{"date":"2026-11-30","balances":{"cash":100,"bank":100}}]},
        "state":{"settings":{"expenseCategoryTree":[{"name":"Food","subcategories":["Market"]}]},"events":[]}}
    """.trimIndent()).jsonObject)
    private val immediate = SharedPurchaseDraft(SharedPurchaseMode.IMMEDIATE,"2026-12-01",5.0,2.5,
        "cash","bank",person="Alex",category="Food",subcategory="Market",note="Lunch")
    private fun group(mode: SharedPurchaseMode = SharedPurchaseMode.IMMEDIATE) = base.previewSharedPurchase(
        if (mode == SharedPurchaseMode.IMMEDIATE) immediate else immediate.copy(mode = mode,
            grossAmount = 25.0, thirdPartyAmount = 20.0,reimbursementAccountId = null),"root","own",t1)
    private fun CanonicalFinanceDocument.review() = requireSharedPurchaseSnapshot("root").toSharedPurchaseReview()
    private fun action(doc: CanonicalFinanceDocument,target: String,op: SharedPurchaseActivityOperation) =
        ActivityAction.ManageSharedPurchase(target,doc.review(),op)
    private fun rejected(block: () -> Unit) = assertTrue(runCatching(block).isFailure)

    @Test fun ordinarySearchStillHasExactWebBoundariesAndNoArtificialWhitespace() {
        fun row(id: String,note: String) = ActivityItem(id,"1 Δεκ",ActivityKind.EXPENSE,note,"",-12.0,
            "Cash","Groceries",rawDate="2026-12-01",note=note,canonicalSourceOrdinal=0)
        val state = ActivityUiState(items=listOf(row("exact","market"),row("prefix","marketplace")))
        assertEquals(listOf("exact","prefix"),state.copy(query="MARKET").visibleItems.map { it.id })
        assertEquals(listOf("exact"),state.copy(query="market ").visibleItems.map { it.id })
        assertTrue(state.copy(query=" market").visibleItems.isEmpty())
        assertTrue(state.copy(query="   ").visibleItems.isEmpty())
        assertEquals(state.items,reduceActivity(state.copy(query="   "),ActivityAction.ClearFilters).visibleItems)
    }

    @Test fun wholeGroupEditAndDeletionAreAtomicAndGateCannotBeBypassed() {
        val doc = group()
        val p = projectCanonicalProduct(doc,today)
        val row = p.activityState.items.single()
        assertEquals(doc.review(),row.sharedPurchaseReview)
        val fields = doc.review().initialGroupFields().copy(gross="6.00",note="Updated")
        val edit = action(doc,"root",SharedPurchaseActivityOperation.Edit(fields))
        assertEquals(p.activityState,reduceActivity(p.activityState,edit))
        assertEquals(p.activityState,reduceActivity(p.activityState,ActivityAction.Delete("root")))
        val m = prepareSharedPurchaseActivityCandidate(doc,edit,"new",t2)
        val after = m.applyCandidate(doc)
        assertEquals(600L,after.requireSharedPurchaseSnapshot("root").grossCents)
        assertEquals("own",after.requireSharedPurchaseSnapshot("root").own!!.string("id"))
        assertEquals("Updated",after.requireSharedPurchaseSnapshot("root").root.string("note"))
        rejected { prepareSharedPurchaseActivityCandidate(after,edit,"unused",t3) }
        rejected { prepareSharedPurchaseActivityCandidate(doc,edit.copy(targetId="own"),"unused",t3) }
        assertEquals(SHARED_PURCHASE_DEPLOYMENT_PENDING,runCatching {
            createSharedPurchaseActivityMutation(doc,edit,"new",t2)
        }.exceptionOrNull()?.message)
        val remove = prepareSharedPurchaseActivityCandidate(after,action(after,"root",SharedPurchaseActivityOperation.DeleteGroup),"unused",t3)
        assertEquals(setOf("root","own"),remove.deletedIds)
        assertTrue(remove.applyCandidate(after).state.array("events").isEmpty())
    }

    @Test fun linkedRepaymentCanBeCreatedEditedAndRemovedIndependently() {
        val doc = group(SharedPurchaseMode.ADVANCE)
        val fields = SharedPurchaseRepaymentFields("2026-12-02","7.00","bank","Returned")
        val add = action(doc,"root",SharedPurchaseActivityOperation.Repay(fields,false))
        val partial = prepareSharedPurchaseActivityCandidate(doc,add,"repay",t2).applyCandidate(doc)
        val first = partial.requireSharedPurchaseSnapshot("root")
        assertEquals(1300L,first.linkedOutstandingCents)
        val row = projectCanonicalProduct(partial,today).activityState.uniqueItem("repay")!!
        assertEquals(partial.review(),row.sharedPurchaseReview)
        val initial = partial.review().initialRepaymentFields("repay",today)
        val edit = action(partial,"repay",SharedPurchaseActivityOperation.Repay(initial.copy(amount="8.00"),true))
        val edited = prepareSharedPurchaseActivityCandidate(partial,edit,"unused",t3).applyCandidate(partial)
        assertEquals(1200L,edited.requireSharedPurchaseSnapshot("root").linkedOutstandingCents)
        rejected { prepareSharedPurchaseActivityCandidate(partial,action(partial,"root",SharedPurchaseActivityOperation.DeleteGroup),"unused",t3) }
        rejected { prepareSharedPurchaseActivityCandidate(partial,edit.copy(targetId="root"),"unused",t3) }
        rejected { prepareSharedPurchaseActivityCandidate(partial,action(partial,"root",SharedPurchaseActivityOperation.Repay(fields.copy(amount="14"),false)),"tooMuch",t3) }
        val remove = prepareSharedPurchaseActivityCandidate(edited,action(edited,"repay",SharedPurchaseActivityOperation.DeleteRepayment),"unused",t4)
        assertEquals(setOf("repay"),remove.deletedIds)
        val undone = remove.applyCandidate(edited)
        assertEquals(2000L,undone.requireSharedPurchaseSnapshot("root").linkedOutstandingCents)
        assertEquals(first.own,undone.requireSharedPurchaseSnapshot("root").own)
    }

    @Test fun distinctImportedPersonalNoteCannotBeSilentlyOverwritten() {
        val doc = group()
        val rows = JsonArray(doc.state.array("events").map { raw ->
            val row=raw.jsonObject
            if (row.string("id")=="own") row.updated("note",JsonPrimitive("Separate note")) else row
        })
        val distinct=doc.copy(raw=doc.raw.updated("state",doc.state.updated("events",rows)))
        val fields=distinct.review().initialGroupFields()
        rejected { prepareSharedPurchaseActivityCandidate(distinct,action(distinct,"root",SharedPurchaseActivityOperation.Edit(fields)),"unused",t2) }
        assertTrue(prepareSharedPurchaseActivityCandidate(distinct,action(distinct,"root",SharedPurchaseActivityOperation.DeleteGroup),"unused",t2).applyCandidate(distinct).state.array("events").isEmpty())
    }
}
