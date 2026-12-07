package app.myfinhub.android.core.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Preserve physical identities and original JSON; a tombstone is not a parent rewrite. */
internal fun CanonicalFinanceDocument.legacyAllocationRows(
    includeDeleted: Boolean = false,
): List<JsonObject> {
    val deleted = deletedTransactionIds()
    val overrides = state.obj("overrides")
    val seeded = seed.array("transactions").filterIsInstance<JsonObject>().mapNotNull { row ->
        val id = row.string("id") ?: return@mapNotNull null
        if (!includeDeleted && id in deleted) null else (overrides[id] as? JsonObject) ?: row
    }
    return seeded + state.array("customTransactions").filterIsInstance<JsonObject>()
}

internal fun JsonObject.strictAllocationCents(): Long? =
    (get("amount") as? JsonPrimitive)?.takeUnless { it.isString }
        ?.let { number("amount") }?.let(::exactCanonicalMoneyCentsOrNull)

private val allocationKinds = setOf("expense", "income", "refund", "saving", "transfer", "reconciliation")

/** Strict confirmed allocation validation without rounding, guessing or dropping malformed parts. */
internal fun validatedLegacyAllocationParts(
    parent: JsonObject,
    decision: JsonObject,
): List<JsonObject>? {
    val parentCents = parent.strictAllocationCents()?.let { kotlin.math.abs(it) }
        ?.takeIf { it > 0L } ?: return null
    val rawParts = decision["parts"] as? JsonArray ?: return null
    if (rawParts.size < 2) return null
    val parts = rawParts.filterIsInstance<JsonObject>()
    if (parts.size != rawParts.size) return null
    val ids = parts.map { it.string("id")?.takeIf(String::isNotBlank) ?: return null }
    if (ids.toSet().size != ids.size) return null
    var total = 0L
    for (part in parts) {
        if ("kind" in part && part.string("kind") !in allocationKinds) return null
        val cents = part.strictAllocationCents()?.takeIf { it > 0 } ?: return null
        // Every valid part and their sum must fit the exact parent amount.
        if (cents > parentCents - total) return null
        total += cents
    }
    return parts.takeIf { total == parentCents }
}

internal fun CanonicalFinanceDocument.hasRecurringAllocationAccount(id: String?): Boolean =
    id != null && id != CREDIT_ACCOUNT_ID &&
        canonicalAccounts().singleOrNull { it.id == id }?.let { it.kind != "credit" } == true

/**
 * Reject changed confirmed historical allocations that cannot be sent safely.
 * Untouched unlinked historical anomalies remain inspectable and unchanged.
 * The upstream database still owns cross-client and revision validation.
 */
internal fun CanonicalFinanceDocument.requireValidChangedLegacyAllocations(previous: CanonicalFinanceDocument) {
    val oldEvents = previous.state.array("events")
    val newEvents = state.array("events")
    if (newEvents != oldEvents) {
        val existing = oldEvents.filterIsInstance<JsonObject>().toSet()
        newEvents.filterIsInstance<JsonObject>().filter { it !in existing }.forEach { event ->
            require(!event.isUnsupportedGenericLoanSettlement()) { UNSUPPORTED_GENERIC_LOAN_SETTLEMENT_MESSAGE }
            require(event.array("parts").filterIsInstance<JsonObject>().none { "recurringId" in it }) {
                "Μη έγκυρη ιστορική σύνδεση παγίου."
            }
        }
    }
    if (listOf("overrides", "customTransactions", "reviewDecisions", "deleted").all {
            state[it] == previous.state[it]
        }) return
    val before = previous.legacyAllocationRows(includeDeleted = true).groupBy { it.string("id") }
    val after = legacyAllocationRows(includeDeleted = true).groupBy { it.string("id") }
    val oldReviews = previous.state.obj("reviewDecisions")
    val newReviews = state.obj("reviewDecisions")
    val activeIds = legacyAllocationRows().mapNotNull { it.string("id") }.toSet()
    val previouslyActive = previous.legacyAllocationRows().mapNotNull { it.string("id") }.toSet()
    val accountIds = canonicalAccounts().map { it.id }.toSet()
    val recurringIds = allCanonicalRecurringItems().groupingBy { it.id }.eachCount()
    val effective = effectiveLegacyTransactions().groupBy { it.id }
    val message = "Μη έγκυρη επιβεβαιωμένη ιστορική κατανομή."
    val linkMessage = "Μη έγκυρη ιστορική σύνδεση παγίου."
    for (id in (before.keys + after.keys + oldReviews.keys + newReviews.keys).filterNotNull()) {
        val changed = before[id] != after[id] || oldReviews[id] != newReviews[id] ||
            (id in activeIds && id !in previouslyActive)
        if (!changed) continue
        val review = reviewDecision(id)
        val split = review != null && review.string("status") == "confirmed" && review.string("semanticKind") == "split"
        val rows = after[id].orEmpty()
        if (split) {
            val parent = requireNotNull(rows.singleOrNull()) { message }
            val parts = requireNotNull(validatedLegacyAllocationParts(parent, requireNotNull(review))) { message }
            require(listOf("accountId", "fromAccountId", "toAccountId").all { field ->
                parent.string(field).isNullOrEmpty() || parent.string(field) in accountIds
            }) { message }
            if (id in activeIds) for (part in parts.filter { "recurringId" in it }) {
                val link = part["recurringId"] as? JsonPrimitive
                require(parent.string("type") == "expense" &&
                    (parent.strictAllocationCents() ?: 0L) > 0L &&
                    parent.string("recurringId").isNullOrEmpty() &&
                    hasRecurringAllocationAccount(parent.string("accountId")) &&
                    (part.string("kind") ?: "expense") == "expense" &&
                    link != null && link.isString && recurringIds[link.content] == 1) { linkMessage }
            }
        }
        if (id in activeIds && rows.any { !it.string("recurringId").isNullOrEmpty() }) {
            val parent = requireNotNull(rows.singleOrNull()) { linkMessage }
            val tx = requireNotNull(effective[id]?.singleOrNull()) { linkMessage }
            val link = parent["recurringId"] as? JsonPrimitive
            require(parent.string("type") == "expense" && effectiveLegacySemantics(tx).kind == "expense" &&
                (parent.strictAllocationCents() ?: 0L) > 0L &&
                hasRecurringAllocationAccount(parent.string("accountId")) &&
                link != null && link.isString && recurringIds[link.content] == 1) { linkMessage }
        }
    }
}
