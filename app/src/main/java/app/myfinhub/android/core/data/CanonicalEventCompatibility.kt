package app.myfinhub.android.core.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Only event kinds from the accepted common contract. A new upstream kind is
 * not permission for an older app to edit, delete, retype or create its rows. */
private val supportedCanonicalEventKinds = setOf(
    "expense", "income", "transfer", "saving_cash_offset", "withdrawal", "refund",
    "lending", "repayment", "lending_writeoff", "card_purchase", "card_payment",
    "reconciliation", "split",
)

internal const val UNSUPPORTED_CANONICAL_EVENT_MESSAGE =
    "Ο τύπος της κίνησης δεν υποστηρίζεται από αυτή την έκδοση. Η κίνηση είναι μόνο για προβολή."

internal const val LOAN_PAYMENT_READ_ONLY_MESSAGE =
    "Η πληρωμή δανείου είναι μόνο για προβολή έως την ενεργοποίηση της συμβατής αποθήκευσης."

internal fun isUnsupportedCanonicalEventKind(kind: String?): Boolean = kind !in supportedCanonicalEventKinds

internal fun CanonicalFinanceDocument.unsupportedCanonicalEventIds(): Set<String> {
    val protectedRecurringIds = expandedRecurringProtectedIds()
    return state.array("events").filterIsInstance<JsonObject>()
        .filter { isUnsupportedCanonicalEventKind(it.string("kind")) || "recurringCycle" in it ||
            it.string("recurringId") in protectedRecurringIds }
        .mapNotNull { it.string("id") }.toSet()
}

/** Preserve the original raw rows (including unknown fields) and multiplicity.
 * Include both sides' IDs so a retype, replacement or colliding known row cannot
 * bypass protection; unrelated changes can still round-trip newer history. */
internal fun requireUnchangedUnsupportedCanonicalEvents(before: JsonArray, after: JsonArray) {
    if (before == after) return
    val previous = before.filterIsInstance<JsonObject>()
    val next = after.filterIsInstance<JsonObject>()
    val ids = (previous + next).filter { isUnsupportedCanonicalEventKind(it.string("kind")) }
        .mapNotNull { it.string("id") }.toSet()
    fun protected(rows: List<JsonObject>) = rows.filter {
        isUnsupportedCanonicalEventKind(it.string("kind")) || it.string("id") in ids
    }
    require(protected(previous) == protected(next)) { UNSUPPORTED_CANONICAL_EVENT_MESSAGE }
}
