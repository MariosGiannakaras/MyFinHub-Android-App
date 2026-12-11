package app.myfinhub.android.core.data

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Metadata edits never carry an amount or replace price evidence. */
sealed interface RecurringDefinitionChange {
    data class Metadata(
        val name: String,
        val accountId: String,
        val category: String,
        val subcategory: String?,
        val recurrenceUnit: String,
        val recurrenceInterval: Int,
        val day: Int?,
        val firstExpectedDate: String?,
        val endDate: String?,
    ) : RecurringDefinitionChange
    data class Status(val status: String) : RecurringDefinitionChange
}

private val metadataKeys = setOf("name","accountId","category","subcategory","recurrenceUnit",
    "recurrenceInterval","day","firstExpectedDate","endDate")

private fun RecurringDefinitionChange.Metadata.normalized(id: String, active: Boolean): JsonObject {
    listOfNotNull(firstExpectedDate,endDate).forEach { require(strictRecurringDate(it) != null) }
    // Reuse ordinary editor validation; the placeholder amount is never persisted.
    return JsonObject(CreateCanonicalRecurring(id,"",CanonicalRecurringCreateDraft(
        name = name, amount = 1.0, accountId = accountId, category = category,
        subcategory = subcategory, recurrenceUnit = recurrenceUnit, recurrenceInterval = recurrenceInterval,
        day = day, firstExpectedDate = firstExpectedDate, endDate = endDate,
    )).newRow(isActive=active).filterKeys { it in metadataKeys })
}

