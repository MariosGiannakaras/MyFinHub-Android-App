package app.myfinhub.android.core.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Exactly one financial purchase; funding describes how it was paid, not separate expenses. */
data class CanonicalPurchaseFundingDraft(val kind: String, val sourceId: String, val cents: Long)

internal data class CanonicalPurchaseFundingPlan(
    val accountId: String,
    val cardId: String?,
    val creditCents: Long,
    val funding: JsonArray,
    val legs: List<JsonObject>,
)

internal fun CanonicalFinanceDocument.purchaseFundingPlan(
    sources: List<CanonicalPurchaseFundingDraft>,
    total: Long,
): CanonicalPurchaseFundingPlan {
    require(sources.size in 2..12 && total in 1..MAX_SAFE_CANONICAL_CENTS) {
        "Επίλεξε 2 έως 12 πηγές πληρωμής και θετικό συνολικό ποσό."
    }
    val accounts = canonicalAccounts()
    val cards = canonicalCards()
    val seen = mutableSetOf<Pair<String, String>>()
    var sum = 0L
    var firstAccount: String? = null
    var cardId: String? = null
    var creditCents = 0L
    val legs = mutableListOf<JsonObject>()
    val funding = sources.map { source ->
        val id = source.sourceId
        val cents = source.cents
        require(id.isNotBlank() && id == id.trim() && seen.add(source.kind to id)) {
            "Οι πηγές πληρωμής πρέπει να είναι διαφορετικές και διαθέσιμες."
        }
        require(cents in 1..MAX_SAFE_CANONICAL_CENTS && sum <= MAX_SAFE_CANONICAL_CENTS - cents &&
            moneyToCents(centsToMoney(cents)) == cents) { "Μη έγκυρο ποσό πηγής." }
        sum += cents
        val legAccount = when (source.kind) {
            "account" -> {
                require(accounts.singleOrNull { it.id == id }?.kind?.let { it != "credit" } == true &&
                    id != CREDIT_ACCOUNT_ID) { "Διάλεξε διαθέσιμο λογαριασμό πληρωμής." }
                if (firstAccount == null) firstAccount = id
                id
            }
            "credit" -> {
                require(cardId == null && cards.singleOrNull { it.id == id }?.let {
                    it.active && it.kind == "credit"
                } == true) { "Επιτρέπεται μία ενεργή πιστωτική κάρτα." }
                cardId = id
                creditCents = cents
                CREDIT_ACCOUNT_ID
            }
            else -> throw IllegalArgumentException("Μη έγκυρη πηγή πληρωμής.")
        }
        legs += JsonObject(mapOf("accountId" to JsonPrimitive(legAccount),
            "amount" to JsonPrimitive(centsToMoney(-cents))))
        JsonObject(mapOf("kind" to JsonPrimitive(source.kind), "sourceId" to JsonPrimitive(id),
            "amount" to JsonPrimitive(centsToMoney(cents))))
    }
    require(sum == total) { "Τα επιμέρους ποσά πρέπει να ισούνται ακριβώς με το συνολικό ποσό." }
    return CanonicalPurchaseFundingPlan(
        requireNotNull(firstAccount) { "Η αγορά χρειάζεται πραγματικό λογαριασμό." },
        cardId, creditCents, JsonArray(funding), legs,
    )
}

/** Revalidate the stable queued intent against the latest accounts/cards before replay. */
internal fun CanonicalFinanceDocument.requireCurrentPurchaseFunding(event: JsonObject) {
    val raw = event["funding"] ?: return
    require(event.string("kind") == "expense" && raw is JsonArray) { "Μη έγκυρη κατανομή αγοράς." }
    val sources = raw.map {
        val row = it as? JsonObject ?: throw IllegalArgumentException("Μη έγκυρη πηγή πληρωμής.")
        CanonicalPurchaseFundingDraft(row.string("kind").orEmpty(), row.string("sourceId").orEmpty(),
            exactPurchaseCents(row["amount"]))
    }
    val plan = purchaseFundingPlan(sources, exactPurchaseCents(event["amount"]))
    require(event.string("accountId") == plan.accountId && event.string("cardId") == plan.cardId &&
        event["legs"] == JsonArray(plan.legs) && raw == plan.funding &&
        event["creditDelta"] == JsonPrimitive(centsToMoney(-plan.creditCents))) {
        "Η κατανομή της αγοράς δεν συμφωνεί με τη χρέωση."
    }
}

private fun exactPurchaseCents(raw: JsonElement?): Long {
    val value = (raw as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()
        ?: throw IllegalArgumentException("Μη έγκυρο ποσό πηγής.")
    val cents = moneyToCents(value)
    require(cents > 0 && kotlin.math.abs(value * 100 - cents) <= 1e-6) { "Μη έγκυρο ποσό πηγής." }
    return cents
}
