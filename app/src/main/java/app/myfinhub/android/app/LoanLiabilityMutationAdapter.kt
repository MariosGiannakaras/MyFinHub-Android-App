package app.myfinhub.android.app

import app.myfinhub.android.core.data.AtomicLoanLiabilityMutation
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.ExplicitLoanPaymentDraft
import app.myfinhub.android.core.data.LOAN_LIABILITY_DEPLOYMENT_PENDING
import app.myfinhub.android.core.data.LOAN_LIABILITY_WRITES_ENABLED
import app.myfinhub.android.core.data.captureLoanLiabilityReview
import app.myfinhub.android.core.data.string
import app.myfinhub.android.core.data.sameExpenseSnapshot
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Captured on opening an editor, not reconstructed from the newest document
 * at submit time. Only an explicit, reviewed liability can reach the recipe. */
internal data class LoanLiabilityEditorReview(
    val loanId: String,
    val eventId: String,
    val closure: JsonObject,
) {
    val previous: JsonObject? get() = (closure["linked"] as JsonArray).filterIsInstance<JsonObject>()
        .singleOrNull { it.string("id") == eventId }
}

internal fun captureLoanLiabilityEditorReview(document: CanonicalFinanceDocument, loanId: String, eventId: String) =
    LoanLiabilityEditorReview(loanId, eventId, document.captureLoanLiabilityReview(loanId, eventId))

internal data class LoanLiabilityEditorFields(
    val date: String, val accountId: String, val gross: String,
    val principal: String, val interest: String, val fee: String,
    val completedInstallments: String, val category: String = "", val subcategory: String = "", val note: String = "",
)

internal sealed interface LoanLiabilityEditorAction {
    data class Confirm(val fields: LoanLiabilityEditorFields): LoanLiabilityEditorAction
    data object Remove: LoanLiabilityEditorAction
}

/** No optimistic save or queue dispatch while compatibility is unverified,
 * even for an already-known row. The contextual UI also has a closed gate. */
internal fun createLoanLiabilityEditorMutation(document: CanonicalFinanceDocument, review: LoanLiabilityEditorReview,
                                               action: LoanLiabilityEditorAction, nowIso: String): AtomicLoanLiabilityMutation {
    require(LOAN_LIABILITY_WRITES_ENABLED) { LOAN_LIABILITY_DEPLOYMENT_PENDING }
    return prepareLoanLiabilityEditorCandidate(document, review, action, nowIso)
}

internal fun prepareLoanLiabilityEditorCandidate(document: CanonicalFinanceDocument, review: LoanLiabilityEditorReview,
                                                 action: LoanLiabilityEditorAction, nowIso: String): AtomicLoanLiabilityMutation {
    val fresh = captureLoanLiabilityEditorReview(document, review.loanId, review.eventId)
    require(sameExpenseSnapshot(fresh.closure, review.closure)) {
        "Η κατάσταση του δανείου άλλαξε. Έλεγξε ξανά την πληρωμή."
    }
    return when (action) {
        LoanLiabilityEditorAction.Remove -> AtomicLoanLiabilityMutation.remove(document, requireNotNull(fresh.previous), nowIso)
        is LoanLiabilityEditorAction.Confirm -> {
            val fields = action.fields
            fun cents(text: String): Long = requireNotNull(text.toCurrencyCentsOrNull()) { "Συμπλήρωσε όλα τα ποσά σε λεπτά του ευρώ." }
                .also { require(it >= 0L) }
            val gross = cents(fields.gross)
            val principal = cents(fields.principal)
            val interest = cents(fields.interest)
            val fee = cents(fields.fee)
            require(gross > 0L && principal <= gross && interest <= gross - principal && fee == gross - principal - interest) {
                "Το κεφάλαιο, οι τόκοι και οι προμήθειες πρέπει να ισούνται με το συνολικό ποσό."
            }
            val count = fields.completedInstallments.trim().takeIf { it.matches(Regex("[0-9]+")) }?.toIntOrNull()
            require(count != null && count in 0..100000)
            AtomicLoanLiabilityMutation.replace(document, ExplicitLoanPaymentDraft(review.eventId, review.loanId,
                fields.date, fields.accountId, gross / 100.0, principal / 100.0, interest / 100.0, fee / 100.0,
                count, fields.category, fields.subcategory, fields.note), nowIso, fresh.previous)
        }
    }
}
