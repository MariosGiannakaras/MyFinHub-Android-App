package app.myfinhub.android.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

/** Isolated synthetic #701 vectors. No production mutation or queue is enabled. */
class CanonicalSharedPurchaseCandidateTest {
    private val t1 = "2026-12-01T10:00:00Z"
    private val t2 = "2026-12-02T10:00:00Z"
    private val t3 = "2026-12-03T10:00:00Z"
    private val base = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash"},{"id":"payroll","kind":"bank"},{"id":"credit-card","kind":"credit"}],
         "snapshots":[{"date":"2026-11-30","balances":{"cash":100,"payroll":100}}]},
         "state":{"settings":{"expenseCategoryTree":[{"name":"Food","subcategories":["Market"]}]},
          "counterparties":[{"id":"merchant","kind":"merchant","displayName":"Shop"}],
          "events":[]},"futureRoot":{"keep":true}}
    """.trimIndent()).jsonObject)
    private val immediate = SharedPurchaseDraft(SharedPurchaseMode.IMMEDIATE, "2026-12-01", 5.0, 2.5,
        "cash", "cash", category = "Food", subcategory = "Market", note = "Lunch", counterpartyId = "merchant")
    private val advance = SharedPurchaseDraft(SharedPurchaseMode.ADVANCE, "2026-12-01", 25.0, 20.0,
        "cash", person = "Alex", category = "Food", note = "Advance")
    private fun CanonicalFinanceDocument.group(root: String = "root") = requireSharedPurchaseSnapshot(root)
    private fun created(draft: SharedPurchaseDraft = immediate) = base.previewSharedPurchase(draft, "root", "own", t1)
    private fun CanonicalFinanceDocument.rawEventChange(id: String, edit: (JsonObject) -> JsonObject) =
        copy(raw = raw.updated("state",state.updated("events",JsonArray(state.array("events").map {
            if ((it as? JsonObject)?.string("id") == id) edit(it) else it
        }))))
    private fun rejected(block: () -> Unit) { assertThrows(RuntimeException::class.java, block) }

    @Test fun immediateSameAccountKeepsActualLegsAndOnlyThePersonalShareCounts() {
        val result = created()
        val group = result.group()
        assertEquals(500L,group.grossCents)
        assertEquals(250L,group.personalCents)
        assertEquals(0L,group.linkedOutstandingCents)
        assertEquals("transfer",group.root.string("kind"))
        assertEquals("root",group.root.string("sharedPurchaseGroupId"))
        val own = requireNotNull(group.own)
        assertEquals("root",own.string("sharedPurchaseGroupId"))
        assertEquals(listOf(-2.5,2.5),group.root.array("legs").map { (it as JsonObject).number("amount") })
        assertEquals("merchant",own.string("counterpartyId"))
        assertEquals(97.5,result.accountBalances("2026-12-07").getValue("cash"),0.0001)
        assertEquals(2.5,result.monthlyFlow("2026-12").expense,0.0001)
        assertEquals(0.0,result.monthlyFlow("2026-12").income,0.0001)
        assertEquals(0.0,result.receivableOutstanding(),0.0001)
        assertTrue(base.state.array("events").isEmpty())
        assertEquals(base.raw["futureRoot"],result.raw["futureRoot"])
        assertEquals(result.raw,created().raw) // deterministic review against the same source
        // Neither the preview nor its raw postings can be submitted by the ordinary writer.
        rejected { base.withMutableState(result.state,t1) }
        rejected { AppendCanonicalEvent(group.root,t1).apply(base) }
    }

    @Test fun immediateDifferentAccountsAndPurePassThroughDoNotInventIncomeOrReceivables() {
        val result = created(immediate.copy(reimbursementAccountId = "payroll"))
        assertEquals(95.0,result.accountBalances("2026-12-07").getValue("cash"),0.0001)
        assertEquals(102.5,result.accountBalances("2026-12-07").getValue("payroll"),0.0001)
        val pure = created(immediate.copy(thirdPartyAmount = 5.0, reimbursementAccountId = "payroll",
            category = "", subcategory = null,counterpartyId = null))
        assertNull(pure.group().own)
        assertEquals(0L,pure.group().personalCents)
        assertEquals(95.0,pure.accountBalances("2026-12-07").getValue("cash"),0.0001)
        assertEquals(105.0,pure.accountBalances("2026-12-07").getValue("payroll"),0.0001)
        assertEquals(0.0,pure.monthlyFlow("2026-12").expense,0.0001)
        assertEquals(0.0,pure.receivableOutstanding(),0.0001)
    }

    @Test fun genuineAdvanceThenIndependentDatedRepaymentsLeaveExpenseAndReceivableDistinct() {
        val loan = created(advance)
        assertEquals(20.0,loan.receivableOutstanding("2026-12-01"),0.0001)
        val partial = loan.previewSharedAdvanceRepayment(loan.group(),"repay1","2026-12-02",7.0,"payroll","Alex","",t2)
        val full = partial.previewSharedAdvanceRepayment(partial.group(),"repay2","2026-12-06",13.0,"cash","Alex","",t3)
        assertEquals(1300L,partial.group().linkedOutstandingCents)
        assertEquals(0L,full.group().linkedOutstandingCents)
        assertEquals(20.0,full.receivableOutstanding("2026-12-01"),0.0001)
        assertEquals(13.0,full.receivableOutstanding("2026-12-02"),0.0001)
        assertEquals(0.0,full.receivableOutstanding("2026-12-07"),0.0001)
        assertEquals(5.0,full.monthlyFlow("2026-12").expense,0.0001)
        assertEquals(0.0,full.monthlyFlow("2026-12").income,0.0001)
        assertEquals(88.0,full.accountBalances("2026-12-07").getValue("cash"),0.0001)
        assertEquals(107.0,full.accountBalances("2026-12-07").getValue("payroll"),0.0001)
        rejected { full.previewRemoveSharedPurchase(full.group()) }
    }

    @Test fun editReusesIdsOriginAndUnknownFieldsAndRemovesOrAddsOwnOnlyAtomically() {
        val first = created().rawEventChange("own") { it.updated("future",JsonObject(mapOf("x" to JsonPrimitive(9)))) }
        val snap = first.group()
        val edit = first.previewSharedPurchase(immediate.copy(grossAmount = 6.0), "root", "unused",t2,snap)
        val updated = edit.group()
        val own = requireNotNull(updated.own)
        assertEquals("own",own.string("id"))
        assertEquals(t1,own.string("createdAt"))
        assertEquals(t1,updated.root.string("createdAt"))
        assertEquals(t2,own.string("updatedAt"))
        assertEquals(t2,updated.root.string("updatedAt"))
        assertEquals(snap.own!!["future"],own["future"])
        assertEquals(350L,updated.personalCents)
        rejected { edit.previewSharedPurchase(immediate,"root","unused",t3,snap) }
        val pure = edit.previewSharedPurchase(immediate.copy(thirdPartyAmount = 5.0,counterpartyId = null),"root",null,t3,updated)
        assertNull(pure.group().own)
        val ownAgain = pure.previewSharedPurchase(immediate,"root","new-own","2026-12-04T10:00:00Z",pure.group())
        assertEquals("new-own",ownAgain.group().own!!.string("id"))
        val deleted = ownAgain.previewRemoveSharedPurchase(ownAgain.group())
        assertTrue(deleted.state.array("events").isEmpty())
    }

    @Test fun rejectsUnsupportedReferencesModeChangesAndMoneyBeforeAnyPreview() {
        val cases = listOf(
            immediate.copy(grossAmount = 2.49), immediate.copy(thirdPartyAmount = 0.0),
            immediate.copy(grossAmount = 5.001), immediate.copy(grossAmount = Double.POSITIVE_INFINITY),
            immediate.copy(reimbursementAccountId = null), immediate.copy(paymentAccountId = "credit-card"),
            immediate.copy(reimbursementAccountId = "missing"), immediate.copy(category = "unknown"),
            immediate.copy(subcategory = "unknown"), immediate.copy(counterpartyId = "missing"),
            immediate.copy(date = "2026-02-30"), advance.copy(person = " "),
            advance.copy(reimbursementAccountId = "payroll"),
            immediate.copy(thirdPartyAmount = 5.0), // merchant only belongs to the individual expense
        )
        cases.forEach { draft -> rejected { created(draft) } }
        rejected { base.previewSharedPurchase(immediate,"root","root",t1) }
        val old = created()
        rejected { old.previewSharedPurchase(immediate,"root","new",t2) }
        rejected { old.previewSharedPurchase(advance,"root","new",t2,old.group()) }
        rejected { old.previewSharedPurchase(immediate,"root","new",t1,old.group()) }
    }

    @Test fun staleSnapshotsAndDamagedGroupClosureFailClosed() {
        val old = created()
        rejected { old.rawEventChange("own") { it.updated("updatedAt",JsonPrimitive(t2)) }.group() }
        rejected { old.rawEventChange("root") { it.updated("legs",JsonArray(it.array("legs").reversed())) }.group() }
        rejected { old.rawEventChange("own") { it.updated("sharedPurchaseGroupId",JsonPrimitive(123)) }.previewRemoveSharedPurchase(old.group()) }
        val duplicates = old.copy(raw = old.raw.updated("state",old.state.updated("events",
            JsonArray(old.state.array("events") + old.group().own!!))))
        rejected { duplicates.group() }
        val nested = old.rawEventChange("own") { member ->
            val legs = member.array("legs").map { (it as JsonObject).updated("unowned",JsonPrimitive("future")) }
            member.updated("legs",JsonArray(legs))
        }
        // Unowned nested fields survive compatible edits; a changed amount cannot reinterpret them.
        val same = nested.previewSharedPurchase(immediate.copy(note="other"),"root",null,t2,nested.group())
        assertEquals("future",(same.group().own!!.array("legs").single() as JsonObject).string("unowned"))
        rejected { nested.previewSharedPurchase(immediate.copy(grossAmount=6.0),"root",null,t2,nested.group()) }
    }

    @Test fun linkedRepaymentCannotExceedRootOrPersonAndCannotBeRetargeted() {
        val loan = created(advance)
        val partial = loan.previewSharedAdvanceRepayment(loan.group(),"repay","2026-12-02",7.0,"payroll","Alex","",t2)
        val snap = partial.group()
        rejected { partial.previewSharedAdvanceRepayment(snap,"extra","2026-12-03",13.01,"cash","Alex","",t3) }
        rejected { partial.previewSharedAdvanceRepayment(snap,"extra","2026-11-30",1.0,"cash","Alex","",t3) }
        rejected { partial.previewSharedAdvanceRepayment(snap,"extra","2026-12-03",1.0,"cash","Other","",t3) }
        rejected { partial.previewSharedPurchase(advance.copy(person="Other"),"root",null,t3,snap) }
        rejected { partial.previewSharedPurchase(advance.copy(date="2026-12-03"),"root",null,t3,snap) }
        rejected { partial.previewSharedPurchase(advance.copy(thirdPartyAmount=6.0),"root",null,t3,snap) }
        rejected { partial.previewSharedPurchase(advance,"root",null,t3,loan.group()) }
        val corrected = partial.previewSharedAdvanceRepayment(snap,"repay","2026-12-02",10.0,"cash","Alex","Edited",t3,snap.repayments.single())
        assertEquals(1000L,corrected.group().linkedOutstandingCents)
        assertEquals(t2,corrected.group().repayments.single().string("createdAt"))
        assertEquals("root",corrected.group().repayments.single().string("repaymentForEventId"))
        val clean = corrected.previewRemoveSharedAdvanceRepayment(corrected.group(),corrected.group().repayments.single())
        assertEquals(2000L,clean.group().linkedOutstandingCents)
        assertTrue(clean.group().repayments.isEmpty())
        assertTrue(clean.previewRemoveSharedPurchase(clean.group()).state.array("events").isEmpty())
    }

    @Test fun unallocatedRepaymentRemainsIndependentAndAggregateDatedLimitStillApplies() {
        val loan = created(advance)
        val normal = Json.parseToJsonElement("""
            {"id":"unlinked","kind":"repayment","person":"Alex","date":"2026-12-06","amount":8,
             "accountId":"cash","receivableDelta":-8,"legs":[{"accountId":"cash","amount":8}]}
        """.trimIndent()).jsonObject
        // Simulate an existing remote ordinary repayment, not a grouped write.
        val withOrdinary = loan.withMutableState(loan.state.updated("events",JsonArray(loan.state.array("events")+normal)),t2)
        assertEquals(2000L,withOrdinary.group().linkedOutstandingCents)
        rejected { withOrdinary.previewSharedAdvanceRepayment(withOrdinary.group(),"linked","2026-12-03",13.0,"cash","Alex","",t3) }
        val linked = withOrdinary.previewSharedAdvanceRepayment(withOrdinary.group(),"linked","2026-12-03",12.0,"cash","Alex","",t3)
        assertEquals(800L,linked.group().linkedOutstandingCents)
        assertEquals(0.0,linked.receivableOutstanding("2026-12-07"),0.0001)
        assertTrue(linked.state.array("events").contains(normal))
        rejected { withOrdinary.previewRemoveSharedPurchase(withOrdinary.group()) }
    }

    @Test fun ordinarySameAccountTransferStillCannotUseGroupException() {
        rejected {
            createCanonicalTransactionEntryMutation(base, CanonicalTransactionEntryDraft(
                kind = "transfer", date = "2026-12-01", amount = 5.0, note = "Ordinary",
                fromAccountId = "cash", toAccountId = "cash",
            ), "not-grouped", t1)
        }
    }

    @Test fun unrelatedMalformedHistoricalGroupIsPreservedNotReclassified() {
        val imported = Json.parseToJsonElement("""
            {"id":"historic-broken","kind":"transfer","amount":2,"sharedPurchaseGroupId":null,"opaque":{"raw":true}}
        """.trimIndent()).jsonObject
        val old = base.copy(raw = base.raw.updated("state",base.state.updated("events",JsonArray(listOf(imported)))))
        val result = old.previewSharedPurchase(immediate,"root","own",t1)
        assertEquals(imported,result.state.array("events").first())
        assertEquals(500L,result.group().grossCents)
        assertEquals(listOf(imported),result.previewRemoveSharedPurchase(result.group()).state.array("events").toList())
        rejected { old.previewSharedPurchase(immediate,"historic-broken","own",t1) }
    }
}
