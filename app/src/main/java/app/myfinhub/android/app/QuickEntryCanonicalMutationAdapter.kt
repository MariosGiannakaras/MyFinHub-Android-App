package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.CanonicalPurchaseFundingDraft
import app.myfinhub.android.feature.quickentry.toCurrencyCentsOrNull
import app.myfinhub.android.core.data.CanonicalFinanceMutation
import app.myfinhub.android.core.data.CanonicalTransactionEntryDraft
import app.myfinhub.android.core.data.CanonicalTransactionSplitDraft
import app.myfinhub.android.core.data.createCanonicalTransactionEntryMutation
import app.myfinhub.android.feature.quickentry.QuickEntryKind
import app.myfinhub.android.feature.quickentry.QuickEntryUiState

internal fun createQuickEntryCanonicalMutation(
    document: CanonicalFinanceDocument,
    state: QuickEntryUiState,
    eventId: String,
    nowIso: String,
): CanonicalFinanceMutation {
    require(state.validationMessage == null) { "Η φόρμα κίνησης δεν είναι έγκυρη." }

    val actualBalance = if (state.kind == QuickEntryKind.RECONCILIATION) {
        state.actualBalanceText.replace(',', '.').toDoubleOrNull()
    } else {
        null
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
        accountId = state.accountId.takeIf { state.kind.needsPrimaryAccount && state.fundingParts.isEmpty() },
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
        funding = state.fundingParts.map { part ->
            CanonicalPurchaseFundingDraft(
                kind = part.source.substringBefore(':'),
                sourceId = part.source.substringAfter(':', ""),
                cents = requireNotNull(part.amountText.toCurrencyCentsOrNull()) { "Μη έγκυρο ποσό πηγής." },
            )
        },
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
