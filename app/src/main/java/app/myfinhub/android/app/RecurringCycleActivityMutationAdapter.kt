package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.RECURRING_CYCLE_DEPLOYMENT_PENDING
import app.myfinhub.android.core.data.RECURRING_CYCLE_WRITES_ENABLED
import app.myfinhub.android.core.data.RecurringCyclePaymentDraft
import app.myfinhub.android.core.data.ReviewedRecurringCyclePayment
import app.myfinhub.android.core.data.captureRecurringCycleActivityReview
import app.myfinhub.android.core.data.requireCycleTarget
import app.myfinhub.android.core.data.sameExpenseSnapshot
import app.myfinhub.android.feature.activity.ActivityAction
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import kotlinx.serialization.json.JsonObject

internal fun createRecurringCycleActivityMutation(
    document: CanonicalFinanceDocument, action: ActivityAction.ManageRecurringCycle, nowIso: String,
): ReviewedRecurringCyclePayment {
    require(RECURRING_CYCLE_WRITES_ENABLED) { RECURRING_CYCLE_DEPLOYMENT_PENDING }
    return prepareRecurringCycleActivityCandidate(document,action,nowIso)
}

internal fun prepareRecurringCycleActivityCandidate(
    document: CanonicalFinanceDocument, action: ActivityAction.ManageRecurringCycle, nowIso: String,
): ReviewedRecurringCyclePayment {
    val fresh = requireNotNull(document.captureRecurringCycleActivityReview(action.targetId))
    require(sameExpenseSnapshot(fresh,action.expectedReview)) { "Η πληρωμή ή ο κύκλος άλλαξε. Έλεγξε ξανά." }
    val original = fresh["selectedEvent"] as JsonObject
    val old = document.requireCycleTarget(original)
    val fields = action.correction ?: return ReviewedRecurringCyclePayment.remove(document,original,nowIso)
    val cents = requireNotNull(fields.amount.toCurrencyCentsOrNull()).also { require(it>0L) }
    return ReviewedRecurringCyclePayment.correct(document,original,
        RecurringCyclePaymentDraft(old.recurringId,fields.postingDate,fields.dueDate,fields.settled,
            fields.account,cents / 100.0,fields.note,fields.duplicateConfirmed),nowIso)
}
