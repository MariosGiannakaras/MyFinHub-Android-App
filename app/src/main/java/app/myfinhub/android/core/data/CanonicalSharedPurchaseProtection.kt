package app.myfinhub.android.core.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Compatibility boundary for Web #701 group metadata. Until the atomic group
 * writer and compatible backend are accepted, Android can consume the postings
 * but cannot create or mutate any group member or explicitly linked repayment.
 * Presence of either wire key is significant, even in malformed imported rows.
 */
internal const val SHARED_PURCHASE_READ_ONLY =
    "Η ομαδοποιημένη πληρωμή είναι μόνο για προβολή σε αυτή την έκδοση. Χρειάζεται ενιαία επεξεργασία της ομάδας."

internal fun JsonObject.hasSharedPurchaseMarker(): Boolean =
    "sharedPurchaseGroupId" in this || "repaymentForEventId" in this

private fun JsonObject.sharedPurchaseReference(key: String): String? =
    string(key)?.takeIf(String::isNotBlank)

/** Protect reverse references as well as explicitly marked rows: a damaged
 * root without its marker or a duplicate source ID must never become editable. */
private fun protectedIds(rows: List<JsonObject>): Set<String> {
    val ids = rows.filter { it.hasSharedPurchaseMarker() }.flatMap { row ->
        listOfNotNull(row.sharedPurchaseReference("id"), row.sharedPurchaseReference("sharedPurchaseGroupId"),
            row.sharedPurchaseReference("repaymentForEventId"))
    }.toMutableSet()
    // A fee attached to a protected root is unsupported, but retain it and
    // prevent an ordinary fee editor from changing the protected posting.
    rows.filter { it.sharedPurchaseReference("feeForEventId") in ids }
        .mapNotNull { it.sharedPurchaseReference("id") }.forEach(ids::add)
    return ids
}

internal fun CanonicalFinanceDocument.sharedPurchaseProtectedEventIds(): Set<String> =
    protectedIds(state.array("events").filterIsInstance<JsonObject>())

internal fun CanonicalFinanceDocument.requireOrdinaryActivityTarget(id: String) {
    require(id !in unsupportedCanonicalEventIds()) { UNSUPPORTED_CANONICAL_EVENT_MESSAGE }
    require(id !in sharedPurchaseProtectedEventIds()) { SHARED_PURCHASE_READ_ONLY }
    require(state.array("events").filterIsInstance<JsonObject>().none {
        it.string("id") == id && it.isUnsupportedGenericLoanSettlement()
    }) { UNSUPPORTED_GENERIC_LOAN_SETTLEMENT_MESSAGE }
}

/** Compare the complete raw protected subset, not a DTO or monetary projection.
 * New marks, stripped marks, duplicate IDs, linked fee additions and partial
 * deletion all change that subset. Unrelated safe mutations preserve it byte-
 * for-byte at the JSON value level, even when history is already malformed.
 */
internal fun requireUnchangedSharedPurchaseRows(before: JsonArray, after: JsonArray) {
    if (before == after) return
    val previous = before.filterIsInstance<JsonObject>()
    val next = after.filterIsInstance<JsonObject>()
    val ids = protectedIds(previous + next)
    fun protected(rows: List<JsonObject>) = rows.filter {
        it.hasSharedPurchaseMarker() || it.sharedPurchaseReference("id") in ids ||
            it.sharedPurchaseReference("feeForEventId") in ids
    }
    require(protected(previous) == protected(next)) { SHARED_PURCHASE_READ_ONLY }
}
