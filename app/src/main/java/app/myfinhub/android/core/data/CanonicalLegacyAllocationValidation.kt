package app.myfinhub.android.core.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Preserve physical identities and original JSON; a tombstone is not a parent rewrite. */
internal fun CanonicalFinanceDocument.legacyAllocationRows(
    includeDeleted: Boolean = false,
): List<JsonObject> = legacyAllocationEntries(includeDeleted).map { it.second }

// Key a seed override by its original identity, not a possibly damaged payload ID.
private fun CanonicalFinanceDocument.legacyAllocationEntries(
    includeDeleted: Boolean = false,
): List<Pair<String, JsonObject>> {
    val deleted = deletedTransactionIds()
    val overrides = state.obj("overrides")
    val seeded = seed.array("transactions").filterIsInstance<JsonObject>().mapNotNull { row ->
        val id = row.string("id") ?: return@mapNotNull null
        if (!includeDeleted && id in deleted) null else id to ((overrides[id] as? JsonObject) ?: row)
    }
    return seeded + state.array("customTransactions").filterIsInstance<JsonObject>()
        .mapNotNull { row -> row.string("id")?.let { it to row } }
}

private fun JsonObject.hasExplicitRecurringLink(): Boolean = when (val link = this["recurringId"]) {
    null, JsonNull -> false
    is JsonPrimitive -> !link.isString || link.content.isNotEmpty()
    else -> true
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
 * Match the accepted Web #701 mutable-save guard: validate changed confirmed
 * allocations and every active historical recurring link, even when only an
 * unrelated event, account or recurring definition changes. Untouched unlinked
 * historical anomalies and tombstoned seed evidence remain readable. Trusted
 * history navigation/read-only backup inspection are not mutable saves.
 * The upstream database still owns cross-client and revision validation.
 */
internal fun CanonicalFinanceDocument.requireValidChangedLegacyAllocations(previous: CanonicalFinanceDocument) {
    val oldEvents = previous.state.array("events")
    val newEvents = state.array("events")
    requireUnchangedUnsupportedCanonicalEvents(oldEvents, newEvents)
    requireUnchangedLoanLiabilityEvidence(previous)
    requireUnchangedExpandedFinanceMetadata(previous)
    val linkMessage = "Μη έγκυρη ιστορική σύνδεση παγίου."
    val events = newEvents.filterIsInstance<JsonObject>()
    require(events.none { event ->
        event.array("parts").filterIsInstance<JsonObject>().any { "recurringId" in it }
    }) { linkMessage }
    if (newEvents != oldEvents) {
        val existing = oldEvents.filterIsInstance<JsonObject>().toSet()
        events.filter { it !in existing }.forEach { event ->
            require(!event.isUnsupportedGenericLoanSettlement()) { UNSUPPORTED_GENERIC_LOAN_SETTLEMENT_MESSAGE }
        }
    }
    val before = previous.legacyAllocationEntries(includeDeleted = true).groupBy({ it.first }, { it.second })
    val after = legacyAllocationEntries(includeDeleted = true).groupBy({ it.first }, { it.second })
    val oldReviews = previous.state.obj("reviewDecisions")
    val newReviews = state.obj("reviewDecisions")
    val activeIds = legacyAllocationEntries().map { it.first }.toSet()
    val previouslyActive = previous.legacyAllocationEntries().map { it.first }.toSet()
    val accountIds by lazy { canonicalAccounts().map { it.id }.toSet() + CREDIT_ACCOUNT_ID }
    val recurringIds by lazy { allCanonicalRecurringItems().groupingBy { it.id }.eachCount() }
    val effective by lazy { effectiveLegacyTransactions().groupBy { it.id } }
    val message = "Μη έγκυρη επιβεβαιωμένη ιστορική κατανομή."
    for (id in before.keys + after.keys + oldReviews.keys + newReviews.keys) {
        val changed = before[id] != after[id] || oldReviews[id] != newReviews[id] ||
            (id in activeIds && id !in previouslyActive)
        val review = reviewDecision(id)
        val split = review != null && review.string("status") == "confirmed" && review.string("semanticKind") == "split"
        val rows = after[id].orEmpty()
        val active = id in activeIds
        val linkedSplit = active && split && review?.array("parts")
            ?.filterIsInstance<JsonObject>()?.any { "recurringId" in it } == true
        if (split && (changed || linkedSplit)) {
            val parent = requireNotNull(rows.singleOrNull()?.takeIf { it.string("id") == id }) { message }
            val parts = requireNotNull(validatedLegacyAllocationParts(parent, requireNotNull(review))) { message }
            require(listOf("accountId", "fromAccountId", "toAccountId").all { field ->
                parent.string(field).isNullOrEmpty() || parent.string(field) in accountIds
            }) { message }
            if (active) for (part in parts.filter { "recurringId" in it }) {
                val link = part["recurringId"] as? JsonPrimitive
                require(parent.string("type") == "expense" &&
                    (parent.strictAllocationCents() ?: 0L) > 0L &&
                    !parent.hasExplicitRecurringLink() &&
                    hasRecurringAllocationAccount(parent.string("accountId")) &&
                    (part.string("kind") ?: "expense") == "expense" &&
                    link != null && link.isString && recurringIds[link.content] == 1) { linkMessage }
            }
        }
        if (active && rows.any { it.hasExplicitRecurringLink() }) {
            val parent = requireNotNull(rows.singleOrNull()?.takeIf { it.string("id") == id }) { linkMessage }
            val tx = requireNotNull(effective[id]?.singleOrNull()) { linkMessage }
            val link = parent["recurringId"] as? JsonPrimitive
            require(parent.string("type") == "expense" && effectiveLegacySemantics(tx).kind == "expense" &&
                (parent.strictAllocationCents() ?: 0L) > 0L &&
                hasRecurringAllocationAccount(parent.string("accountId")) &&
                link != null && link.isString && recurringIds[link.content] == 1) { linkMessage }
        }
    }
}
