package app.myfinhub.android.core.data

import kotlin.math.max

/**
 * Read-only date-range analytics using the same legacy/review/event semantics as monthlyFlow and
 * categoryTotals. Inclusive ISO date bounds keep equivalent-period Insights comparisons honest.
 */
fun CanonicalFinanceDocument.flowBetween(
    startInclusive: String,
    endInclusive: String,
): CanonicalMonthlyFlow {
    if (endInclusive < startInclusive) return CanonicalMonthlyFlow(0.0, 0.0, 0.0, 0.0)

    var aggregate = FlowImpact()
    effectiveLegacyTransactions()
        .filter { it.date in startInclusive..endInclusive }
        .forEach { aggregate += legacyFlowImpact(it) }
    canonicalEvents()
        .filter { it.date in startInclusive..endInclusive }
        .forEach { aggregate += eventFlowImpact(it) }

    return CanonicalMonthlyFlow(
        income = aggregate.income,
        expense = max(0.0, aggregate.expense),
        saving = aggregate.saving,
        refunds = aggregate.refund,
        // Match Web domain.ts monthlyFlow: net uses raw expense, not the
        // non-negative expense displayed by Insights.
        net = aggregate.income - aggregate.expense,
    )
}

/** Exact signed expense contribution: refunds reduce the category total; IDs open full detail. */
data class CategoryContribution(
    val transactionId: String,
    val category: String,
    val amount: Double,
    /** Physical effectiveLegacyTransactions/canonicalEvents row, not a globally unique ID. */
    val sourceKind: String = "",
    val sourceOrdinal: Int = -1,
)

fun CanonicalFinanceDocument.categoryTotalsBetween(
    startInclusive: String,
    endInclusive: String,
): Map<String, Double> = positiveExpenseTotals(expenseAllocationsBetween(startInclusive, endInclusive)) { it.category }

fun CanonicalFinanceDocument.categoryContributionsBetween(
    startInclusive: String,
    endInclusive: String,
): List<CategoryContribution> = expenseAllocationsBetween(startInclusive, endInclusive).map {
    CategoryContribution(it.sourceId, it.category, centsToMoney(it.cents), it.sourceKind, it.sourceOrdinal)
}
