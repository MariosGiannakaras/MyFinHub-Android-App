package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.feature.quickentry.QuickEntryKind
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedProductPresentationTest {
    private val today = LocalDate.of(2026, 12, 1)
    private val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","kind":"cash","name":"Cash"}]},
         "state":{"events":[]}}
    """.trimIndent()).jsonObject)

    @Test fun sameOwnerRestoresUnsavedDraftAndFiltersAgainstFreshDocument() {
        val initial = projectCanonicalProduct(document, today)
        val edited = initial.copy(
            planState = initial.planState.copy(budgetSelectedMonthIso = "2026-08"),
            activityState = initial.activityState.copy(
                query = "groceries", accountFilterId = "cash", sortOldestFirst = true,
                ledgerDateFrom = "2026-11-01", ledgerDateTo = "2026-11-30",
            ),
            quickEntryState = initial.quickEntryState.copy(
                kind = QuickEntryKind.EXPENSE, accountId = "cash",
                amountText = "12,34", note = "unfinished", dirty = true,
            ),
        )
        val locked = LockedProductPresentation.capture("owner-a", edited, writeInFlight = false)
        assertNull(locked.forOwner("owner-b"))
        assertNull(locked.forOwner(null))
        assertTrue(locked.activity.items.isEmpty())
        assertTrue(locked.activity.accountOptions.isEmpty())
        val retainedDraft = requireNotNull(locked.quickEntry)
        assertTrue(retainedDraft.accounts.isEmpty())
        assertTrue(retainedDraft.creditCards.isEmpty())

        val restored = projectCanonicalProduct(document, today, lockedPresentation = locked.forOwner("owner-a"))
        assertEquals("2026-08", restored.planState.budgetSelectedMonthIso)
        assertEquals("groceries", restored.activityState.query)
        assertEquals("cash", restored.activityState.accountFilterId)
        assertTrue(restored.activityState.sortOldestFirst)
        assertEquals("2026-11-01", restored.activityState.ledgerDateFrom)
        assertEquals("12,34", restored.quickEntryState.amountText)
        assertEquals("unfinished", restored.quickEntryState.note)
        assertEquals("cash", restored.quickEntryState.accountId)
        assertTrue(restored.quickEntryState.dirty)
        assertTrue(restored.quickEntryState.accounts.any { it.id == "cash" })
        assertEquals(document.raw, restored.document.raw)
    }

    @Test fun submittedOrInFlightDraftIsNeverRestoredAsAnotherSubmission() {
        val base = projectCanonicalProduct(document, today)
        val draft = base.quickEntryState.copy(amountText = "12", dirty = true)
        val projection = base.copy(quickEntryState = draft)
        assertNull(LockedProductPresentation.capture("a", projection, writeInFlight = true).quickEntry)
        assertNull(LockedProductPresentation.capture("a", projection.copy(
            quickEntryState = draft.copy(persisted = true),
        ), writeInFlight = false).quickEntry)
        assertNull(LockedProductPresentation.capture("a", projection.copy(
            quickEntryState = draft.copy(pendingSync = true),
        ), writeInFlight = false).quickEntry)
    }
}
