package app.myfinhub.android.app

import app.myfinhub.android.feature.activity.ActivityUiState
import app.myfinhub.android.feature.quickentry.QuickEntryUiState

/**
 * Volatile, owner-bound presentation only. Never retain a canonical document, balances,
 * options, server authority, or a submitted draft across an authentication boundary.
 * Reproject these inputs against the freshly authorized finance snapshot on unlock.
 */
internal data class LockedProductPresentation(
    val owner: String,
    val activity: ActivityUiState,
    val quickEntry: QuickEntryUiState?,
    val budgetMonthIso: String,
) {
    companion object {
        fun capture(
            owner: String,
            projection: CanonicalProductProjection,
            writeInFlight: Boolean,
        ): LockedProductPresentation {
            val activity = projection.activityState
            val draft = projection.quickEntryState.takeIf {
                !writeInFlight && !it.persisted && !it.pendingSync
            }
            return LockedProductPresentation(
                owner = owner,
                budgetMonthIso = projection.planState.budgetSelectedMonthIso,
                activity = activity.copy(
                    items = emptyList(),
                    expenseCategories = emptyList(),
                    incomeCategories = emptyList(),
                    accountOptions = emptyList(),
                    monthOverview = activity.monthOverview?.copy(
                        income = 0.0, expense = 0.0, net = 0.0, transactionCount = 0,
                        previousIncome = 0.0, previousExpense = 0.0,
                        previousNet = 0.0, previousTransactionCount = 0,
                    ),
                ),
                quickEntry = draft?.copy(
                    accounts = emptyList(),
                    creditCards = emptyList(),
                    expenseCategories = emptyList(),
                    incomeCategories = emptyList(),
                    counterparties = emptyList(),
                    creditStatements = emptyList(),
                    cardPaymentSourceAccountIds = null,
                    cardPaymentDebt = null,
                    lendingOutstanding = null,
                    validationMessage = null,
                    savedSummary = null,
                ),
            )
        }
    }

    fun forOwner(owner: String?): LockedProductPresentation? = takeIf { this.owner == owner }
}
