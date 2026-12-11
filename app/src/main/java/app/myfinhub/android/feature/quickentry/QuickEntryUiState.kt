package app.myfinhub.android.feature.quickentry

import androidx.lifecycle.ViewModel
import app.myfinhub.android.core.data.CanonicalReconciliationPreview
import app.myfinhub.android.core.data.MAX_SAFE_CANONICAL_CENTS
import app.myfinhub.android.core.data.exactCanonicalMoneyCentsOrNull
import app.myfinhub.android.feature.receipt.ReceiptPrefill
import app.myfinhub.android.feature.bankalert.BankAlertParser
import app.myfinhub.android.feature.receipt.receiptReviewedCents
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class QuickEntryKind(
    val label: String,
    val description: String,
    val canonicalKind: String,
) {
    EXPENSE("Έξοδο", "Πλήρωσα για κάτι", "expense"),
    INCOME("Έσοδο", "Μπήκαν χρήματα", "income"),
    TRANSFER("Μεταφορά", "Μεταξύ λογαριασμών", "transfer"),
    WITHDRAWAL("Ανάληψη", "Τράπεζα προς μετρητά", "withdrawal"),
    SAVING("Αποταμίευση", "Μετέφερα χρήματα στην άκρη", "saving_cash_offset"),
    REFUND("Επιστροφή", "Μου επέστρεψαν χρήματα", "refund"),
    LENDING("Δανεικά", "Πλήρωσα για άλλον", "lending"),
    REPAYMENT("Επιστροφή δανεικών", "Μου επέστρεψαν δανεικά", "repayment"),
    CARD_PURCHASE("Αγορά με κάρτα", "Χρέωση πιστωτικής κάρτας", "card_purchase"),
    CARD_PAYMENT("Πληρωμή κάρτας", "Μερική ή πλήρης πληρωμή", "card_payment"),
    RECONCILIATION("Διόρθωση υπολοίπου", "Συμφωνία με πραγματικό υπόλοιπο", "reconciliation"),
    SPLIT("Σύνθετη αγορά", "Μία πληρωμή, πολλές κατηγορίες", "split"),
    ;

    val needsPrimaryAccount: Boolean
        get() = when (this) {
            EXPENSE, INCOME, REFUND, LENDING, REPAYMENT, RECONCILIATION, SPLIT -> true
            else -> false
        }

    val needsTransferAccounts: Boolean
        get() = this == TRANSFER || this == WITHDRAWAL || this == SAVING

    val needsCard: Boolean
        get() = this == CARD_PURCHASE || this == CARD_PAYMENT

    val usesCategory: Boolean
        get() = when (this) {
            EXPENSE, INCOME, REFUND, LENDING, REPAYMENT, CARD_PURCHASE -> true
            else -> false
        }
}

data class QuickEntryAccountOption(
    val id: String,
    val label: String,
    val kind: String,
    val bankAccountCategory: String? = null,
    val isPiraeusFundingAccount: Boolean = false,
) {
    val isSavingsDestination: Boolean get() = kind == "savings" ||
        (kind == "bank" && bankAccountCategory == "savings")
    val isSavingContributionSource: Boolean get() = kind == "bank" &&
        bankAccountCategory in setOf(null, "payroll", "current")
}

data class QuickEntryCardOption(
    val id: String,
    val label: String,
    val provider: String = "",
    val lastFour: String? = null,
    val isPiraeusCreditCard: Boolean = false,
)

data class QuickEntryStatementOption(
    val id: String,
    val cardId: String,
    val label: String,
    val remaining: Double,
)

/**
 * Only a globally unambiguous, currently payable statement can be chosen.
 * Imported duplicate IDs must not enter a first-match financial target picker.
 * The caller supplies the complete canonical statement option list.
 */
internal fun payableCreditStatementOptions(
    cardId: String,
    statements: List<QuickEntryStatementOption>,
): List<QuickEntryStatementOption> {
    val counts = statements.groupingBy { it.id }.eachCount()
    return statements.filter { statement ->
        statement.id.isNotBlank() && statement.cardId == cardId &&
            counts[statement.id] == 1 && statement.remaining.isFinite() &&
            statement.remaining > 0.005
    }
}

data class QuickEntryCategoryOption(
    val name: String,
    val subcategories: List<String> = emptyList(),
)

data class QuickEntrySplitPartDraft(
    val id: String,
    val label: String = "",
    val category: String = "Άλλο",
    val subcategory: String = "",
    val amountText: String = "",
) {
    val amount: Double?
        get() = amountText.toCurrencyCentsOrNull()?.div(100.0)
}

