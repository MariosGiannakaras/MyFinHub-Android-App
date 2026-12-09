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
import app.myfinhub.android.core.data.withMutableState
import app.myfinhub.android.feature.activity.ActivityAction
import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.activity.ActivityKind
import app.myfinhub.android.feature.activity.ActivityUiState
import app.myfinhub.android.feature.activity.SharedPurchaseActivityOperation
import app.myfinhub.android.feature.activity.SharedPurchaseRepaymentFields
import app.myfinhub.android.feature.activity.SharedPurchasePersonalPartFields
import app.myfinhub.android.feature.activity.initialGroupFields
import app.myfinhub.android.feature.activity.initialRepaymentFields
import app.myfinhub.android.feature.activity.reduceActivity
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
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

    @Test fun splitEditorUsesExactPersonalShareAndPreservesReviewedPartIdentities() {
        val parts = Json.parseToJsonElement("""
            [{"id":"p1","label":"Coffee","category":"Food","subcategory":"Market","amount":1.1,"kind":"expense","future":{"keep":true}},
             {"id":"p2","label":"Lunch","category":"Food","amount":1.4,"kind":"expense"}]
        """.trimIndent()) as JsonArray
        val doc = base.previewSharedPurchase(immediate.copy(personalParts = parts), "root", "own", t1)
        val fields = doc.review().initialGroupFields()
        val initial = requireNotNull(fields.personalParts)
        assertEquals(listOf("p1", "p2"), initial.map { it.id })
        assertEquals(listOf("1.10", "1.40"), initial.map { it.amount })
        val changed = fields.copy(gross = "6.00", personalParts = listOf(
            initial[0].copy(amount = "2.10"), initial[1],
        ), note = "Edited")
        val m = prepareSharedPurchaseActivityCandidate(doc,
            action(doc, "root", SharedPurchaseActivityOperation.Edit(changed)), "unused", t2)
        val after = m.applyCandidate(doc)
        val own = after.requireSharedPurchaseSnapshot("root").own!!
        assertEquals("own", own.string("id"))
        assertEquals("split", own.string("kind"))
        assertEquals(350L, after.requireSharedPurchaseSnapshot("root").personalCents)
        val updated = own.array("parts").map { it as JsonObject }
        assertEquals(listOf("p1", "p2"), updated.map { it.string("id") })
        assertEquals((parts[0] as JsonObject)["future"], updated[0]["future"])
        assertEquals(after.raw, m.applyCandidate(after).raw)
        for (invalid in listOf(
            changed.copy(personalParts = null, category = "Food"),
            changed.copy(personalParts = initial),
            changed.copy(personalParts = listOf(initial[0], initial[0].copy(amount = "2.40"))),
            changed.copy(personalParts = listOf(initial[0].copy(amount = "2.105"), initial[1])),
            changed.copy(personalParts = listOf(initial[0].copy(amount = "2.10", category = "Missing"), initial[1])),
        )) rejected { prepareSharedPurchaseActivityCandidate(doc,
            action(doc, "root", SharedPurchaseActivityOperation.Edit(invalid)), "unused", t2) }
        rejected { prepareSharedPurchaseActivityCandidate(after,
            action(doc, "root", SharedPurchaseActivityOperation.Edit(changed)), "unused", t3) }
    }

    @Test fun scalarGroupCanExplicitlyBecomeSplitButCannotUseOrdinaryWriter() {
        val doc = group()
        val fields = doc.review().initialGroupFields().copy(personalParts = listOf(
            SharedPurchasePersonalPartFields("first", "Coffee", "Food", "Market", "1.10"),
            SharedPurchasePersonalPartFields("second", "Lunch", "Food", "", "1.40"),
        ))
        val request = action(doc, "root", SharedPurchaseActivityOperation.Edit(fields))
        val after = prepareSharedPurchaseActivityCandidate(doc, request, "unused", t2).applyCandidate(doc)
        assertEquals("split", after.requireSharedPurchaseSnapshot("root").own!!.string("kind"))
        assertEquals(250L, after.requireSharedPurchaseSnapshot("root").personalCents)
        rejected { doc.withMutableState(after.state, t2) }
        rejected { createSharedPurchaseActivityMutation(doc, request, "unused", t2) }
    }
}
