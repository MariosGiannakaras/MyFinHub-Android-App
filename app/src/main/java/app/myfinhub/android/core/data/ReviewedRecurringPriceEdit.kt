package app.myfinhub.android.core.data

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** An expected price observation, not an actual payment. The as-of date is
 * captured with the review and never recomputed during offline replay. */
data class RecurringPriceChangeDraft(
    val effectiveDate: String,
    val asOfDate: String,
    val amount: Double,
    val amountMode: String = "fixed",
    val estimateMin: Double? = null,
    val estimateMax: Double? = null,
)

private val recurringPriceKeys = setOf("amount", "amountMode", "estimateMin", "estimateMax")

private fun priceNumber(value: Double): JsonPrimitive {
    val cents = requireNotNull(exactCanonicalMoneyCentsOrNull(value)) { "Το ποσό πρέπει να έχει έως δύο δεκαδικά." }
    require(cents in 1L..100_000_000_000L) { "Μη έγκυρο ποσό παγίου." }
    return JsonPrimitive(centsToMoney(cents))
}

private fun RecurringPriceChangeDraft.point(): JsonObject {
    require(strictRecurringDate(effectiveDate) != null && strictRecurringDate(asOfDate) != null) {
        "Συμπλήρωσε έγκυρη ημερομηνία ισχύος τιμής."
    }
    require(amountMode in setOf("fixed", "variable"))
    require((estimateMin == null) == (estimateMax == null))
    require(amountMode == "variable" || estimateMin == null)
    if (estimateMin != null && estimateMax != null) require(estimateMin <= amount && amount <= estimateMax)
    return JsonObject(buildMap {
        put("effectiveDate", JsonPrimitive(effectiveDate))
        put("amount", priceNumber(amount))
        put("amountMode", JsonPrimitive(amountMode))
        estimateMin?.let { put("estimateMin", priceNumber(it)) }
        estimateMax?.let { put("estimateMax", priceNumber(it)) }
    })
}

/** Web #713 recordRecurringPrice parity. Preserve every other raw point and
 * the service's metadata. A future price on an undated bill records the
 * observed previous preset from as-of, never from an inferred historic date. */
internal fun recordCanonicalRecurringPrice(
    expected: JsonObject,
    draft: RecurringPriceChangeDraft,
): JsonObject {
    val point = draft.point()
    val item = requireNotNull(expected.toCanonicalRecurring())
    val rawHistory = expected["priceHistory"]
    val history = if (rawHistory == null) emptyList() else {
        require(item.canonicalDatedPricePoints() != null) { "Μη έγκυρο ιστορικό τιμών." }
        (rawHistory as JsonArray).map { it as JsonObject }
    }
    val observed = runCatching {
        require(expected["amount"] is JsonPrimitive && !(expected["amount"] as JsonPrimitive).isString)
        require(item.canonicalRecurringPriceAt(requireNotNull(strictRecurringDate(draft.asOfDate))) != null)
        require(!item.estimateMinPresent || item.estimateMin != null)
        require(!item.estimateMaxPresent || item.estimateMax != null)
        RecurringPriceChangeDraft(draft.asOfDate, draft.asOfDate, item.amount, item.amountMode,
            item.estimateMin, item.estimateMax).point()
    }.getOrNull()
    val newPrice = JsonObject(point.filterKeys { it in recurringPriceKeys })
    if (history.isEmpty() && draft.effectiveDate == draft.asOfDate && observed != null &&
        sameExpenseSnapshot(newPrice, JsonObject(observed.filterKeys { it in recurringPriceKeys }))) {
        return expected
    }
    val points = history.toMutableList()
    if (points.isEmpty() && draft.effectiveDate > draft.asOfDate && observed != null) points += observed
    val previous = points.singleOrNull { it.string("effectiveDate") == draft.effectiveDate }
    points.removeAll { it.string("effectiveDate") == draft.effectiveDate }
    points += if (previous == null) point else JsonObject(
        (previous - recurringPriceKeys - "effectiveDate") + point)
    val ordered = points.sortedBy { it.string("effectiveDate") }
    val latest = ordered.last()
    val result = JsonObject((expected - recurringPriceKeys) +
        latest.filterKeys { it in recurringPriceKeys } + ("priceHistory" to JsonArray(ordered)))
    require(result.toCanonicalRecurring()?.canonicalDatedPricePoints() != null) { "Μη έγκυρο ιστορικό τιμών." }
    return result
}

private fun RecurringPriceChangeDraft.wire(): JsonObject =
    JsonObject(point() + ("asOfDate" to JsonPrimitive(asOfDate)))