data class QuickEntryUiState(
    val kind: QuickEntryKind = QuickEntryKind.EXPENSE,
    val amountText: String = "",
    val dateText: String = LocalDate.now().toString(),
    val note: String = "",
    val category: String = "Τρόφιμα",
    val subcategory: String = "",
    val accountId: String = "acc-main",
    val fromAccountId: String = "acc-main",
    val toAccountId: String = "acc-save",
    val cardId: String = "card-credit",
    val statementId: String = "",
    /** Explicit Web recurringId linkage. Cleared by Reset or switching transaction kind. */
    val recurringId: String = "",
    /** Web counterparties.ts stores only deliberate owner selections. */
    val counterpartyId: String = "",
    val counterparties: List<app.myfinhub.android.core.data.CanonicalCounterpartyRow> = emptyList(),
    val creditStatements: List<QuickEntryStatementOption> = emptyList(),
    /** Canonical bank-matched repayment sources; null only before a real finance projection. */
    val cardPaymentSourceAccountIds: Set<String>? = null,
    /** The selected card's canonical debt at the draft date; null only before finance projection. */
    val cardPaymentDebt: Double? = null,
    /** Per-person canonical receivable on the draft date; null only before projection. */
    val lendingOutstanding: Double? = null,
    val person: String = "",
    val expectedReturnDateText: String = "",
    val actualBalanceText: String = "",
    val statementMovementText: String = "",
    val reconciliationPreview: CanonicalReconciliationPreview? = null,
    val reviewedReconciliation: CanonicalReconciliationPreview? = null,
    val splitParts: List<QuickEntrySplitPartDraft> = defaultSplitParts(),
    val accounts: List<QuickEntryAccountOption> = defaultAccountOptions(),
    val creditCards: List<QuickEntryCardOption> = listOf(
        QuickEntryCardOption("card-credit", "Πιστωτική • 1881"),
    ),
    val expenseCategories: List<QuickEntryCategoryOption> = defaultExpenseCategories(),
    val incomeCategories: List<QuickEntryCategoryOption> = listOf(
        QuickEntryCategoryOption("Μισθός"),
        QuickEntryCategoryOption("Επιστροφή"),
        QuickEntryCategoryOption("Άλλο"),
    ),
    val defaultExpenseAccountId: String = "acc-main",
    val defaultIncomeAccountId: String = "acc-main",
    val validationMessage: String? = null,
    val savedSummary: String? = null,
    val persisted: Boolean = false,
    /** True after a successful encrypted local enqueue and before server reconciliation. */
    val pendingSync: Boolean = false,
    val dirty: Boolean = false,
    /** Context selected by the opening route, not a user edit. Preserve it across finance refreshes. */
    val contextualStart: Boolean = false,
    /** Debit cards carry no canonical account link. Preserve explicit choice across projection refreshes. */
    val debitExpenseRequiresAccountChoice: Boolean = false,
    /** Receipt categories are deliberate choices, not inferred on sync refresh. */
    val receiptDraft: Boolean = false,
    /** Bank alert requires deliberate current funding and cash-destination selection. */
    val bankAlertDraft: Boolean = false,
    val bankAlertCardLastFour: String? = null,
    val bankSmsInboxId: String? = null,
    val fundingRows: List<QuickEntryFundingRow> = emptyList(),
    val feeEnabled: Boolean = false,
    val feeAmountText: String = "",
    val feeCategory: String = "",
    val sharedPurchaseAvailable: Boolean = false,
    val expenseShareMode: QuickEntryExpenseShareMode = QuickEntryExpenseShareMode.OWN,
    val thirdPartyAmountText: String = "",
    val reimbursementAccountId: String = "",
    /** Personal share only; gross amount remains independent of splitParts. */
    val personalSplitEnabled: Boolean = false,
    val recurringCycleMode: Boolean = false,
    val recurringDueDate: String = "",
    val recurringSettled: Boolean = true,
    val recurringDuplicateWarning: Boolean = false,
    val recurringDuplicateConfirmed: Boolean = false,
    val recurringCycleReview: kotlinx.serialization.json.JsonObject? = null,
    val recurringCycleProblem: String? = null,
    val recurringCycleAvailable: Boolean = false,
) {
    /** Pending inbox record is reserved until this unsaved reviewed draft is reset or saved. */
    val activeBankSmsDraftId: String?
        get() = bankSmsInboxId?.takeIf { dirty && !persisted && !pendingSync }

    val amount: Double?
        get() = if (kind == QuickEntryKind.SPLIT) splitTotal else amountText.toCurrencyCentsOrNull()?.div(100.0)

    val activeCategoryOptions: List<QuickEntryCategoryOption>
        get() = if (kind == QuickEntryKind.INCOME) incomeCategories else expenseCategories

    val activeSubcategoryOptions: List<String>
        get() = activeCategoryOptions.firstOrNull { it.name == category }?.subcategories.orEmpty()

    val splitTotalCents: Long?
        get() = splitParts.takeIf { parts ->
            parts.all { it.id.isNotBlank() } && parts.map { it.id }.distinct().size == parts.size
        }?.map { it.amountText }?.positiveSplitTotalCentsOrNull()

    val splitTotal: Double?
        get() = splitTotalCents?.div(100.0)
}

/** Restrict SMS credit purchases to active cards matching the observed bank and last four. */
internal fun QuickEntryUiState.bankAlertCreditOptions(): List<QuickEntryCardOption> =
    if (bankAlertDraft && kind == QuickEntryKind.CARD_PURCHASE) creditCards.filter {
        it.isPiraeusCreditCard && bankAlertCardLastFour?.matches(Regex("[0-9]{4}")) == true && it.lastFour == bankAlertCardLastFour
    } else creditCards

/** The sticky Save control uses the same validation as the actual Save action. */
internal fun QuickEntryUiState.submissionProblem(): String? =
    validateAndPreview(this).validationMessage

internal fun QuickEntryUiState.canSubmitDraft(): Boolean = submissionProblem() == null

internal val QuickEntryUiState.canUseLinkedFee: Boolean
    get() = kind in setOf(QuickEntryKind.TRANSFER, QuickEntryKind.WITHDRAWAL, QuickEntryKind.CARD_PAYMENT) &&
        !receiptDraft && !bankAlertDraft

internal fun QuickEntryUiState.linkedFeeProblem(): String? {
    if (!feeEnabled) return null
    if (!canUseLinkedFee) return "Η προμήθεια δεν επιτρέπεται σε αυτή την κίνηση."
    val cents = feeAmountText.toCurrencyCentsOrNull()
    if (cents == null || cents !in 1L..app.myfinhub.android.core.data.MAX_SAFE_CANONICAL_CENTS)
        return "Συμπλήρωσε θετικό ποσό προμήθειας με έως δύο δεκαδικά."
    val principal = amountText.toCurrencyCentsOrNull()
    if (principal != null && principal > app.myfinhub.android.core.data.MAX_SAFE_CANONICAL_CENTS - cents)
        return "Το συνολικό ποσό χρέωσης είναι εκτός ορίου."
    if (expenseCategories.none { it.name == feeCategory })
        return "Διάλεξε διαθέσιμη κατηγορία προμήθειας."
    return null
}

internal fun QuickEntryUiState.canonicalLinkedFeeDraft(): app.myfinhub.android.core.data.CanonicalLinkedFeeDraft? {
    if (!feeEnabled) return null
    require(linkedFeeProblem() == null) { "Η προμήθεια δεν είναι έγκυρη." }
    return app.myfinhub.android.core.data.CanonicalLinkedFeeDraft(
        requireNotNull(feeAmountText.toCurrencyCentsOrNull()) / 100.0, feeCategory,
    )
}

sealed interface QuickEntryAction {
    data class ReceiptPrefilled(val value: ReceiptPrefill) : QuickEntryAction
    data object StartDebitExpense : QuickEntryAction
    /** Open an empty editor atomically; route defaults do not count as unsaved edits. */
    data class StartBlank(
        val kind: QuickEntryKind = QuickEntryKind.EXPENSE,
        val accountId: String? = null,
        val destinationId: String? = null,
        val cardId: String? = null,
    ) : QuickEntryAction
    data class SelectKind(val kind: QuickEntryKind) : QuickEntryAction
    data class AmountChanged(val value: String) : QuickEntryAction
    data class DateChanged(val value: String) : QuickEntryAction
    data class NoteChanged(val value: String) : QuickEntryAction
    data class CategoryChanged(val value: String) : QuickEntryAction
    data class SubcategoryChanged(val value: String) : QuickEntryAction
    data class AccountChanged(val id: String) : QuickEntryAction
    data class FromAccountChanged(val id: String) : QuickEntryAction
    data class ToAccountChanged(val id: String) : QuickEntryAction
    data class CardChanged(val id: String) : QuickEntryAction
    data class StatementChanged(val id: String) : QuickEntryAction
    /** Carry the Web recurring category even when it was retired from current settings. */
    data class RecurringChanged(val id: String, val category: String? = null) : QuickEntryAction
    data class StartRecurringCycle(val dueDate: String) : QuickEntryAction
    data class RecurringDueDateChanged(val date: String) : QuickEntryAction
    data class RecurringSettlementChanged(val settled: Boolean) : QuickEntryAction
    data class ConfirmRecurringDuplicate(val confirmed: Boolean) : QuickEntryAction
    data class CounterpartyChanged(val id: String) : QuickEntryAction
    data class PersonChanged(val value: String) : QuickEntryAction
    data class ExpectedReturnDateChanged(val value: String) : QuickEntryAction
    data class ActualBalanceChanged(val value: String) : QuickEntryAction
    data class StatementMovementChanged(val value: String) : QuickEntryAction
    data class ConfirmReconciliation(val confirmed: Boolean) : QuickEntryAction
    data class SetLinkedFee(val enabled: Boolean) : QuickEntryAction
    data class FeeAmountChanged(val value: String) : QuickEntryAction
    data class FeeCategoryChanged(val value: String) : QuickEntryAction
    data class SetExpenseShareMode(val mode: QuickEntryExpenseShareMode) : QuickEntryAction
    data class SetPersonalSplit(val enabled: Boolean) : QuickEntryAction
    data class ThirdPartyAmountChanged(val value: String) : QuickEntryAction
    data class ReimbursementAccountChanged(val id: String) : QuickEntryAction
    data class SetMultiFunding(val enabled: Boolean) : QuickEntryAction
    data object AddFundingRow : QuickEntryAction
    data class RemoveFundingRow(val id: String) : QuickEntryAction
    data class FundingSourceChanged(val id: String, val key: String) : QuickEntryAction
    data class FundingAmountChanged(val id: String, val value: String) : QuickEntryAction
    data object ApplySuggestedExpenseSplit : QuickEntryAction
    data object AddSplitPart : QuickEntryAction
    data class RemoveSplitPart(val id: String) : QuickEntryAction
    data class SplitPartLabelChanged(val id: String, val value: String) : QuickEntryAction
    data class SplitPartCategoryChanged(val id: String, val value: String) : QuickEntryAction
    data class SplitPartSubcategoryChanged(val id: String, val value: String) : QuickEntryAction
    data class SplitPartAmountChanged(val id: String, val value: String) : QuickEntryAction
    data object Save : QuickEntryAction
    data object Reset : QuickEntryAction
}

