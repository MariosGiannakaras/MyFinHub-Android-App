package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.AtomicSharedPurchaseMutation
import app.myfinhub.android.core.data.previewRemoveSharedPurchase
import app.myfinhub.android.core.data.SharedPurchaseDraft
import app.myfinhub.android.core.data.SharedPurchaseMode
import app.myfinhub.android.core.data.accountBalances
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.previewSharedAdvanceRepayment
import app.myfinhub.android.core.data.previewSharedPurchase
import app.myfinhub.android.core.data.requireSharedPurchaseSnapshot
import app.myfinhub.android.core.data.string
import app.myfinhub.android.core.data.updated
import app.myfinhub.android.feature.activity.ActivityFilter
import app.myfinhub.android.feature.activity.nativeLedgerDisplayTitle
import app.myfinhub.android.feature.money.accountActivityItems
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class SharedPurchaseActivityProjectionTest {
    private val today = LocalDate.parse("2026-12-07")
    private val t1 = "2026-12-01T10:00:00Z"
    private val t2 = "2026-12-02T10:00:00Z"
    private val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Μετρητά"},
          {"id":"payroll","kind":"bank","name":"Μισθοδοσία"}],
          "snapshots":[{"date":"2026-11-30","balances":{"cash":100,"payroll":100}}]},
         "state":{"settings":{"expenseCategoryTree":[{"name":"Food","subcategories":["Market"]},{"name":"Transport","subcategories":[]} ]},
          "counterparties":[{"id":"merchant","kind":"merchant","displayName":"Shop"}],
          "events":[]},"futureRoot":{"keep":true}}
    """.trimIndent()).jsonObject)
    private val immediate = SharedPurchaseDraft(SharedPurchaseMode.IMMEDIATE, "2026-12-01",
        5.0, 2.5, "cash", "payroll", person = "Alex", category = "Food",
        subcategory = "Market", counterpartyId = "merchant")

    @Test fun oneGrossPaymentPersonalSpendingAndOrderedLegsAcrossActivityHomeSearchAndAccounts() {
        val doc = base.previewSharedPurchase(immediate, "root", "own", t1)
        val p = projectCanonicalProduct(doc,today)
        val state = p.activityState
        val row = state.items.single()
        val group = requireNotNull(row.sharedPurchase)
        assertEquals("root",row.id)
        assertEquals("Shop",row.nativeLedgerDisplayTitle())
        assertEquals(500L,group.grossCents)
        assertEquals(250L,group.personalCents)
        assertEquals(listOf(-250L,250L,-250L),group.legs.map { it.cents })
        assertEquals(listOf("root","root","own"),group.legs.map { it.eventId })
        assertEquals(-5.0,row.amount,0.001)
        assertEquals(2.5,state.visibleExpense,0.001)
        assertEquals(0.0,state.visibleIncome,0.001)
        assertEquals(1,state.monthOverview!!.transactionCount)
        assertEquals(2.5,p.homeState.recentItems.single().personalShare!!,0.001)
        assertEquals(-5.0,p.homeState.recentItems.single().amount,0.001)
        assertEquals("root",p.homeState.recentItems.single().id)
        for (query in listOf("Alex","Shop","Market","Food","Μισθοδοσία","own","merchant")) {
            assertEquals(listOf("root"),state.copy(query = query).visibleItems.map { it.id })
        }
        assertTrue(state.copy(query = "   ").visibleItems.isEmpty())
        assertEquals(listOf("root"),state.copy(filter = ActivityFilter.EXPENSE).visibleItems.map { it.id })
        assertEquals(listOf("root"),state.copy(typeFilterId = "expense").visibleItems.map { it.id })
        assertEquals(listOf("root"),state.copy(typeFilterId = "transfer").visibleItems.map { it.id })
        assertEquals(listOf("root"),state.copy(ledgerCategoryFilter = "Food › Market").visibleItems.map { it.id })
        assertEquals(listOf("root"),state.copy(accountFilterId = "payroll").visibleItems.map { it.id })
        assertEquals(2.5,state.forCategory("Food","2026-12-01","2026-12-31").visibleExpense,0.001)
        assertEquals(-5.0,accountActivityItems("cash",state.items).single().amount,0.001)
        assertEquals(2.5,accountActivityItems("payroll",state.items).single().amount,0.001)
        assertEquals("root",state.readItem("own")?.id)
        assertNull(state.uniqueItem("own"))
        assertFalse(state.canMutateCurrentActivity("root",false))
        assertFalse(state.canMutateCurrentActivity("own",false))
        assertEquals(doc.raw,p.document.raw)
        assertEquals(95.0,doc.accountBalances(today.toString()).getValue("cash"),0.001)
        assertEquals(102.5,doc.accountBalances(today.toString()).getValue("payroll"),0.001)
        assertEquals(mapOf("cash" to 95.0, "payroll" to 102.5),
            CanonicalRunningBalanceIndex(doc,state.items).after(row))
    }

    @Test fun pureSameAccountPassThroughStaysNeutralAndDoesNotInventCategory() {
        val doc = base.previewSharedPurchase(immediate.copy(thirdPartyAmount = 5.0, reimbursementAccountId = "cash",
            category = "", subcategory = null,counterpartyId = null,person = null),"root",null,t1)
        val state = projectCanonicalProduct(doc,today).activityState
        val row = state.items.single()
        assertEquals("Άμεση εξυπηρέτηση",row.nativeLedgerDisplayTitle())
        assertEquals(0L,row.sharedPurchase!!.personalCents)
        assertEquals(listOf(-500L,500L),row.sharedPurchase!!.legs.map { it.cents })
        assertEquals(0.0,state.visibleExpense,0.001)
        assertTrue(state.copy(filter = ActivityFilter.EXPENSE).visibleItems.isEmpty())
        assertEquals(0.0,accountActivityItems("cash",state.items).single().amount,0.001)
        assertEquals(mapOf("cash" to 100.0),CanonicalRunningBalanceIndex(doc,state.items).after(row))
    }

    @Test fun linkedDatedRepaymentIsIndependentNotAnIncomeOrDuplicatePurchase() {
        val advance = base.previewSharedPurchase(immediate.copy(mode = SharedPurchaseMode.ADVANCE,
            grossAmount = 25.0,thirdPartyAmount = 20.0,reimbursementAccountId = null,note = "Lunch"),
            "root","own",t1)
        val doc = advance.previewSharedAdvanceRepayment(advance.requireSharedPurchaseSnapshot("root"),
            "return","2026-12-02",7.0,"payroll","Alex","Returned",t2)
        val state = projectCanonicalProduct(doc,today).activityState
        assertEquals(listOf("return","root"),state.items.map { it.id })
        val group = state.uniqueItem("root")!!.sharedPurchase!!
        assertEquals(1300L,group.linkedOutstandingCents)
        assertEquals(listOf("return"),group.repaymentIds)
        assertEquals("root",state.uniqueItem("return")!!.sharedAdvanceRootId)
        assertEquals("Alex",state.uniqueItem("return")!!.sharedPartyName)
        assertEquals(5.0,state.visibleExpense,0.001)
        assertEquals(0.0,state.visibleIncome,0.001)
        assertEquals(2,state.monthOverview!!.transactionCount)
        assertFalse(state.canMutateCurrentActivity("return",false))
    }

    @Test fun actualSplitPartCategoriesAndPartTextRemainSearchableWithoutDuplicatingTheRow() {
        val split = Json.parseToJsonElement("""
            {"id":"split","kind":"split","date":"2026-12-01","amount":7,
            "accountId":"cash","legs":[{"accountId":"cash","amount":-7}],
            "parts":[{"label":"Coffee","category":"Food","subcategory":"Market","amount":3},
                {"label":"Bus","category":"Transport","amount":4}]}
        """.trimIndent()).jsonObject
        val doc = base.copy(raw = base.raw.updated("state",base.state.updated("events",JsonArray(listOf(split)))))
        val state = projectCanonicalProduct(doc,today).activityState
        assertEquals(listOf("split"),state.copy(ledgerCategoryFilter = "Food › Market").visibleItems.map { it.id })
        assertEquals(listOf("split"),state.copy(ledgerCategoryFilter = "Transport").visibleItems.map { it.id })
        assertEquals(listOf("split"),state.copy(query = "Coffee").visibleItems.map { it.id })
        assertEquals(listOf("split"),state.copy(query = "Bus").visibleItems.map { it.id })
        assertEquals(1,state.items.size)
    }

    @Test fun malformedClosureNeverHidesAPhysicalRowOrAliasesAnId() {
        val good = base.previewSharedPurchase(immediate,"root","own",t1)
        val badRows = JsonArray(good.state.array("events").map { raw ->
            val row=raw.jsonObject
            if (row.string("id") == "own") row.updated("updatedAt",JsonPrimitive(t2)) else row
        })
        val malformed = good.copy(raw = good.raw.updated("state",good.state.updated("events",badRows)))
        val state = projectCanonicalProduct(malformed,today).activityState
        assertEquals(setOf("root","own"),state.items.map { it.id }.toSet())
        assertTrue(state.items.all { it.sharedPurchase == null && it.sharedPurchaseReadOnly })
        assertEquals("own",state.readItem("own")?.id)
        assertEquals(2,state.monthOverview!!.transactionCount)
        assertEquals(2.5,state.visibleExpense,0.001)
    }

    private val personalParts = Json.parseToJsonElement("""
        [{"id":"p1","label":"Coffee","category":"Food","subcategory":"Market","amount":1.01,
          "kind":"expense","opaque":{"keep":true}},
         {"id":"p2","label":"Bus","category":"Transport","amount":1.49,"kind":"expense"}]
    """.trimIndent()) as JsonArray

    @Test fun groupedPersonalSplitHasOneGrossRowWithExactCategoryAndAccountContributions() {
        val draft = immediate.copy(category = "", subcategory = null, personalParts = personalParts)
        val recipe = AtomicSharedPurchaseMutation.replace(base, draft, "root", "own", t1)
        val restored = AtomicSharedPurchaseMutation.fromPayload(recipe.payload)
        val doc = restored.applyCandidate(base)
        assertTrue(restored.candidateSatisfiedBy(doc))
        assertEquals(doc.raw, restored.applyCandidate(doc).raw)
        val snapshot = doc.requireSharedPurchaseSnapshot("root")
        val own = requireNotNull(snapshot.own)
        assertEquals("split", own.string("kind"))
        assertEquals(personalParts, own.array("parts"))
        assertEquals(500L, snapshot.grossCents)
        assertEquals(250L, snapshot.personalCents)
        assertEquals(2, doc.state.array("events").size)
        val projection = projectCanonicalProduct(doc, today)
        val state = projection.activityState
        val row = state.items.single()
        assertEquals("root", row.id)
        assertEquals(listOf("Coffee", "Bus"), row.splitParts.map { it.label })
        assertEquals(listOf(1.01, 1.49), row.splitParts.map { it.amount })
        assertEquals(2.5, state.visibleExpense, 0.001)
        assertEquals(0.0, state.visibleIncome, 0.001)
        assertEquals(1, state.monthOverview!!.transactionCount)
        for (query in listOf("Coffee", "Bus", "Market", "Transport")) {
            assertEquals(listOf("root"), state.copy(query = query).visibleItems.map { it.id })
        }
        for (category in listOf("Food › Market", "Transport", "Επιμέρους κατηγορίες")) {
            assertEquals(listOf("root"), state.copy(ledgerCategoryFilter = category).visibleItems.map { it.id })
        }
        assertEquals(1.01, state.forCategory("Food", "2026-12-01", "2026-12-31").visibleExpense, 0.001)
        assertEquals(1.49, state.forCategory("Transport", "2026-12-01", "2026-12-31").visibleExpense, 0.001)
        assertEquals(-5.0, accountActivityItems("cash", state.items).single().amount, 0.001)
        assertEquals(2.5, accountActivityItems("payroll", state.items).single().amount, 0.001)
        assertEquals(95.0, doc.accountBalances(today.toString()).getValue("cash"), 0.001)
        assertEquals(102.5, doc.accountBalances(today.toString()).getValue("payroll"), 0.001)
        assertEquals(mapOf("cash" to 95.0, "payroll" to 102.5),
            CanonicalRunningBalanceIndex(doc,state.items).after(row))
        assertEquals("root", state.readItem("own")?.id)
        assertFalse(state.canMutateCurrentActivity("root", false))
        assertFalse(state.canMutateCurrentActivity("own", false))
        assertEquals(doc.raw, projection.document.raw)

        // The scalar group editor is not allowed to flatten this split.
        assertThrows(IllegalArgumentException::class.java) {
            doc.previewSharedPurchase(immediate, "root", null, t2, snapshot)
        }
        val changedParts = JsonArray(personalParts.mapIndexed { i, part ->
            if (i == 0) JsonObject(part.jsonObject - "opaque").updated("amount", JsonPrimitive(1.51))
            else part
        })
        val edited = AtomicSharedPurchaseMutation.replace(doc,
            draft.copy(grossAmount = 5.5, personalParts = changedParts), "root", null, t2, snapshot)
            .applyCandidate(doc)
        val after = edited.requireSharedPurchaseSnapshot("root")
        assertEquals("own", after.own!!.string("id"))
        assertEquals(t1, after.own!!.string("createdAt"))
        assertEquals(t2, after.own!!.string("updatedAt"))
        assertEquals(t2, after.root.string("updatedAt"))
        assertEquals(personalParts.first().jsonObject["opaque"],
            after.own!!.array("parts").first().jsonObject["opaque"])
        assertEquals(300L, after.personalCents)
        assertEquals(3.0, projectCanonicalProduct(edited, today).activityState.visibleExpense, 0.001)
        val removed = AtomicSharedPurchaseMutation.remove(edited, after, "2026-12-03T10:00:00Z").applyCandidate(edited)
        assertTrue(removed.state.array("events").isEmpty())
    }

    @Test fun groupedSplitRejectsMalformedPartsAndNeverCollapsesAnInvalidClosure() {
        val draft = immediate.copy(category = "", subcategory = null, personalParts = personalParts)
        val good = base.previewSharedPurchase(draft, "root", "own", t1)
        val first = personalParts[0].jsonObject
        val second = personalParts[1].jsonObject
        val invalid = listOf(
            JsonArray(listOf(first)),
            JsonArray(listOf(first, second.updated("id", JsonPrimitive("p1")))),
            JsonArray(listOf(first, second.updated("kind", JsonPrimitive("refund")))),
            JsonArray(listOf(first, second.updated("recurringId", JsonPrimitive("rent")))),
            JsonArray(listOf(first, second.updated("amount", JsonPrimitive(1.48)))),
            JsonArray(listOf(first, second.updated("amount", JsonPrimitive(1.491)))),
            JsonArray(listOf(first, second.updated("amount", JsonPrimitive("1.49"))))
        )
        for (parts in invalid) {
            assertThrows(IllegalArgumentException::class.java) {
                base.previewSharedPurchase(draft.copy(personalParts = parts), "root", "own", t1)
            }
            val changed = good.state.array("events").map { raw ->
                val row = raw.jsonObject
                if (row.string("id") == "own") row.updated("parts", parts) else row
            }
            val malformed = good.copy(raw = good.raw.updated("state",
                good.state.updated("events", JsonArray(changed))))
            assertThrows(IllegalArgumentException::class.java) {
                malformed.requireSharedPurchaseSnapshot("root")
            }
            val state = projectCanonicalProduct(malformed, today).activityState
            assertEquals(setOf("root", "own"), state.items.map { it.id }.toSet())
            assertTrue(state.items.all { it.sharedPurchase == null && it.sharedPurchaseReadOnly })
        }
    }
}
