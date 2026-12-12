package app.myfinhub.android.app

import app.myfinhub.android.feature.money.canonicalCardDisplayLastFour

import app.myfinhub.android.core.data.CanonicalFinanceDocument
import app.myfinhub.android.core.data.PendingCanonicalMutationIntent
import app.myfinhub.android.core.data.PendingMutationKind
import app.myfinhub.android.core.data.PendingMutationSyncState
import app.myfinhub.android.feature.activity.ActivityItem
import java.time.LocalDate

/**
 * Adds durable pending semantics to the optimistic canonical product projection.
 *
 * The canonical document remains the accounting source of truth. This layer only restores
 * destructive tombstones that the optimistic mutation necessarily removes and annotates
 * canonical write targets until a fresh server document confirms them. With a blocked replay, only
 * the applied causal prefix can annotate the accounting projection. The full queue
 * remains available to the caller for conflict notices, counts and backup safety.
 */
internal fun projectPendingUi(
    projection: CanonicalProductProjection,
    serverDocument: CanonicalFinanceDocument?,
    pending: List<PendingCanonicalMutationIntent>,
    today: LocalDate,
    appliedPendingCount: Int = pending.size,
): CanonicalProductProjection {
    require(appliedPendingCount in 0..pending.size)
    val applied = pending.take(appliedPendingCount)
    val retainedPlanMessage = projection.planState.message
        ?.takeUnless { it.startsWith("Αλλαγή budget ·") }
    if (applied.isEmpty()) {
        return if (retainedPlanMessage == projection.planState.message) {
            projection
        } else {
            projection.copy(planState = projection.planState.copy(message = retainedPlanMessage))
        }
    }

    val pendingByTransactionId = applied.flatMap { intent ->
        intent.affectedTransactionIds.filter(String::isNotBlank).map { it to intent }
    }.toMap()
    val markedActivity = projection.activityState.items.map { item ->
        pendingByTransactionId[item.id]?.let { intent ->
            item.copy(
                pendingSync = true,
                pendingLabel = if (intent.kind == PendingMutationKind.DELETE_ACTIVITY && item.id !in intent.deletedTransactionIds)
                    "Εκκρεμεί αλλαγή προμήθειας" else intent.activityPendingLabel(),
            )
        } ?: item
    }
    // No deletion source can be restored if the applied prefix contains no
    // deletion recipe. Avoid replaying an entire ordinary append/edit queue.
    val tombstones = serverDocument
        ?.takeIf { applied.any { intent -> intent.hasPendingDeletionProjection() } }
        ?.let { pendingDeletionTombstones(it, applied, today) }
        .orEmpty()
    val visibleIds = markedActivity.map(ActivityItem::id).toSet()
    val activityItems = tombstones.asReversed().filterNot { it.id in visibleIds } + markedActivity

    val cardMessage = serverDocument
        ?.takeIf { applied.any { intent ->
            intent.kind == PendingMutationKind.CREATE_CARD ||
                intent.kind == PendingMutationKind.DEACTIVATE_CARD ||
                intent.kind == PendingMutationKind.RESTORE_CARD
        } }
        ?.let { pendingCardChangeMessage(it, projection.moneyState.cards, applied, today) }
    val budgetMessage = applied.lastOrNull { it.kind == PendingMutationKind.UPSERT_OVERALL_BUDGET }
        ?.let { intent -> "Αλλαγή budget · ${intent.syncState.pendingStatusLabel()}" }

    return projection.copy(
        activityState = projection.activityState.copy(items = activityItems),
        moneyState = projection.moneyState.copy(
            frontendMessage = cardMessage ?: projection.moneyState.frontendMessage,
        ),
        planState = projection.planState.copy(
            message = budgetMessage ?: retainedPlanMessage,
        ),
    )
}

private fun PendingCanonicalMutationIntent.hasPendingDeletionProjection(): Boolean =
    (kind == PendingMutationKind.DELETE_ACTIVITY ||
        kind == PendingMutationKind.SHARED_PURCHASE ||
        kind == PendingMutationKind.LOAN_LIABILITY_PAYMENT ||
        kind == PendingMutationKind.RECURRING_CYCLE_PAYMENT) && deletedTransactionIds.isNotEmpty()

private fun pendingDeletionTombstones(
    serverDocument: CanonicalFinanceDocument,
    pending: List<PendingCanonicalMutationIntent>,
    today: LocalDate,
): List<ActivityItem> {
    var replayDocument = serverDocument
    val tombstones = mutableListOf<ActivityItem>()

    for (intent in pending) {
        val isAtomic = intent.kind == PendingMutationKind.SHARED_PURCHASE ||
            intent.kind == PendingMutationKind.LOAN_LIABILITY_PAYMENT ||
            intent.kind == PendingMutationKind.RECURRING_CYCLE_PAYMENT
        if (intent.hasPendingDeletionProjection()) {
            // Collapsed own members are not separate rows. A removed root or
            // linked repayment is shown once while its durable intent awaits acknowledgement.
            val transactionIds = intent.deletedTransactionIds
            val sources = runCatching {
                projectCanonicalProduct(replayDocument, today)
                    .activityState.items.filter { it.id in transactionIds }.distinctBy(ActivityItem::id)
            }.getOrDefault(emptyList())
            for (source in sources) {
                val deletionStatus = if (isAtomic) {
                    if (intent.syncState == PendingMutationSyncState.NEVER_SENT) "Εκκρεμεί διαγραφή"
                    else "Αναμονή επιβεβαίωσης διαγραφής από τον server"
                } else intent.activityPendingLabel() ?: "Εκκρεμεί διαγραφή"
                tombstones.removeAll { it.id == source.id }
                tombstones += source.copy(
                    subtitle = listOf(deletionStatus, source.subtitle)
                        .filter(String::isNotBlank)
                        .joinToString(" · "),
                    pendingSync = true,
                    pendingLabel = deletionStatus,
                    // Pending deletion is an audit/tombstone row, not an
                    // additional operating expense in the optimistic group projection.
                    financeIncomeContribution = if (isAtomic) 0.0 else source.financeIncomeContribution,
                    financeExpenseContribution = if (isAtomic) 0.0 else source.financeExpenseContribution,
                    categoryContributions = if (isAtomic) emptyMap() else source.categoryContributions,
                )
            }
        }

        val next = runCatching { intent.asMutation().apply(replayDocument) }.getOrNull() ?: break
        replayDocument = next
    }

    return tombstones
}