fun reduceQuickEntry(state: QuickEntryUiState, action: QuickEntryAction): QuickEntryUiState = when (action) {
    is QuickEntryAction.ReceiptPrefilled -> prefillReceipt(state, action.value)
    is QuickEntryAction.StartBlank -> startBlankDraft(state, action)
    QuickEntryAction.StartDebitExpense -> selectKind(
        resetDraft(state), QuickEntryKind.EXPENSE,
    ).copy(accountId = "", debitExpenseRequiresAccountChoice = true, dirty = false)
    is QuickEntryAction.SelectKind -> selectKind(state, action.kind)
    is QuickEntryAction.AmountChanged -> if (state.kind == QuickEntryKind.SPLIT) state
    else state.changed(amountText = action.value)
    is QuickEntryAction.DateChanged -> state.changed(dateText = action.value, statementId = "")
    is QuickEntryAction.NoteChanged -> state.changed(note = action.value)
    is QuickEntryAction.CategoryChanged -> if (state.recurringCycleMode) state else state.changed(category = action.value, subcategory = "")
    is QuickEntryAction.SubcategoryChanged -> if (state.recurringCycleMode) state else state.changed(subcategory = action.value)
    is QuickEntryAction.AccountChanged -> state.changed(accountId = action.id)
    is QuickEntryAction.FromAccountChanged -> state.changed(fromAccountId = action.id)
    is QuickEntryAction.ToAccountChanged -> state.changed(toAccountId = action.id)
    is QuickEntryAction.CardChanged -> state.changed(cardId = action.id, statementId = "")
    is QuickEntryAction.StatementChanged -> state.changed(statementId = action.id)
    is QuickEntryAction.RecurringChanged -> if (state.isGroupedExpense && action.id.isNotBlank()) state else {
        val id = action.id.takeIf { state.kind == QuickEntryKind.EXPENSE }?.trim().orEmpty()
        val category = action.category?.takeIf { id.isNotEmpty() && it.isNotBlank() }
        val options = if (category != null && state.expenseCategories.none { it.name == category }) {
            state.expenseCategories + QuickEntryCategoryOption(category)
        } else state.expenseCategories
        state.clearRecurringCycle().copy(expenseCategories = options).changed(
            recurringId = id,
            category = category ?: state.category,
            subcategory = if (category != null) "" else state.subcategory,
        )
    }
    is QuickEntryAction.StartRecurringCycle -> if (state.kind != QuickEntryKind.EXPENSE || state.recurringId.isBlank()) state
        else state.clearRecurringCycle().copy(recurringCycleMode = true, recurringDueDate = action.dueDate,
            amountText = "", counterpartyId = "", contextualStart = true).changed()
    is QuickEntryAction.RecurringDueDateChanged -> if (!state.recurringCycleMode) state
        else state.copy(recurringDueDate = action.date, amountText = "").changed()
    is QuickEntryAction.RecurringSettlementChanged -> if (!state.recurringCycleMode) state
        else state.copy(recurringSettled = action.settled).changed()
    is QuickEntryAction.ConfirmRecurringDuplicate -> if (!state.recurringCycleMode) state
        else state.changed().copy(recurringDuplicateConfirmed = action.confirmed && state.recurringDuplicateWarning)
    is QuickEntryAction.CounterpartyChanged -> if (state.recurringCycleMode) state else state.changed(counterpartyId = action.id)
    is QuickEntryAction.PersonChanged -> state.changed(person = action.value)
    is QuickEntryAction.ExpectedReturnDateChanged -> state.changed(expectedReturnDateText = action.value)
    is QuickEntryAction.ActualBalanceChanged -> state.changed(actualBalanceText = action.value)
    is QuickEntryAction.StatementMovementChanged -> state.copy(statementMovementText = action.value).changed()
    is QuickEntryAction.ConfirmReconciliation -> state.copy(
        reviewedReconciliation = state.reconciliationPreview?.takeIf {
            action.confirmed && state.kind == QuickEntryKind.RECONCILIATION && it.problem(true) == null &&
                state.reconciliationInputsMatch(it)
        },
        validationMessage = null, savedSummary = null, dirty = true,
    )
    is QuickEntryAction.SetLinkedFee -> if (action.enabled && !state.canUseLinkedFee) state
        else state.copy(feeEnabled = action.enabled, feeAmountText = "", feeCategory = "").changed()
    is QuickEntryAction.FeeAmountChanged -> if (!state.feeEnabled || !state.canUseLinkedFee) state
        else state.copy(feeAmountText = action.value).changed()
    is QuickEntryAction.FeeCategoryChanged -> if (!state.feeEnabled || !state.canUseLinkedFee) state
        else state.copy(feeCategory = action.value).changed()
    is QuickEntryAction.SetExpenseShareMode -> {
        if (action.mode == state.expenseShareMode ||
            (action.mode != QuickEntryExpenseShareMode.OWN && !state.canUseExpenseShares)) state
        else state.copy(expenseShareMode = action.mode, thirdPartyAmountText = "",
            reimbursementAccountId = "", person = "", personalSplitEnabled = false,
            splitParts = defaultSplitParts(state.expenseCategories.firstOrNull()?.name.orEmpty())).changed()
    }
    is QuickEntryAction.SetPersonalSplit -> {
        if (!state.isGroupedExpense || action.enabled == state.personalSplitEnabled ||
            (action.enabled && (!state.canUseExpenseShares || (state.personalShareCents ?: 0L) <= 0L))) state
        else state.copy(personalSplitEnabled = action.enabled,
            splitParts = defaultSplitParts(state.category.takeIf { name ->
                state.expenseCategories.count { it.name == name } == 1
            }.orEmpty())).changed()
    }
    is QuickEntryAction.ThirdPartyAmountChanged -> if (!state.isGroupedExpense) state
        else state.copy(thirdPartyAmountText = action.value).changed()
    is QuickEntryAction.ReimbursementAccountChanged -> if (state.expenseShareMode != QuickEntryExpenseShareMode.IMMEDIATE) state
        else state.copy(reimbursementAccountId = action.id).changed()
    is QuickEntryAction.SetMultiFunding -> {
        if (action.enabled && !state.canUseMultiFunding) state
        else if (action.enabled && state.fundingRows.isEmpty()) state.withFundingRows(listOf(
            QuickEntryFundingRow("funding-1", state.accountId.takeIf { idExists(state, it) }
                ?.let { "account:$it" }.orEmpty()),
            QuickEntryFundingRow("funding-2"),
        ))
        else if (!action.enabled && state.fundingRows.isNotEmpty()) state.withFundingRows(emptyList())
        else state
    }
    QuickEntryAction.AddFundingRow -> {
        if (!state.multiFunding || !state.canUseMultiFunding || state.fundingRows.size >= 12) state
        else {
            val ids = state.fundingRows.map { it.id }.toSet()
            val id = (1..12).map { "funding-$it" }.first { it !in ids }
            state.withFundingRows(state.fundingRows + QuickEntryFundingRow(id))
        }
    }
    is QuickEntryAction.RemoveFundingRow -> {
        if (state.fundingRows.size <= 2) state
        else state.withFundingRows(state.fundingRows.filterNot { it.id == action.id })
    }
    is QuickEntryAction.FundingSourceChanged -> state.withFundingRows(state.fundingRows.map {
        if (it.id == action.id) it.copy(sourceKey = action.key) else it
    })
    is QuickEntryAction.FundingAmountChanged -> state.withFundingRows(state.fundingRows.map {
        if (it.id == action.id) it.copy(amountText = action.value) else it
    })
    QuickEntryAction.ApplySuggestedExpenseSplit -> {
        val prepared = state.safeWebExpenseSplitSuggestions()
        if (prepared.isEmpty()) state else state.copy(
            splitParts = prepared,
            validationMessage = null,
            savedSummary = null,
            persisted = false,
            pendingSync = false,
            dirty = true,
        )
    }
    QuickEntryAction.AddSplitPart -> addSplitPart(state)
    is QuickEntryAction.RemoveSplitPart -> removeSplitPart(state, action.id)
    is QuickEntryAction.SplitPartLabelChanged -> updateSplitPart(state, action.id) { it.copy(label = action.value) }
    is QuickEntryAction.SplitPartCategoryChanged -> updateSplitPart(state, action.id) {
        it.copy(category = action.value, subcategory = "")
    }
    is QuickEntryAction.SplitPartSubcategoryChanged -> updateSplitPart(state, action.id) {
        it.copy(subcategory = action.value)
    }
    is QuickEntryAction.SplitPartAmountChanged -> updateSplitPart(state, action.id) {
        it.copy(amountText = action.value)
    }
    QuickEntryAction.Reset -> resetDraft(state)
    QuickEntryAction.Save -> validateAndPreview(state)
}

