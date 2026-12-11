package app.myfinhub.android.core.data

import java.text.Collator
import java.util.Locale
import kotlinx.serialization.json.JsonObject

/** Web reports.ts reportExpenseCounterparties: gross positive expense allocations. */
data class CanonicalExpenseCounterparty(
    val title: String,
    val category: String,
    val amount: Double,
    val share: Double?,
    val count: Int,
    val lastDate: String,
)

fun CanonicalFinanceDocument.canonicalReportExpenseCounterparties(
    month: String,
    asOf: String? = null,
    limit: Int = 5,
): List<CanonicalExpenseCounterparty> {
    data class GroupKey(val explicit: Boolean, val identity: String, val category: String)
    data class Acc(
        val title: String,
        val category: String,
        var cents: Long = 0,
        val sources: MutableSet<Pair<String, String>> = linkedSetOf(),
        var lastDate: String,
    )
    val grouped = linkedMapOf<GroupKey, Acc>()
    val locale = Locale.forLanguageTag("el-GR")
    val directory = state.array("counterparties").filterIsInstance<JsonObject>()
        .mapNotNull { row ->
            val id = row.string("id") ?: return@mapNotNull null
            val name = row.string("displayName") ?: return@mapNotNull null
            id to name
        }.toMap()
    expenseAllocationsForMonth(month, asOf).forEach { row ->
        // Gross ranking only; signed refunds stay in net category and budget views.
        if (row.cents <= 0L) return@forEach
        val path = row.categoryPath()
        val explicitId = row.counterpartyId?.takeIf(String::isNotEmpty)
        val title = explicitId?.let(directory::get)?.takeIf(String::isNotEmpty)
            ?: row.note.lineSequence().map(String::trim).firstOrNull(String::isNotEmpty)
            ?: row.subcategory
            ?: row.category.takeUnless { it == "Άλλο" || it == "expense" }
            ?: "Έξοδο"
        val key = GroupKey(explicitId != null, explicitId ?: title.lowercase(locale), webBudgetCategoryKey(path))
        val current = grouped.getOrPut(key) { Acc(title, path, lastDate = row.date) }
        current.cents = Math.addExact(current.cents, row.cents)
        current.sources += row.sourceKind to row.sourceId
        if (row.date > current.lastDate) current.lastDate = row.date
    }
    val collator = Collator.getInstance(locale)
    val rows = grouped.values.sortedWith(
        compareByDescending<Acc> { it.cents }.thenByDescending { it.lastDate }
            .thenComparator { a, b -> collator.compare(a.title, b.title) },
    )
    val gross = rows.sumOf { it.cents }
    return rows.take(limit.coerceAtLeast(0)).map {
        CanonicalExpenseCounterparty(
            title = it.title, category = it.category, amount = centsToMoney(it.cents),
            share = if (gross > 0) it.cents.toDouble() / gross else null,
            count = it.sources.size, lastDate = it.lastDate,
        )
    }
}
