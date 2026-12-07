package app.myfinhub.android.app

import app.myfinhub.android.core.data.AtomicSharedPurchaseMutation
import app.myfinhub.android.core.data.SHARED_PURCHASE_WRITES_ENABLED
import app.myfinhub.android.core.data.SHARED_PURCHASE_DEPLOYMENT_PENDING
import app.myfinhub.android.feature.quickentry.isGroupedExpense
import app.myfinhub.android.feature.quickentry.sharedPurchaseDraft
import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalFinanceMutation
import app.myfinhub.android.core.data.CanonicalTransactionEntryDraft
import app.myfinhub.android.core.data.CanonicalTransactionSplitDraft
import app.myfinhub.android.core.data.createCanonicalTransactionEntryMutation
import app.myfinhub.android.feature.quickentry.QuickEntryKind
import app.myfinhub.android.feature.quickentry.QuickEntryUiState
import app.myfinhub.android.feature.quickentry.canonicalFundingDrafts
import app.myfinhub.android.feature.quickentry.canonicalLinkedFeeDraft
import app.myfinhub.android.feature.quickentry.multiFunding
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import app.myfinhub.android.feature.quickentry.reconciliationInputsMatch

internal fun createQuickEntryCanonicalMutation(
    document: CanonicalFinanceDocument,
    state: QuickEntryUiState,
    eventId: String,
    nowIso: String,
): CanonicalFinanceMutation {
    require(state.validationMessage == null) { "Η φόρμα κίνησης δεν είναι έγκυρη." }

    if (state.isGroupedExpense) {
        require(SHARED_PURCHASE_WRITES_ENABLED) { SHARED_PURCHASE_DEPLOYMENT_PENDING }
        return AtomicSharedPurchaseMutation.replace(document, state.sharedPurchaseDraft(), eventId, "$eventId-own", nowIso)
    }

    val actualBalance = if (state.kind == QuickEntryKind.RECONCILIATION) {
        requireNotNull(state.actualBalanceText.toCurrencyCentsOrNull()).div(100.0)
            .also {
                val review = requireNotNull(state.reviewedReconciliation)
                require(review == state.reconciliationPreview && state.reconciliationInputsMatch(review) &&
                    review.problem(true) == null)
            }
    } else {
        null
    }
    if (state.kind == QuickEntryKind.SPLIT) {
        requireNotNull(state.splitTotalCents) { "Κάθε μέρος χρειάζεται έγκυρο θετικό ποσό." }
    }
    val draft = CanonicalTransactionEntryDraft(
        kind = state.kind.canonicalKind,
        date = state.dateText,
        amount = when (state.kind) {
            QuickEntryKind.RECONCILIATION -> null
            else -> state.amount
        },
        note = state.note,
        category = state.category.takeIf { state.kind.usesCategory },
        subcategory = state.subcategory.takeIf { state.kind.usesCategory && it.isNotBlank() },
        accountId = state.accountId.takeIf { state.kind.needsPrimaryAccount && !state.multiFunding },
        fromAccountId = state.fromAccountId.takeIf {
            state.kind.needsTransferAccounts || state.kind == QuickEntryKind.CARD_PAYMENT
        },
        toAccountId = state.toAccountId.takeIf { state.kind.needsTransferAccounts },
        person = state.person.takeIf {
            state.kind == QuickEntryKind.LENDING || state.kind == QuickEntryKind.REPAYMENT
        },
        expectedReturnDate = state.expectedReturnDateText.takeIf {
            state.kind == QuickEntryKind.LENDING && it.isNotBlank()
        },
        cardId = state.cardId.takeIf { state.kind.needsCard },
        statementId = state.statementId.takeIf {
            state.kind == QuickEntryKind.CARD_PAYMENT && it.isNotBlank()
        },
        recurringId = state.recurringId.takeIf {
            state.kind == QuickEntryKind.EXPENSE && it.isNotBlank()
        },
        counterpartyId = state.counterpartyId.takeIf(String::isNotBlank),
        // Quick Entry's saving action moves money from a bank account into
        // savings. This is Web's manual_transfer, NOT the cash_offset mechanism.
        // The explicit source remains correct even if the user note says Pay & Save.
        savingSource = if (state.kind == QuickEntryKind.SAVING) "manual_transfer" else null,
        actualBalance = actualBalance,
        reconciliationReview = state.reviewedReconciliation.takeIf { state.kind == QuickEntryKind.RECONCILIATION },
        funding = state.canonicalFundingDrafts(),
        linkedFee = state.canonicalLinkedFeeDraft(),
        parts = if (state.kind == QuickEntryKind.SPLIT) {
            state.splitParts.map { part ->
                CanonicalTransactionSplitDraft(
                    id = part.id,
                    label = part.label,
                    category = part.category,
                    subcategory = part.subcategory.takeIf(String::isNotBlank),
                    amount = requireNotNull(part.amount) { "Κάθε μέρος χρειάζεται έγκυρο ποσό." },
                )
            }
        } else {
            emptyList()
        },
    )

    return createCanonicalTransactionEntryMutation(
        document = document,
        draft = draft,
        eventId = eventId,
        nowIso = nowIso,
    )
}