private fun startBlankDraft(state: QuickEntryUiState, action: QuickEntryAction.StartBlank): QuickEntryUiState {
    val defaultAccount = state.defaultExpenseAccountId.takeIf { idExists(state, it) }
        ?: state.accounts.firstOrNull { idExists(state, it.id) }?.id.orEmpty()
    val base = resetDraft(state).copy(
        kind = QuickEntryKind.EXPENSE,
        category = state.expenseCategories.firstOrNull()?.name.orEmpty(),
        accountId = defaultAccount,
        fromAccountId = defaultAccount,
        toAccountId = state.accounts.firstOrNull {
            idExists(state, it.id) && it.id != defaultAccount && it.isSavingsDestination
        }?.id ?: state.accounts.firstOrNull { idExists(state, it.id) && it.id != defaultAccount }?.id.orEmpty(),
        cardId = state.creditCards.firstOrNull { uniqueCreditCardExists(state, it.id) }?.id.orEmpty(),
    )
    val selected = selectKind(base, action.kind)
    return selected.copy(
        accountId = action.accountId ?: selected.accountId,
        toAccountId = action.destinationId ?: selected.toAccountId,
        cardId = action.cardId ?: selected.cardId,
        dirty = false,
        contextualStart = action.accountId != null || action.destinationId != null || action.cardId != null,
    )
}

