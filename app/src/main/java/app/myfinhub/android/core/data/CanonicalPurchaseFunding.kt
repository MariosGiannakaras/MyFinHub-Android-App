package app.myfinhub.android.core.data

import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Web multiFunding.ts: one economic expense, several real payment sources. */
data class CanonicalPurchaseFundingDraft(
    val kind: String,
    val sourceId: String,
    val amount: Double,
)

internal data class CanonicalPurchaseFundingPlan(
    val firstAccountId: String,
    val cardId: String?,
    val creditDelta: Double,
    val funding: JsonArray,
    val legs: List<JsonObject>,
)

internal fun exactPositivePurchaseCents(value: Double): Long {
    val cents = moneyToCents(value)
    require(cents > 0 && abs(value * 100 - cents.toDouble()) <= 1e-6) {
        "Κάθε ποσό χρειάζεται θετικά, ακριβή λεπτά."
    }
    return cents
}

internal fun CanonicalFinanceDocument.buildCanonicalPurchaseFunding(
    sources: List<CanonicalPurchaseFundingDraft>,
    total: Double,
): CanonicalPurchaseFundingPlan {
    require(sources.size in 2..12) { "Επίλεξε 2 έως 12 πηγές πληρωμής." }
    val expected = exactPositivePurchaseCents(total)
    val accounts = canonicalAccounts().groupBy { it.id }
    val cards = canonicalCards().groupBy { it.id }
    val seen = mutableSetOf<Pair<String, String>>()
    var firstAccount: String? = null
    var cardId: String? = null
    var creditCents = 0L
    var sum = 0L
    val funding = mutableListOf<JsonObject>()
    val legs = mutableListOf<JsonObject>()
    for (source in sources) {
        val id = source.sourceId
        val cents = exactPositivePurchaseCents(source.amount)
        require(id.isNotBlank() && id == id.trim() && seen.add(source.kind to id)) {
            "Οι πηγές πληρωμής πρέπει να είναι διαφορετικές και έγκυρες."
        }
        val ledgerId = when (source.kind) {
            "account" -> {
                require(accounts[id]?.singleOrNull()?.kind?.let { it != "credit" } == true && id != CREDIT_ACCOUNT_ID) {
                    "Διάλεξε υπαρκτό λογαριασμό πληρωμής."
                }
                if (firstAccount == null) firstAccount = id
                id
            }
            "credit" -> {
                val card = cards[id]?.singleOrNull()
                require(cardId == null && card?.kind == "credit" && card.active) {
                    "Επιτρέπεται μόνο μία ενεργή πιστωτική κάρτα."
                }
                cardId = id
                creditCents = cents
                CREDIT_ACCOUNT_ID
            }
            else -> throw IllegalArgumentException("Μη έγκυρη πηγή πληρωμής.")
        }
        require(sum <= MAX_SAFE_CANONICAL_CENTS - cents) { "Το άθροισμα είναι εκτός ορίου." }
        sum += cents
        funding += JsonObject(mapOf(
            "kind" to JsonPrimitive(source.kind),
            "sourceId" to JsonPrimitive(id),
            "amount" to JsonPrimitive(centsToMoney(cents)),
        ))
        legs += JsonObject(mapOf(
            "accountId" to JsonPrimitive(ledgerId),
            "amount" to JsonPrimitive(centsToMoney(-cents)),
        ))
    }
    require(sum == expected) { "Οι πηγές πρέπει να ισούνται ακριβώς με το συνολικό ποσό." }
    return CanonicalPurchaseFundingPlan(
        firstAccountId = requireNotNull(firstAccount) { "Χρειάζεται τουλάχιστον ένας πραγματικός λογαριασμός." },
        cardId = cardId,
        creditDelta = centsToMoney(-creditCents),
        funding = JsonArray(funding),
        legs = legs,
    )
}

/** Recheck the immutable funding intent on an updated server revision, never retarget sources. */
internal fun CanonicalFinanceDocument.validateCanonicalPurchaseFundingReplay(event: JsonObject) {
    val raw = event["funding"] ?: return
    require(event.string("kind") == "expense" &&
        event.string("loanId") == null && event.string("recurringId") == null &&
        event.string("fromAccountId") == null && event.string("toAccountId") == null &&
        event.array("parts").isEmpty()) { "Μη έγκυρη αγορά με πολλαπλές πηγές." }
    val sources = (raw as? JsonArray ?: throw IllegalArgumentException("Μη έγκυρες πηγές."))
        .map { item ->
            val row = item as? JsonObject ?: throw IllegalArgumentException("Μη έγκυρη πηγή.")
            CanonicalPurchaseFundingDraft(
                kind = requireNotNull(row.string("kind")),
                sourceId = requireNotNull(row.string("sourceId")),
                amount = requireNotNull(row.number("amount")),
            )
        }
    val plan = buildCanonicalPurchaseFunding(sources, requireNotNull(event.number("amount")))
    val actualLegs = event.array("legs")
    require(event.string("accountId") == plan.firstAccountId &&
        event.string("cardId") == plan.cardId &&
        event.number("creditDelta") == plan.creditDelta &&
        actualLegs.size == plan.legs.size &&
        actualLegs.zip(plan.legs).all { (actual, expected) ->
            actual is JsonObject && actual.string("accountId") == expected.string("accountId") &&
                actual.number("amount") == expected.number("amount")
        }) { "Οι λογιστικές εγγραφές δεν συμφωνούν με τις πηγές πληρωμής." }
}
