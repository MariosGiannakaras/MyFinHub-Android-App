package app.myfinhub.android.core.data

import java.time.LocalDate
import kotlinx.serialization.json.JsonObject

/**
 * An append receipt must identify exactly one immutable event, not merely its ID.
 * The only ordinary append transformation allowed here is a derived credit-purchase
 * statement link, proven by the stored cycle rather than today's card configuration.
 */
internal fun CanonicalFinanceDocument.canonicalAppendSatisfied(event: JsonObject): Boolean {
    val id = event.string("id").orEmpty()
    if (event.hasSharedPurchaseMarker() || id in sharedPurchaseProtectedEventIds()) return false
    if (id.isBlank() || id != id.trim() || effectiveLegacyTransactions().any { it.id == id }) return false
    val current = state.array("events").filterIsInstance<JsonObject>()
        .singleOrNull { it.string("id") == id } ?: return false
    if (sameExpenseSnapshot(current, event)) return true

    // Never ignore an explicit statement selection, card payment link, or any other
    // changed field (including funding legs, timestamps and monetary amounts).
    val purchaseAmount = canonicalStatementPurchaseAmount(event)
    if (!event.string("statementId").isNullOrEmpty() ||
        !purchaseAmount.isFinite() || purchaseAmount <= 0.005) return false
    val cardId = event.string("cardId")?.takeIf(String::isNotBlank) ?: return false
    val link = current.string("statementId")?.takeIf(String::isNotBlank) ?: return false
    if (!sameExpenseSnapshot(JsonObject(current - "statementId"), JsonObject(event - "statementId"))) return false
    val cycle = state.array("creditStatements").filterIsInstance<JsonObject>()
        .singleOrNull { it.string("id") == link } ?: return false
    if (cycle.string("cardId") != cardId) return false
    val date = event.string("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return false
    val open = cycle.string("openDate")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return false
    val close = cycle.string("closeDate")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return false
    if (link != canonicalCreditStatementId(cardId, close) || !open.isBefore(close) || date.isBefore(open)) return false
    return when (cycle.string("boundaryRule")) {
        "next-cycle" -> date.isBefore(close)
        "include-closing-day" -> !date.isAfter(close)
        else -> false
    }
}