private fun selectKind(state: QuickEntryUiState, kind: QuickEntryKind): QuickEntryUiState {
    // A reviewed bank event must keep its type and stable inbox identity until explicit discard.
    if (state.kind == kind || state.bankAlertDraft || state.recurringCycleMode) return state
    val previousKind = state.kind
    val categoryOptions = if (kind == QuickEntryKind.INCOME) state.incomeCategories else state.expenseCategories
    val canKeepCategory = previousKind.usesCategory &&
        kind.usesCategory &&
        categoryOptions.any { it.name == state.category }
    val category = state.category.takeIf { canKeepCategory }
        ?: categoryOptions.firstOrNull()?.name.orEmpty()
    val subcategory = state.subcategory.takeIf {
        canKeepCategory &&
            categoryOptions.firstOrNull { option -> option.name == category }?.subcategories?.contains(it) == true
    }.orEmpty()

    val defaultPrimaryId = when (kind) {
        QuickEntryKind.INCOME -> state.defaultIncomeAccountId
        else -> state.defaultExpenseAccountId
    }.takeIf { id -> idExists(state, id) }
        ?: state.accounts.firstOrNull { idExists(state, it.id) }?.id.orEmpty()
    // Changing kind must not silently move an existing user-selected account
    // when a refresh made its ID ambiguous. Keep it invalid until reselected.
    val accountId = state.accountId.takeIf {
        previousKind.needsPrimaryAccount && kind.needsPrimaryAccount && it.isNotBlank()
    } ?: defaultPrimaryId

    val previousUsesSource = previousKind.needsTransferAccounts || previousKind == QuickEntryKind.CARD_PAYMENT
    val newUsesSource = kind.needsTransferAccounts || kind == QuickEntryKind.CARD_PAYMENT
    val defaultSourceId = state.defaultExpenseAccountId.takeIf { idExists(state, it) }
        ?: state.accounts.firstOrNull { idExists(state, it.id) }?.id.orEmpty()
    val contextualSourceId = state.accountId.takeIf {
        previousKind.needsPrimaryAccount && newUsesSource && idExists(state, it)
    }
    val candidateFromId = state.fromAccountId.takeIf {
        previousUsesSource && newUsesSource && it.isNotBlank()
    } ?: contextualSourceId ?: defaultSourceId
    val fromId = if (kind == QuickEntryKind.SAVING) {
        state.accounts.firstOrNull { it.id == candidateFromId && it.isSavingContributionSource }?.id
            ?: state.accounts.firstOrNull(QuickEntryAccountOption::isSavingContributionSource)?.id.orEmpty()
    } else candidateFromId

    val currentDestination = state.accounts.firstOrNull { it.id == state.toAccountId && it.id != fromId }
        ?.takeIf { account ->
            when (kind) {
                QuickEntryKind.WITHDRAWAL -> account.kind == "cash"
                QuickEntryKind.SAVING -> account.isSavingsDestination
                else -> true
            }
        }
        ?.takeIf { previousKind.needsTransferAccounts && kind.needsTransferAccounts }
    val preferredTo = currentDestination ?: when (kind) {
        QuickEntryKind.WITHDRAWAL -> state.accounts.firstOrNull { it.kind == "cash" && it.id != fromId }
        QuickEntryKind.SAVING -> state.accounts.firstOrNull { it.isSavingsDestination && it.id != fromId }
        else -> state.accounts.firstOrNull { it.isSavingsDestination && it.id != fromId }
            ?: state.accounts.firstOrNull { it.id != fromId }
    }

    val previousUsesAmount = previousKind != QuickEntryKind.RECONCILIATION &&
        previousKind != QuickEntryKind.SPLIT
    val newUsesAmount = kind != QuickEntryKind.RECONCILIATION && kind != QuickEntryKind.SPLIT
    val previousUsesPerson = previousKind == QuickEntryKind.LENDING || previousKind == QuickEntryKind.REPAYMENT
    val newUsesPerson = kind == QuickEntryKind.LENDING || kind == QuickEntryKind.REPAYMENT
    val partCategory = state.expenseCategories.firstOrNull()?.name ?: "Άλλο"

    return state.copy(
        kind = kind,
        fundingRows = emptyList(),
        feeEnabled = false,
        feeAmountText = "",
        feeCategory = "",
        expenseShareMode = QuickEntryExpenseShareMode.OWN,
        personalSplitEnabled = false,
        thirdPartyAmountText = "",
        reimbursementAccountId = "",
        receiptDraft = false,
        bankAlertDraft = false,
        bankAlertCardLastFour = null,
        bankSmsInboxId = null,
        debitExpenseRequiresAccountChoice = false,
        amountText = state.amountText.takeIf { previousUsesAmount && newUsesAmount }.orEmpty(),
        category = category,
        subcategory = subcategory,
        accountId = accountId,
        fromAccountId = fromId,
        toAccountId = preferredTo?.id.orEmpty(),
        statementId = "",
        recurringId = "",
        counterpartyId = state.counterpartyId.takeIf {
            app.myfinhub.android.core.data.canonicalCounterpartyKindForEvent(
                previousKind.canonicalKind
            ) == app.myfinhub.android.core.data.canonicalCounterpartyKindForEvent(
                kind.canonicalKind
            ) && app.myfinhub.android.core.data.canonicalCounterpartyKindForEvent(
                kind.canonicalKind
            ) != null
        }.orEmpty(),
        cardId = state.cardId.takeIf {
            previousKind.needsCard && kind.needsCard && uniqueCreditCardExists(state, it)
        } ?: state.creditCards.firstOrNull { uniqueCreditCardExists(state, it.id) }?.id.orEmpty(),
        person = state.person.takeIf { previousUsesPerson && newUsesPerson }.orEmpty(),
        expectedReturnDateText = state.expectedReturnDateText.takeIf {
            previousKind == QuickEntryKind.LENDING && kind == QuickEntryKind.LENDING
        }.orEmpty(),
        actualBalanceText = state.actualBalanceText.takeIf {
            previousKind == QuickEntryKind.RECONCILIATION && kind == QuickEntryKind.RECONCILIATION
        }.orEmpty(),
        statementMovementText = "",
        reconciliationPreview = null,
        reviewedReconciliation = null,
        splitParts = if (previousKind == QuickEntryKind.SPLIT && kind == QuickEntryKind.SPLIT) {
            state.splitParts.map { part ->
                if (part.category.isBlank()) part.copy(category = partCategory) else part
            }
        } else {
            defaultSplitParts(partCategory)
        },
        validationMessage = null,
        savedSummary = null,
        persisted = false,
        pendingSync = false,
        dirty = true,
    )
}

private fun idExists(state: QuickEntryUiState, id: String): Boolean =
    id.isNotBlank() && id == id.trim() && state.accounts.count { it.id == id } == 1

private fun uniqueCreditCardExists(state: QuickEntryUiState, id: String): Boolean =
    id.isNotBlank() && id == id.trim() && state.creditCards.count { it.id == id } == 1

private fun QuickEntryUiState.changed(
    amountText: String = this.amountText,
    dateText: String = this.dateText,
    note: String = this.note,
    category: String = this.category,
    subcategory: String = this.subcategory,
    accountId: String = this.accountId,
    fromAccountId: String = this.fromAccountId,
    toAccountId: String = this.toAccountId,
    cardId: String = this.cardId,
    statementId: String = this.statementId,
    recurringId: String = this.recurringId,
    counterpartyId: String = this.counterpartyId,
    person: String = this.person,
    expectedReturnDateText: String = this.expectedReturnDateText,
    actualBalanceText: String = this.actualBalanceText,
): QuickEntryUiState = copy(
    amountText = amountText,
    dateText = dateText,
    note = note,
    category = category,
    subcategory = subcategory,
    accountId = accountId,
    fromAccountId = fromAccountId,
    toAccountId = toAccountId,
    cardId = cardId,
    statementId = statementId,
    recurringId = recurringId,
    counterpartyId = counterpartyId,
    person = person,
    expectedReturnDateText = expectedReturnDateText,
    actualBalanceText = actualBalanceText,
    reviewedReconciliation = null,
    recurringDuplicateConfirmed = false,
    validationMessage = null,
    savedSummary = null,
    persisted = false,
    pendingSync = false,
    dirty = true,
)

private fun addSplitPart(state: QuickEntryUiState): QuickEntryUiState {
    if (state.splitParts.size >= 12) return state
    val existing = state.splitParts.map { it.id }.toSet()
    val id = generateSequence(1) { it + 1 }.map { "part-$it" }.first { it !in existing }
    val category = state.expenseCategories.firstOrNull()?.name ?: "Άλλο"
    return state.copy(
        splitParts = state.splitParts + QuickEntrySplitPartDraft(id = id, category = category),
        validationMessage = null,
        savedSummary = null,
        persisted = false,
        pendingSync = false,
        dirty = true,
    )
}

private fun removeSplitPart(state: QuickEntryUiState, id: String): QuickEntryUiState {
    if (state.splitParts.size <= 2) return state
    return state.copy(
        splitParts = state.splitParts.filterNot { it.id == id },
        validationMessage = null,
        savedSummary = null,
        persisted = false,
        pendingSync = false,
        dirty = true,
    )
}

private fun updateSplitPart(
    state: QuickEntryUiState,
    id: String,
    transform: (QuickEntrySplitPartDraft) -> QuickEntrySplitPartDraft,
): QuickEntryUiState = state.copy(
    splitParts = state.splitParts.map { part -> if (part.id == id) transform(part) else part },
    validationMessage = null,
    savedSummary = null,
    persisted = false,
    pendingSync = false,
    dirty = true,
)

