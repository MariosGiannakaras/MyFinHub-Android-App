package app.myfinhub.android.core.data

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class CanonicalExpenseClass(val wire: String) {
    NEEDS("needs"), WANTS("wants"), UNCLASSIFIED("unclassified");
    companion object {
        internal fun fromWire(value: String?) = entries.firstOrNull { it.wire == value }
    }
}

data class CanonicalExpenseAnalysisRow(
    val classification: CanonicalExpenseClass, val amount: Double, val incomeRatio: Double?,
)

data class CanonicalClassifiedAllocation(
    val sourceId: String,
    val partId: String?,
    val partLabel: String?,
    val date: String,
    val category: String,
    val subcategory: String?,
    val note: String,
    val amount: Double,
    val classification: CanonicalExpenseClass,
    val explicit: CanonicalExpenseClass?,
    val editable: Boolean = false,
)

data class CanonicalExpenseCategoryChoice(
    val identityId: String,
    val label: String,
    val identity: JsonObject,
    val explicit: CanonicalExpenseClass?,
)

/** Captured review; no UI-generated raw document or posting mutation. */
sealed interface ExpenseAnalysisEditRequest {
    val choice: CanonicalExpenseClass?
    data class Category(
        val reviewed: CanonicalExpenseCategoryChoice,
        override val choice: CanonicalExpenseClass?,
    ) : ExpenseAnalysisEditRequest
    data class Allocation(
        val month: String,
        val asOf: String,
        val reviewed: CanonicalClassifiedAllocation,
        override val choice: CanonicalExpenseClass?,
    ) : ExpenseAnalysisEditRequest
}

data class CanonicalExpenseAnalysis(
    val rows: List<CanonicalExpenseAnalysisRow>,
    val allocations: List<CanonicalClassifiedAllocation>,
    val income: Double,
    val saving: Double,
    val savingRatio: Double?,
    val netExpense: Double,
    val categoryChoices: List<CanonicalExpenseCategoryChoice> = emptyList(),
    val month: String = "",
    val asOf: String = "",
    val editingSupported: Boolean = false,
)

/** Web v1.7.6 report-only needs/wants analysis. The ledger, identity catalog
 * and analytical preferences are never modified. Refunds require their own
 * directional attribution, and missing evidence never implies a preference. */
