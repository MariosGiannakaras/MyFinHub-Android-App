package app.myfinhub.android.app

import app.myfinhub.android.core.data.CanonicalEvent
import app.myfinhub.android.core.data.CanonicalLegacyTransaction
import app.myfinhub.android.feature.activity.ActivityItem
import app.myfinhub.android.feature.activity.ActivitySplitPart
import app.myfinhub.android.feature.activity.ActivityFundingSource
import app.myfinhub.android.feature.activity.ActivityKind
import app.myfinhub.android.feature.activity.greekActivityLabelOrder
import app.myfinhub.android.feature.activity.activityTypeLabel
import app.myfinhub.android.feature.activity.cleanLegacyActivityNote

/** Physical ledger row presentation, preserving source identity and ordering. */
private data class ActivitySortRow(
    val date: String,
    val item: ActivityItem,
)

internal fun buildActivityItems(
    legacy: List<CanonicalLegacyTransaction>,
    events: List<CanonicalEvent>,
    accountNames: Map<String, String>,
    cardLabels: Map<String, String>,
    legacyOverrideIds: Set<String>,
): List<ActivityItem> {
    val rows = buildList {
        legacy.forEachIndexed { index, tx ->
            val displayNote = cleanLegacyActivityNote(tx.note)
            val kind = when (tx.type) {
                "income" -> ActivityKind.INCOME
                "transfer" -> ActivityKind.TRANSFER
                else -> ActivityKind.EXPENSE
            }
            add(ActivitySortRow(
                date = tx.date,
                item = ActivityItem(
                    id = tx.id,
                    dateLabel = formatCanonicalProductDate(tx.date),
                    kind = kind,
                    title = tx.category ?: displayNote.ifBlank { legacyTypeLabel(tx.type) },
                    subtitle = displayNote.ifBlank { legacyTypeLabel(tx.type) },
                    amount = if (tx.type == "expense") -tx.amount else tx.amount,
                    accountLabel = legacyActivityAccountPath(
                        tx.accountId, tx.fromAccountId, tx.toAccountId, accountNames,
                    ),
                    category = tx.category,
                    subcategory = tx.subcategory,
                    note = displayNote,
                    rawDate = tx.date,
                    accountId = tx.accountId,
                    fromAccountId = tx.fromAccountId,
                    toAccountId = tx.toAccountId,
                    canonicalKind = tx.type,
                    typeLabel = activityTypeLabel(tx.type),
                    isLegacyTransaction = true,
                    canonicalSourceOrdinal = index,
                    isLegacyOverridden = tx.id in legacyOverrideIds,
                ),
            ))
        }
        events.forEachIndexed { index, event ->
            // Web TransactionsPage uses each event's canonical ledger legs when
            // identifying its accounts; accountId/from/to may all be absent.
            // Web TransactionsPage preserves exact historical leg account IDs,
            // including empty and whitespace-only keys. Only its synthetic
            // credit-card account is excluded; never coerce/mutate FinanceData.
            val legAccounts = event.legs.map { it.accountId }
                .filter { it != "credit-card" }.distinct()
            // Web TransactionsPage accountText(e.legs): show only actual
            // non-credit ledger account IDs, even if optional from/to hints
            // claim another route. Empty real legs display an em dash.
            val fundingSources = event.funding.map { source ->
                val label = if (source.kind == "credit") cardLabels[source.sourceId] ?: source.sourceId
                    else accountNames[source.sourceId] ?: source.sourceId
                ActivityFundingSource(label, source.amount)
            }
            val displayedAccounts = if (fundingSources.isNotEmpty())
                fundingSources.joinToString(" + ") { it.label }
            else legAccounts.joinToString(" → ") { accountNames[it] ?: it }.ifEmpty { "—" }
            add(ActivitySortRow(
                date = event.date,
                item = ActivityItem(
                    id = event.id,
                    dateLabel = formatCanonicalProductDate(event.date),
                    kind = eventActivityKind(event.kind),
                    title = event.category ?: event.note.ifBlank { eventKindLabel(event.kind) },
                    subtitle = event.note.ifBlank { eventKindLabel(event.kind) },
                    amount = eventDisplayAmount(event),
                    accountLabel = displayedAccounts,
                    category = event.category,
                    subcategory = event.subcategory,
                    note = event.note,
                    rawDate = event.date,
                    accountId = event.accountId,
                    fromAccountId = event.fromAccountId,
                    toAccountId = event.toAccountId,
                    cardId = event.cardId,
                    cardLabel = event.cardId?.let(cardLabels::get),
                    canonicalKind = event.kind,
                    canonicalSourceOrdinal = index,
                    typeLabel = activityTypeLabel(event.kind),
                    legAccountIds = legAccounts.toSet(),
                    hasCreditLedgerLeg = event.legs.any { it.accountId == "credit-card" },
                    fundingSources = fundingSources,
                    splitParts = if (event.kind == "split") event.parts.map { part ->
                        ActivitySplitPart(
                            label = part.label,
                            category = part.category,
                            subcategory = part.subcategory,
                            amount = part.amount,
                        )
                    } else emptyList(),
                ),
            ))
        }
    }
    // Web TransactionsPage sorts by date, then canonical row ID. Its stable
    // Array.sort retains original seed-before-event source order when both
    // keys collide. createdAt/updatedAt belong to other projections (such
    // as card activity) and must not reorder this transaction ledger.
    // Web TransactionsPage ties use id.localeCompare(...), NOT Kotlin's
    // Unicode String.compareTo: mixed-case imported IDs otherwise reorder.
    // Array.sort is stable, preserving original source order for equal keys.
    val idOrder = greekActivityLabelOrder()
    return rows.sortedWith(
        compareByDescending<ActivitySortRow> { it.date }
            .thenComparator { left, right -> idOrder.compare(right.item.id, left.item.id) },
    ).map(ActivitySortRow::item)
}
private fun eventActivityKind(kind: String): ActivityKind = when (kind) {
    "income", "refund", "repayment" -> ActivityKind.INCOME
    "transfer", "withdrawal", "saving_cash_offset", "reconciliation", "lending_writeoff" -> ActivityKind.TRANSFER
    "card_payment" -> ActivityKind.CARD_PAYMENT
    else -> ActivityKind.EXPENSE
}

