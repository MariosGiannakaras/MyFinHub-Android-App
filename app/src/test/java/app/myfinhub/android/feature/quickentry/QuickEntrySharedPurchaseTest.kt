package app.myfinhub.android.feature.quickentry

import app.myfinhub.android.app.createQuickEntryCanonicalMutation
import app.myfinhub.android.app.projectQuickEntryState
import java.time.LocalDate
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.SHARED_PURCHASE_DEPLOYMENT_PENDING
import app.myfinhub.android.core.data.SharedPurchaseMode
import app.myfinhub.android.core.data.AtomicSharedPurchaseMutation
import app.myfinhub.android.core.data.requireSharedPurchaseSnapshot
import app.myfinhub.android.core.data.string
import app.myfinhub.android.core.data.array
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class QuickEntrySharedPurchaseTest {
    private val base = QuickEntryUiState(amountText = "25,01", dateText = "2026-12-01",
        sharedPurchaseAvailable = true)
    private fun mode(mode: QuickEntryExpenseShareMode) = reduceQuickEntry(base,QuickEntryAction.SetExpenseShareMode(mode))
    private fun amount(state: QuickEntryUiState, value: String) =
        reduceQuickEntry(state,QuickEntryAction.ThirdPartyAmountChanged(value))

    @Test fun immediateNeedsExplicitReimbursementAndComputesPersonalCents() {
        val draft = amount(mode(QuickEntryExpenseShareMode.IMMEDIATE),"20.02")
        assertFalse(draft.canSubmitDraft())
        val ready = reduceQuickEntry(draft,QuickEntryAction.ReimbursementAccountChanged(draft.accountId))
        assertTrue(ready.canSubmitDraft())
        assertEquals(499L,ready.personalShareCents)
        assertEquals(SharedPurchaseMode.IMMEDIATE,ready.sharedPurchaseDraft().mode)
        assertEquals(ready.accountId,ready.sharedPurchaseDraft().reimbursementAccountId)
        assertEquals("Alex",reduceQuickEntry(ready,QuickEntryAction.PersonChanged(" Alex ")).sharedPurchaseDraft().person)
        assertFalse(amount(ready,"25.02").canSubmitDraft())
        assertFalse(amount(ready,"20.021").canSubmitDraft())
        assertFalse(ready.copy(accounts = ready.accounts + ready.accounts.first { it.id == ready.accountId }).canSubmitDraft())
    }

    @Test fun advanceRequiresPersonAndPureThirdPartyNeedsNoCategory() {
        val draft = amount(mode(QuickEntryExpenseShareMode.ADVANCE),"25.01")
            .copy(category = "", expenseCategories = emptyList())
        assertFalse(draft.canSubmitDraft())
        val ready = reduceQuickEntry(draft,QuickEntryAction.PersonChanged(" Alex "))
        assertTrue(ready.canSubmitDraft())
        assertEquals(0L,ready.personalShareCents)
        assertEquals("Alex",ready.sharedPurchaseDraft().person)
        assertEquals("",ready.sharedPurchaseDraft().category)
        assertNull(ready.sharedPurchaseDraft().reimbursementAccountId)
        assertFalse(ready.copy(counterpartyId = "shop").canSubmitDraft())
    }

    @Test fun disallowsMixedFlowsAndResetsOnlyOnExplicitModeOrDraftChange() {
        val draft = amount(mode(QuickEntryExpenseShareMode.ADVANCE),"20")
        assertEquals(draft,reduceQuickEntry(draft,QuickEntryAction.SetMultiFunding(true)))
        assertEquals(draft,reduceQuickEntry(draft,QuickEntryAction.RecurringChanged("subscription")))
        assertEquals(draft,reduceQuickEntry(draft,QuickEntryAction.SetExpenseShareMode(QuickEntryExpenseShareMode.ADVANCE)))
        assertFalse(reduceQuickEntry(draft,QuickEntryAction.Reset).isGroupedExpense)
        val ordinary = reduceQuickEntry(draft,QuickEntryAction.SetExpenseShareMode(QuickEntryExpenseShareMode.OWN))
        assertFalse(ordinary.isGroupedExpense)
        assertEquals("",ordinary.thirdPartyAmountText)
        val sms = base.copy(bankAlertDraft = true)
        assertEquals(sms,reduceQuickEntry(sms,QuickEntryAction.SetExpenseShareMode(QuickEntryExpenseShareMode.ADVANCE)))
    }

    @Test fun refreshPreservesExplicitDraftAndRejectsMissingCanonicalTargets() {
        val draft = amount(mode(QuickEntryExpenseShareMode.IMMEDIATE),"20").copy(
            reimbursementAccountId = "missing-return", accountId = "missing-source",
            category = "missing-category", subcategory = "missing-subcategory", counterpartyId = "missing-merchant",
        )
        val refreshed = projectQuickEntryState(CanonicalFinanceDocument(JsonObject(emptyMap())),
            LocalDate.parse("2026-12-01"),draft)
        assertTrue(refreshed.sharedPurchaseAvailable)
        assertTrue(refreshed.isGroupedExpense)
        assertEquals(draft.accountId,refreshed.accountId)
        assertEquals(draft.reimbursementAccountId,refreshed.reimbursementAccountId)
        assertEquals(draft.category,refreshed.category)
        assertEquals(draft.subcategory,refreshed.subcategory)
        assertEquals(draft.counterpartyId,refreshed.counterpartyId)
        assertNotNull(refreshed.submissionProblem())
        assertNotEquals(SHARED_PURCHASE_DEPLOYMENT_PENDING,refreshed.submissionProblem())
    }

    @Test fun syntheticUiCannotBypassMissingCanonicalTargets() {
        val disabled = base.copy(sharedPurchaseAvailable = false)
        assertEquals(disabled,reduceQuickEntry(disabled,QuickEntryAction.SetExpenseShareMode(QuickEntryExpenseShareMode.ADVANCE)))
        val draft = amount(mode(QuickEntryExpenseShareMode.ADVANCE),"20").copy(person = "Alex")
        assertTrue(draft.canSubmitDraft())
        assertEquals(SHARED_PURCHASE_DEPLOYMENT_PENDING,draft.copy(sharedPurchaseAvailable = false).submissionProblem())
        val result = runCatching { createQuickEntryCanonicalMutation(CanonicalFinanceDocument(JsonObject(emptyMap())),
            draft,"evt","2026-12-01T10:00:00Z") }
        assertTrue(result.isFailure)
        assertNotEquals(SHARED_PURCHASE_DEPLOYMENT_PENDING,result.exceptionOrNull()?.message)
    }

    @Test fun groupedSplitUsesPersonalShareAndCreatesOneAtomicCandidate() {
        val initial = amount(mode(QuickEntryExpenseShareMode.ADVANCE),"20.02").copy(
            person = "Alex", accountId = "cash",
            accounts = listOf(QuickEntryAccountOption("cash", "Cash", "cash")),
            expenseCategories = listOf(QuickEntryCategoryOption("Food", listOf("Market")),
                QuickEntryCategoryOption("Transport")), category = "Food",
        )
        val selected = reduceQuickEntry(initial,QuickEntryAction.SetPersonalSplit(true))
        assertTrue(selected.personalSplitEnabled)
        assertFalse(selected.canSubmitDraft())
        val ready = selected.copy(splitParts = listOf(
            QuickEntrySplitPartDraft("p1", "Coffee", "Food", "Market", "2.01"),
            QuickEntrySplitPartDraft("p2", "Bus", "Transport", "", "2.98"),
        ))
        assertTrue(ready.canSubmitDraft())
        assertEquals(499L, ready.splitTotalCents)
        assertEquals(25.01, ready.amount!!, 0.00001)
        val doc = CanonicalFinanceDocument(Json.parseToJsonElement("""
            {"seed":{"accounts":[{"id":"cash","kind":"cash"}]},
             "state":{"settings":{"expenseCategoryTree":[{"name":"Food","subcategories":["Market"]},
             {"name":"Transport","subcategories":[]}]},"events":[]}}
        """.trimIndent()).jsonObject)
        val recipe = AtomicSharedPurchaseMutation.replace(doc, ready.sharedPurchaseDraft(),
            "group", "own", "2026-12-01T10:00:00Z")
        val candidate = recipe.applyCandidate(doc)
        val snapshot = candidate.requireSharedPurchaseSnapshot("group")
        assertEquals(2501L,snapshot.grossCents)
        assertEquals(499L,snapshot.personalCents)
        assertEquals("split", snapshot.own!!.string("kind"))
        assertEquals(listOf("p1","p2"),snapshot.own!!.array("parts").map { it.jsonObject.string("id") })
        assertEquals(candidate.raw,recipe.applyCandidate(candidate).raw)
        assertFalse(amount(ready,"20.01").canSubmitDraft())
        assertFalse(amount(ready,"25.01").canSubmitDraft())
        assertFalse(ready.copy(splitParts=ready.splitParts.map { it.copy(id="duplicate") }).canSubmitDraft())
        assertFalse(ready.copy(splitParts=ready.splitParts.map { it.copy(category="Missing") }).canSubmitDraft())
        assertFalse(ready.copy(splitParts=ready.splitParts.map { it.copy(amountText="2.495") }).canSubmitDraft())
        assertFalse(reduceQuickEntry(ready,QuickEntryAction.Reset).personalSplitEnabled)
        val ordinary = reduceQuickEntry(ready,QuickEntryAction.SetExpenseShareMode(QuickEntryExpenseShareMode.OWN))
        assertFalse(ordinary.personalSplitEnabled)
        assertTrue(ordinary.splitParts.all { it.amountText.isEmpty() })
        val refreshed = projectQuickEntryState(doc,LocalDate.parse("2026-12-01"),
            ready.copy(splitParts=ready.splitParts.map { it.copy(category="Removed") }))
        assertTrue(refreshed.personalSplitEnabled)
        assertTrue(refreshed.splitParts.all { it.category=="Removed" })
        assertNotNull(refreshed.submissionProblem())
        assertNotEquals(SHARED_PURCHASE_DEPLOYMENT_PENDING,refreshed.submissionProblem())
        val production = createQuickEntryCanonicalMutation(doc,ready,"evt","2026-12-01T10:00:00Z")
        assertTrue(production is AtomicSharedPurchaseMutation)
        val saved = production.apply(doc).requireSharedPurchaseSnapshot("evt")
        assertEquals(2501L,saved.grossCents)
        assertEquals(499L,saved.personalCents)
        assertEquals("evt-own",saved.own!!.string("id"))
        assertEquals("split",saved.own!!.string("kind"))
    }
}