/** One atomic local draft transition; receipt recognition never dispatches Save. */
private fun prefillReceipt(state: QuickEntryUiState, value: ReceiptPrefill): QuickEntryUiState {
    val cents = receiptReviewedCents(value.amountText) ?: return state
    val date = runCatching { LocalDate.parse(value.dateText) }.getOrNull() ?: return state
    if (date.year !in 2000..2100 || value.merchant.length > 90) return state
    val parts = value.splitLines
    if (parts.isNotEmpty() && (parts.size !in 2..12 ||
        parts.any { it.label.isBlank() || it.label.length > 90 || receiptReviewedCents(it.amountText) == null } ||
        parts.map { it.amountText }.positiveSplitTotalCentsOrNull() != cents)) return state
    if (value.bankAlertKind != null && parts.isNotEmpty()) return state
    val kind = when {
        value.bankAlertKind == BankAlertParser.Kind.WITHDRAWAL -> QuickEntryKind.WITHDRAWAL
        value.bankAlertKind == BankAlertParser.Kind.INCOMING_TRANSFER -> QuickEntryKind.INCOME
        value.bankAlertKind == BankAlertParser.Kind.CREDIT_PURCHASE -> QuickEntryKind.CARD_PURCHASE
        parts.isEmpty() -> QuickEntryKind.EXPENSE
        else -> QuickEntryKind.SPLIT
    }
    if (kind == QuickEntryKind.CARD_PURCHASE && value.bankAlertCardLastFour?.matches(Regex("[0-9]{4}")) != true) return state
    val clean = selectKind(resetDraft(state), kind)
    // Only a category explicitly accepted in receipt review and still present in
    // current canonical taxonomy may populate the draft. Never infer on refresh.
    val suggestion = value.categorySuggestion?.takeIf { proposed ->
        kind in setOf(QuickEntryKind.EXPENSE, QuickEntryKind.CARD_PURCHASE) && parts.isEmpty() && state.expenseCategories.singleOrNull { it.name == proposed.category }
            ?.let { proposed.subcategory.isEmpty() || proposed.subcategory in it.subcategories } == true
    }
    return clean.copy(
        amountText = if (kind == QuickEntryKind.SPLIT) "" else value.amountText,
        dateText = date.toString(),
        note = value.merchant,
        category = suggestion?.category.orEmpty(),
        subcategory = suggestion?.subcategory.orEmpty(),
        receiptDraft = true,
        bankAlertDraft = value.bankAlertKind != null,
        bankAlertCardLastFour = value.bankAlertCardLastFour.takeIf { kind == QuickEntryKind.CARD_PURCHASE },
        bankSmsInboxId = value.bankSmsInboxId.takeIf { value.bankAlertKind != null },
        cardId = if (kind == QuickEntryKind.CARD_PURCHASE) "" else clean.cardId,
        accountId = if (value.bankAlertKind != null) "" else clean.accountId,
        fromAccountId = if (value.bankAlertKind != null) "" else clean.fromAccountId,
        toAccountId = if (value.bankAlertKind != null) "" else clean.toAccountId,
        debitExpenseRequiresAccountChoice = value.bankAlertKind == BankAlertParser.Kind.PURCHASE,
        dirty = true,
        splitParts = if (parts.isEmpty()) clean.splitParts else parts.mapIndexed { index, item ->
            QuickEntrySplitPartDraft(
                id = "receipt-part-${index + 1}",
                label = item.label,
                category = "",
                amountText = item.amountText,
            )
        },
    )
}

private fun QuickEntryUiState.clearRecurringCycle() = copy(
    recurringCycleMode = false, recurringDueDate = "", recurringSettled = true,
    recurringDuplicateWarning = false, recurringDuplicateConfirmed = false,
    recurringCycleReview = null, recurringCycleProblem = null, recurringCycleAvailable = false,
)

private fun resetDraft(state: QuickEntryUiState): QuickEntryUiState {
    val categoryOptions = if (state.kind == QuickEntryKind.INCOME) state.incomeCategories else state.expenseCategories
    val category = categoryOptions.firstOrNull()?.name.orEmpty()
    return state.clearRecurringCycle().copy(
        accountId = if (state.debitExpenseRequiresAccountChoice) {
            state.defaultExpenseAccountId.takeIf { idExists(state, it) }.orEmpty()
        } else state.accountId,
        debitExpenseRequiresAccountChoice = false,
        receiptDraft = false,
        bankAlertDraft = false,
        bankAlertCardLastFour = null,
        bankSmsInboxId = null,
        fundingRows = emptyList(),
        feeEnabled = false,
        feeAmountText = "",
        feeCategory = "",
        expenseShareMode = QuickEntryExpenseShareMode.OWN,
        personalSplitEnabled = false,
        thirdPartyAmountText = "",
        reimbursementAccountId = "",
        amountText = "",
        dateText = LocalDate.now().toString(),
        note = "",
        category = category,
        subcategory = "",
        person = "",
        expectedReturnDateText = "",
        actualBalanceText = "",
        statementMovementText = "",
        reconciliationPreview = null,
        reviewedReconciliation = null,
        statementId = "",
        recurringId = "",
        counterpartyId = "",
        splitParts = defaultSplitParts(state.expenseCategories.firstOrNull()?.name ?: "Άλλο"),
        validationMessage = null,
        savedSummary = null,
        persisted = false,
        pendingSync = false,
        dirty = false,
        contextualStart = false,
    )
}

