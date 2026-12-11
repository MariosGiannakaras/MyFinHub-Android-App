package app.myfinhub.android.core.data

import java.text.Collator
import java.time.LocalDate
import java.util.Locale
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One payment per historical parent and recurring identity; never a new ledger event. */
internal data class CanonicalAttributedRecurringPayment(
    val id: String,
    val date: LocalDate,
    val createdAt: String,
    val amount: Double?,
    val legacyTransactionId: String? = null,
    val hasCycleMetadata: Boolean = false,
    val cycleDueDate: LocalDate? = null,
    val cycleSettled: Boolean? = null,
) {
    val effectiveCycleDate: LocalDate? get() = if (hasCycleMetadata) cycleDueDate else date
    val settlesCycle: Boolean get() = if (hasCycleMetadata) cycleSettled == true else true
    val invalidCycle: Boolean get() = hasCycleMetadata && (cycleDueDate == null || cycleSettled == null)
}

internal fun CanonicalFinanceDocument.canonicalAttributedRecurringPayments(
    recurringId: String,
    asOf: LocalDate? = null,
): List<CanonicalAttributedRecurringPayment> {
    fun paymentDate(row: JsonObject): LocalDate? =
        row.string("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?.takeIf { asOf == null || !it.isAfter(asOf) }
    fun JsonObject.hasLink(): Boolean =
        (get("recurringId") as? JsonPrimitive)?.let { it.isString && it.content == recurringId } == true

    val events = state.array("events").filterIsInstance<JsonObject>()
        .mapNotNull { event ->
            if (event.string("kind") != "expense" || !event.hasLink()) return@mapNotNull null
            val date = paymentDate(event) ?: return@mapNotNull null
            val cycle = event["recurringCycle"] as? JsonObject
            val due = (cycle?.get("dueDate") as? JsonPrimitive)?.takeIf { it.isString }
                ?.content?.let(::strictRecurringDate)
            val settled = (cycle?.get("settled") as? JsonPrimitive)?.takeUnless { it.isString }
                ?.content?.let { when (it) { "true" -> true; "false" -> false; else -> null } }
            CanonicalAttributedRecurringPayment(event.string("id").orEmpty(), date,
                event.string("createdAt").orEmpty(), event.number("amount"),
                hasCycleMetadata = "recurringCycle" in event, cycleDueDate = due, cycleSettled = settled)
        }
    val historical = if (allCanonicalRecurringItems().count { it.id == recurringId } == 1) {
        val rawById = legacyAllocationRows().groupBy { it.string("id") }
        val physicalCounts = legacyAllocationRows(includeDeleted = true).groupingBy { it.string("id") }.eachCount()
        val eligibleIds = rawById.filter { (id, rows) ->
            val row = rows.singleOrNull()
            row != null && physicalCounts[id] == 1 && (row.hasLink() ||
                (id != null && reviewDecision(id)?.array("parts")
                    ?.filterIsInstance<JsonObject>()?.any { it.hasLink() } == true))
        }.keys
        val occurrences = if (eligibleIds.isEmpty()) emptyMap()
            else effectiveLegacyTransactions().filter { it.id in eligibleIds }.groupBy { it.id }
        val accounts = canonicalAccounts().groupBy { it.id }
        occurrences.values.mapNotNull { records ->
            val tx = records.singleOrNull() ?: return@mapNotNull null
            val raw = rawById[tx.id]?.singleOrNull() ?: return@mapNotNull null
            val accountId = tx.accountId ?: return@mapNotNull null
            if (tx.type != "expense" || accountId == CREDIT_ACCOUNT_ID ||
                accounts[accountId]?.singleOrNull()?.let { it.kind != "credit" } != true) return@mapNotNull null
            val date = paymentDate(raw) ?: return@mapNotNull null
            val parentCents = raw.strictAllocationCents()?.takeIf { it > 0 } ?: return@mapNotNull null
            val semantic = effectiveLegacySemantics(tx)
            val cents = when {
                semantic.kind == "expense" && raw.hasLink() -> parentCents
                semantic.kind == "split" && tx.recurringId.isNullOrEmpty() -> {
                    val decision = reviewDecision(tx.id) ?: return@mapNotNull null
                    val parts = validatedLegacyAllocationParts(raw, decision) ?: return@mapNotNull null
                    parts.filter { (it.string("kind") ?: "expense") == "expense" && it.hasLink() }
                        .sumOf { requireNotNull(it.strictAllocationCents()) }
                }
                else -> 0L
            }
            if (cents <= 0) return@mapNotNull null
            CanonicalAttributedRecurringPayment("legacy:${tx.id}", date, "${date}T00:00:00Z",
                centsToMoney(cents), legacyTransactionId = tx.id)
        }
    } else emptyList()
    val collator = Collator.getInstance(Locale.US)
    return (events + historical).sortedWith(
        compareByDescending<CanonicalAttributedRecurringPayment> { it.date }
            .thenByDescending { it.createdAt }
            .thenComparator { a, b -> collator.compare(a.id, b.id) }
    )
}
