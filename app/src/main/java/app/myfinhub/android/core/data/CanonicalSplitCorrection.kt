package app.myfinhub.android.core.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Parts, not an independently entered total, are the source of truth for a split expense. */
internal fun canonicalSplitCorrectionTotal(parts: List<CanonicalTransactionSplitDraft>): Long {
    require(parts.size >= 2) { "Ο διαχωρισμός χρειάζεται τουλάχιστον δύο μέρη." }
    require(parts.map { it.id }.distinct().size == parts.size &&
        parts.all { it.id.isNotBlank() && it.id == it.id.trim() }) {
        "Τα μέρη χρειάζονται μοναδικό αναγνωριστικό."
    }
    var total = 0L
    for (part in parts) {
        require(part.label == part.label.trim() && part.category.isNotBlank() &&
            part.category == part.category.trim() &&
            (part.subcategory == null || (part.subcategory.isNotBlank() && part.subcategory == part.subcategory.trim()))) {
            "Μη έγκυρα στοιχεία μέρους."
        }
        val cents = exactPositivePurchaseCents(part.amount)
        require(total <= MAX_SAFE_CANONICAL_CENTS - cents) { "Το σύνολο των μερών είναι εκτός ορίου." }
        total += cents
    }
    return total
}

internal fun canonicalSplitCorrectionRows(parts: List<CanonicalTransactionSplitDraft>): JsonArray {
    canonicalSplitCorrectionTotal(parts)
    return JsonArray(parts.map { part -> JsonObject(buildMap {
        put("id", JsonPrimitive(part.id))
        put("label", JsonPrimitive(part.label))
        put("category", JsonPrimitive(part.category))
        part.subcategory?.let { put("subcategory", JsonPrimitive(it)) }
        put("amount", JsonPrimitive(centsToMoney(exactPositivePurchaseCents(part.amount))))
        put("kind", JsonPrimitive("expense"))
    }) })
}

internal fun splitCorrectionPart(row: JsonObject): CanonicalTransactionSplitDraft {
    require(row.keys.all { it in setOf("id", "label", "category", "subcategory", "amount", "kind") } &&
        row.string("kind") == "expense") { "Μη υποστηριζόμενη μορφή μέρους." }
    return CanonicalTransactionSplitDraft(
        id = requireNotNull(row.string("id")),
        label = requireNotNull(row.string("label")),
        category = requireNotNull(row.string("category")),
        subcategory = row.string("subcategory"),
        amount = requireNotNull(row.number("amount")),
    )
}
