package app.myfinhub.android.feature.quickentry

import app.myfinhub.android.core.data.CanonicalPurchaseFundingDraft
import app.myfinhub.android.core.data.MAX_SAFE_CANONICAL_CENTS

data class QuickEntryFundingRow(
    val id: String,
    val sourceKey: String = "",
    val amountText: String = "",
) {
    internal val sourceKind: String get() = sourceKey.substringBefore(':', "")
    internal val sourceId: String get() = sourceKey.substringAfter(':', "")
}

internal val QuickEntryUiState.multiFunding get() = fundingRows.isNotEmpty()
internal val QuickEntryUiState.canUseMultiFunding get() =
    kind == QuickEntryKind.EXPENSE && !isGroupedExpense && recurringId.isBlank() && !receiptDraft &&
        !bankAlertDraft && !debitExpenseRequiresAccountChoice

/** Namespaced keys preserve distinct card/account IDs without changing their canonical identity. */
internal fun QuickEntryUiState.fundingChoices(): List<Pair<String, String>> {
    val options = accounts.filter { account ->
        account.kind != "credit" && account.id != "credit-card" && account.id.isNotBlank() &&
            account.id == account.id.trim() && accounts.count { it.id == account.id } == 1
    }.map { "account:${it.id}" to it.label } +
        creditCards.filter { card ->
            card.id.isNotBlank() && card.id == card.id.trim() && creditCards.count { it.id == card.id } == 1
        }.map { "credit:${it.id}" to it.label.let { label ->
            if (label.startsWith("Πιστωτική")) label else "Πιστωτική · $label"
        } }
    val counts = options.groupingBy { it.second.trim().lowercase(java.util.Locale.ROOT) }.eachCount()
    val suffixCounts = options.groupingBy { it.first.takeLast(8) }.eachCount()
    return options.map { (key, label) ->
        val suffix = key.takeLast(8).takeIf { suffixCounts[it] == 1 } ?: key
        key to if (label.isBlank() || counts[label.trim().lowercase(java.util.Locale.ROOT)] != 1)
            "${label.ifBlank { "Πηγή πληρωμής" }} · $suffix" else label
    }
}

internal fun QuickEntryUiState.withFundingRows(rows: List<QuickEntryFundingRow>) = copy(
    fundingRows = rows, dirty = true, validationMessage = null, savedSummary = null,
    persisted = false, pendingSync = false,
)

internal fun QuickEntryUiState.fundingAllocatedCents(): Long? {
    var total = 0L
    for (row in fundingRows) {
        val cents = row.amountText.toCurrencyCentsOrNull()?.takeIf { it in 1L..MAX_SAFE_CANONICAL_CENTS }
            ?: return null
        if (total > MAX_SAFE_CANONICAL_CENTS - cents) return null
        total += cents
    }
    return total
}

internal fun QuickEntryUiState.fundingProblem(): String? {
    if (!multiFunding) return null
    if (!canUseMultiFunding || fundingRows.size !in 2..12 ||
        fundingRows.map { it.id }.distinct().size != fundingRows.size) {
        return "Οι πολλαπλές πηγές επιτρέπονται μόνο σε απλή αγορά με 2 έως 12 πηγές."
    }
    val choices = fundingChoices().map { it.first }.toSet()
    if (fundingRows.any { it.sourceKey !in choices }) return "Διάλεξε διαθέσιμη πηγή για κάθε ποσό."
    if (fundingRows.map { it.sourceKey }.distinct().size != fundingRows.size) return "Οι πηγές πληρωμής πρέπει να είναι διαφορετικές."
    if (fundingRows.count { it.sourceKind == "credit" } > 1 ||
        fundingRows.none { it.sourceKind == "account" }) return "Επίλεξε τουλάχιστον έναν λογαριασμό και έως μία πιστωτική."
    val sum = fundingAllocatedCents() ?: return "Συμπλήρωσε θετικό ακριβές ποσό σε κάθε πηγή."
    if (amountText.toCurrencyCentsOrNull() != sum) return "Οι πηγές πρέπει να ισούνται ακριβώς με το συνολικό ποσό."
    return null
}

internal fun QuickEntryUiState.canonicalFundingDrafts(): List<CanonicalPurchaseFundingDraft> {
    if (!multiFunding) return emptyList()
    require(fundingProblem() == null) { "Μη έγκυρες πηγές πληρωμής." }
    return fundingRows.map { row ->
        CanonicalPurchaseFundingDraft(row.sourceKind, row.sourceId,
            requireNotNull(row.amountText.toCurrencyCentsOrNull()) / 100.0)
    }
}