private fun PendingCanonicalMutationIntent.activityPendingLabel(): String? {
    val (operation, confirmationOperation) = when (kind) {
        PendingMutationKind.APPEND_EVENT -> "προσθήκη" to "προσθήκης"
        PendingMutationKind.SHARED_PURCHASE -> "αλλαγή ομάδας" to "αλλαγής ομάδας"
        PendingMutationKind.LOAN_LIABILITY_PAYMENT -> "πληρωμή δανείου" to "πληρωμής δανείου"
        PendingMutationKind.RECURRING_CYCLE_PAYMENT -> when (payload.string("operation")) {
            "remove" -> "διαγραφή πληρωμής παγίου" to "διαγραφής πληρωμής παγίου"
            "correct" -> "διόρθωση πληρωμής παγίου" to "διόρθωσης πληρωμής παγίου"
            else -> "πληρωμή κύκλου παγίου" to "πληρωμής κύκλου παγίου"
        }
        PendingMutationKind.EDIT_ACTIVITY -> "επεξεργασία" to "επεξεργασίας"
        PendingMutationKind.DELETE_ACTIVITY -> "διαγραφή" to "διαγραφής"
        else -> return null
    }
    return when (syncState) {
        PendingMutationSyncState.NEVER_SENT -> "Εκκρεμεί $operation"
        PendingMutationSyncState.NEEDS_REVIEW -> "Αναμονή επιβεβαίωσης $confirmationOperation από τον server"
    }
}

private fun pendingCardChangeMessage(
    serverDocument: CanonicalFinanceDocument,
    @Suppress("UNUSED_PARAMETER") optimisticCards: List<app.myfinhub.android.feature.money.MoneyCard>,
    pending: List<PendingCanonicalMutationIntent>,
    today: LocalDate,
): String? {
    var replayDocument = serverDocument
    val linesByCardId = linkedMapOf<String, String>()

    for (intent in pending) {
        val before = replayDocument
        val next = runCatching { intent.asMutation().apply(before) }.getOrNull() ?: break
        when (intent.kind) {
            PendingMutationKind.CREATE_CARD -> {
                val cardId = intent.payload.string("cardId").orEmpty()
                val card = runCatching {
                    projectCanonicalProduct(next, today).moneyState.cards.firstOrNull { it.id == cardId }
                }.getOrNull()
                if (card != null) {
                    val last4 = canonicalCardDisplayLastFour(card.last4)?.let { " ••••$it" }.orEmpty()
                    linesByCardId[cardId] = "${card.nickname}$last4 · Εκκρεμεί προσθήκη · ${intent.syncState.pendingStatusLabel()}"
                }
            }
            PendingMutationKind.DEACTIVATE_CARD -> {
                val cardId = intent.affectedCardId.orEmpty()
                val card = runCatching {
                    projectCanonicalProduct(before, today).moneyState.cards.firstOrNull { it.id == cardId }
                }.getOrNull()
                if (card != null) {
                    val last4 = canonicalCardDisplayLastFour(card.last4)?.let { " ••••$it" }.orEmpty()
                    linesByCardId[cardId] = "${card.nickname}$last4 · Εκκρεμεί αρχειοθέτηση · ${intent.syncState.pendingStatusLabel()}"
                }
            }
            PendingMutationKind.RESTORE_CARD -> {
                val cardId = intent.affectedCardId.orEmpty()
                val card = runCatching {
                    projectCanonicalProduct(next, today).moneyState.cards.firstOrNull { it.id == cardId }
                }.getOrNull()
                if (card != null) {
                    val last4 = canonicalCardDisplayLastFour(card.last4)?.let { " ••••$it" }.orEmpty()
                    linesByCardId[cardId] = "${card.nickname}$last4 · Εκκρεμεί επαναφορά · ${intent.syncState.pendingStatusLabel()}"
                }
            }
            else -> Unit
        }
        replayDocument = next
    }

    if (linesByCardId.isEmpty()) return null
    return "Εκκρεμείς αλλαγές καρτών:\n${linesByCardId.values.joinToString("\n")}"
}

private fun PendingMutationSyncState.pendingStatusLabel(): String = when (this) {
    PendingMutationSyncState.NEVER_SENT -> "Προς συγχρονισμό"
    PendingMutationSyncState.NEEDS_REVIEW -> "Αναμονή επιβεβαίωσης από τον server"
}
