package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.feature.activity.ActivityAction
import app.myfinhub.android.feature.activity.initialRecurringCycleFields
import app.myfinhub.android.feature.activity.hasRecurringCycleCorrectionDuplicate
import app.myfinhub.android.core.data.captureRecurringCycleActivityReview
import app.myfinhub.android.core.data.RecurringCyclePaymentDraft
import app.myfinhub.android.core.data.ReviewedRecurringCyclePayment
import app.myfinhub.android.core.data.RECURRING_CYCLE_DEPLOYMENT_PENDING
import app.myfinhub.android.core.data.array
import app.myfinhub.android.core.data.obj
import app.myfinhub.android.core.data.string
import app.myfinhub.android.core.data.updated
import app.myfinhub.android.feature.quickentry.QuickEntryAction
import app.myfinhub.android.feature.quickentry.QuickEntryUiState
import app.myfinhub.android.feature.quickentry.QuickEntryKind
import app.myfinhub.android.feature.quickentry.submissionProblem
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class RecurringCycleQuickEntryBridgeTest {
    private val today = LocalDate.parse("2026-12-09")
    private val now = "2026-12-09T10:00:00Z"
    private val document = CanonicalFinanceDocument(Json.parseToJsonElement("""
        {"seed":{"accounts":[{"id":"cash","name":"Cash","kind":"cash"}],
         "recurring":[{"id":"rent","name":"Rent","active":true,"amount":20,"amountMode":"fixed",
           "category":"Home","accountId":"cash","day":30,"firstExpectedDate":"2026-11-30",
           "priceHistory":[{"effectiveDate":"2026-11-01","amount":10,"amountMode":"fixed"},
             {"effectiveDate":"2026-12-01","amount":20,"amountMode":"fixed"}]}]},
         "state":{"events":[{"id":"old","kind":"expense","recurringId":"rent","date":"2026-12-02",
           "amount":4,"category":"Home","accountId":"cash","legs":[{"accountId":"cash","amount":-4}],
           "recurringCycle":{"dueDate":"2026-11-30","settled":false}}],
           "settings":{"expenseCategories":["Home"],"defaultExpenseAccount":"cash"}}}
    """.trimIndent()).jsonObject)

    private fun reduce(state: QuickEntryUiState, action: QuickEntryAction) =
        reduceQuickEntryWithCanonicalStatements(document,state,action,today)

    private fun opened(): QuickEntryUiState {
        val projection = projectCanonicalProduct(document,today)
        val owner = projection.planState.recurringManageItems.single()
        assertTrue(owner.explicitCyclePayment)
        assertEquals("2026-11-30",owner.nextDueDateIso)
        return recurringPaymentQuickEntryPrefillActions(owner,projection.quickEntryState)
            .fold(projection.quickEntryState,::reduce)
            .let { reduce(it,QuickEntryAction.DateChanged(today.toString())) }
    }

    @Test fun contextualCycleEntryPrefillsOnlyKnownRemainderAndNeverWritesWithClosedGate() {
        val initial = opened()
        assertTrue(initial.recurringCycleMode)
        assertEquals("2026-11-30",initial.recurringDueDate)
        assertEquals(6.0,initial.amount!!,0.001)
        assertEquals("Home",initial.category)
        val state = reduce(initial,QuickEntryAction.RecurringSettlementChanged(false))
        val recipe = prepareQuickEntryCyclePayment(document,state,"new",now)
        val candidate = recipe.applyCandidate(document)
        assertEquals("2026-12-09",recipe.event.string("date"))
        assertEquals("2026-11-30",recipe.event.obj("recurringCycle").string("dueDate"))
        assertEquals(JsonPrimitive(false),recipe.event.obj("recurringCycle")["settled"])
        assertEquals(2,candidate.state.array("events").size)
        assertEquals(RECURRING_CYCLE_DEPLOYMENT_PENDING,state.submissionProblem())
        assertThrows(IllegalArgumentException::class.java) {
            createQuickEntryCanonicalMutation(document,state,"new",now)
        }
        val future = reduce(state,QuickEntryAction.RecurringDueDateChanged("2026-12-30"))
        assertEquals(20.0,future.amount!!,0.001)
        assertEquals(QuickEntryKind.EXPENSE,reduce(future,QuickEntryAction.SelectKind(QuickEntryKind.INCOME)).kind)
        assertFalse(reduce(future,QuickEntryAction.Reset).recurringCycleMode)
    }

    @Test fun overdueUndatedLegacyServiceUsesSameReviewedCycleAndPreservesPostingDate() {
        val row = JsonObject(document.seed.array("recurring").single().jsonObject - "priceHistory")
        val legacy = document.copy(raw = document.raw
            .updated("seed", document.seed.updated("recurring", JsonArray(listOf(row))))
            .updated("state", document.state.updated("events", JsonArray(emptyList()))))
        val product = projectCanonicalProduct(legacy, today)
        val owner = product.planState.recurringManageItems.single()
        assertFalse(owner.explicitCyclePayment)
        assertEquals("2026-11-30", owner.overdueDueDateIso)
        assertEquals("2026-12-30", owner.nextDueDateIso)
        val actions = recurringPaymentQuickEntryPrefillActions(owner, product.quickEntryState)
        val initial = actions.fold(product.quickEntryState) { state, action ->
            reduceQuickEntryWithCanonicalStatements(legacy, state, action, today)
        }
        val state = reduceQuickEntryWithCanonicalStatements(legacy, initial,
            QuickEntryAction.DateChanged(today.toString()), today)
        assertTrue(state.recurringCycleMode)
        assertEquals("2026-11-30", state.recurringDueDate)
        assertEquals(20.0, state.amount!!, 0.001)
        val recipe = prepareQuickEntryCyclePayment(legacy, state, "late", now)
        assertEquals("2026-12-09", recipe.event.string("date"))
        assertEquals("2026-11-30", recipe.event.obj("recurringCycle").string("dueDate"))
        assertEquals(1, recipe.applyCandidate(legacy).state.array("events").size)
        assertTrue(legacy.state.array("events").isEmpty())
        assertEquals(RECURRING_CYCLE_DEPLOYMENT_PENDING, state.submissionProblem())
        assertThrows(IllegalArgumentException::class.java) {
            createQuickEntryCanonicalMutation(legacy, state, "late", now)
        }
    }

    @Test fun duplicateApprovalExpiresOnInputChangeAndSourceRefreshCannotRetargetDraft() {
        val sameDay = reduce(opened(),QuickEntryAction.DateChanged("2026-12-02"))
        val duplicate = reduce(sameDay,QuickEntryAction.AmountChanged("4.00"))
        assertTrue(duplicate.recurringDuplicateWarning)
        assertFalse(duplicate.recurringDuplicateConfirmed)
        assertThrows(IllegalArgumentException::class.java) {
            prepareQuickEntryCyclePayment(document,duplicate,"new",now)
        }
        val confirmed = reduce(duplicate,QuickEntryAction.ConfirmRecurringDuplicate(true))
        assertTrue(confirmed.recurringDuplicateConfirmed)
        prepareQuickEntryCyclePayment(document,confirmed,"new",now)
        assertFalse(reduce(confirmed,QuickEntryAction.RecurringSettlementChanged(false)).recurringDuplicateConfirmed)
        val changed = document.copy(raw=document.raw.updated("state",document.state.updated("events",
            JsonArray(listOf(document.state.array("events").single().jsonObject.updated("note",JsonPrimitive("Changed")))))))
        val refreshed = projectQuickEntryState(changed,today,confirmed)
        assertTrue(refreshed.recurringCycleMode)
        assertEquals("rent",refreshed.recurringId)
        assertFalse(refreshed.recurringDuplicateConfirmed)
        assertNotNull(refreshed.recurringCycleProblem)
        assertThrows(IllegalArgumentException::class.java) {
            prepareQuickEntryCyclePayment(changed,confirmed,"new",now)
        }
        val removed = document.copy(raw=document.raw.updated("seed",document.seed.updated("recurring",JsonArray(emptyList()))))
        assertEquals("rent",projectQuickEntryState(removed,today,confirmed).recurringId)
        assertNotNull(projectQuickEntryState(removed,today,confirmed).recurringCycleProblem)
    }

    @Test fun linkedHistoryTargetsOnlyTheExactCurrentPhysicalExpenseAndShowsDatedPrices() {
        val projection = projectCanonicalProduct(document, today)
        val plan = projection.planState
        val activity = projection.activityState
        val owner = plan.recurringManageItems.single()
        assertTrue(owner.hasDatedPriceHistory)
        assertEquals(listOf("2026-11-01", "2026-12-01"), owner.datedPricePoints.map { it.effectiveDateIso })
        assertEquals(listOf(10.0, 20.0), owner.datedPricePoints.map { it.amount })
        val payment = owner.actualPaymentHistory.single()
        assertEquals("2026-12-02", payment.dateIso)
        assertEquals("2026-11-30", payment.cycleDueDateIso)
        assertEquals(false, payment.cycleSettled)
        assertEquals("old", recurringPaymentActivityTarget(plan, activity, "rent", payment))
        assertNull(recurringPaymentActivityTarget(plan, activity, "another", payment))
        assertNull(recurringPaymentActivityTarget(plan, activity, "rent", payment.copy(amount = 5.0)))
        assertNull(recurringPaymentActivityTarget(plan, activity, "rent", payment.copy(legacyTransactionId = "legacy")))
        assertNull(recurringPaymentActivityTarget(plan.copy(recurringManageItems = listOf(owner, owner)),
            activity, "rent", payment))
        val stale = activity.copy(items = activity.items.map { it.copy(recurringPaymentServiceId = "another") })
        assertNull(recurringPaymentActivityTarget(plan, stale, "rent", payment))
        val pending = activity.copy(items = activity.items.map { it.copy(pendingSync = true) })
        assertNull(recurringPaymentActivityTarget(plan, pending, "rent", payment))
    }

    @Test fun reviewedActivityCorrectionAndRemovalNeverUseOrdinaryWritePath() {
        val added = ReviewedRecurringCyclePayment.prepare(document,
            RecurringCyclePaymentDraft("rent","2026-12-09","2026-11-30",false,"cash",2.0),
            "new",now).applyCandidate(document)
        val state = projectCanonicalProduct(added,today).activityState
        val row = state.uniqueItem("new")!!
        assertTrue(row.recurringCycleProtected)
        assertFalse(state.canMutateCurrentActivity("new",false))
        assertEquals("2026-11-30",row.recurringCycleDueDate)
        assertEquals(false,row.recurringCycleSettled)
        val review = requireNotNull(row.recurringCycleReview)
        val fields = review.initialRecurringCycleFields()
        assertEquals("2,00",fields.amount)
        assertFalse(review.hasRecurringCycleCorrectionDuplicate(fields))
        assertTrue(review.hasRecurringCycleCorrectionDuplicate(fields.copy(postingDate="2026-12-02",amount="4.00")))
        val time = "2026-12-09T11:00:00Z"
        val action = ActivityAction.ManageRecurringCycle("new",review,fields.copy(settled=true,amount="3.00"))
        val corrected = prepareRecurringCycleActivityCandidate(added,action,time).applyCandidate(added)
        val next = projectCanonicalProduct(corrected,today).activityState.uniqueItem("new")!!
        assertEquals(true,next.recurringCycleSettled)
        assertThrows(IllegalArgumentException::class.java) {
            createRecurringCycleActivityMutation(added,action,time)
        }
        assertThrows(IllegalArgumentException::class.java) {
            prepareRecurringCycleActivityCandidate(corrected,action,"2026-12-09T12:00:00Z")
        }
        val remove = ActivityAction.ManageRecurringCycle("new",next.recurringCycleReview!!,null)
        val removed = prepareRecurringCycleActivityCandidate(corrected,remove,"2026-12-09T12:00:00Z")
            .applyCandidate(corrected)
        assertEquals(document.state.array("events"),removed.state.array("events"))
        assertNull(removed.captureRecurringCycleActivityReview("new"))
    }
}
