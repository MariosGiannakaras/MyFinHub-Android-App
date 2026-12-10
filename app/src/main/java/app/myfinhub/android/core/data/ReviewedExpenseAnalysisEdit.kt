package app.myfinhub.android.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Web/API v1.7.6 #702 includes the E9 expense-analysis contract, deployed at
// f0441fd31fb60b0b8bd82a83ef9588c86489c876. Only reviewed analytical recipes
// may change preferences; ordinary ledger/metadata guards remain independent.
internal const val EXPENSE_ANALYSIS_WRITES_ENABLED = true
internal const val EXPENSE_ANALYSIS_DEPLOYMENT_PENDING =
    "Η επεξεργασία ταξινομήσεων δεν είναι ακόμη διαθέσιμη."

private const val STALE_ANALYSIS = "Η ταξινόμηση ή η συναλλαγή έχει αλλάξει. Φόρτωσε ξανά τα στοιχεία."

private fun JsonObject.strictText(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun validAnalysisId(value: String, maximum: Int) =
    value.isNotBlank() && value == value.trim() && value.length <= maximum

private data class AnalysisOverrideKey(val sourceId: String, val partId: String?, val direction: String)

private fun JsonObject.overrideKey(): AnalysisOverrideKey {
    val source = requireNotNull(strictText("sourceId"))
    require(validAnalysisId(source, 207) &&
        (source.startsWith("legacy:") || source.startsWith("event:")) &&
        validAnalysisId(source.substringAfter(':'), 200))
    val part = if ("partId" in this) requireNotNull(strictText("partId")) else null
    require(part == null || validAnalysisId(part, 200))
    val direction = requireNotNull(strictText("direction"))
    require(direction in setOf("expense", "refund"))
    require(CanonicalExpenseClass.fromWire(strictText("classification")) != null)
    return AnalysisOverrideKey(source, part, direction)
}

private fun emptyAnalysisPreferences() = JsonObject(mapOf(
    "categoryDefaults" to JsonObject(emptyMap()), "overrides" to JsonArray(emptyList())
))

internal fun validatedPreferences(raw: JsonElement?, identities: JsonObject): JsonObject {
    val prefs = if (raw == null) emptyAnalysisPreferences()
        else raw as? JsonObject ?: error(STALE_ANALYSIS)
    val defaults = prefs["categoryDefaults"] as? JsonObject ?: error(STALE_ANALYSIS)
    val overrides = prefs["overrides"] as? JsonArray ?: error(STALE_ANALYSIS)
    require(defaults.size <= 20_000 && overrides.size <= 100_000)
    for ((id, value) in defaults) {
        val identity = identities[id] as? JsonObject
        require(validAnalysisId(id, 200) && identity != null && identity.strictText("id") == id &&
            identity.strictText("kind") == "expense")
        require(CanonicalExpenseClass.fromWire((value as? JsonPrimitive)?.takeIf { it.isString }?.content) != null)
    }
    val keys = overrides.map { (it as? JsonObject ?: error(STALE_ANALYSIS)).overrideKey() }
    require(keys.toSet().size == keys.size)
    return prefs
}

/** Stable allocation fingerprint from actual signed cents; classification is
 * excluded so a verified accepted retry can recognize its own new value. */
private fun CanonicalClassifiedAllocation.reviewFingerprint() = JsonObject(buildMap {
    put("sourceId", JsonPrimitive(sourceId))
    partId?.let { put("partId", JsonPrimitive(it)) }
    partLabel?.let { put("partLabel", JsonPrimitive(it)) }
    put("date", JsonPrimitive(date))
    put("category", JsonPrimitive(category))
    subcategory?.let { put("subcategory", JsonPrimitive(it)) }
    put("note", JsonPrimitive(note))
    put("cents", JsonPrimitive(moneyToCents(amount)))
})

/**
 * Reviewed analytical metadata recipe. The durable queue decodes it without
 * enabling it. Both apply and receipt acknowledgement remain gated until
 * native authenticated compatibility and user-interface review are established.
 *
 * The recipe stores prior/desired metadata and a source fingerprint; applying
 * it never rewrites an event, leg, category identity, or a historical snapshot.
 */
internal class ReviewedExpenseAnalysisEdit private constructor(val payload: JsonObject) : CanonicalFinanceMutation {
    override val description = "Αλλαγή ταξινόμησης εξόδων"
    private val operation = requireNotNull(payload.strictText("operation"))
    private val nowIso = requireNotNull(payload.strictText("nowIso"))
    private val expectedRaw = payload["expected"].let { if (it == JsonNull) null else it }
    private val review = payload["review"] as? JsonObject ?: error(STALE_ANALYSIS)
    private val choice = payload["choice"].let {
        if (it == JsonNull) null
        else requireNotNull(CanonicalExpenseClass.fromWire((it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content))
    }
    init {
        require(payload.keys == setOf("operation","nowIso","expected","review","choice"))
        require(operation in setOf("category", "allocation"))
        require(expectedRaw == null || expectedRaw is JsonObject)
        Instant.parse(nowIso)
    }

    private fun reviewedTarget(document: CanonicalFinanceDocument): Pair<String?, AnalysisOverrideKey?> {
        if (operation == "category") {
            require(review.keys == setOf("identityId","identity"))
            val id = requireNotNull(review.strictText("identityId"))
            require(validAnalysisId(id, 200))
            val current = document.settingsObject().obj("categoryIdentities")[id] as? JsonObject
            require(current != null && current.strictText("id") == id &&
                current.strictText("kind") == "expense" && current == review["identity"]) { STALE_ANALYSIS }
            return id to null
        }
        require(review.keys == setOf("month", "asOf", "fingerprint"))
        val month = requireNotNull(review.strictText("month"))
        val asOf = requireNotNull(review.strictText("asOf"))
        require(YearMonth.parse(month).toString() == month && LocalDate.parse(asOf).toString() == asOf)
        val fingerprint = review["fingerprint"] as? JsonObject ?: error(STALE_ANALYSIS)
        val source = requireNotNull(fingerprint.strictText("sourceId"))
        val part = fingerprint.strictText("partId")
        require(validAnalysisId(source, 207) &&
            (source.startsWith("legacy:") || source.startsWith("event:")) &&
            validAnalysisId(source.substringAfter(':'), 200) &&
            (part == null || validAnalysisId(part, 200)))
        val rows = requireNotNull(document.canonicalExpenseAnalysis(month, asOf)).allocations
            .filter { it.sourceId == source && it.partId == part }
        val row = rows.singleOrNull()
        require(row != null && row.reviewFingerprint() == fingerprint) { STALE_ANALYSIS }
        // Reject physical source ambiguity even if another row has no expense impact.
        val rawId = source.substringAfter(':')
        val count = if (source.startsWith("legacy:")) document.effectiveLegacyTransactions().count { it.id == rawId }
            else document.state.array("events").count { (it as? JsonObject)?.strictText("id") == rawId }
        require(count == 1) { STALE_ANALYSIS }
        return null to AnalysisOverrideKey(source, part, if (row.amount < 0) "refund" else "expense")
    }

    private fun desired(document: CanonicalFinanceDocument): JsonElement? {
        val identities = document.settingsObject().obj("categoryIdentities")
        val previous = validatedPreferences(expectedRaw, identities)
        val (category, key) = reviewedTarget(document)
        val defaults = previous.obj("categoryDefaults").toMutableMap()
        val overrides = previous.array("overrides").map { it as JsonObject }.toMutableList()
        if (category != null) {
            val current = CanonicalExpenseClass.fromWire(previous.obj("categoryDefaults").strictText(category))
            if (choice == current) return expectedRaw
            if (choice == null) defaults.remove(category) else defaults[category] = JsonPrimitive(choice.wire)
        } else {
            val target = requireNotNull(key)
            val index = overrides.indexOfFirst { it.overrideKey() == target }
            val existing = overrides.getOrNull(index)
            val current = CanonicalExpenseClass.fromWire(existing?.strictText("classification"))
            if (choice == current) return expectedRaw
            if (choice == null) {
                if (index >= 0) overrides.removeAt(index)
            } else {
                val changed = if (existing != null) existing.updated("classification", JsonPrimitive(choice.wire))
                    else JsonObject(buildMap {
                        put("sourceId", JsonPrimitive(target.sourceId))
                        target.partId?.let { put("partId", JsonPrimitive(it)) }
                        put("direction", JsonPrimitive(target.direction))
                        put("classification", JsonPrimitive(choice.wire))
                    })
                if (index < 0) overrides.add(changed) else overrides[index] = changed
            }
        }
        return validatedPreferences(JsonObject(previous + mapOf(
            "categoryDefaults" to JsonObject(defaults), "overrides" to JsonArray(overrides)
        )), identities)
    }

    internal fun candidateSatisfiedBy(document: CanonicalFinanceDocument): Boolean = runCatching {
        require(CanonicalDataIntegrity.validateDocument(document) == null)
        document.settingsObject()["expenseAnalysis"] == desired(document)
    }.getOrDefault(false)

    internal fun satisfiedBy(document: CanonicalFinanceDocument): Boolean =
        EXPENSE_ANALYSIS_WRITES_ENABLED && candidateSatisfiedBy(document)

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(EXPENSE_ANALYSIS_WRITES_ENABLED) { EXPENSE_ANALYSIS_DEPLOYMENT_PENDING }
        return applyCandidate(document)
    }

    internal fun applyCandidate(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(CanonicalDataIntegrity.validateDocument(document) == null)
        val target = desired(document)
        val settings = document.settingsObject()
        val current = settings["expenseAnalysis"]
        if (current == target) return document
        require(current == expectedRaw) { STALE_ANALYSIS }
        require(target is JsonObject) { STALE_ANALYSIS }
        document.requireValidChangedLegacyAllocations(document)
        val result = document.copy(raw = document.raw.updated("state",
            document.state.updated("settings", settings.updated("expenseAnalysis", target)))
            .updated("updatedAt", JsonPrimitive(nowIso)))
        require(candidateSatisfiedBy(result))
        return result
    }

    companion object {
        internal fun fromPayload(payload: JsonObject) = ReviewedExpenseAnalysisEdit(payload)

        private fun prepare(document: CanonicalFinanceDocument, operation: String, review: JsonObject,
            choice: CanonicalExpenseClass?, nowIso: String): ReviewedExpenseAnalysisEdit =
            ReviewedExpenseAnalysisEdit(JsonObject(mapOf(
                "operation" to JsonPrimitive(operation), "nowIso" to JsonPrimitive(nowIso),
                "expected" to (document.settingsObject()["expenseAnalysis"] ?: JsonNull),
                "review" to review, "choice" to (choice?.let { JsonPrimitive(it.wire) } ?: JsonNull)
            ))).also { it.applyCandidate(document) }

        internal fun category(document: CanonicalFinanceDocument, identityId: String,
            reviewedIdentity: JsonObject, expected: CanonicalExpenseClass?,
            choice: CanonicalExpenseClass?, nowIso: String): ReviewedExpenseAnalysisEdit {
            val prefs = validatedPreferences(document.settingsObject()["expenseAnalysis"],
                document.settingsObject().obj("categoryIdentities"))
            require(CanonicalExpenseClass.fromWire(prefs.obj("categoryDefaults").strictText(identityId)) == expected) { STALE_ANALYSIS }
            return prepare(document, "category", JsonObject(mapOf(
                "identityId" to JsonPrimitive(identityId), "identity" to reviewedIdentity
            )), choice, nowIso)
        }

        internal fun allocation(document: CanonicalFinanceDocument, month: String, asOf: String,
            reviewed: CanonicalClassifiedAllocation, choice: CanonicalExpenseClass?,
            nowIso: String): ReviewedExpenseAnalysisEdit {
            val rows = requireNotNull(document.canonicalExpenseAnalysis(month, asOf)).allocations
                .filter { it.sourceId == reviewed.sourceId && it.partId == reviewed.partId }
            require(rows.singleOrNull() == reviewed) { STALE_ANALYSIS }
            return prepare(document, "allocation", JsonObject(mapOf(
                "month" to JsonPrimitive(month), "asOf" to JsonPrimitive(asOf),
                "fingerprint" to reviewed.reviewFingerprint()
            )), choice, nowIso)
        }
    }
}
