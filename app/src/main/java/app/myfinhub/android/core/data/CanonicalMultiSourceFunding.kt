package app.myfinhub.android.core.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class CanonicalFundingSourceDraft(val kind: String, val sourceId: String, val amount: Double)

internal data class CanonicalFundingPlan(
    val funding: JsonArray, val legs: JsonArray, val firstAccountId: String,
    val cardId: String?, val creditDelta: Double,
)

/** Web multiFunding.ts: one purchase, 2–12 distinct sources, one or zero credit cards. */
internal fun CanonicalFinanceDocument.canonicalFundingPlan(
    total: Double, sources: List<CanonicalFundingSourceDraft>,
): CanonicalFundingPlan {
    require(sources.size in 2..12) { "Επίλεξε από δύο έως δώδεκα πηγές πληρωμής." }
    val totalCents = exactPositiveMoneyCents(total)
    val accounts = canonicalAccounts().groupBy { it.id }
    val cards = canonicalCards().groupBy { it.id }
    val seen = mutableSetOf<Pair<String, String>>()
    var totalAllocated = 0L
    var firstAccount: String? = null
    var cardId: String? = null
    var creditDelta = 0.0
    val legs = mutableListOf<JsonObject>()
    val funding = sources.map { source ->
        val cents = exactPositiveMoneyCents(source.amount)
        require(source.sourceId.isNotBlank() && source.sourceId == source.sourceId.trim() &&
            seen.add(source.kind to source.sourceId)) { "Οι πηγές πληρωμής πρέπει να είναι διαφορετικές." }
        val legId = when (source.kind) {
            "account" -> {
                require(accounts[source.sourceId]?.singleOrNull()?.kind?.let { it != "credit" } == true) {
                    "Ο λογαριασμός πληρωμής δεν είναι πλέον διαθέσιμος."
                }
                if (firstAccount == null) firstAccount = source.sourceId
                source.sourceId
            }
            "credit" -> {
                require(cardId == null && cards[source.sourceId]?.singleOrNull()?.let { it.kind == "credit" && it.active } == true) {
                    "Επίλεξε έως μία ενεργή πιστωτική κάρτα."
                }
                cardId = source.sourceId
                creditDelta = -centsToMoney(cents)
                CREDIT_ACCOUNT_ID
            }
            else -> throw IllegalArgumentException("Άγνωστη πηγή πληρωμής.")
        }
        require(totalAllocated <= MAX_SAFE_CANONICAL_CENTS - cents) { "Το άθροισμα υπερβαίνει το επιτρεπτό όριο." }
        totalAllocated += cents
        legs += JsonObject(mapOf("accountId" to JsonPrimitive(legId), "amount" to JsonPrimitive(-centsToMoney(cents))))
        JsonObject(mapOf("kind" to JsonPrimitive(source.kind), "sourceId" to JsonPrimitive(source.sourceId),
            "amount" to JsonPrimitive(centsToMoney(cents))))
    }
    require(totalAllocated == totalCents) { "Τα επιμέρους ποσά πρέπει να ισούνται ακριβώς με το σύνολο." }
    return CanonicalFundingPlan(JsonArray(funding), JsonArray(legs),
        requireNotNull(firstAccount) { "Η αγορά χρειάζεται τουλάχιστον έναν πραγματικό λογαριασμό." }, cardId, creditDelta)
}

/** Re-evaluate the exact queued intent on the fresh document, never redirect an unavailable source. */
internal fun CanonicalFinanceDocument.validateQueuedFunding(event: JsonObject) {
    if (!event.containsKey("funding")) return
    require(event.string("kind") == "expense" && event.string("loanId") == null &&
        event.string("recurringId") == null && event.string("feeForEventId") == null)
    val raw = event["funding"] as? JsonArray ?: error("Άκυρες πηγές πληρωμής.")
    val sources = raw.map {
        val row = it as? JsonObject ?: error("Άκυρη πηγή πληρωμής.")
        CanonicalFundingSourceDraft(requireNotNull(row.string("kind")), requireNotNull(row.string("sourceId")),
            requireNotNull(row.number("amount")))
    }
    val plan = canonicalFundingPlan(requireNotNull(event.number("amount")), sources)
    require(event["legs"] == plan.legs && raw == plan.funding &&
        event.string("accountId") == plan.firstAccountId && event.string("cardId") == plan.cardId &&
        moneyToCents(requireNotNull(event.number("creditDelta"))) == moneyToCents(plan.creditDelta)) {
        "Οι αποθηκευμένες πηγές πληρωμής δεν συμφωνούν με την κίνηση."
    }
}