private fun JsonObject.metadataDraft(): RecurringDefinitionChange.Metadata {
    fun required(key: String) = requireNotNull((get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content)
    fun optional(key: String) = if (key in this) required(key) else null
    fun integer(key: String): Int {
        val n = requireNotNull((get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.let { number(key) })
        require(n.isFinite() && n == n.toInt().toDouble())
        return n.toInt()
    }
    return RecurringDefinitionChange.Metadata(required("name"),required("accountId"),required("category"),
        optional("subcategory"),required("recurrenceUnit"),integer("recurrenceInterval"),
        if ("day" in this) integer("day") else null,optional("firstExpectedDate"),optional("endDate"))
}

private fun RecurringDefinitionChange.wire(expected: JsonObject): JsonObject = when (this) {
    is RecurringDefinitionChange.Metadata -> JsonObject(mapOf("operation" to JsonPrimitive("metadata"),
        "fields" to normalized(requireNotNull(expected.string("id")),expected.bool("active") == true)))
    is RecurringDefinitionChange.Status -> {
        require(status in setOf("active","paused","stopped"))
        JsonObject(mapOf("operation" to JsonPrimitive("status"),"status" to JsonPrimitive(status)))
    }
}

private fun JsonObject.readChange(expected: JsonObject): RecurringDefinitionChange {
    val result = when (string("operation")) {
        "metadata" -> obj("fields").metadataDraft()
        "status" -> RecurringDefinitionChange.Status(requireNotNull(string("status")))
        else -> error("Invalid recurring definition operation")
    }
    require(sameExpenseSnapshot(this,result.wire(expected)))
    return result
}

private fun RecurringDefinitionChange.edit(expected: JsonObject): JsonObject {
    val item = requireNotNull(expected.toCanonicalRecurring())
    require(item.priceHistory == null || item.canonicalDatedPricePoints() != null) {
        "Μη έγκυρο ιστορικό τιμών."
    }
    return when (this) {
        is RecurringDefinitionChange.Metadata -> JsonObject((expected - metadataKeys) +
            normalized(item.id, item.active))
        is RecurringDefinitionChange.Status -> {
            require(status in setOf("active","paused","stopped"))
            // Reactivation must not invent a missing cadence anchor.
            if (status == "active") {
                require(item.recurrenceUnit in setOf(null,"month","year"))
                require(item.firstExpectedDate?.let(::strictRecurringDate) != null ||
                    (item.firstExpectedDate == null && (item.recurrenceUnit ?: "month") == "month" &&
                        item.recurrenceInterval == 1))
            }
            JsonObject(expected + mapOf("status" to JsonPrimitive(status),
                "active" to JsonPrimitive(status == "active")))
        }
    }
}

/** A narrow protected definition recipe. Price points and receipts remain
 * byte-for-byte unchanged, including on cadence changes and stop/resume. */
internal class ReviewedRecurringDefinitionEdit private constructor(
    val payload: JsonObject,
) : CanonicalFinanceMutation {
    val recurringId = requireNotNull(payload.string("recurringId"))
    private val nowIso = requireNotNull(payload.string("nowIso"))
    private val seeded = requireNotNull(payload.bool("seeded"))
    private val expected = payload["expected"] as? JsonObject ?: error("Missing reviewed definition")
    private val edited = payload["edited"] as? JsonObject ?: error("Missing edited definition")
    private val change = payload.obj("change").readChange(expected)
    override val description = if (change is RecurringDefinitionChange.Status)
        "Αλλαγή κατάστασης παγίου" else "Επεξεργασία στοιχείων παγίου"

    init {
        require(payload.keys == setOf("recurringId","nowIso","seeded","expected","edited","change"))
        require(recurringId.isNotBlank() && recurringId == recurringId.trim() && expected.string("id") == recurringId)
        Instant.parse(nowIso)
        require(sameExpenseSnapshot(edited,change.edit(expected)))
        require(!sameExpenseSnapshot(expected,edited)) { "Δεν υπάρχουν αλλαγές." }
    }

    private fun source(document: CanonicalFinanceDocument) =
        document.canonicalRecurringEditSource(recurringId)?.takeIf { it.seeded == seeded }

    fun candidateSatisfiedBy(document: CanonicalFinanceDocument): Boolean = runCatching {
        CanonicalDataIntegrity.validateDocument(document) == null &&
            source(document)?.let { sameExpenseSnapshot(it.row,edited) } == true
    }.getOrDefault(false)

    fun satisfiedBy(document: CanonicalFinanceDocument) =
        RECURRING_CYCLE_WRITES_ENABLED && candidateSatisfiedBy(document)

    override fun apply(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(RECURRING_CYCLE_WRITES_ENABLED) { RECURRING_CYCLE_DEPLOYMENT_PENDING }
        return applyCandidate(document)
    }

    fun applyCandidate(document: CanonicalFinanceDocument): CanonicalFinanceDocument {
        require(CanonicalDataIntegrity.validateDocument(document) == null)
        if (candidateSatisfiedBy(document)) return document
        require(source(document)?.let { sameExpenseSnapshot(it.row,expected) } == true) {
            "Το πάγιο άλλαξε. Έλεγξε ξανά τα στοιχεία."
        }
        // Check a new payer (or a reactivation) against real, unique accounts.
        // Pausing/stopping an orphaned definition does not require inventing a payer.
        if (change is RecurringDefinitionChange.Metadata ||
            (change is RecurringDefinitionChange.Status && change.status == "active")) {
            val payer = edited.string("accountId")
            require(!payer.isNullOrBlank() &&
                document.canonicalAccounts().filter { it.id == payer }.singleOrNull()?.kind?.let { it != "credit" } == true) {
                "Ο λογαριασμός πληρωμής δεν είναι διαθέσιμος."
            }
        }
        document.requireValidChangedLegacyAllocations(document)
        val state = if (seeded) {
            document.state.updated("recurringOverrides",JsonObject(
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
        internal fun fromPayload(payload: JsonObject) = ReviewedRecurringDefinitionEdit(payload)
        internal fun prepare(
            document: CanonicalFinanceDocument, recurringId: String, reviewed: CanonicalRecurringEditSource,
            change: RecurringDefinitionChange, nowIso: String,
        ): ReviewedRecurringDefinitionEdit {
            val current = requireNotNull(document.canonicalRecurringEditSource(recurringId))
            require(current.seeded == reviewed.seeded && sameExpenseSnapshot(current.row,reviewed.row)) {
                "Το πάγιο άλλαξε. Έλεγξε ξανά τα στοιχεία."
            }
            val wire = change.wire(reviewed.row)
            return ReviewedRecurringDefinitionEdit(JsonObject(mapOf(
                "recurringId" to JsonPrimitive(recurringId),"nowIso" to JsonPrimitive(nowIso),
                "seeded" to JsonPrimitive(reviewed.seeded),"expected" to reviewed.row,
                "change" to wire,"edited" to wire.readChange(reviewed.row).edit(reviewed.row),
            ))).also { it.applyCandidate(document) }
        }
    }
}
