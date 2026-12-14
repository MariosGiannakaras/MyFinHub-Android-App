package app.myfinhub.android.app

import app.myfinhub.android.feature.plan.RecurringManageItem
import app.myfinhub.android.feature.plan.PlannedKind
import app.myfinhub.android.feature.plan.PlanUiState
import app.myfinhub.android.feature.plan.PlannedFlow
import app.myfinhub.android.feature.plan.PlannedItem
import app.myfinhub.android.feature.quickentry.QuickEntryAction
import app.myfinhub.android.feature.quickentry.QuickEntryKind
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import app.myfinhub.android.feature.quickentry.QuickEntryUiState

/**
 * Open an editable recurring EXPENSE draft, never book a transaction. A
 * historical missing/ambiguous/credit payer is not silently substituted.
 * A variable estimate is not a recorded payment amount.
 */
internal fun recurringPaymentQuickEntryPrefillActions(
    recurring: RecurringManageItem,
    quickEntryState: QuickEntryUiState,
): List<QuickEntryAction> {
    if (recurring.id.isBlank() || recurring.id != recurring.id.trim() ||
        recurring.status != "active" ||
        quickEntryState.accounts.count { it.id == recurring.accountId } != 1 ||
        quickEntryState.accounts.none {
            it.id == recurring.accountId && it.id.isNotBlank() && it.kind != "credit"
        }
    ) return emptyList()
    return buildList {
        add(QuickEntryAction.Reset)
        add(QuickEntryAction.SelectKind(QuickEntryKind.EXPENSE))
        add(QuickEntryAction.RecurringChanged(recurring.id, recurring.category))
        add(QuickEntryAction.AccountChanged(recurring.accountId))
        add(QuickEntryAction.NoteChanged(recurring.title.trim().ifEmpty { "Πάγια πληρωμή" }))
        // A late legacy payment must never silently settle the posting month's
        // cycle. Route the selected arrear through the explicit reviewed recipe,
        // even before the definition itself has dated/cycle metadata.
        val overdue = recurring.overdueDueDateIso
        if (recurring.explicitCyclePayment || overdue != null) {
            add(QuickEntryAction.StartRecurringCycle(overdue ?: recurring.nextDueDateIso))
        } else if (recurring.amountMode == "fixed" && recurring.amountValidationError == null &&
            recurring.amount.isFinite() && recurring.amount > 0.0 &&
            recurring.amount.toString().toCurrencyCentsOrNull() != null
        ) {
            add(QuickEntryAction.AmountChanged(recurring.amount.toString()))
        }
    }
}

/**
 * Forecast rows are projections, not authoritative payment owners. Resolve
 * exactly one current recurring record and eligible payer before opening
 * Quick Entry. Never convert a variable forecast estimate into a payment.
 * The onClick path revalidates after any state changes.
 */
internal fun forecastRecurringPaymentQuickEntryActions(
    item: PlannedItem,
    state: PlanUiState,
    quickEntryState: QuickEntryUiState,
): List<QuickEntryAction> {
    if (item.kind != PlannedKind.RECURRING || item.flow != PlannedFlow.OBLIGATION ||
        item.id.isBlank()
    ) return emptyList()
    val current = state.items.singleOrNull {
        it.kind == PlannedKind.RECURRING && it.id == item.id
    } ?: return emptyList()
    // A changed due date is not the selected obligation. Do not silently
    // retarget a stale forecast tap, even if the service ID still exists.
    if (current.flow != PlannedFlow.OBLIGATION || current.dueDateIso != item.dueDateIso)
        return emptyList()
    val owner = state.recurringManageItems.singleOrNull { it.id == item.id }
        ?: return emptyList()
    val due = owner.overdueDueDateIso ?: owner.nextDueDateIso
    if (due.isNotBlank() && due != item.dueDateIso) return emptyList()
    return recurringPaymentQuickEntryPrefillActions(owner, quickEntryState)
}

internal fun plannedItemQuickEntryPrefillActions(
    item: PlannedItem,
    quickEntryState: QuickEntryUiState,
): List<QuickEntryAction> {
    val kind = when (item.flow) {
        PlannedFlow.OBLIGATION -> QuickEntryKind.EXPENSE
        PlannedFlow.INCOME -> QuickEntryKind.INCOME
        PlannedFlow.TRANSFER -> return emptyList()
    }
    val categoryOptions = when (kind) {
        QuickEntryKind.INCOME -> quickEntryState.incomeCategories
        else -> quickEntryState.expenseCategories
    }
    return buildList {
        add(QuickEntryAction.Reset)
        add(QuickEntryAction.SelectKind(kind))
        add(QuickEntryAction.AmountChanged(item.amount.toString()))
        if (item.category.isNotBlank() && categoryOptions.any { option -> option.name == item.category }) {
            add(QuickEntryAction.CategoryChanged(item.category))
        }
        add(QuickEntryAction.NoteChanged(item.note.ifBlank { item.title }))
    }
}