private fun JsonObject.readPriceDraft(): RecurringPriceChangeDraft {
    fun text(key: String) = requireNotNull((get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content)
    fun num(key: String): Double = requireNotNull(
        (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.let { number(key) })
    val draft = RecurringPriceChangeDraft(text("effectiveDate"), text("asOfDate"), num("amount"), text("amountMode"),
        if ("estimateMin" in this) num("estimateMin") else null,
        if ("estimateMax" in this) num("estimateMax") else null)
    require(sameExpenseSnapshot(this,draft.wire()))
    return draft
}

/** One reviewed definition change. Never authorizes a cash event, another
 * service, an unrelated metadata rewrite or a changed seed. */
internal class ReviewedRecurringPriceEdit private constructor(
    val payload: JsonObject,
) : CanonicalFinanceMutation {
    val recurringId = requireNotNull(payload.string("recurringId"))
    private val nowIso = requireNotNull(payload.string("nowIso"))
    private val expected = payload["expected"] as? JsonObject ?: error("Missing reviewed source")
    private val edited = payload["edited"] as? JsonObject ?: error("Missing reviewed price")
    private val seeded = requireNotNull(payload.bool("seeded"))
    private val draft = payload.obj("draft").readPriceDraft()
    override val description = "Αλλαγή τιμής παγίου"

    init {
        require(payload.keys == setOf("recurringId","nowIso","expected","edited","seeded","draft"))
        require(recurringId.isNotBlank() && recurringId == recurringId.trim() && expected.string("id") == recurringId)
        Instant.parse(nowIso)
        require(sameExpenseSnapshot(edited,recordCanonicalRecurringPrice(expected,draft)))
        require(!sameExpenseSnapshot(expected,edited)) { "Δεν υπάρχει αλλαγή τιμής." }
    }

    private fun source(document: CanonicalFinanceDocument) =
        document.canonicalRecurringEditSource(recurringId)?.takeIf { it.seeded == seeded }

    fun candidateSatisfiedBy(document: CanonicalFinanceDocument): Boolean = runCatching {
        CanonicalDataIntegrity.validateDocument(document) == null &&
            source(document)?.let { sameExpenseSnapshot(it.row,edited) } == true
    }.getOrDefault(false)

    fun satisfiedBy(document: CanonicalFinanceDocument): Boolean =
        RECURRING_CYCLE_WRITES_ENABLED && candidateSatisfiedBy(document)

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(RECURRING_CYCLE_WRITES_ENABLED) { RECURRING_CYCLE_DEPLOYMENT_PENDING }
        return applyCandidate(document)
    }

    fun applyCandidate(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(CanonicalDataIntegrity.validateDocument(document) == null)
        if (candidateSatisfiedBy(document)) return document
        require(source(document)?.let { sameExpenseSnapshot(it.row,expected) } == true) {
            "Το πάγιο άλλαξε. Έλεγξε ξανά την τιμή."
        }
        document.requireValidChangedLegacyAllocations(document)
        val state = if (seeded) {
            document.state.updated("recurringOverrides", JsonObject(
                document.state.obj("recurringOverrides") + (recurringId to edited)))
        } else {
            val rows = document.state.array("recurringCustom")
            require(rows.count { (it as? JsonObject)?.string("id") == recurringId } == 1)
            document.state.updated("recurringCustom",JsonArray(rows.map {
                if ((it as? JsonObject)?.string("id") == recurringId) edited else it
            }))
        }
        return document.copy(raw = document.raw.updated("state",state).updated("updatedAt",JsonPrimitive(nowIso)))
            .also { require(candidateSatisfiedBy(it)) }
    }

    companion object {
        internal fun fromPayload(payload: JsonObject) = ReviewedRecurringPriceEdit(payload)

        internal fun prepare(
            document: CanonicalFinanceDocument,
            recurringId: String,
            reviewed: CanonicalRecurringEditSource,
            draft: RecurringPriceChangeDraft,
            nowIso: String,
        ): ReviewedRecurringPriceEdit {
            val current = requireNotNull(document.canonicalRecurringEditSource(recurringId))
            require(current.seeded == reviewed.seeded && sameExpenseSnapshot(current.row,reviewed.row)) {
                "Το πάγιο άλλαξε. Έλεγξε ξανά την τιμή."
            }
            return ReviewedRecurringPriceEdit(JsonObject(mapOf(
                "recurringId" to JsonPrimitive(recurringId), "nowIso" to JsonPrimitive(nowIso),
                "seeded" to JsonPrimitive(reviewed.seeded), "expected" to reviewed.row,
                "draft" to draft.wire(), "edited" to recordCanonicalRecurringPrice(reviewed.row,draft),
            ))).also { it.applyCandidate(document) }
        }
    }
}
