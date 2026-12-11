package app.myfinhub.android.core.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** An edit of the same economic expense, with the original immutable snapshot for conflict detection. */
data class CanonicalExpenseCorrection(
    val expected: JsonObject,
    val sources: List<CanonicalPurchaseFundingDraft>,
) {
    internal fun toJson() = JsonObject(mapOf(
        "expected" to expected,
        "sources" to JsonArray(sources.map { source ->
            JsonObject(mapOf("kind" to JsonPrimitive(source.kind), "sourceId" to JsonPrimitive(source.sourceId),
                "amount" to JsonPrimitive(source.amount)))
        }),
    ))

    companion object {
        internal fun fromJson(raw: JsonObject) = CanonicalExpenseCorrection(
            expected = requireNotNull(raw["expected"] as? JsonObject),
            sources = requireNotNull(raw["sources"] as? JsonArray).map { element ->
                val row = element as JsonObject
                CanonicalPurchaseFundingDraft(requireNotNull(row.string("kind")),
                    requireNotNull(row.string("sourceId")), requireNotNull(row.number("amount")))
            },
        )
    }
}

// Only ordinary expenses of known ledger shape are editable financially. Unknown/link
// fields are deliberately not interpreted as independent purchases (e.g. recurring/loan/fees).
private val ordinaryExpenseKeys = setOf(
    "id", "kind", "date", "amount", "note", "category", "subcategory", "accountId",
    "cardId", "statementId", "funding", "legs", "savingAmount", "receivableDelta",
    "creditDelta", "source", "createdAt", "updatedAt", "counterpartyId",
)

/** Validate original ledger shape without requiring the historical sources to still be active. */
internal fun canonicalExpenseCorrectionSources(event: JsonObject): List<CanonicalPurchaseFundingDraft>? =
    runCatching {
        require(event.string("kind") == "expense" && event.keys.all { it in ordinaryExpenseKeys })
        require(event.string("id")?.isNotBlank() == true)
        val total = exactPositivePurchaseCents(requireNotNull(event.number("amount")))
        require((event.number("savingAmount") ?: 0.0) == 0.0 &&
            (event.number("receivableDelta") ?: 0.0) == 0.0)
        val sources = if ("funding" in event) {
            (event["funding"] as JsonArray).map { raw ->
                val row = raw as JsonObject
                require(row.keys == setOf("kind", "sourceId", "amount"))
                CanonicalPurchaseFundingDraft(requireNotNull(row.string("kind")),
                    requireNotNull(row.string("sourceId")), requireNotNull(row.number("amount")))
            }.also { require(it.size in 2..12) }
        } else listOf(CanonicalPurchaseFundingDraft("account",
            requireNotNull(event.string("accountId")), centsToMoney(total)))
        require(sources.all { it.kind in setOf("account", "credit") && it.sourceId.isNotBlank() &&
            it.sourceId == it.sourceId.trim() && (it.kind != "account" || it.sourceId != CREDIT_ACCOUNT_ID) })
        require(sources.map { it.kind to it.sourceId }.distinct().size == sources.size)
        val firstAccount = sources.first { it.kind == "account" }
        val credit = sources.filter { it.kind == "credit" }
        require(credit.size <= 1 && event.string("accountId") == firstAccount.sourceId &&
            event.string("cardId") == credit.singleOrNull()?.sourceId)
        require(credit.isNotEmpty() || event.string("statementId") == null)
        var sum = 0L
        val legs = event["legs"] as JsonArray
        require(legs.size == sources.size)
        sources.zip(legs).forEach { (source, raw) ->
            val cents = exactPositivePurchaseCents(source.amount)
            require(sum <= MAX_SAFE_CANONICAL_CENTS - cents)
            sum += cents
            val leg = raw as JsonObject
            require(leg.keys == setOf("accountId", "amount") &&
                leg.string("accountId") == (if (source.kind == "credit") CREDIT_ACCOUNT_ID else source.sourceId))
            require(leg.number("amount") == centsToMoney(-cents))
        }
        require(sum == total && (event.number("creditDelta") ?: 0.0) == -(credit.singleOrNull()?.amount ?: 0.0))
        sources
    }.getOrNull()

/** JSON servers may normalize 20.00 to 20; that is not a concurrent financial change. */
internal fun sameExpenseSnapshot(left: JsonElement, right: JsonElement): Boolean =
    left == right || when {
        left is JsonObject && right is JsonObject -> left.keys == right.keys &&
            left.all { (key, value) -> sameExpenseSnapshot(value, right.getValue(key)) }
        left is JsonArray && right is JsonArray -> left.size == right.size &&
            left.zip(right).all { (a, b) -> sameExpenseSnapshot(a, b) }
        left is JsonPrimitive && right is JsonPrimitive && !left.isString && !right.isString ->
            left.content.toBigDecimalOrNull()?.let { a ->
                right.content.toBigDecimalOrNull()?.let { b -> a.compareTo(b) == 0 }
            } == true
        else -> false
    }