private fun validateAndPreview(state: QuickEntryUiState): QuickEntryUiState {
    val date = runCatching { LocalDate.parse(state.dateText) }.getOrNull()
        ?: return state.invalid("Συμπλήρωσε έγκυρη ημερομηνία.")
    if (state.recurringCycleMode) {
        state.recurringCycleProblem?.let { return state.invalid(it) }
        if (state.recurringId.isBlank() || state.kind != QuickEntryKind.EXPENSE || state.isGroupedExpense ||
            state.multiFunding || state.feeEnabled || state.counterpartyId.isNotBlank())
            return state.invalid("Μη έγκυρη συνδεδεμένη πληρωμή παγίου.")
        if (app.myfinhub.android.core.data.strictRecurringDate(state.recurringDueDate) == null ||
            app.myfinhub.android.core.data.strictRecurringDate(state.dateText) == null)
            return state.invalid("Συμπλήρωσε έγκυρη ημερομηνία κύκλου και πληρωμής.")
        if (state.recurringCycleReview == null) return state.invalid("Άνοιξε ξανά το πάγιο για έλεγχο.")
        if (state.recurringDuplicateWarning && !state.recurringDuplicateConfirmed)
            return state.invalid("Επιβεβαίωσε την πιθανή διπλή πληρωμή.")
        if (!state.recurringCycleAvailable) return state.invalid(app.myfinhub.android.core.data.RECURRING_CYCLE_DEPLOYMENT_PENDING)
    }
    if (state.personalSplitEnabled && !state.isGroupedExpense) return state.invalid("Μη έγκυρη κατανομή προσωπικού εξόδου.")
    if (state.isGroupedExpense) {
        state.sharedPurchaseProblem()?.let { return state.invalid(it) }
        return state.copy(validationMessage = null, savedSummary = state.expenseShareMode.label,
            persisted = false, pendingSync = false)
    }
    if (state.recurringId.isNotEmpty() && state.kind != QuickEntryKind.EXPENSE) {
        return state.invalid("Η συνδεδεμένη πληρωμή παγίου πρέπει να είναι έξοδο.")
    }
    if (state.counterpartyId.isNotBlank()) {
        val expectedKind = app.myfinhub.android.core.data.canonicalCounterpartyKindForEvent(
            state.kind.canonicalKind
        ) ?: return state.invalid("Ο τύπος κίνησης δεν δέχεται αντισυμβαλλόμενο.")
        val candidates = state.counterparties.filter { it.id == state.counterpartyId }
        if (candidates.size != 1 || candidates.single().kind != expectedKind) {
            return state.invalid("Επίλεξε διαθέσιμο έμπορο ή δικαιούχο.")
        }
    }

    if (state.kind != QuickEntryKind.RECONCILIATION && state.kind != QuickEntryKind.SPLIT) {
        val amount = state.amount
        if (amount == null || amount <= 0.0 || !amount.isFinite()) {
            return state.invalid("Βάλε ποσό μεγαλύτερο από μηδέν.")
        }
    }

    if (state.multiFunding) {
        state.fundingProblem()?.let { return state.invalid(it) }
    }
    if (state.kind.needsPrimaryAccount && !state.multiFunding && !idExists(state, state.accountId)) {
        return state.invalid("Διάλεξε διαθέσιμο λογαριασμό.")
    }

    if (state.bankAlertDraft) {
        if (state.kind == QuickEntryKind.CARD_PURCHASE) {
            if (state.bankAlertCreditOptions().count { it.id == state.cardId } != 1) {
                return state.invalid("Επίλεξε την ενεργή πιστωτική Πειραιώς που ταιριάζει στα τελευταία ψηφία.")
            }
        } else {
            val fundingId = if (state.kind == QuickEntryKind.WITHDRAWAL) state.fromAccountId else state.accountId
            if (state.accounts.singleOrNull { it.id == fundingId }?.isPiraeusFundingAccount != true) {
                return state.invalid("Επίλεξε διαθέσιμο τραπεζικό λογαριασμό Πειραιώς.")
            }
        }
    }

    if (state.kind == QuickEntryKind.CARD_PAYMENT && state.cardPaymentSourceAccountIds != null &&
        state.fromAccountId !in state.cardPaymentSourceAccountIds
    ) {
        return state.invalid("Επίλεξε λογαριασμό της ίδιας τράπεζας με την πιστωτική κάρτα.")
    }

    if (state.kind.needsTransferAccounts || state.kind == QuickEntryKind.CARD_PAYMENT) {
        if (!idExists(state, state.fromAccountId)) {
            return state.invalid("Διάλεξε λογαριασμό προέλευσης.")
        }
    }

    if (state.kind.needsTransferAccounts) {
        val destination = state.accounts.firstOrNull { it.id == state.toAccountId && idExists(state, it.id) }
            ?: return state.invalid("Διάλεξε λογαριασμό προορισμού.")
        if (state.fromAccountId == state.toAccountId) {
            return state.invalid("Οι λογαριασμοί πρέπει να είναι διαφορετικοί.")
        }
        if (state.kind == QuickEntryKind.WITHDRAWAL && destination.kind != "cash") {
            return state.invalid("Η ανάληψη πρέπει να καταλήγει σε λογαριασμό μετρητών.")
        }
        if (state.kind == QuickEntryKind.SAVING && !destination.isSavingsDestination) {
            return state.invalid("Η αποταμίευση πρέπει να καταλήγει σε λογαριασμό αποταμίευσης.")
        }
        if (state.kind == QuickEntryKind.SAVING &&
            state.accounts.none { it.id == state.fromAccountId && it.isSavingContributionSource }
        ) {
            return state.invalid("Η αποταμίευση πρέπει να ξεκινά από τραπεζικό τρεχούμενο/μισθοδοσίας.")
        }
    }

    if (state.kind.needsCard && !uniqueCreditCardExists(state, state.cardId)) {
        return state.invalid("Διάλεξε ενεργή πιστωτική κάρτα.")
    }
    if (state.kind == QuickEntryKind.CARD_PAYMENT) {
        state.cardPaymentDebt?.let { debt ->
            if (!debt.isFinite() || debt <= 0.005) {
                return state.invalid("Η συγκεκριμένη κάρτα δεν έχει τρέχουσα οφειλή.")
            }
            if ((state.amount ?: 0.0) > debt + 0.01) {
                return state.invalid("Η πληρωμή ξεπερνά την οφειλή της συγκεκριμένης κάρτας.")
            }
        }
    }
    if (state.kind == QuickEntryKind.CARD_PAYMENT && state.statementId.isNotBlank()) {
        // A statement ID is a global linkage key: no first-match fallback
        // when legacy records collide across cards or within one card.
        val selected = state.creditStatements.filter { it.id == state.statementId }
            .singleOrNull()?.takeIf { it.cardId == state.cardId }
            ?: return state.invalid("Διάλεξε έγκυρη δήλωση της πιστωτικής κάρτας.")
        if (!selected.remaining.isFinite() || selected.remaining <= 0.005) {
            return state.invalid("Διάλεξε έγκυρη δήλωση της πιστωτικής κάρτας.")
        }
        if ((state.amount ?: 0.0) > selected.remaining + 0.01) {
            return state.invalid("Η πληρωμή ξεπερνά το υπόλοιπο της επιλεγμένης δήλωσης.")
        }
    }

    if (!state.recurringCycleMode && state.kind.usesCategory && state.activeCategoryOptions.none { it.name == state.category }) {
        return state.invalid("Διάλεξε διαθέσιμη κατηγορία.")
    }
    if (!state.recurringCycleMode && state.subcategory.isNotBlank() && state.subcategory !in state.activeSubcategoryOptions) {
        return state.invalid("Διάλεξε διαθέσιμη υποκατηγορία.")
    }

    if (state.kind == QuickEntryKind.LENDING || state.kind == QuickEntryKind.REPAYMENT) {
        if (state.person.isBlank()) return state.invalid("Συμπλήρωσε το πρόσωπο για τα δανεικά.")
    }
    if (state.kind == QuickEntryKind.REPAYMENT) {
        state.lendingOutstanding?.let { debt ->
            if (!debt.isFinite() || debt <= 0.005) {
                return state.invalid("Δεν υπάρχει καταγεγραμμένη οφειλή για αυτό το πρόσωπο.")
            }
            if ((state.amount ?: 0.0) > debt + 0.01) {
                return state.invalid("Η επιστροφή δεν μπορεί να ξεπερνά την οφειλή του προσώπου.")
            }
        }
    }
    if (state.kind == QuickEntryKind.LENDING && state.expectedReturnDateText.isNotBlank()) {
        val expected = runCatching { LocalDate.parse(state.expectedReturnDateText) }.getOrNull()
            ?: return state.invalid("Η αναμενόμενη επιστροφή δεν είναι έγκυρη.")
        if (expected.isBefore(date)) {
            return state.invalid("Η αναμενόμενη επιστροφή δεν μπορεί να είναι πριν από την ημερομηνία κίνησης.")
        }
    }

    if (state.kind == QuickEntryKind.RECONCILIATION) {
        val actual = state.actualBalanceText.toCurrencyCentsOrNull()
        if (actual == null || actual !in -MAX_SAFE_CANONICAL_CENTS..MAX_SAFE_CANONICAL_CENTS) {
            return state.invalid("Συμπλήρωσε έγκυρο πραγματικό υπόλοιπο.")
        }
        if (state.statementMovementText.isNotBlank() &&
            state.statementMovementText.toCurrencyCentsOrNull()?.let { it in 1..MAX_SAFE_CANONICAL_CENTS } != true) {
            return state.invalid("Το ποσό αναζήτησης πρέπει να είναι θετικό, με έως δύο δεκαδικά.")
        }
        val preview = state.reconciliationPreview
            ?: return state.invalid("Δεν είναι διαθέσιμος ο έλεγχος του υπολοίπου.")
        if (!state.reconciliationInputsMatch(preview)) return state.invalid("Έλεγξε ξανά το υπόλοιπο.")
        preview.problem(state.reviewedReconciliation == preview)?.let { return state.invalid(it) }
    }

    if (state.kind == QuickEntryKind.SPLIT) {
        if (state.splitParts.size !in 2..12 ||
            state.splitParts.any { it.id.isBlank() } ||
            state.splitParts.map { it.id }.distinct().size != state.splitParts.size) {
            return state.invalid("Η σύνθετη αγορά χρειάζεται 2 έως 12 διαφορετικά μέρη.")
        }
        state.splitParts.forEachIndexed { index, part ->
            val amount = part.amount
            if (amount == null || amount <= 0.0 || !amount.isFinite()) {
                return state.invalid("Το ποσό στο μέρος ${index + 1} πρέπει να είναι θετικό.")
            }
            val category = state.expenseCategories.firstOrNull { it.name == part.category }
                ?: return state.invalid("Διάλεξε κατηγορία για το μέρος ${index + 1}.")
            if (part.subcategory.isNotBlank() && part.subcategory !in category.subcategories) {
                return state.invalid("Διάλεξε διαθέσιμη υποκατηγορία για το μέρος ${index + 1}.")
            }
        }
        if (state.splitTotalCents == null) {
            return state.invalid("Το σύνολο των μερών είναι εκτός επιτρεπτού εύρους.")
        }
    }

    state.linkedFeeProblem()?.let { return state.invalid(it) }
    val summary = when (state.kind) {
        QuickEntryKind.RECONCILIATION -> "${state.kind.label} · πραγματικό υπόλοιπο ${state.actualBalanceText} €"
        QuickEntryKind.SPLIT -> "${state.kind.label} · ${formatMoney(requireNotNull(state.splitTotal))} € · ${state.splitParts.size} μέρη"
        else -> "${state.kind.label} · ${formatMoney(state.amount ?: 0.0)} € · ${state.note.trim().ifBlank { state.kind.label }}"
    }
    return state.copy(
        validationMessage = null,
        savedSummary = summary + if (state.feeEnabled) " · προμήθεια ${state.feeAmountText} €" else "",
        persisted = false,
        pendingSync = false,
    )
}

