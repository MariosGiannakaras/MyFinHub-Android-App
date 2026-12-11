package app.myfinhub.android.core.data

import java.time.YearMonth

/** Web reports.ts subcategoryTotals and categoryMomentum, entirely read-only. */
data class CanonicalReportCategoryValue(val name: String, val value: Double)

data class CanonicalReportCategoryMomentum(
    val name: String,
    val value: Double,
    val previous: Double,
    val change: Double?,
)

/**
 * Web groups "category › subcategory" and accounts for both expense and
 * refund impact. Split parts are counted individually and never re-added
 * through the parent event. Internal transfers and savings have no expense.
 */
fun CanonicalFinanceDocument.canonicalReportSubcategoryTotals(
    month: String,
    asOf: String? = null,
): List<CanonicalReportCategoryValue> {
    return positiveExpenseTotals(expenseAllocationsForMonth(month, asOf)) { it.categoryPath() }
        .map { (name, amount) -> CanonicalReportCategoryValue(name, amount) }
}

fun CanonicalFinanceDocument.canonicalReportCategoryMomentum(
    month: String,
    limit: Int = 10,
    asOf: String? = null,
): List<CanonicalReportCategoryMomentum> {
    val previousMonth=YearMonth.parse(month).minusMonths(1).toString()
    val previous=canonicalReportSubcategoryTotals(previousMonth)
        .associate { it.name to it.value }
    val current = canonicalReportSubcategoryTotals(month,asOf)
    // Web reports.ts uses JS Array.slice(0, limit); negative limits retain all
    // but the last N rows rather than producing an empty list.
    val endIndex = if (limit >= 0) limit.coerceAtMost(current.size)
        else (current.size.toLong() + limit.toLong()).coerceAtLeast(0L).toInt()
    return current.take(endIndex).map { row ->
            val previousValue=previous[row.name] ?: 0.0
            val change=when {
                previousValue == 0.0 && row.value == 0.0 -> 0.0
                previousValue == 0.0 -> null
                else -> (row.value-previousValue)/kotlin.math.abs(previousValue)
            }
            CanonicalReportCategoryMomentum(row.name,row.value,previousValue,change)
        }
}
