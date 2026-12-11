package app.myfinhub.android.core.data

/** Separate normalized parent/child index used by subcategory budget allowance lookups.
 * Both parent and child views come from the same signed posting allocations. */
fun CanonicalFinanceDocument.canonicalSubcategoryBudgetSpending(
    month: String,
    asOf: String? = null,
): Map<String, Double> {
    val totals = linkedMapOf<String, Long>()
    expenseAllocationsForMonth(month, asOf).forEach { row ->
        val sub = row.subcategory ?: return@forEach
        val key = webBudgetCategoryKey(row.category) + "\u001f" + webBudgetCategoryKey(sub)
        totals[key] = Math.addExact(totals[key] ?: 0L, row.cents)
    }
    return totals.mapValues { (_, cents) -> centsToMoney(cents) }
}
