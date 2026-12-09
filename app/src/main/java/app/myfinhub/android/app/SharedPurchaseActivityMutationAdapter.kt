package app.myfinhub.android.app

import app.myfinhub.android.core.data.AtomicSharedPurchaseMutation
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.SHARED_PURCHASE_DEPLOYMENT_PENDING
import app.myfinhub.android.core.data.SHARED_PURCHASE_WRITES_ENABLED
import app.myfinhub.android.core.data.sharedPurchaseReviewSnapshot
import app.myfinhub.android.core.data.string
import app.myfinhub.android.feature.activity.ActivityAction
import app.myfinhub.android.feature.activity.SharedPurchaseActivityOperation
import app.myfinhub.android.feature.activity.hasDistinctOwnNote
import app.myfinhub.android.feature.activity.hasSplitPersonalShare
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull

internal fun createSharedPurchaseActivityMutation(
    document: CanonicalFinanceDocument,
    action: ActivityAction.ManageSharedPurchase,
    newId: String,
    nowIso: String,
): AtomicSharedPurchaseMutation {
    require(SHARED_PURCHASE_WRITES_ENABLED) { SHARED_PURCHASE_DEPLOYMENT_PENDING }
    return prepareSharedPurchaseActivityCandidate(document, action, newId, nowIso)
}

/** The same recipe evaluated by synthetic tests before the production contract is deployed.
 * No alternate production writer: the adapter and the mutation itself both fail closed. */
internal fun prepareSharedPurchaseActivityCandidate(
    document: CanonicalFinanceDocument,
    action: ActivityAction.ManageSharedPurchase,
    newId: String,
    nowIso: String,
): AtomicSharedPurchaseMutation {
    val reviewed = action.expectedReview.sharedPurchaseReviewSnapshot()
    val rootId = reviewed.rootId
    val isRoot = action.targetId == rootId
    val rootKind = reviewed.root.string("kind")
    require(rootKind == "transfer" || rootKind == "lending")
    val repayment = reviewed.repayments.singleOrNull { it.string("id") == action.targetId }
    return when (val operation = action.operation) {
        is SharedPurchaseActivityOperation.Edit -> {
            require(isRoot && !action.expectedReview.hasDistinctOwnNote() && !action.expectedReview.hasSplitPersonalShare())
            AtomicSharedPurchaseMutation.replace(document, operation.fields.draft(rootKind == "transfer"),
                rootId, "$newId-own", nowIso, reviewed)
        }
        SharedPurchaseActivityOperation.DeleteGroup -> {
            require(isRoot)
            AtomicSharedPurchaseMutation.remove(document, reviewed, nowIso)
        }
        is SharedPurchaseActivityOperation.Repay -> {
            require(rootKind == "lending")
            require(if (operation.editExisting) repayment != null && !isRoot else isRoot)
            val fields = operation.fields
            val cents = requireNotNull(fields.amount.toCurrencyCentsOrNull())
            require(cents > 0L)
            AtomicSharedPurchaseMutation.repay(document, reviewed,
                if (operation.editExisting) action.targetId else newId,
                fields.date, cents / 100.0, fields.account,
                requireNotNull(reviewed.root.string("person")),fields.note,nowIso,
                if (operation.editExisting) repayment else null)
        }
        SharedPurchaseActivityOperation.DeleteRepayment -> {
            require(!isRoot && repayment != null)
            AtomicSharedPurchaseMutation.removeRepayment(document, reviewed, repayment, nowIso)
        }
    }
}