/** Projection and mutation use the same eligibility, including reverse group links. */
internal fun CanonicalFinanceDocument.correctableExpenseSnapshots(): Map<String, JsonObject> {
    val events = state.array("events").filterIsInstance<JsonObject>()
    val blockedIds = sharedPurchaseProtectedEventIds() + events.mapNotNull { it.string("feeForEventId") }.toSet() +
        state.array("scheduled").filterIsInstance<JsonObject>().mapNotNull { it.string("completedEventId") } +
        effectiveLegacyTransactions().map { it.id }
    val statements = state.array("creditStatements").filterIsInstance<JsonObject>()
        .groupBy { it.string("id") }
    return events.groupBy { it.string("id") }.mapNotNull { (id, rows) ->
        val raw = rows.singleOrNull()
        val statementId = raw?.string("statementId")
        val validStatement = statementId == null || (statementId.isNotBlank() &&
            statements[statementId]?.singleOrNull()?.string("cardId") == raw?.string("cardId") &&
            raw?.string("cardId") != null)
        if (id != null && id !in blockedIds && raw != null && validStatement &&
            canonicalExpenseCorrectionSources(raw) != null) id to raw else null
    }.toMap()
}

internal fun CanonicalFinanceDocument.uniqueCorrectableExpense(id: String): JsonObject? =
    correctableExpenseSnapshots()[id]

/** Build only the explicitly editable financial fields; preserve identity and provenance. */
internal fun CanonicalFinanceDocument.correctedExpense(
    correction: CanonicalExpenseCorrection,
    metadata: JsonObject,
    nowIso: String,
): PreparedCanonicalCreditStatementEvent {
    require(canonicalExpenseCorrectionSources(correction.expected) != null) {
        "Η αγορά δεν μπορεί να διορθωθεί με ασφάλεια."
    }
    val sources = correction.sources
    require(sources.size in 1..12)
    var cents = 0L
    for (source in sources) {
        val part = exactPositivePurchaseCents(source.amount)
        require(cents <= MAX_SAFE_CANONICAL_CENTS - part)
        cents += part
    }
    val amount = centsToMoney(cents)
    val updated = if (sources.size == 1) {
        val source = sources.single()
        require(source.kind == "account" && source.sourceId.isNotBlank() &&
            source.sourceId == source.sourceId.trim() && source.sourceId != CREDIT_ACCOUNT_ID &&
            canonicalAccounts().filter { it.id == source.sourceId }.singleOrNull()
                ?.kind?.let { it != "credit" } == true) { "Διάλεξε διαθέσιμο λογαριασμό πληρωμής." }
        metadata.updated("accountId", JsonPrimitive(source.sourceId))
            .updated("cardId", null).updated("funding", null)
            .updated("creditDelta", JsonPrimitive(0.0))
            .updated("legs", JsonArray(listOf(JsonObject(mapOf(
                "accountId" to JsonPrimitive(source.sourceId), "amount" to JsonPrimitive(-amount),
            )))))
    } else {
        val plan = buildCanonicalPurchaseFunding(sources, amount)
        metadata.updated("accountId", JsonPrimitive(plan.firstAccountId))
            .updated("cardId", plan.cardId?.let(::JsonPrimitive))
            .updated("funding", plan.funding)
            .updated("creditDelta", JsonPrimitive(plan.creditDelta))
            .updated("legs", JsonArray(plan.legs))
    }
    val sameCardAndDate = updated.string("cardId") != null &&
        updated.string("cardId") == correction.expected.string("cardId") &&
        updated.string("date") == correction.expected.string("date")
    val statementId = correction.expected.string("statementId").takeIf { sameCardAndDate }
    if (statementId != null) {
        require(state.array("creditStatements").filterIsInstance<JsonObject>()
            .filter { it.string("id") == statementId }.singleOrNull()?.string("cardId") ==
            updated.string("cardId")) { "Η σύνδεση του λογαριασμού κάρτας δεν είναι έγκυρη." }
    }
    val candidate = updated.updated("amount", JsonPrimitive(amount))
        .updated("statementId", statementId?.let(::JsonPrimitive))
        .updated("updatedAt", JsonPrimitive(nowIso))
    val prepared = prepareCanonicalCreditStatementEvent(candidate, nowIso)
    val configuredCard = candidate.string("cardId")?.let { id ->
        canonicalCards().singleOrNull { it.id == id }?.statementConfiguration()
    }
    val preparedId = prepared.event.string("statementId")
    require((configuredCard == null || preparedId != null) &&
        (preparedId == null || prepared.statements.filterIsInstance<JsonObject>()
            .filter { it.string("id") == preparedId }.singleOrNull()?.string("cardId") ==
                candidate.string("cardId"))) { "Μη έγκυρος ή μη μοναδικός λογαριασμός κάρτας." }
    return prepared
}