private fun QuickEntryUiState.invalid(message: String): QuickEntryUiState = copy(
    validationMessage = message,
    savedSummary = null,
    persisted = false,
    pendingSync = false,
)

internal fun QuickEntryUiState.reconciliationInputsMatch(preview: CanonicalReconciliationPreview): Boolean =
    preview.accountId == accountId && preview.date == dateText &&
        preview.verifiedBalanceCents == actualBalanceText.toCurrencyCentsOrNull() &&
        (statementMovementText.isBlank() || statementMovementText.toCurrencyCentsOrNull()?.let {
            it in 1..MAX_SAFE_CANONICAL_CENTS
        } == true) && preview.statementMovementCents == statementMovementText.toCurrencyCentsOrNull()

internal fun String.toCurrencyCentsOrNull(): Long? = runCatching {
    val normalized = trim().replace(',', '.')
    if (!normalized.matches(Regex("""-?\d+(\.\d{1,2})?"""))) return null
    BigDecimal(normalized)
        .setScale(2, RoundingMode.UNNECESSARY)
        .movePointRight(2)
        .longValueExact()
        .takeIf { it.isRepresentableCurrencyCents() }
}.getOrNull()

/** Reject a cent value that cannot be represented without drift in the canonical Double writer. */
private fun Long.isRepresentableCurrencyCents(): Boolean {
    if (this !in -MAX_SAFE_CANONICAL_CENTS..MAX_SAFE_CANONICAL_CENTS) return false
    return exactCanonicalMoneyCentsOrNull(div(100.0)) == this
}

/** A partial/invalid allocation has no financial total; guard the sum before adding. */
internal fun List<String>.positiveSplitTotalCentsOrNull(): Long? {
    if (size !in 2..12) return null
    var total = 0L
    for (text in this) {
        val cents = text.toCurrencyCentsOrNull()?.takeIf { it > 0L } ?: return null
        if (total > MAX_SAFE_CANONICAL_CENTS - cents) return null
        total += cents
    }
    return total.takeIf { it.isRepresentableCurrencyCents() }
}

private fun formatMoney(value: Double): String = if (value % 1.0 == 0.0) {
    value.toLong().toString()
} else {
    String.format(java.util.Locale.US, "%.2f", value)
}

private fun defaultAccountOptions(): List<QuickEntryAccountOption> = listOf(
    QuickEntryAccountOption("acc-main", "Κύριος λογαριασμός", "bank"),
    QuickEntryAccountOption("acc-save", "Αποταμίευση", "savings"),
    QuickEntryAccountOption("acc-cash", "Μετρητά", "cash"),
)

private fun defaultExpenseCategories(): List<QuickEntryCategoryOption> = listOf(
    QuickEntryCategoryOption("Τρόφιμα", listOf("Σούπερ μάρκετ", "Καφές")),
    QuickEntryCategoryOption("Μετακίνηση"),
    QuickEntryCategoryOption("Λογαριασμοί"),
    QuickEntryCategoryOption("Άλλο"),
)

private fun defaultSplitParts(category: String = "Τρόφιμα"): List<QuickEntrySplitPartDraft> = listOf(
    QuickEntrySplitPartDraft(id = "part-1", category = category),
    QuickEntrySplitPartDraft(id = "part-2", category = category),
)

class QuickEntryViewModel : ViewModel() {
    private val mutableState = MutableStateFlow(QuickEntryUiState())
    val state: StateFlow<QuickEntryUiState> = mutableState.asStateFlow()

    fun onAction(action: QuickEntryAction) {
        mutableState.update { reduceQuickEntry(it, action) }
    }
}