private fun eventDisplayAmount(event: CanonicalEvent): Double = when (event.kind) {
    "expense", "card_purchase", "split", "lending", "card_payment", "lending_writeoff", "loan_payment" -> -event.amount
    else -> event.amount
}

/** Web TransactionsPage legacy accountIds is [accountId, from, to].filter(Boolean).
 * Retain the original order and repeated IDs; neither a route inference nor a
 * distinct set is equivalent when all three optional fields are populated.
 */
private fun legacyActivityAccountPath(
    accountId: String?,
    fromAccountId: String?,
    toAccountId: String?,
    names: Map<String, String>,
): String = listOfNotNull(accountId, fromAccountId, toAccountId)
    .filter(String::isNotEmpty)
    .joinToString(" → ") { names[it] ?: it }
    .ifEmpty { "—" }

private fun legacyTypeLabel(type: String): String = when (type) {
    "income" -> "Έσοδο"
    "expense" -> "Έξοδο"
    "transfer" -> "Μεταφορά"
    "adjustment" -> "Προσαρμογή"
    else -> type
}

private fun eventKindLabel(kind: String): String = when (kind) {
    "expense" -> "Έξοδο"
    "income" -> "Έσοδο"
    "transfer" -> "Μεταφορά"
    "saving_cash_offset" -> "Αποταμίευση"
    "withdrawal" -> "Ανάληψη"
    "refund" -> "Επιστροφή"
    "lending" -> "Δανεισμός"
    "repayment" -> "Αποπληρωμή"
    "lending_writeoff" -> "Διαγραφή απαίτησης"
    "card_purchase" -> "Αγορά με κάρτα"
    "card_payment" -> "Πληρωμή κάρτας"
    "loan_payment" -> "Πληρωμή δανείου"
    "reconciliation" -> "Συμφωνία υπολοίπου"
    "split" -> "Μοίρασμα"
    else -> kind
}