fun CanonicalFinanceDocument.canonicalExpenseAnalysis(month: String, asOf: String): CanonicalExpenseAnalysis? {
    return runCatching {
        val period = YearMonth.parse(month)
        val cutoff = LocalDate.parse(asOf)
        require(period.toString() == month && cutoff.toString() == asOf)
        val settings = settingsObject()
        val preferences = settings.obj("expenseAnalysis")
        val defaults = preferences.obj("categoryDefaults")
        val identities = settings.obj("categoryIdentities")
        val editingSupported = runCatching {
            validatedPreferences(settings["expenseAnalysis"], identities)
        }.isSuccess
        val categories = if (!editingSupported) emptyList() else identities.entries.mapNotNull { (id, raw) ->
            val record = raw as? JsonObject ?: return@mapNotNull null
            if (record.string("kind") != "expense" || record.string("id") != id ||
                id.isBlank() || id != id.trim() || id.length > 200) return@mapNotNull null
            val label = record.string("label")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val parent = record.string("parentId")?.let { (identities[it] as? JsonObject)?.string("label") }
            CanonicalExpenseCategoryChoice(id, listOfNotNull(parent,label).joinToString(" › "),
                record, CanonicalExpenseClass.fromWire(defaults.string(id)))
        }.sortedWith(compareBy<CanonicalExpenseCategoryChoice> { webBudgetCategoryKey(it.label) }.thenBy { it.identityId })
        data class Path(val parent: String?, val label: String)
        data class AllocationKey(val source: String, val part: String?)
        data class OverrideKey(val allocation: AllocationKey, val direction: String)
        val paths = mutableMapOf<Path, MutableSet<String>>()
        for (record in settings.obj("categoryIdentities").values.filterIsInstance<JsonObject>()) {
            if (record.string("kind") != "expense") continue
            val id = record.string("id")?.takeIf(String::isNotBlank) ?: continue
            val parent = record.string("parentId")?.takeIf(String::isNotEmpty)
            val parents: List<String?> = if (parent == null) listOf(null)
                else listOf(parent) + record.array("parentAliases").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val labels = listOfNotNull(record.string("label")) +
                record.array("aliases").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            for (p in parents) for (label in labels) {
                paths.getOrPut(Path(p, webBudgetCategoryKey(label))) { mutableSetOf() }.add(id)
            }
        }
        fun identity(parent: String?, label: String) =
            paths[Path(parent, webBudgetCategoryKey(label))]?.singleOrNull()
        fun default(id: String?) = id?.let { CanonicalExpenseClass.fromWire(defaults.string(it)) }
        val overrides = preferences.array("overrides").filterIsInstance<JsonObject>().mapNotNull { row ->
            val source = row.string("sourceId") ?: return@mapNotNull null
            val direction = row.string("direction")?.takeIf { it == "expense" || it == "refund" }
                ?: return@mapNotNull null
            OverrideKey(AllocationKey(source, row.string("partId")), direction) to
                CanonicalExpenseClass.fromWire(row.string("classification"))
        }.groupBy({ it.first }, { it.second })
        val actual = cutoff >= period.atDay(1)
        val allocations = if (actual) expenseAllocationsForMonth(month, asOf) else emptyList()
        fun CanonicalExpenseAllocation.key() = AllocationKey("$sourceKind:$sourceId", partId)
        val counts = allocations.groupingBy { it.key() }.eachCount()
        val legacyCounts = if (editingSupported) effectiveLegacyTransactions().groupingBy { it.id }.eachCount() else emptyMap()
        val eventCounts = if (editingSupported) state.array("events").filterIsInstance<JsonObject>()
            .mapNotNull { it.string("id") }.groupingBy { it }.eachCount() else emptyMap()
        val totals = CanonicalExpenseClass.entries.associateWith { 0L }.toMutableMap()
        val max = 9_007_199_254_740_991L
        fun checked(value: Long): Long {
            require(value in -max..max)
            return value
        }
        fun add(a: Long, b: Long) = checked(Math.addExact(a, b))
        val classified = allocations.map { row ->
            val key = row.key()
            val explicitRows = overrides[OverrideKey(key, if (row.cents < 0L) "refund" else "expense")]
            val unique = counts[key] == 1 && row.sourceId.isNotBlank() && row.partId?.isBlank() != true
            val explicit = if (unique) explicitRows?.singleOrNull() else null
            val classification = when {
                !unique || (explicitRows != null && explicit == null) -> CanonicalExpenseClass.UNCLASSIFIED
                explicit != null -> explicit
                row.cents < 0L -> CanonicalExpenseClass.UNCLASSIFIED
                else -> {
                    val parent = identity(null, row.category)
                    val child = if (parent != null && row.subcategory != null) identity(parent, row.subcategory) else null
                    default(child) ?: default(parent) ?: CanonicalExpenseClass.UNCLASSIFIED
                }
            }
            totals[classification] = add(totals.getValue(classification), row.cents)
            val physicalCount = if (row.sourceKind == "legacy") legacyCounts[row.sourceId] else eventCounts[row.sourceId]
            val editable = editingSupported && unique && physicalCount == 1 &&
                row.sourceId.length <= 200 && row.sourceId == row.sourceId.trim() &&
                (row.partId == null || (row.partId.length <= 200 && row.partId == row.partId.trim()))
            CanonicalClassifiedAllocation(key.source, row.partId, row.partLabel, row.date,
                row.category, row.subcategory, row.note, centsToMoney(row.cents), classification, explicit, editable)
        }
        val flow = if (actual) monthlyFlow(month, asOf) else null
        val income = checked(moneyToCents(flow?.income ?: 0.0))
        val saving = checked(moneyToCents(flow?.saving ?: 0.0))
        fun ratio(cents: Long) = if (income > 0) cents.toDouble() / income.toDouble() else null
        CanonicalExpenseAnalysis(CanonicalExpenseClass.entries.map { classification ->
            val value = totals.getValue(classification)
            CanonicalExpenseAnalysisRow(classification, centsToMoney(value), ratio(value))
        }, classified, centsToMoney(income), centsToMoney(saving), ratio(saving),
            centsToMoney(totals.values.fold(0L, ::add)), categories, month, asOf, editingSupported)
    }.getOrNull()
}
