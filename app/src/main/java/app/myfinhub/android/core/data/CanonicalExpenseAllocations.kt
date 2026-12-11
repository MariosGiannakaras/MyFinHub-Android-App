package app.myfinhub.android.core.data

import java.time.YearMonth
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Web #701 expenseAllocations: one signed cent allocation per actual spending component.
 * Preserve physical source ordinal for Activity (an imported ID need not be unique).
 * No write or category migration occurs in this projection. */
internal data class CanonicalExpenseAllocation(
    val sourceKind: String,
    val sourceOrdinal: Int,
    val sourceId: String,
    val date: String,
    val note: String,
    val counterpartyId: String?,
    val category: String,
    val subcategory: String?,
    val cents: Long,
    /** Stable wire split identity; null for an unsplit source. */
    val partId: String? = null,
    val partLabel: String? = null,
)

internal fun CanonicalFinanceDocument.expenseAllocationsForMonth(
    month: String,
    asOf: String? = null,
): List<CanonicalExpenseAllocation> {
    val end = if (asOf != null && month == asOf.take(7)) asOf
        else YearMonth.parse(month).atEndOfMonth().toString()
    return expenseAllocationsBetween("$month-01", end)
}

internal fun CanonicalFinanceDocument.expenseAllocationsBetween(
    start: String,
    end: String,
): List<CanonicalExpenseAllocation> {
    if (end < start) return emptyList()
    val identities = settingsObject().obj("categoryIdentities").values
        .filterIsInstance<JsonObject>().filter { it.string("kind") == "expense" }
    // Build the normalized alias lookup once per allocation pass, rather than
    // normalizing every identity again for every historical transaction.
    // Keep distinct physical records: ambiguity must still fail closed.
    val parents = mutableMapOf<String, MutableList<JsonObject>>()
    val children = mutableMapOf<Pair<String, String>, MutableList<JsonObject>>()
    for (record in identities) {
        val labels = (listOfNotNull(record.string("label")) + record.array("aliases").mapNotNull {
            (it as? JsonPrimitive)?.contentOrNull
        }).map(::webBudgetCategoryKey).distinct()
        val parentId = record.string("parentId")
        val historicalParents = (listOfNotNull(parentId) + record.array("parentAliases").mapNotNull {
            (it as? JsonPrimitive)?.contentOrNull
        }).distinct()
        for (label in labels) {
            if (parentId.isNullOrEmpty()) parents.getOrPut(label) { mutableListOf() }.add(record)
            for (id in historicalParents) {
                children.getOrPut(id to label) { mutableListOf() }.add(record)
            }
        }
    }

    val rows = mutableListOf<CanonicalExpenseAllocation>()
    fun add(origin: String, ordinal: Int, id: String, date: String, note: String, counterpartyId: String?,
            category: String?, subcategory: String?, amount: Double, part: CanonicalSplitPart? = null) {
        val cents = runCatching { moneyToCents(amount) }.getOrNull()?.takeUnless { it == 0L } ?: return
        var cat = category.orEmpty().trim().ifEmpty { "Άλλο" }
        var sub = subcategory?.trim()?.takeIf(String::isNotEmpty)
        // Resolve only durable unambiguous aliases; a moved child retains the historical
        // parent (through parentAliases), rather than moving the posting to its new parent.
        val parent = parents[webBudgetCategoryKey(cat)]?.singleOrNull()
        if (parent != null) {
            cat = parent.string("label") ?: cat
            val subLabel = sub
            val parentId = parent.string("id")
            if (subLabel != null && parentId != null) {
                val child = children[parentId to webBudgetCategoryKey(subLabel)]?.singleOrNull()
                sub = child?.string("label") ?: sub
            }
        }
        rows += CanonicalExpenseAllocation(origin, ordinal, id, date, note, counterpartyId, cat, sub, cents,
            part?.id, part?.label)
    }

    effectiveLegacyTransactions().forEachIndexed { index, tx ->
        if (tx.date !in start..end) return@forEachIndexed
        val semantic = effectiveLegacySemantics(tx)
        if (semantic.kind == "split") {
            semantic.parts.forEach { part ->
                val amount = when (part.kind ?: "expense") {
                    "expense" -> part.amount
                    "refund" -> -part.amount
                    else -> return@forEach
                }
                add("legacy", index, tx.id, tx.date, tx.note, tx.counterpartyId, part.category, part.subcategory, amount, part)
            }
        } else {
            add("legacy", index, tx.id, tx.date, tx.note, tx.counterpartyId, semantic.category, semantic.subcategory,
                legacyFlowImpact(tx).expense)
        }
    }
    canonicalEvents().forEachIndexed { index, event ->
        if (event.date !in start..end) return@forEachIndexed
        if (event.kind == "split") {
            // Modern splits are expense-only in the common ledger contract, even if a
            // historic part has a stray kind field. Only actual split events use parts.
            event.parts.forEach { part ->
                add("event", index, event.id, event.date, event.note, event.counterpartyId,
                    part.category, part.subcategory, part.amount, part)
            }
        } else {
            add("event", index, event.id, event.date, event.note, event.counterpartyId,
                event.category, event.subcategory, eventFlowImpact(event).expense)
        }
    }
    return rows
}

/** Group by Web categoryKey and keep the last displayed label, with signed cent math. */
internal fun signedExpenseTotals(
    rows: List<CanonicalExpenseAllocation>,
    label: (CanonicalExpenseAllocation) -> String?,
): Map<String, Double> {
    val totals = linkedMapOf<String, Pair<String, Long>>()
    rows.forEach { row ->
        val name = label(row) ?: return@forEach
        val key = webBudgetCategoryKey(name)
        totals[key] = name to Math.addExact(totals[key]?.second ?: 0L, row.cents)
    }
    return totals.values.associate { (name, cents) -> name to centsToMoney(cents) }
}

internal fun positiveExpenseTotals(
    rows: List<CanonicalExpenseAllocation>,
    label: (CanonicalExpenseAllocation) -> String?,
): Map<String, Double> = signedExpenseTotals(rows, label).filterValues { it > 0.005 }
    .toList().sortedByDescending { it.second }.toMap()

internal fun CanonicalExpenseAllocation.categoryPath(): String =
    subcategory?.let { "$category › $it" } ?: category
